// Implements: [REQ-29] [REQ-30] [AC-37] [AC-39] 审计 Client 测试（tasks.md T220）
// 来源：spec.md#REQ-29（登录审计/操作日志检索、日志不可用显式提示不得伪造空审计）、
// spec.md#REQ-30/AC-39（审计报表 xlsx 与查询范围一致、含查询字段/筛选条件/导出时间；失败不得报告成功）、
// plan.md#3.3 /audit/logs、/audit/logs/export、plan.md#3.7 下载一致性。
// 类型契约唯一事实来源：contracts/internal-audit-logs.sample.json（与用户服务消费同形）。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import auditSample from '../../../contracts/internal-audit-logs.sample.json';
import { ApiError } from '../types/api';
import { exportAuditReport, queryAuditLogs, type AuditLogView } from './auditClient';
import { setFileSaver } from './httpClient';

interface FakeResponseOptions {
  status: number;
  jsonBody?: unknown;
  contentType?: string;
  blobBytes?: number;
  blobReadError?: Error;
}

function fakeResponse(options: FakeResponseOptions): Response {
  const headerMap: Record<string, string> = {};
  if (options.contentType !== undefined) headerMap['content-type'] = options.contentType;
  return {
    status: options.status,
    headers: {
      get: (name: string): string | null => headerMap[name.toLowerCase()] ?? null,
    },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      return JSON.parse('<html>not json</html>');
    },
    blob: async (): Promise<Blob> => {
      if (options.blobReadError) throw options.blobReadError;
      return new Blob([new Uint8Array(options.blobBytes ?? 0)]);
    },
  } as unknown as Response;
}

// 禁止未处理 Promise：失败必须显式上抛类型化 ApiError（plan.md#3.7 异常拦截）
async function captureError(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw new Error(`期望上抛 ApiError，实际为 ${String(error)}`);
  }
  throw new Error('期望上抛 ApiError，但调用成功返回');
}

function assertSameShape(expected: unknown, actual: unknown, path = '$'): void {
  if (Array.isArray(expected)) {
    expect(Array.isArray(actual), `${path} 应为数组`).toBe(true);
    const actualItems = actual as unknown[];
    expect(actualItems.length, `${path} 数组长度应与契约一致`).toBe(expected.length);
    expected.forEach((item, index) => assertSameShape(item, actualItems[index], `${path}[${index}]`));
    return;
  }
  if (typeof expected === 'object' && expected !== null) {
    expect(actual, `${path} 应为对象`).toBeTypeOf('object');
    expect(actual, `${path} 不应为空`).not.toBeNull();
    for (const [key, value] of Object.entries(expected)) {
      expect(actual, `${path}.${key} 应存在`).toHaveProperty(key);
      assertSameShape(value, (actual as Record<string, unknown>)[key], `${path}.${key}`);
    }
    return;
  }
  expect(typeof actual, `${path} 字段形态应与契约一致`).toBe(typeof expected);
}

const fetchMock = vi.fn();

describe('登录审计/操作日志检索 [REQ-29] [AC-37]（plan.md#3.3 GET /audit/logs）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-37 登录审计/操作日志检索：GET /api/audit/logs（操作者、动作、对象、时间、分页）返回审计记录页', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: { items: auditSample, page: 1, size: 20, total: 2 },
        contentType: 'application/json',
      }),
    );

    const page = await queryAuditLogs({
      operator: '数据分析员张三',
      action: '登录',
      targetType: 'SKILL_TAG',
      from: '2026-12-01T00:00:00',
      to: '2026-12-03T23:59:59',
      page: 1,
      size: 20,
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/audit/logs');
    expect(parsed.searchParams.get('operator')).toBe('数据分析员张三');
    expect(parsed.searchParams.get('action')).toBe('登录');
    expect(parsed.searchParams.get('targetType')).toBe('SKILL_TAG');
    expect(parsed.searchParams.get('from')).toBe('2026-12-01T00:00:00');
    expect(parsed.searchParams.get('to')).toBe('2026-12-03T23:59:59');
    expect(parsed.searchParams.get('page')).toBe('1');
    expect(parsed.searchParams.get('size')).toBe('20');
    expect(page.total).toBe(2);
    expect(page.items).toHaveLength(2);
    // 非 ID 字段与契约样例一致透传（操作日志：动作、对象、明细、时间）
    expect(page.items[0].username).toBe(auditSample[0].username);
    expect(page.items[0].action).toBe(auditSample[0].action);
    expect(page.items[0].detail).toBe(auditSample[0].detail);
    expect(page.items[0].created_at).toBe(auditSample[0].created_at);
  });

  it('REQ-29 日志不可用 503：显式上抛 ApiError，不返回伪造空审计结果（spec 异常场景）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 503,
        jsonBody: { error: '审计分片不可用：data-service' },
        contentType: 'application/json',
      }),
    );

    const error = await captureError(queryAuditLogs());

    expect(error).toMatchObject({ status: 503, category: 'SERVICE_UNAVAILABLE' });
  });

  it('REQ-29 无审计权限 403：显式上抛 FORBIDDEN，不降级为空列表（plan.md#3.6）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 403, jsonBody: { error: '仅审计员可查看审计日志' }, contentType: 'application/json' }),
    );

    const error = await captureError(queryAuditLogs());

    expect(error).toMatchObject({ status: 403, category: 'FORBIDDEN' });
  });
});

