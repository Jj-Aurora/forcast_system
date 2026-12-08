// Implements: [REQ-29] [REQ-30] [AC-37] [AC-38] [AC-39] 审计 Mock 数据层测试（DD-09，测试先行）
// 来源：spec.md#AC-37（审计员查询授权范围日志能检索对应登录或操作记录）、
// spec.md#AC-38（审计员只读：系统拒绝修改，但仍允许查看授权数据；服务端 403 为最终权限边界）、
// spec.md#AC-39（导出 xlsx 与查询范围一致，并包含查询字段、筛选条件和导出时间；失败时不得报告成功）、
// spec.md#REQ-29 异常场景（日志不可用必须显式提示，不得展示伪造空审计结果）、
// plan.md#3.7（503/403 显式分类，禁吞错）、INV-15（审计端点只读）。
import { afterEach, describe, expect, it } from 'vitest';
import type { AuditLogQuery, AuditLogView } from '../../services/auditClient';
import type { Page } from '../../types/api';
import type { MockHandler, MockRequest, MockRoute } from '../types';
import { demoFailures, issueMockToken } from '../mockApi';
import { auditMockRoutes } from './auditMock';

const AUDITOR_TOKEN = issueMockToken('auditor');
const ADMIN_TOKEN = issueMockToken('admin');

function makeRequest(
  method: string,
  path: string,
  options: { token?: string; body?: unknown; query?: AuditLogQuery } = {},
): MockRequest {
  const headers = new Headers();
  if (options.token !== undefined) headers.set('authorization', `Bearer ${options.token}`);
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(options.query ?? {})) {
    if (value !== undefined) query.set(key, String(value));
  }
  return { method, path, segments: path.split('/').filter((part) => part !== ''), query, body: options.body, headers };
}

function handlerFor(method: MockRoute['method'], pattern: string): MockHandler {
  const route = auditMockRoutes.find((item) => item.method === method && item.pattern === pattern);
  if (route === undefined) throw new Error(`Mock 路由未注册：${method} ${pattern}`);
  return route.handler;
}

function queryLogs(query: AuditLogQuery = {}, token: string = AUDITOR_TOKEN) {
  return handlerFor('GET', 'audit/logs')(makeRequest('GET', 'audit/logs', { token, query }), {});
}

function exportLogs(query: AuditLogQuery = {}) {
  return handlerFor('GET', 'audit/logs/export')(makeRequest('GET', 'audit/logs/export', { token: AUDITOR_TOKEN, query }), {});
}

/** jsdom Blob 无 text() 方法，经 FileReader 读取占位产物内容 */
function readText(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsText(blob);
  });
}

afterEach(() => {
  demoFailures['audit-logs'] = false;
  demoFailures['audit-export'] = false;
});

describe('审计 Mock（DD-09）[REQ-29] [AC-37] 日志查询', () => {
  it('AC-37 登录审计/操作日志可检索：操作者/动作/对象/时间条件过滤与分页（spec.md#REQ-29）', async () => {
    const all = (await queryLogs()).json as Page<AuditLogView>;
    // 登录记录 + 关键操作记录（操作人/动作/时间/对象）均可检索
    expect(all.total).toBeGreaterThanOrEqual(10);
    expect(all.items.some((log) => log.action === '登录')).toBe(true);
    expect(all.items.some((log) => log.action === '标签合并')).toBe(true);

    const byOperator = (await queryLogs({ operator: '数据分析员张三' })).json as Page<AuditLogView>;
    expect(byOperator.items.length).toBeGreaterThan(0);
    for (const log of byOperator.items) expect(log.username).toContain('数据分析员张三');

    const byAction = (await queryLogs({ action: '登录' })).json as Page<AuditLogView>;
    for (const log of byAction.items) expect(log.action).toContain('登录');

    const byTarget = (await queryLogs({ targetType: 'SKILL_TAG' })).json as Page<AuditLogView>;
    expect(byTarget.items).toHaveLength(1);
    expect(byTarget.items[0].target_type).toBe('SKILL_TAG');

    const byTime = (await queryLogs({ from: '2026-12-03', to: '2026-12-03' })).json as Page<AuditLogView>;
    expect(byTime.items.length).toBeGreaterThan(0);
    for (const log of byTime.items) expect(log.created_at.slice(0, 10)).toBe('2026-12-03');

    const paged = (await queryLogs({ page: 1, size: 5 })).json as Page<AuditLogView>;
    expect(paged.items).toHaveLength(5);
    expect(paged.page).toBe(1);
    expect(paged.size).toBe(5);
  });

  it('AC-37 日志不可用显式提示：503 LOG_UNAVAILABLE，不以伪造空审计结果掩盖失败（spec.md#REQ-29）', async () => {
    demoFailures['audit-logs'] = true;
    const failed = await queryLogs();

    expect(failed.status).toBe(503);
    const body = failed.json as { code: string; message: string };
    expect(body.code).toBe('LOG_UNAVAILABLE');
    expect(body.message).toBe('日志不可用');
    // 失败不得伪装空结果：响应不含审计记录列表
    expect(failed.json).not.toHaveProperty('items');
  });
});

