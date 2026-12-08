// Implements: [REQ-01] [AC-01] [AC-02] authStore 与路由守卫测试（tasks.md T204）
// 来源：spec.md#REQ-01（登录/未登录拒绝访问）、spec.md#AC-01/AC-02、plan.md#3.1（authStore/路由守卫）、plan.md#3.7。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import { ApiError } from '../types/api';
import { AUTH_TOKEN_KEY, request } from '../services/httpClient';
import type { CurrentUserView, LoginResult } from '../services/authClient';
import { LOGIN_PATH, registerAuthGuards } from '../router/guards';
import router from '../router';
import LoginView from '../views/LoginView.vue';
import ImportsView from '../views/imports/ImportUploadView.vue';
import { useAuthStore } from './authStore';

const ROLES_KEY = 'authRoles';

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
  functions: ['DATA_IMPORT_UPLOAD'],
};

function fakeResponse(options: { status: number; jsonBody?: unknown }): Response {
  return {
    status: options.status,
    headers: { get: (): string | null => null },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      throw new SyntaxError('Unexpected end of JSON input');
    },
  } as unknown as Response;
}

function unauthenticatedBody(): Record<string, unknown> {
  return { code: 'UNAUTHENTICATED', message: '未登录或令牌失效', requestId: 'req-401', service: 'gateway' };
}

const fetchMock = vi.fn();

describe('authStore [REQ-01] [AC-01]（spec.md#REQ-01 登录与角色授权）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
    window.sessionStorage.clear();
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-01 登录成功存登录令牌/角色并持久化（localStorage），令牌 String 序列化', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: loginResultSample }));
    const authStore = useAuthStore();

    await authStore.login('analyst', 'p@ss');

    expect(authStore.token).toBe('opaque-token-1');
    expect(authStore.roles).toEqual(['DATA_ANALYST']);
    expect(authStore.isAuthenticated).toBe(true);
    expect(authStore.errorMessage).toBe('');
    // 持久化：登录令牌（AUTH_TOKEN_KEY 与 httpClient 401 清理共用）+ 角色
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBe('opaque-token-1');
    expect(JSON.parse(window.localStorage.getItem(ROLES_KEY) ?? 'null')).toEqual(['DATA_ANALYST']);
  });

  // 「记住我」持久化语义（原型 login.html remember，差异裁决⑨：登录保留真实校验，其余按原型）
  it('原型“记住我”未勾选：登录令牌/角色持久化 sessionStorage，不写 localStorage', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: loginResultSample }));
    const authStore = useAuthStore();

    await authStore.login('analyst', 'p@ss', false);

    expect(authStore.isAuthenticated).toBe(true);
    expect(window.sessionStorage.getItem(AUTH_TOKEN_KEY)).toBe('opaque-token-1');
    expect(JSON.parse(window.sessionStorage.getItem(ROLES_KEY) ?? 'null')).toEqual(['DATA_ANALYST']);
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    expect(window.localStorage.getItem(ROLES_KEY)).toBeNull();
  });

  it('原型“记住我”未勾选会话：state 初始化与 loadRoles 按 localStorage ?? sessionStorage 回退读取', () => {
    window.sessionStorage.setItem(AUTH_TOKEN_KEY, 'session-token');
    window.sessionStorage.setItem(ROLES_KEY, JSON.stringify(['DATA_ANALYST']));
    const authStore = useAuthStore();

    expect(authStore.token).toBe('session-token');
    expect(authStore.roles).toEqual(['DATA_ANALYST']);
    expect(authStore.isAuthenticated).toBe(true);
  });

  it('原型“记住我”清除认证态：localStorage 与 sessionStorage 两处登录令牌/角色均清理', () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'local-token');
    window.sessionStorage.setItem(AUTH_TOKEN_KEY, 'session-token');
    window.sessionStorage.setItem(ROLES_KEY, JSON.stringify(['DATA_ANALYST']));
    const authStore = useAuthStore();

    authStore.clearAuthState();

    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    expect(window.localStorage.getItem(ROLES_KEY)).toBeNull();
    expect(window.sessionStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    expect(window.sessionStorage.getItem(ROLES_KEY)).toBeNull();
  });

  it('AC-02 登录失败明确提示且不进入系统：无令牌/角色残留，不泄露业务数据', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 401,
        jsonBody: { code: 'UNAUTHENTICATED', message: '用户名或密码错误', requestId: 'req-login', service: 'user-service' },
      }),
    );
    const authStore = useAuthStore();

    await authStore.login('analyst', 'wrong');

    // 明确提示（AC-02）
    expect(authStore.errorMessage).toBe('用户名或密码错误');
    // 不进入系统
    expect(authStore.isAuthenticated).toBe(false);
    expect(authStore.token).toBeNull();
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    // 不泄露业务数据：无用户/角色残留
    expect(authStore.user).toBeNull();
    expect(authStore.roles).toEqual([]);
    expect(window.localStorage.getItem(ROLES_KEY)).toBeNull();
  });

  it('注销后登录令牌立即失效（spec.md 术语表）：服务端撤销 + 本地令牌/角色清理', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    window.localStorage.setItem(ROLES_KEY, JSON.stringify(['DATA_ANALYST']));
    const authStore = useAuthStore();
    fetchMock.mockResolvedValue(fakeResponse({ status: 204 }));

    await authStore.logout();

    // 服务端撤销：Authorization: Bearer <登录令牌>
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/auth/logout');
    expect(init.headers.Authorization).toBe('Bearer opaque-token-1');
    // 本地令牌立即失效
    expect(authStore.token).toBeNull();
    expect(authStore.roles).toEqual([]);
    expect(authStore.isAuthenticated).toBe(false);
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    expect(window.localStorage.getItem(ROLES_KEY)).toBeNull();
    expect(authStore.errorMessage).toBe('');
  });

  it('注销失败显式暴露（禁吞错），本地令牌仍立即失效', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    const authStore = useAuthStore();
    fetchMock.mockRejectedValue(new Error('ECONNREFUSED'));

    await authStore.logout();

    // 失败显式：不吞错，保留用户级提示
    expect(authStore.errorMessage).toContain('注销失败');
    // 登录令牌仍立即失效
    expect(authStore.token).toBeNull();
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    expect(authStore.isAuthenticated).toBe(false);
  });
});

