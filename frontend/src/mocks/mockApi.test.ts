// Implements: [REQ-01] [INV-05] requireRoles 越权拦截语义（prototype-plan.md §5 STATE-03）
// 来源：spec.md#用户与角色（超级管理员“查看并使用系统全部功能，不受角色功能划分限制”，2026-12-07 熔断授权）、
// INV-05（未登录不得使用业务功能；越权必须被拒绝）。
// 直接调用 requireRoles（Mock 数据层全部域 handler 的统一越权拦截点）。
import { describe, expect, it } from 'vitest';
import { issueMockToken, requireRoles } from './mockApi';
import type { MockRequest } from './types';

function makeReq(username?: string): MockRequest {
  const headers = new Headers();
  if (username !== undefined) headers.set('authorization', `Bearer ${issueMockToken(username)}`);
  return { method: 'GET', path: 'curricula', segments: ['curricula'], query: new URLSearchParams(), body: undefined, headers };
}

describe('requireRoles 越权拦截（spec.md#用户与角色、INV-05）', () => {
  it('超级管理员不受角色功能划分限制：通过各域角色校验（spec.md#用户与角色、2026-12-07 熔断授权）', () => {
    expect(requireRoles(makeReq('superadmin'), ['SYSTEM_ADMIN'])).toBeNull();
    expect(requireRoles(makeReq('superadmin'), ['TEACHER'])).toBeNull();
    expect(requireRoles(makeReq('superadmin'), ['AUDITOR'])).toBeNull();
    expect(requireRoles(makeReq('superadmin'), ['PROGRAM_DIRECTOR'])).toBeNull();
    expect(requireRoles(makeReq('superadmin'), ['DATA_ANALYST'])).toBeNull();
  });

  it('INV-05 越权 403 与未认证 401 显式拒绝：其他角色不得借旁路通过（STATE-03）', () => {
    const forbidden = requireRoles(makeReq('teacher'), ['SYSTEM_ADMIN']);
    expect(forbidden?.status).toBe(403);
    expect((forbidden?.json as { code: string }).code).toBe('FORBIDDEN');

    const unauthenticated = requireRoles(makeReq(), ['TEACHER']);
    expect(unauthenticated?.status).toBe(401);
    expect((unauthenticated?.json as { code: string }).code).toBe('UNAUTHENTICATED');
  });
});
