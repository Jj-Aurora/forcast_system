// 原型 Mock 数据层（prototype-plan.md PD-05：内存 Mock 数据层驱动、刷新即重置、不依赖后端网关；
// PD-06：外部依赖以 Mock/占位替代并显式标识「演示模拟」）。
// 接入方式：enableMockApi() 以 Mock 传输替换 window.fetch，services/*Client.ts 零改动；
// 未命中路由显式失败（MOCK_ROUTE_NOT_FOUND），不静默、不穿透真实网络（失败显式原则）。
import type { Role } from '../services/authClient';
import type { MockRequest, MockResult, MockRoute } from './types';
import { reactive } from 'vue';

export const MOCK_DELAY_MS = 120;
/** AI 类模拟延迟（PD-06：ai-service 以预置结果+模拟延迟替代） */
export const MOCK_AI_DELAY_MS = 600;

// —— 演示账号（DD-01，全部虚构，非真实凭证）——
export interface DemoAccount {
  username: string;
  password: string;
  role: Role;
  displayName: string;
}

export const DEMO_ACCOUNTS: readonly DemoAccount[] = [
  { username: 'superadmin', password: 'demo123', role: 'SUPER_ADMIN', displayName: '超级管理员' },
  { username: 'admin', password: 'demo123', role: 'SYSTEM_ADMIN', displayName: '系统管理员' },
  { username: 'auditor', password: 'demo123', role: 'AUDITOR', displayName: '审计员' },
  { username: 'teacher', password: 'demo123', role: 'TEACHER', displayName: '教师' },
  { username: 'analyst', password: 'demo123', role: 'DATA_ANALYST', displayName: '数据分析员' },
  { username: 'director', password: 'demo123', role: 'PROGRAM_DIRECTOR', displayName: '专业负责人' },
];

const MOCK_TOKEN_PREFIX = 'mock-token:';

export function issueMockToken(username: string): string {
  return `${MOCK_TOKEN_PREFIX}${username}:${Math.random().toString(36).slice(2, 10)}`;
}

function usernameOfToken(token: string | null): string | null {
  if (token === null || !token.startsWith(MOCK_TOKEN_PREFIX)) return null;
  return token.slice(MOCK_TOKEN_PREFIX.length).split(':')[0] ?? null;
}

/** 按演示令牌取角色（DD-01；未知令牌返回空数组，由调用方按未认证处理） */
export function mockRolesOfToken(token: string | null): Role[] {
  const username = usernameOfToken(token);
  const account = DEMO_ACCOUNTS.find((item) => item.username === username);
  return account === undefined ? [] : [account.role];
}

function bearerToken(headers: Headers): string | null {
  const value = headers.get('authorization');
  if (value === null || !value.toLowerCase().startsWith('bearer ')) return null;
  return value.slice('bearer '.length);
}

export function currentRoles(req: MockRequest): Role[] {
  return mockRolesOfToken(bearerToken(req.headers));
}

// —— 结果构造器 ——

