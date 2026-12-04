// Implements: [REQ-01] [AC-01] [AC-02] authStore（tasks.md T205，来源 spec.md#REQ-01、plan.md#3.1 Store 边界、plan.md#3.7 异常拦截）
// 登录令牌/角色持久化：localStorage（AUTH_TOKEN_KEY 与 httpClient 401 清理共用同一键）。
import { defineStore } from 'pinia';
import {
  getCurrentUser,
  login as loginRequest,
  logout as logoutRequest,
  type CurrentUserView,
  type Role,
} from '../services/authClient';
import { AUTH_TOKEN_KEY, setAuthFailureActions } from '../services/httpClient';
import { ApiError } from '../types/api';
import router from '../router';

const ROLES_KEY = 'authRoles';

function loadRoles(): Role[] {
  const raw = window.localStorage.getItem(ROLES_KEY);
  return raw === null ? [] : (JSON.parse(raw) as Role[]);
}

/** AC-02 明确提示且不泄露业务数据：仅透传用户级 message（plan.md#3.5 ApiError.message），不含内部诊断 */
function toUserMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : `认证请求失败：${(error as Error).message}`;
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: window.localStorage.getItem(AUTH_TOKEN_KEY),
    roles: loadRoles(),
    user: null as CurrentUserView | null,
    errorMessage: '',
  }),
  getters: {
    isAuthenticated: (state): boolean => state.token !== null,
  },
  actions: {
    // Implements: [REQ-01] [AC-01] 登录成功存登录令牌/角色（spec.md#REQ-01 提交登录信息 → 验证 → 进入角色对应功能）
    async login(username: string, password: string): Promise<void> {
      this.errorMessage = '';
      try {
        const result = await loginRequest({ username, password });
        this.token = result.token;
        this.roles = result.roles;
        window.localStorage.setItem(AUTH_TOKEN_KEY, result.token);
        window.localStorage.setItem(ROLES_KEY, JSON.stringify(result.roles));
      } catch (error) {
        // AC-02 登录失败明确提示，不进入系统
        this.clearAuthState();
        this.errorMessage = toUserMessage(error);
      }
    },

    // Implements: [REQ-01] 注销：撤销登录令牌且本地令牌立即失效（spec.md 术语表“登录令牌”：注销后立即失效）
    async logout(): Promise<void> {
      this.errorMessage = '';
      try {
        if (this.token !== null) await logoutRequest();
      } catch (error) {
        // 失败显式（禁吞错）：服务端撤销未确认仍使本地令牌立即失效，并暴露用户级提示
        this.errorMessage = `注销失败：${toUserMessage(error)}`;
      } finally {
        this.clearAuthState();
      }
    },

    // Implements: [REQ-01] [AC-01] /auth/me 会话恢复（plan.md#3.3 获取当前身份）
    async restoreSession(): Promise<void> {
      this.errorMessage = '';
      if (this.token === null) return;
      try {
        const user = await getCurrentUser();
        this.user = user;
        this.roles = user.roles;
        window.localStorage.setItem(ROLES_KEY, JSON.stringify(user.roles));
      } catch (error) {
        // 令牌失效：httpClient 401 已清态并跳登录；此处显式保留用户级提示（禁吞错）
        this.errorMessage = toUserMessage(error);
      }
    },

    clearAuthState(): void {
      this.token = null;
      this.roles = [];
      this.user = null;
      window.localStorage.removeItem(AUTH_TOKEN_KEY);
      window.localStorage.removeItem(ROLES_KEY);
    },
  },
});

// authStore 接管 httpClient 的 401 处理：清认证态 + 跳 /login（plan.md#3.6 未登录/令牌失效；tasks.md T205）
setAuthFailureActions({
  clearAuthState: () => useAuthStore().clearAuthState(),
  navigateToLogin: (path: string) => {
    void router.push(path);
  },
});
