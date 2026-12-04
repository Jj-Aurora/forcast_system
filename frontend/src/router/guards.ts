// Implements: [REQ-01] [AC-01] [AC-02] 路由守卫（tasks.md T204/T205，来源 spec.md#REQ-01、plan.md#3.1 路由守卫）
// 未登录（无令牌/令牌失效被清理）访问业务功能 → 拦截跳登录，不泄露业务数据（AC-02）。
// 路由守卫只改善体验；网关与业务服务才是最终权限边界（plan.md#3.1）。
import type { Router } from 'vue-router';
import { useAuthStore } from '../stores/authStore';

export const LOGIN_PATH = '/login';

export function registerAuthGuards(router: Router): void {
  router.beforeEach((to) => {
    // 登录页放行（plan.md#3.1 登录：登录、失败反馈、令牌恢复入口）
    if (to.path === LOGIN_PATH) return true;
    // Implements: [REQ-01] [AC-02] 无令牌/令牌失效 → 拦截跳登录
    return useAuthStore().isAuthenticated ? true : { path: LOGIN_PATH };
  });
}
