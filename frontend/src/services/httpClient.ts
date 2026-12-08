// Implements: [REQ-01] [AC-02] 统一 API Client 基座（tasks.md T202/T203，来源 plan.md#3.7 异常拦截/错误反馈/下载一致性）
// 环境与配置 [plan.md#3.7]：前端只访问网关，baseURL 取 VITE_API_BASE_URL（默认 /api）。
import { ApiError } from '../types/api';

const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? '/api';

/** 登录令牌的浏览器端存储键（401 清理认证态，plan.md#3.7 错误反馈） */
export const AUTH_TOKEN_KEY = 'authToken';

const LOGIN_PATH = '/login';

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

export interface ApiRequest {
  path: string;
  method?: HttpMethod;
  body?: unknown;
  /** 二进制请求体（分片上传，plan.md#3.3）；设置时不做 JSON 序列化 */
  rawBody?: BodyInit;
  /** 额外请求头（如分片校验和），覆盖缺省头 */
  headers?: Record<string, string>;
  query?: Record<string, string>;
  accept?: string;
  signal?: AbortSignal;
}

export interface DownloadRequest extends ApiRequest {
  fileName: string;
  /** 期望的响应内容类型前缀（如 application/pdf），用于校验响应类型（plan.md#3.7 下载一致性） */
  expectedContentType?: string;
}

/** 仅完整成功响应的 Blob 才会交给 FileSaver 保存（plan.md#3.7 下载一致性） */
export type FileSaver = (blob: Blob, fileName: string) => void;

export interface AuthFailureActions {
  /** 清理认证态 */
  clearAuthState: () => void;
  /** 跳登录 */
  navigateToLogin: (path: string) => void;
}

const defaultAuthFailureActions: AuthFailureActions = {
  clearAuthState: () => {
    window.localStorage.removeItem(AUTH_TOKEN_KEY);
    window.sessionStorage.removeItem(AUTH_TOKEN_KEY);
  },
  navigateToLogin: (path: string) => {
    window.location.assign(path);
  },
};

const defaultFileSaver: FileSaver = (blob, fileName) => {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = fileName;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(url);
};

let authFailureActions: AuthFailureActions = defaultAuthFailureActions;
let fileSaver: FileSaver = defaultFileSaver;

/** 供 authStore（T205）等注册自定义认证失败处理；缺省实现清理令牌并跳登录 */
export function setAuthFailureActions(overrides: Partial<AuthFailureActions>): void {
  authFailureActions = { ...authFailureActions, ...overrides };
}

/** 注入保存实现（缺省实现浏览器下载），测试中以替身断言“失败不落文件” */
export function setFileSaver(saver: FileSaver): void {
  fileSaver = saver;
}

function buildUrl(req: ApiRequest): string {
  const base = API_BASE_URL.replace(/\/+$/, '');
  const path = req.path.replace(/^\/+/, '');
  const url = `${base}/${path}`;
  return req.query ? `${url}?${new URLSearchParams(req.query).toString()}` : url;
}

function buildInit(req: ApiRequest): RequestInit {
  const headers: Record<string, string> = { Accept: req.accept ?? 'application/json' };
  // 登录令牌随请求携带（spec.md 术语表“登录令牌”）；头名以网关 TokenValidationFilter 读取的 Authorization: Bearer 为准 [REQ-01]
  // 「记住我」未勾选时令牌存 sessionStorage（原型 login.html），读取按 localStorage ?? sessionStorage 回退
  const token = window.localStorage.getItem(AUTH_TOKEN_KEY) ?? window.sessionStorage.getItem(AUTH_TOKEN_KEY);
  if (token !== null) headers['Authorization'] = `Bearer ${token}`;
  let body: BodyInit | undefined;
  if (req.rawBody !== undefined) {
    body = req.rawBody;
    // multipart FormData（plan.md#3.3 /enterprises/targets/imports）由 fetch 自带 boundary 设置 Content-Type，不预设
    if (req.headers?.['Content-Type'] === undefined && !(req.rawBody instanceof FormData)) {
      headers['Content-Type'] = 'application/octet-stream';
    }
  } else if (req.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(req.body);
  }
  return {
    method: req.method ?? 'GET',
    headers: { ...headers, ...req.headers },
    body,
    signal: req.signal,
  };
}