function newRequestId(): string {
  return `mock-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

export function jsonResult(json: unknown, status = 200, delayMs?: number): MockResult {
  return { status, json, delayMs };
}

/** ApiError 契约错误体（contracts/api-error.sample.json 形态），由 httpClient 转为 ApiError 显式上抛 */
export function errorResult(status: number, code: string, message: string, delayMs?: number): MockResult {
  return { status, json: { code, message, requestId: newRequestId(), service: 'prototype-mock' }, delayMs };
}

export function blobResult(blob: Blob, contentType: string): MockResult {
  return { status: 200, blob, contentType };
}

/** 204 无响应体（如 /auth/logout） */
export function noContentResult(): MockResult {
  return { status: 204 };
}

// —— 越权拦截（STATE-03 / AC-03、AC-04、AC-38、AC-51）——

/** 角色校验：未认证 → 401；角色不符 → 403（越权显式拒绝，不泄露业务数据）；
 * 超级管理员不受角色功能划分限制，通过任意域校验（spec.md#用户与角色，2026-12-07 熔断授权）；通过 → null */
export function requireRoles(req: MockRequest, allowed: readonly Role[]): MockResult | null {
  const roles = currentRoles(req);
  if (roles.length === 0) {
    return errorResult(401, 'UNAUTHENTICATED', '未登录或登录令牌已失效');
  }
  if (!roles.includes('SUPER_ADMIN') && !allowed.some((role) => roles.includes(role))) {
    return errorResult(403, 'FORBIDDEN', '越权访问被拒绝：当前角色无此操作权限');
  }
  return null;
}

// —— 演示失败开关（STATE-23 等失败态的显式演示触发；页面内「原型演示控制（模拟）」开关驱动）——

export type DemoFailureKey =
  | 'report-export'
  | 'audit-export'
  | 'audit-logs'
  | 'model-usage'
  | 'backup'
  | 'restore'
  | 'admin-config';

export const demoFailures = reactive<Record<DemoFailureKey, boolean>>({
  'report-export': false,
  'audit-export': false,
  'audit-logs': false,
  'model-usage': false,
  backup: false,
  restore: false,
  'admin-config': false,
});

// —— 路由注册与分发 ——

const routes: MockRoute[] = [];

export function registerMockRoutes(...newRoutes: readonly MockRoute[]): void {
  routes.push(...newRoutes);
}

function matchRoute(method: string, path: string): { route: MockRoute; params: Record<string, string> } | null {
  const segments = path.split('/').filter((part) => part !== '');
  for (const route of routes) {
    if (route.method !== method) continue;
    const patternSegments = route.pattern.split('/').filter((part) => part !== '');
    if (patternSegments.length !== segments.length) continue;
    const params: Record<string, string> = {};
    let matched = true;
    for (let i = 0; i < patternSegments.length; i += 1) {
      const patternSegment = patternSegments[i];
      const segment = segments[i];
      if (patternSegment.startsWith(':')) {
        params[patternSegment.slice(1)] = decodeURIComponent(segment);
      } else if (patternSegment !== segment) {
        matched = false;
        break;
      }
    }
    if (matched) return { route, params };
  }
  return null;
}

function toResponse(result: MockResult): Response {
  const headers = new Headers(result.headers ?? {});
  const status = result.status ?? 200;
  if (result.blob != null) {
    headers.set('content-type', result.contentType ?? 'application/octet-stream');
    return new Response(result.blob, { status, headers });
  }
  if (result.json === undefined) {
    return new Response(null, { status: status === 200 ? 204 : status, headers });
  }
  headers.set('content-type', 'application/json');
  return new Response(JSON.stringify(result.json), { status, headers });
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function toMockRequest(input: RequestInfo | URL, init: RequestInit | undefined): Promise<MockRequest> {
  const request = new Request(input as RequestInfo, init);
  const url = new URL(request.url);
  const path = url.pathname.replace(/^\/+api\/+/, '').replace(/\/+$/, '');
  let body: unknown = undefined;
  if (request.method !== 'GET' && request.method !== 'HEAD') {
    const contentType = request.headers.get('content-type') ?? '';
    if (contentType.includes('application/json')) {
      try {
        body = JSON.parse(await request.text());
      } catch {
        body = undefined;
      }
    } else if (contentType.includes('multipart/form-data')) {
      body = await request.formData();
    } else {
      // 二进制分片等请求体不进入业务 Mock 逻辑，读取后丢弃
      await request.arrayBuffer();
    }
  }
  return {
    method: request.method,
    path,
    segments: path.split('/').filter((part) => part !== ''),
    query: url.searchParams,
    body,
    headers: request.headers,
  };
}

const mockFetch: typeof fetch = async (input, init) => {
  const aborted = (): never => {
    throw new DOMException('The operation was aborted.', 'AbortError');
  };
  if (init?.signal?.aborted === true) aborted();
  const req = await toMockRequest(input, init);
  const matched = matchRoute(req.method, req.path);
  let result: MockResult;
  if (matched === null) {
    // 未实现路由显式失败（失败显式原则）：不静默、不穿透真实网络
    console.error(`[prototype-mock] 未命中 Mock 路由：${req.method} ${req.path}`);
    result = errorResult(500, 'MOCK_ROUTE_NOT_FOUND', `原型 Mock 数据层未实现路由：${req.method} ${req.path}`);
  } else {
    result = await matched.route.handler(req, matched.params);
  }
  await sleep(result.delayMs ?? MOCK_DELAY_MS);
  if (init?.signal?.aborted === true) aborted();
  return toResponse(result);
};

/** 启用原型 Mock 传输（在 main.ts 原型入口启用；测试环境不启用，既有测试不受影响） */
export function enableMockApi(): void {
  window.fetch = mockFetch;
}
