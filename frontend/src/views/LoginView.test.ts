// Implements: [REQ-01] [AC-01] [AC-02] 登录页与路由守卫组件测试（tasks.md T301，测试先行）
// 来源：spec.md#REQ-01（提交登录信息 → 验证 → 进入角色对应功能；登录失败必须明确提示，不进入系统）、
// spec.md#AC-01（登录后系统仅提供该角色被授权的功能）、spec.md#AC-02（拒绝访问且明确提示，不泄露业务数据）、
// plan.md#3.1（登录：登录、失败反馈、令牌恢复入口；各角色可入页面）。
// 组件测试 mock Client 层（authClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { enableAutoUnmount, flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import { ApiError } from '../types/api';
import { AUTH_TOKEN_KEY } from '../services/httpClient';
import {
  getCurrentUser,
  login,
  type CurrentUserView,
  type LoginResult,
  type Role,
} from '../services/authClient';
import router from '../router';
import { homeForRoles, LOGIN_PATH, ROLE_HOME } from '../router/guards';
import { useToast } from '../composables/useToast';
import LoginView from './LoginView.vue';

vi.mock('../services/authClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../services/authClient')>();
  return { ...actual, login: vi.fn(), logout: vi.fn(), getCurrentUser: vi.fn() };
});

const ROLES_KEY = 'authRoles';
const loginMock = vi.mocked(login);
const getCurrentUserMock = vi.mocked(getCurrentUser);

// 用例间隔离：卸载组件以解除 router→app→pinia 绑定（vue-router 守卫经首个已挂载 app 注入 Pinia）
enableAutoUnmount(afterEach);

function loginResult(role: Role): LoginResult {
  return {
    token: 'opaque-token-1',
    userId: '10086',
    username: 'analyst',
    roles: [role],
    expiresAt: '2026-12-05T10:00:00',
  };
}

function currentUser(role: Role): CurrentUserView {
  return { userId: '10086', username: 'analyst', roles: [role], functions: [] };
}

/** 内部诊断样例（plan.md#3.5 ApiError：service 不含内部地址/堆栈；前端仅透传用户级 message） */
function internalDiagnostics(): string[] {
  return ['req-internal-9527', 'user-service', 'SQLSyntaxErrorException', 'SELECT * FROM t_user'];
}

let pinia: Pinia;

function mountLoginView(): VueWrapper {
  return mount(LoginView, { global: { plugins: [router, pinia] } });
}

async function fillAndSubmit(wrapper: VueWrapper, username: string, password: string): Promise<void> {
  await wrapper.find('input[name="username"]').setValue(username);
  await wrapper.find('input[name="password"]').setValue(password);
  await wrapper.get('form').trigger('submit');
  await flushPromises();
}

describe('登录页 [REQ-01] [AC-01] [AC-02]（tasks.md T301/T302，spec.md#REQ-01，plan.md#3.1 登录）', () => {
  beforeEach(async () => {
    loginMock.mockReset();
    getCurrentUserMock.mockReset();
    window.localStorage.clear();
    window.sessionStorage.clear();
    pinia = createPinia();
    setActivePinia(pinia);
    await router.push(LOGIN_PATH);
  });

  it('AC-01 登录表单提交用户名/密码并调用认证客户端（plan.md#3.3 POST /auth/login）', async () => {
    loginMock.mockResolvedValue(loginResult('DATA_ANALYST'));
    const wrapper = mountLoginView();

    await fillAndSubmit(wrapper, 'analyst', 'p@ss');

    expect(loginMock).toHaveBeenCalledTimes(1);
    expect(loginMock).toHaveBeenCalledWith({ username: 'analyst', password: 'p@ss' });
  });

  const ROLE_HOME_CASES: Array<[Role, string]> = [
    ['SYSTEM_ADMIN', '/admin'],
    ['TEACHER', '/curricula'],
    ['DATA_ANALYST', '/imports'],
    ['PROGRAM_DIRECTOR', '/adjustments'],
    ['AUDITOR', '/audit/logs'],
  ];

  it.each(ROLE_HOME_CASES)(
    'AC-01 五角色登录后进入对应功能导航：%s → %s（plan.md#3.1 各角色可入页面）',
    async (role, home) => {
      // 角色 → 功能导航映射与 plan.md#3.1 页面模块“主要角色”一致
      expect(ROLE_HOME[role]).toBe(home);
      expect(homeForRoles([role])).toBe(home);
      loginMock.mockResolvedValue(loginResult(role));
      const wrapper = mountLoginView();

      await fillAndSubmit(wrapper, 'analyst', 'p@ss');

      expect(router.currentRoute.value.path).toBe(home);
    },
  );

  it('AC-02 登录失败明确提示且不进入系统：错误提示不泄露业务数据/内部信息', async () => {
    loginMock.mockRejectedValue(
      new ApiError(
        {
          code: 'UNAUTHENTICATED',
          message: '用户名或密码错误',
          requestId: 'req-internal-9527',
          service: 'user-service',
          details: [{ reason: 'SQLSyntaxErrorException: SELECT * FROM t_user' }],
        },
        401,
        'UNAUTHORIZED',
      ),
    );
    const wrapper = mountLoginView();

    await fillAndSubmit(wrapper, 'analyst', 'wrong');

    // 明确提示（spec.md#REQ-01 异常场景：登录失败必须明确提示）
    const alert = wrapper.get('[role="alert"]');
    expect(alert.text()).toBe('用户名或密码错误');
    // AC-02 不泄露业务数据/内部信息：requestId/service/内部诊断不得出现在错误态 UI
    for (const leak of internalDiagnostics()) {
      expect(wrapper.text()).not.toContain(leak);
    }
    // 不进入系统：仍停留在登录页，无登录令牌残留
    expect(router.currentRoute.value.path).toBe(LOGIN_PATH);
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
  });

  it('AC-01 登录成功但未分配角色功能：明确提示，不静默跳转（失败显式）', async () => {
    loginMock.mockResolvedValue({ ...loginResult('TEACHER'), roles: [] });
    const wrapper = mountLoginView();

    await fillAndSubmit(wrapper, 'analyst', 'p@ss');

    expect(wrapper.get('[role="alert"]').text()).toContain('未分配角色');
    expect(router.currentRoute.value.path).toBe(LOGIN_PATH);
  });

  it('AC-02 路由守卫跳转：未登录访问业务功能被拒绝并跳登录，明确提示不泄露业务数据', async () => {
    await router.push('/imports');

    // 拒绝访问并跳登录（spec.md#REQ-01：未登录不得访问业务功能）
    expect(router.currentRoute.value.path).toBe(LOGIN_PATH);
    expect(router.currentRoute.value.query.redirect).toBe('/imports');

    const wrapper = mountLoginView();
    // 明确提示（AC-02），提示内容不回显业务数据
    const notice = wrapper.get('[data-test="login-notice"]');
    expect(notice.text()).toBe('请先登录后访问业务功能');
  });

  it('AC-01 令牌恢复入口：携带登录令牌时显示入口，恢复会话后进入对应功能导航', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    window.localStorage.setItem(ROLES_KEY, JSON.stringify(['AUDITOR']));
    getCurrentUserMock.mockResolvedValue(currentUser('AUDITOR'));
    const wrapper = mountLoginView();

    // plan.md#3.1 登录页职责：令牌恢复入口
    expect(wrapper.get('[data-test="token-restore"]').text()).toContain('登录令牌');
    await wrapper.get('[data-test="restore-button"]').trigger('click');
    await flushPromises();

    expect(getCurrentUserMock).toHaveBeenCalledTimes(1);
    expect(router.currentRoute.value.path).toBe('/audit/logs');
  });

  it('AC-02 令牌恢复失败明确提示且不泄露内部信息，不进入系统', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'expired-token');
    getCurrentUserMock.mockRejectedValue(
      new ApiError(
        { code: 'UNAUTHENTICATED', message: '登录令牌已失效', requestId: 'req-internal-9527', service: 'user-service' },
        401,
        'UNAUTHORIZED',
      ),
    );
    const wrapper = mountLoginView();

    await wrapper.get('[data-test="restore-button"]').trigger('click');
    await flushPromises();

    const alert = wrapper.get('[role="alert"]');
    expect(alert.text()).toBe('登录令牌已失效');
    for (const leak of internalDiagnostics()) {
      expect(wrapper.text()).not.toContain(leak);
    }
    expect(router.currentRoute.value.path).toBe(LOGIN_PATH);
  });
});