describe('审计 Mock（DD-09）[REQ-30] [AC-39] 报表导出', () => {
  it('AC-39 审计报表 xlsx 与查询范围一致：占位产物含查询字段/筛选条件/导出时间（spec.md#REQ-30）', async () => {
    const result = await exportLogs({ operator: '数据分析员张三', action: '标签合并', from: '2026-12-01', to: '2026-12-06' });

    expect(result.status).toBe(200);
    expect(result.contentType).toBe('application/vnd.openxmlformats-officedocument.spreadsheetml.sheet');
    expect(result.blob).not.toBeNull();
    const content = await readText(result.blob as Blob);
    // 报表包含查询字段、筛选条件和导出时间（AC-39）
    expect(content).toContain('查询字段：操作者、动作、对象类型、开始时间、结束时间');
    expect(content).toContain('筛选条件：');
    expect(content).toContain('操作者=数据分析员张三');
    expect(content).toContain('动作=标签合并');
    expect(content).toContain('导出时间：');
    // 与查询范围一致：命中记录进入报表，范围外记录不进入
    expect(content).toContain('标签合并');
    expect(content).not.toContain('目标企业维护');
  });

  it('AC-39 导出失败不得报告成功：显式失败不生成不完整文件（demoFailures、STATE-23）', async () => {
    demoFailures['audit-export'] = true;
    const failed = await exportLogs();

    expect(failed.status).toBe(500);
    expect((failed.json as { code: string }).code).toBe('EXPORT_FAILED');
    expect(failed.blob).toBeUndefined();
  });
});

describe('审计 Mock（DD-09）[AC-38] 只读约束', () => {
  it('AC-38 审计端点只读：任何非 GET 写操作一律 403（INV-15、spec.md#AC-38）', async () => {
    for (const method of ['POST', 'PUT', 'PATCH', 'DELETE'] as const) {
      const writeLogs = await handlerFor(method, 'audit/logs')(
        makeRequest(method, 'audit/logs', { token: AUDITOR_TOKEN, body: {} }),
        {},
      );
      expect(writeLogs.status).toBe(403);
      expect((writeLogs.json as { code: string }).code).toBe('FORBIDDEN');

      const writeExport = await handlerFor(method, 'audit/logs/export')(
        makeRequest(method, 'audit/logs/export', { token: AUDITOR_TOKEN, body: {} }),
        {},
      );
      expect(writeExport.status).toBe(403);
    }
  });

  it('AC-38 仅审计员可查看授权数据：非审计员 403、未登录 401（STATE-03）', async () => {
    const forbidden = await queryLogs({}, ADMIN_TOKEN);
    expect(forbidden.status).toBe(403);

    const unauthenticated = await queryLogs({}, '');
    expect(unauthenticated.status).toBe(401);
  });

  it('契约一致：Mock 路由 pattern/method 与 auditClient 端点一致（plan.md#3.3）', () => {
    const businessRoutes = auditMockRoutes
      .filter((route) => route.method === 'GET')
      .map((route) => `${route.method} ${route.pattern}`)
      .sort();
    expect(businessRoutes).toEqual(['GET audit/logs', 'GET audit/logs/export']);
  });
});
