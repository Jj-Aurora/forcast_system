// DD-01 六角色登录与越权演示（prototype-plan.md §6.1）：虚构账号，内存校验，不接真实认证（PD-05/06）。
// 越权拒绝由各域 handler 的 requireRoles 承担（STATE-03）。
import type { CurrentUserView, LoginResult, Role } from '../../services/authClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { DEMO_ACCOUNTS, errorResult, issueMockToken, jsonResult, mockRolesOfToken, noContentResult } from '../mockApi';

/** 授权功能码（plan.md#3.3 /auth/me「用户、角色、授权功能」；仅原型 Mock 呈现，非真实权限契约） */
const FUNCTIONS_BY_ROLE: Record<Role, string[]> = {
  SYSTEM_ADMIN: ['SYSTEM_ADMIN_CONSOLE', 'MODEL_USAGE_VIEW'],
  AUDITOR: ['AUDIT_LOG_QUERY', 'AUDIT_REPORT_EXPORT'],
  TEACHER: ['DASHBOARD_VIEW', 'CURRICULUM_MAINTAIN', 'COURSE_UPDATE_SUBMIT'],
  DATA_ANALYST: ['DATA_IMPORT_UPLOAD', 'DATA_ANALYSIS_VIEW', 'TAG_ADMIN', 'TARGET_ENTERPRISE_MAINTAIN', 'REPORT_EXPORT'],
  PROGRAM_DIRECTOR: ['DASHBOARD_VIEW', 'MAJOR_SUGGESTION_REVIEW', 'COURSE_UPDATE_APPROVAL'],
  // 超级管理员：查看并使用系统全部功能（spec.md#用户与角色），授权功能码为各角色并集
  SUPER_ADMIN: [
    'SYSTEM_ADMIN_CONSOLE',
    'MODEL_USAGE_VIEW',
    'AUDIT_LOG_QUERY',
    'AUDIT_REPORT_EXPORT',
    'DASHBOARD_VIEW',
    'CURRICULUM_MAINTAIN',
    'COURSE_UPDATE_SUBMIT',
    'DATA_IMPORT_UPLOAD',
    'DATA_ANALYSIS_VIEW',
    'TAG_ADMIN',
    'TARGET_ENTERPRISE_MAINTAIN',
    'REPORT_EXPORT',
    'MAJOR_SUGGESTION_REVIEW',
    'COURSE_UPDATE_APPROVAL',
  ],
};

function toLoginResult(username: string, role: Role): LoginResult {
  return {
    token: issueMockToken(username),
    userId: `demo-${username}`,
    username,
    roles: [role],
    // 演示用固定过期时间（虚构），非真实令牌（PD-06）
    expiresAt: '2099-12-31T23:59:59Z',
  };
}

function loginHandler(req: MockRequest): MockResult {
  const body = (req.body ?? {}) as { username?: unknown; password?: unknown };
  const username = typeof body.username === 'string' ? body.username.trim() : '';
  const password = typeof body.password === 'string' ? body.password : '';
  const account = DEMO_ACCOUNTS.find((item) => item.username === username && item.password === password);
  if (account === undefined) {
    // STATE-01 / AC-02：登录失败明确提示，不进入系统，不泄露业务数据
    return errorResult(401, 'UNAUTHENTICATED', '登录失败：用户名或密码错误');
  }
  return jsonResult(toLoginResult(account.username, account.role));
}

function meHandler(req: MockRequest): MockResult {
  const roles = mockRolesOfToken(req.headers.get('authorization')?.replace(/^Bearer\s+/i, '') ?? null);
  const role = roles[0];
  if (role === undefined) return errorResult(401, 'UNAUTHENTICATED', '未登录或登录令牌已失效');
  const account = DEMO_ACCOUNTS.find((item) => item.role === role);
  const user: CurrentUserView = {
    userId: `demo-${account?.username ?? 'unknown'}`,
    username: account?.username ?? 'unknown',
    roles: [role],
    functions: FUNCTIONS_BY_ROLE[role],
  };
  return jsonResult(user);
}

export const authMockRoutes: MockRoute[] = [
  { method: 'POST', pattern: 'auth/login', handler: loginHandler },
  { method: 'POST', pattern: 'auth/logout', handler: () => noContentResult() },
  { method: 'GET', pattern: 'auth/me', handler: meHandler },
];