// 原型操作复刻（差异裁决⑨：登录保留真实校验，其余按原型 login.html；来源墨刀原型 login.html）
describe('登录页原型操作（原型 login.html：记住我 / togglePassword / showToast / autoLogin）', () => {
  beforeEach(async () => {
    loginMock.mockReset();
    getCurrentUserMock.mockReset();
    window.localStorage.clear();
    window.sessionStorage.clear();
    pinia = createPinia();
    setActivePinia(pinia);
    await router.push(LOGIN_PATH);
  });

  it('原型“记住我”默认勾选：登录令牌/角色持久化 localStorage', async () => {
    loginMock.mockResolvedValue(loginResult('DATA_ANALYST'));
    const wrapper = mountLoginView();

    expect((wrapper.get('input[name="remember"]').element as HTMLInputElement).checked).toBe(true);
    await fillAndSubmit(wrapper, 'analyst', 'p@ss');

    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBe('opaque-token-1');
    expect(window.sessionStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
  });

  it('原型“记住我”取消勾选：登录令牌/角色持久化 sessionStorage', async () => {
    loginMock.mockResolvedValue(loginResult('DATA_ANALYST'));
    const wrapper = mountLoginView();

    await wrapper.get('input[name="remember"]').setValue(false);
    await fillAndSubmit(wrapper, 'analyst', 'p@ss');

    expect(window.sessionStorage.getItem(AUTH_TOKEN_KEY)).toBe('opaque-token-1');
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
  });

  it('原型 togglePassword：显示/隐藏密码切换输入类型与图标', async () => {
    const wrapper = mountLoginView();
    const toggleSelector = 'button[aria-label="显示/隐藏密码"]';

    expect(wrapper.get('input[name="password"]').attributes('type')).toBe('password');
    expect(wrapper.get(`${toggleSelector} iconify-icon`).attributes('icon')).toBe('solar:eye-linear');

    await wrapper.get(toggleSelector).trigger('click');
    expect(wrapper.get('input[name="password"]').attributes('type')).toBe('text');
    expect(wrapper.get(`${toggleSelector} iconify-icon`).attributes('icon')).toBe('solar:eye-closed-linear');

    await wrapper.get(toggleSelector).trigger('click');
    expect(wrapper.get('input[name="password"]').attributes('type')).toBe('password');
  });

  it('原型 showToast：忘记密码提示请联系系统管理员重置密码', async () => {
    const wrapper = mountLoginView();
    const toast = useToast();

    await wrapper.get('[data-test="forgot-password"]').trigger('click');

    expect(toast.message.value).toBe('请联系系统管理员重置密码');
    expect(toast.visible.value).toBe(true);
  });

  it('原型 autoLogin：已登录访问登录页自动跳转角色首页', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'opaque-token-1');
    window.localStorage.setItem(ROLES_KEY, JSON.stringify(['AUDITOR']));
    mountLoginView();

    await flushPromises();

    expect(router.currentRoute.value.path).toBe('/audit/logs');
  });
});