describe('authStore 会话恢复 [REQ-01] [AC-01]（plan.md#3.3 /auth/me）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
    window.sessionStorage.clear();
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-01 有登录令牌时经 /auth/me 恢复用户/角色/授权功能', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    const authStore = useAuthStore();
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: currentUserSample }));

    await authStore.restoreSession();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/me');
    expect(authStore.user).toEqual(currentUserSample);
    expect(authStore.roles).toEqual(['DATA_ANALYST']);
    expect(authStore.isAuthenticated).toBe(true);
    expect(authStore.errorMessage).toBe('');
  });

  it('AC-02 无登录令牌时不发请求，直接处于未登录态', async () => {
    const authStore = useAuthStore();

    await authStore.restoreSession();

    expect(fetchMock).not.toHaveBeenCalled();
    expect(authStore.isAuthenticated).toBe(false);
  });

  it('AC-02 令牌失效（/auth/me 401）：清态 + 跳 /login + 明确提示', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'expired-token');
    const authStore = useAuthStore();
    fetchMock.mockResolvedValue(fakeResponse({ status: 401, jsonBody: unauthenticatedBody() }));

    await authStore.restoreSession();

    // 失效令牌被清理，会话恢复失败不伪装成功
    expect(authStore.isAuthenticated).toBe(false);
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    expect(authStore.errorMessage).toBe('未登录或令牌失效');
    // 跳登录
    await vi.waitFor(() => expect(router.currentRoute.value.path).toBe('/login'));
  });
});

describe('authStore 接管 httpClient 401 处理 [REQ-01] [AC-02]（plan.md#3.6 未登录/令牌失效）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
    window.sessionStorage.clear();
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-02 业务请求 401：清理认证态并跳 /login（不泄露业务数据）', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'expired-token');
    const authStore = useAuthStore();
    fetchMock.mockResolvedValue(fakeResponse({ status: 401, jsonBody: unauthenticatedBody() }));

    await expect(request({ path: '/imports' })).rejects.toBeInstanceOf(ApiError);

    expect(authStore.token).toBeNull();
    expect(authStore.isAuthenticated).toBe(false);
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    await vi.waitFor(() => expect(router.currentRoute.value.path).toBe('/login'));
  });
});

describe('路由守卫 [REQ-01] [AC-01] [AC-02]（plan.md#3.1 未登录拦截）', () => {
  function createTestRouter() {
    const testRouter = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/login', name: 'login', component: LoginView },
        { path: '/imports', name: 'imports', component: ImportsView },
      ],
    });
    registerAuthGuards(testRouter);
    return testRouter;
  }

  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
    window.sessionStorage.clear();
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-02 无令牌访问业务功能：拦截跳登录，不泄露业务数据', async () => {
    const testRouter = createTestRouter();

    await testRouter.push('/imports');

    expect(testRouter.currentRoute.value.path).toBe(LOGIN_PATH);
  });

  it('AC-01 已登录（有效登录令牌）访问业务功能：放行', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    const testRouter = createTestRouter();

    await testRouter.push('/imports');

    expect(testRouter.currentRoute.value.path).toBe('/imports');
  });

  it('AC-02 令牌失效（会话被清理）后访问业务功能：拦截跳登录', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'expired-token');
    const authStore = useAuthStore();
    fetchMock.mockResolvedValue(fakeResponse({ status: 401, jsonBody: unauthenticatedBody() }));
    await authStore.restoreSession();
    const testRouter = createTestRouter();

    await testRouter.push('/imports');

    expect(testRouter.currentRoute.value.path).toBe(LOGIN_PATH);
  });
});
