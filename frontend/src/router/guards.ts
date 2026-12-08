// Implements: [REQ-01] [AC-01] [AC-02] 路由守卫（tasks.md T204/T205/T302，来源 spec.md#REQ-01、plan.md#3.1 路由守卫）
// 未登录（无令牌/令牌失效被清理）访问业务功能 → 拦截跳登录并明确提示，不泄露业务数据（AC-02）。
// 六角色登录后进入对应功能导航：ROLE_HOME 映射 plan.md#3.1 各角色可入页面（AC-01，tasks.md T302 完成判据）。
// 路由守卫只改善体验；网关与业务服务才是最终权限边界（plan.md#3.1）。
import type { Router } from 'vue-router';
import type { Role } from '../services/authClient';
import { useAuthStore } from '../stores/authStore';

export const LOGIN_PATH = '/login';

/** 六角色（spec.md#用户与角色，含超级管理员）→ 登录后进入的功能导航入口（plan.md#3.1 页面模块“主要角色”） */
export const ROLE_HOME: Record<Role, string> = {
  SYSTEM_ADMIN: '/admin',
  DATA_ANALYST: '/imports',
  TEACHER: '/curricula',
  PROGRAM_DIRECTOR: '/adjustments',
  AUDITOR: '/audit/logs',
  SUPER_ADMIN: '/dashboard',
};

/** 角色对应功能导航入口；无角色时返回 null，由调用方显式提示（失败显式，禁默认跳转） */
export function homeForRoles(roles: Role[]): string | null {
  const role = roles[0];
  return role === undefined ? null : ROLE_HOME[role];
}

export function registerAuthGuards(router: Router): void {
  router.beforeEach((to) => {
    // 登录页放行（plan.md#3.1 登录：登录、失败反馈、令牌恢复入口）
    if (to.path === LOGIN_PATH) return true;
    // Implements: [REQ-01] [AC-02] 无令牌/令牌失效 → 拒绝访问并跳登录明确提示（携原访问路径供提示，不回显业务数据）
    const authStore = useAuthStore();
    if (!authStore.isAuthenticated) {
      return { path: LOGIN_PATH, query: { redirect: to.fullPath } };
    }
    // Implements: [REQ-01] [AC-01] [AC-03] 角色可见性（PD-08）：越权访问显式拒绝（STATE-03），
    // 回角色授权首页并携带被拒路径提示，仍可使用授权功能（prototype-plan.md §4.2 NAV-13）
    const allowedRoles = to.meta.roles as Role[] | undefined;
    // 超级管理员不受角色功能划分限制（spec.md#用户与角色），放行全部路由
    const isSuperAdmin = authStore.roles.includes('SUPER_ADMIN');
    if (!isSuperAdmin && allowedRoles !== undefined && !allowedRoles.some((role) => authStore.roles.includes(role))) {
      return { path: homeForRoles(authStore.roles) ?? LOGIN_PATH, query: { denied: to.fullPath } };
    }
    return true;
  });
}
