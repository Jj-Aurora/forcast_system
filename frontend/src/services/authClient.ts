// Implements: [REQ-01] [AC-01] [AC-02] 登录 API Client（tasks.md T205，来源 plan.md#3.3 /auth/* 路由、plan.md#3.5 DTO）
// 令牌请求头：Authorization: Bearer <登录令牌>（网关 TokenValidationFilter 实际读取的头，由 httpClient 统一携带）。
import { request } from './httpClient';

/** 六类固定角色（spec.md#用户与角色；含超级管理员，不受角色功能划分限制） */
export type Role = 'SYSTEM_ADMIN' | 'AUDITOR' | 'TEACHER' | 'DATA_ANALYST' | 'PROGRAM_DIRECTOR' | 'SUPER_ADMIN';

export interface LoginRequest {
  username: string;
  password: string;
}

/** 登录响应（plan.md#3.3：token、过期时间、用户角色；ID/时间戳 String 序列化 plan.md#3.7） */
export interface LoginResult {
  token: string;
  userId: string;
  username: string;
  roles: Role[];
  expiresAt: string;
}

/** 当前身份（plan.md#3.3 /auth/me：用户、角色、授权功能） */
export interface CurrentUserView {
  userId: string;
  username: string;
  roles: Role[];
  /** 授权功能（plan.md#3.3） */
  functions: string[];
}

// Implements: [REQ-01] [AC-01] 登录并签发登录令牌（plan.md#3.3 POST /auth/login）
export function login(loginRequest: LoginRequest): Promise<LoginResult> {
  return request<LoginResult>({ path: 'auth/login', method: 'POST', body: loginRequest });
}

// Implements: [REQ-01] 撤销登录令牌，注销后令牌立即失效（plan.md#3.3 POST /auth/logout，spec.md 术语表“登录令牌”）
export function logout(): Promise<void> {
  return request<void>({ path: 'auth/logout', method: 'POST' });
}

// Implements: [REQ-01] 获取当前身份，支撑会话恢复（plan.md#3.3 GET /auth/me）
export function getCurrentUser(): Promise<CurrentUserView> {
  return request<CurrentUserView>({ path: 'auth/me' });
}