describe('审计报表导出 [REQ-30] [AC-39]（plan.md#3.3 GET /audit/logs/export；plan.md#3.7 下载一致性）', () => {
  const saver = vi.fn();

  beforeEach(() => {
    fetchMock.mockReset();
    saver.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    setFileSaver(saver);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-39 审计报表 xlsx 导出：与查询范围一致（同筛选条件），完整 200 才保存文件', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        blobBytes: 16,
      }),
    );

    const query = {
      operator: '数据分析员张三',
      action: '目标企业维护',
      targetType: 'TARGET_ENTERPRISE',
      from: '2026-12-01T00:00:00',
      to: '2026-12-03T23:59:59',
      page: 1,
      size: 20,
    };
    const blob = await exportAuditReport(query);

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/audit/logs/export');
    // 导出与查询范围一致（AC-39）：导出请求携带与查询相同的筛选条件
    expect(parsed.searchParams.get('operator')).toBe('数据分析员张三');
    expect(parsed.searchParams.get('action')).toBe('目标企业维护');
    expect(parsed.searchParams.get('targetType')).toBe('TARGET_ENTERPRISE');
    expect(parsed.searchParams.get('from')).toBe('2026-12-01T00:00:00');
    expect(parsed.searchParams.get('to')).toBe('2026-12-03T23:59:59');
    expect(parsed.searchParams.get('page')).toBe('1');
    expect(parsed.searchParams.get('size')).toBe('20');
    expect(blob.size).toBe(16);
    expect(saver).toHaveBeenCalledTimes(1);
    expect(saver.mock.calls[0][0]).toBeInstanceOf(Blob);
    expect(saver.mock.calls[0][1]).toBe('审计报表.xlsx');
  });

  it('AC-39 导出失败不得报告成功：500 读取 ApiError，不生成不完整却标记成功的文件', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 500, jsonBody: { error: '导出失败：渲染故障' }, contentType: 'application/json' }),
    );

    const error = await captureError(exportAuditReport({ action: '登录' }));

    expect(error.status).toBe(500);
    expect(error.category).toBe('SERVER_ERROR');
    expect(saver).not.toHaveBeenCalled();
  });

  it('REQ-29 审计分片不可用 503 导出：显式上抛，不落半成品文件', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 503, jsonBody: { error: '审计分片不可用：course-service' }, contentType: 'application/json' }),
    );

    const error = await captureError(exportAuditReport());

    expect(error).toMatchObject({ status: 503, category: 'SERVICE_UNAVAILABLE' });
    expect(saver).not.toHaveBeenCalled();
  });

  it('plan.md#3.7 非完整 200 不落文件：响应体截断/读取中断显式上抛，不保存', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        blobReadError: new Error('network interrupted'),
      }),
    );

    const error = await captureError(exportAuditReport());

    expect(error).toMatchObject({ code: 'NETWORK_ERROR', category: 'NETWORK_ERROR' });
    expect(saver).not.toHaveBeenCalled();
  });

  it('plan.md#3.7 校验响应类型：200 非 xlsx 流（JSON 业务体）不落文件，显式上抛', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { error: '导出失败' }, contentType: 'application/json' }),
    );

    const error = await captureError(exportAuditReport());

    expect(error.category).toBe('DOWNLOAD_ERROR');
    expect(saver).not.toHaveBeenCalled();
  });
});

describe('类型契约 [plan.md#3.7]（contracts/internal-audit-logs.sample.json 字段形态断言）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AuditLogView 与 contracts/internal-audit-logs.sample.json 同形（与用户服务消费同形，ID/时间戳 String 序列化）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: { items: auditSample, page: 1, size: 20, total: 2 },
        contentType: 'application/json',
      }),
    );

    // 类型断言：字段名与契约样例逐一对应（唯一事实来源 contracts/internal-audit-logs.sample.json）
    const contractSample: AuditLogView = {
      id: String(auditSample[0].id),
      user_id: String(auditSample[0].user_id),
      username: auditSample[0].username,
      action: auditSample[0].action,
      target_type: auditSample[0].target_type,
      target_id: String(auditSample[0].target_id),
      detail: auditSample[0].detail,
      created_at: auditSample[0].created_at,
    };

    const page = await queryAuditLogs();

    // 字段名集合与契约样例一致（与用户服务消费同形）
    expect(Object.keys(page.items[0]).sort()).toEqual(Object.keys(auditSample[0]).sort());
    // ID/时间戳 String 序列化（plan.md#3.7 类型契约）
    expect(typeof page.items[0].id).toBe('string');
    expect(typeof page.items[0].user_id).toBe('string');
    expect(typeof page.items[0].target_id).toBe('string');
    expect(typeof page.items[0].created_at).toBe('string');
    expect(page.items[0].id).toBe(String(auditSample[0].id));
    expect(page.items[0].target_id).toBe(String(auditSample[0].target_id));
    assertSameShape({ ...auditSample[0], id: contractSample.id, user_id: contractSample.user_id, target_id: contractSample.target_id }, page.items[0]);
  });
});