async function send(req: ApiRequest): Promise<Response> {
  try {
    return await fetch(buildUrl(req), buildInit(req));
  } catch (error) {
    // 禁止未处理 Promise：网络层失败显式转 ApiError 上抛（plan.md#3.7 异常拦截）
    throw ApiError.clientFailure('NETWORK_ERROR', `网络请求失败：${(error as Error).message}`, 0, 'NETWORK_ERROR');
  }
}

async function failWith(response: Response): Promise<never> {
  if (response.status === 401) {
    // 401 → 清理认证态并跳登录 [REQ-01][AC-02]（plan.md#3.7 错误反馈）
    authFailureActions.clearAuthState();
    authFailureActions.navigateToLogin(LOGIN_PATH);
  }
  let body: unknown;
  try {
    body = await response.json();
  } catch {
    // 错误响应体非 ApiError 结构（如网关 HTML 错误页）：按状态码回退 code 后仍显式上抛，不吞错
    body = undefined;
  }
  throw ApiError.fromResponse(response.status, body, response.headers.get('x-request-id'));
}

function isSuccess(response: Response): boolean {
  return response.status >= 200 && response.status < 300;
}

/** 统一 JSON 请求：成功直接返回业务 DTO（plan.md#3.5，不套通用 Result<T>），失败上抛 ApiError */
export async function request<T>(req: ApiRequest): Promise<T> {
  const response = await send(req);
  if (!isSuccess(response)) return failWith(response);
  // 204 无响应体（plan.md#3.3 /auth/logout）：显式返回空结果，不误判为非法 JSON
  if (response.status === 204) return undefined as unknown as T;
  try {
    return (await response.json()) as T;
  } catch (error) {
    // 成功响应体非法 JSON：显式类型化上抛（plan.md#3.7 异常拦截，禁止吞错）
    throw ApiError.clientFailure(
      'INVALID_RESPONSE_BODY',
      `响应体不是合法 JSON：${(error as Error).message}`,
      response.status,
      'SERVER_ERROR',
    );
  }
}

/** 文件下载：校验状态与响应类型，仅完整成功响应才保存文件（plan.md#3.7 下载一致性） */
export async function downloadFile(req: DownloadRequest): Promise<Blob> {
  const response = await send({ ...req, accept: req.expectedContentType ?? '*/*' });
  if (!isSuccess(response)) {
    // 失败读取 ApiError，不保存文件
    return failWith(response);
  }
  const contentType = response.headers.get('content-type') ?? '';
  if (req.expectedContentType !== undefined && !contentType.startsWith(req.expectedContentType)) {
    throw ApiError.clientFailure(
      'UNSUPPORTED_MEDIA_TYPE',
      `响应内容类型 ${contentType || '(空)'} 与期望 ${req.expectedContentType} 不符`,
      response.status,
      'DOWNLOAD_ERROR',
    );
  }
  if (contentType.includes('application/json')) {
    // 下载响应不应是 JSON 业务体：按失败读取 ApiError，不保存文件
    return failWith(response);
  }
  let blob: Blob;
  try {
    // 完整读取响应体；读取中断/截断在此显式失败（传输层不完整即拒绝）
    blob = await response.blob();
  } catch (error) {
    // 截断/读取失败：不落文件，显式上抛（plan.md#3.7 下载一致性）
    throw ApiError.clientFailure(
      'NETWORK_ERROR',
      `下载响应体读取失败：${(error as Error).message}`,
      response.status,
      'NETWORK_ERROR',
    );
  }
  // 仅完整成功响应才保存文件（plan.md#3.7 下载一致性）
  fileSaver(blob, req.fileName);
  return blob;
}
