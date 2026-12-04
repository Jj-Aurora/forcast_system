// Implements: [REQ-01] [AC-01] [AC-02] 登录 API Client 测试（tasks.md T204）
// 来源：spec.md#REQ-01、plan.md#3.3 /auth/login /auth/logout /auth/me、plan.md#3.7 类型契约。
// 令牌请求头以网关 TokenValidationFilter 实际读取的 Authorization（Bearer）为准。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../types/api';
import { AUTH_TOKEN_KEY, setAuthFailureActions } from './httpClient';
import {
  getCurrentUser,
  login,
  logout,
  type CurrentUserView,
  type LoginResult,
} from './authClient';

// 类型契约 [plan.md#3.7]：ID/时间戳字段 String 序列化（编译期断言）
const loginResultSample: LoginResult = {
  token: 'opaque-token-1',
  userId: '10086',
  username: 'analyst',
  roles: ['DATA_ANALYST'],
  expiresAt: '2026-12-05T10:00:00',
};

const currentUserSample: CurrentUserView = {
  userId: '10086',
  username: 'analyst',
  roles: ['DATA_ANALYST'],
  functions: ['DATA_IMPORT_UPLOAD', 'DATA_ANALYSIS_VIEW'],
};

function fakeResponse(options: { status: number; jsonBody?: unknown }): Response {
  return {
    status: options.status,
    headers: { get: (): string | null => null },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      // 204 无响应体：与真实 res.json() 一样抛 SyntaxError
      throw new SyntaxError('Unexpected end of JSON input');
    },
  } as unknown as Response;
}

// 禁止未处理 Promise：失败必须显式上抛类型化 ApiError（plan.md#3.7 异常拦截）
async function captureError(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw new Error(`期望上抛 ApiError，实际为 ${String(error)}`);
  }
  throw new Error('期望上抛 ApiError，但调用成功返回');
}

const fetchMock = vi.fn();

describe('登录 API Client [REQ-01] [AC-01]（plan.md#3.3 /auth/* 契约）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
    // 401 清理认证态/跳登录契约已由 httpClient.test.ts 覆盖，此处以替身隔离 jsdom 导航
    setAuthFailureActions({ navigateToLogin: vi.fn() });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-01 登录成功：POST /api/auth/login 返回登录令牌、过期时间与用户角色', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: loginResultSample }));

    const result = await login({ username: 'analyst', password: 'p@ss' });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/auth/login');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ username: 'analyst', password: 'p@ss' });
    expect(result).toEqual(loginResultSample);
    // 登录令牌/过期时间 String 序列化（plan.md#3.7）
    expect(typeof result.token).toBe('string');
    expect(typeof result.expiresAt).toBe('string');
    expect(result.roles).toEqual(['DATA_ANALYST']);
  });

  it('AC-02 登录失败明确提示且不泄露业务数据：401 统一提示，不暴露业务字段', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 401,
        jsonBody: { code: 'UNAUTHENTICATED', message: '用户名或密码错误', requestId: 'req-login', service: 'user-service' },
      }),
    );

    const error = await captureError(login({ username: 'analyst', password: 'wrong' }));

    expect(error).toMatchObject({ code: 'UNAUTHENTICATED', status: 401, category: 'UNAUTHORIZED' });
    // 后端统一提示，不区分用户是否存在；错误提示不携带业务数据（AC-02）
    expect(error.message).toBe('用户名或密码错误');
    expect(error.details).toBeUndefined();
  });

  it('AC-02 登录失败：403 账号停用分类 FORBIDDEN（plan.md#3.6），显式上抛不吞错', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 403,
        jsonBody: { code: 'FORBIDDEN', message: '账号已停用', requestId: 'req-403', service: 'user-service' },
      }),
    );

    const error = await captureError(login({ username: 'analyst', password: 'p@ss' }));

    expect(error).toMatchObject({ code: 'FORBIDDEN', status: 403, category: 'FORBIDDEN' });
    expect(error.message).toBe('账号已停用');
  });

  it('注销：POST /api/auth/logout 携带 Authorization: Bearer <登录令牌>（TokenValidationFilter 契约），接受 204', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    fetchMock.mockResolvedValue(fakeResponse({ status: 204 }));

    await expect(logout()).resolves.toBeUndefined();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/auth/logout');
    expect(init.method).toBe('POST');
    // 令牌请求头名/前缀以网关 TokenValidationFilter 读取的 Authorization: Bearer 为准
    expect(init.headers.Authorization).toBe('Bearer opaque-token-1');
  });

  it('会话恢复：GET /api/auth/me 返回用户、角色、授权功能（plan.md#3.3）', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: currentUserSample }));

    const currentUser = await getCurrentUser();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/auth/me');
    expect(init.method).toBe('GET');
    expect(init.headers.Authorization).toBe('Bearer opaque-token-1');
    expect(currentUser).toEqual(currentUserSample);
    // ID String 序列化（plan.md#3.7）
    expect(typeof currentUser.userId).toBe('string');
  });

  it('禁止未处理 Promise：/auth/me 失败（令牌失效 401）显式上抛 ApiError', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'expired-token');
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 401,
        jsonBody: { code: 'UNAUTHENTICATED', message: '未登录或令牌失效', requestId: 'req-me', service: 'gateway' },
      }),
    );

    const error = await captureError(getCurrentUser());

    expect(error).toMatchObject({ code: 'UNAUTHENTICATED', status: 401, category: 'UNAUTHORIZED' });
  });
});
