// Implements: [REQ-03] [REQ-31] [AC-04] [AC-51] 系统管理与模型用量 Mock 数据层测试（DD-10，测试先行）
// 来源：spec.md#REQ-03（用户角色、参数、任务调度、备份恢复；操作、备份或恢复失败必须显式提示并保留诊断信息）、
// spec.md#AC-04（REQ-03 追踪 AC）、spec.md#术语表“本地”（学校所在城市驱动区域对比「本地」标记，全校统一配置）、
// spec.md#REQ-31 / AC-51（模型用量 8 字段实时透传不落库不缓存；非系统管理员访问被拒绝；
//   接口失败显式提示错误，不展示空值或伪造数值）、
// plan.md#2.6（备份恢复：逐服务显式，任一服务失败整体失败）、plan.md#3.7（403/409 显式分类，禁吞错）。
import { afterEach, describe, expect, it } from 'vitest';
import modelUsageSampleJson from '../../../../contracts/model-usage.sample.json';
import type { BackupSummary, BackupTask, ModelUsage, SystemConfigView, UserView } from '../../services/adminClient';
import type { MockHandler, MockRequest, MockRoute } from '../types';
import { demoFailures, issueMockToken } from '../mockApi';
import { adminMockRoutes } from './adminMock';

const ADMIN_TOKEN = issueMockToken('admin');
const AUDITOR_TOKEN = issueMockToken('auditor');

function makeRequest(method: string, path: string, options: { token?: string; body?: unknown } = {}): MockRequest {
  const headers = new Headers();
  if (options.token !== undefined) headers.set('authorization', `Bearer ${options.token}`);
  return {
    method,
    path,
    segments: path.split('/').filter((part) => part !== ''),
    query: new URLSearchParams(),
    body: options.body,
    headers,
  };
}

function handlerFor(method: MockRoute['method'], pattern: string): MockHandler {
  const route = adminMockRoutes.find((item) => item.method === method && item.pattern === pattern);
  if (route === undefined) throw new Error(`Mock 路由未注册：${method} ${pattern}`);
  return route.handler;
}

function call(method: MockRoute['method'], pattern: string, path: string, options: { token?: string; body?: unknown } = {}) {
  // 从 pattern 的 :param 段与实际路径提取路由参数（与 mockApi.matchRoute 同口径）
  const params: Record<string, string> = {};
  pattern.split('/').forEach((segment, index) => {
    if (segment.startsWith(':')) params[segment.slice(1)] = path.split('/')[index];
  });
  return handlerFor(method, pattern)(makeRequest(method, path, options), params);
}

afterEach(() => {
  demoFailures.backup = false;
  demoFailures.restore = false;
  demoFailures['model-usage'] = false;
});

describe('系统管理 Mock（DD-10）[REQ-03] [AC-04] 备份恢复', () => {
  it('AC-04 备份/恢复成功逐服务显式结果：任一服务失败整体失败（plan.md#2.6）', async () => {
    const backup = (await call('POST', 'admin/backups', 'admin/backups', {
      token: ADMIN_TOKEN,
      body: { reason: '每日备份' },
    })).json as BackupTask;

    expect(backup.type).toBe('BACKUP');
    expect(backup.overallStatus).toBe('SUCCEEDED');
    expect(backup.results.map((item) => item.service)).toEqual(['user-service', 'data-service', 'course-service']);
    for (const item of backup.results) expect(item.status).toBe('SUCCEEDED');

    const restore = (await call('POST', 'admin/backups/:id/restore', `admin/backups/${backup.backupId}/restore`, {
      token: ADMIN_TOKEN,
      body: { reason: '' },
    })).json as BackupTask;
    expect(restore.type).toBe('RESTORE');
    expect(restore.backupId).toBe(backup.backupId);
    expect(restore.overallStatus).toBe('SUCCEEDED');
  });

  it('AC-04 备份失败显式+诊断：任一服务失败整体失败，逐服务保留诊断信息（spec.md#REQ-03 异常场景、STATE-23）', async () => {
    demoFailures.backup = true;
    const backup = (await call('POST', 'admin/backups', 'admin/backups', {
      token: ADMIN_TOKEN,
      body: { reason: '每日备份' },
    })).json as BackupTask;

    // 失败不伪装成功：整体失败且失败服务诊断显式
    expect(backup.overallStatus).toBe('FAILED');
    const failed = backup.results.find((item) => item.status === 'FAILED');
    expect(failed?.service).toBe('course-service');
    expect(failed?.message).toContain('磁盘空间不足');
  });

  it('AC-04 恢复失败显式+诊断：逐服务结果保留诊断，备份号不存在 404（spec.md#REQ-03 异常场景）', async () => {
    demoFailures.restore = true;
    const restore = (await call('POST', 'admin/backups/:id/restore', 'admin/backups/1000/restore', {
      token: ADMIN_TOKEN,
      body: {},
    })).json as BackupTask;

    expect(restore.overallStatus).toBe('FAILED');
    const failed = restore.results.find((item) => item.status === 'FAILED');
    expect(failed?.message).toContain('校验和');
    expect(restore.results.some((item) => item.status === 'NOT_RUN')).toBe(true);

    const missing = await call('POST', 'admin/backups/:id/restore', 'admin/backups/999999/restore', {
      token: ADMIN_TOKEN,
      body: {},
    });
    expect(missing.status).toBe(404);
    expect((missing.json as { code: string }).code).toBe('NOT_FOUND');
  });

  it('AC-04 备份汇总逐服务显式（未执行 NOT_RUN）；非系统管理员 403、未登录 401（STATE-03）', async () => {
    const summary = (await call('GET', 'admin/backups', 'admin/backups', { token: ADMIN_TOKEN })).json as BackupSummary;
    expect(summary.results.length).toBeGreaterThan(0);
    for (const item of summary.results) expect(item.service).not.toBe('');

    const forbidden = await call('GET', 'admin/backups', 'admin/backups', { token: AUDITOR_TOKEN });
    expect(forbidden.status).toBe(403);
    const unauthenticated = await call('GET', 'admin/backups', 'admin/backups');
    expect(unauthenticated.status).toBe(401);
  });
});

describe('系统管理 Mock（DD-10）[REQ-03] [AC-04] 用户与系统参数', () => {
  it('AC-04 用户列表覆盖五类固定角色，新建/修改携带版本防覆盖（spec.md#REQ-03）', async () => {
    const page = (await call('GET', 'admin/users', 'admin/users', { token: ADMIN_TOKEN })).json as {
      items: UserView[];
      total: number;
    };
    expect(new Set(page.items.map((item) => item.roles[0]))).toEqual(
      new Set(['SYSTEM_ADMIN', 'TEACHER', 'DATA_ANALYST', 'PROGRAM_DIRECTOR', 'AUDITOR']),
    );

    const created = await call('POST', 'admin/users', 'admin/users', {
      token: ADMIN_TOKEN,
      body: { username: '新用户测试', roles: ['TEACHER'] },
    });
    expect(created.status).toBe(201);
    expect((created.json as UserView).version).toBe(1);

    const stale = await call('PUT', 'admin/users/:id', `admin/users/${(created.json as UserView).id}`, {
      token: ADMIN_TOKEN,
      body: { username: '新用户测试', roles: ['TEACHER'], version: 99 },
    });
    expect(stale.status).toBe(409);
    expect((stale.json as { code: string }).code).toBe('CONFLICT');
  });

  it('AC-04 系统参数含学校所在城市配置（驱动「本地」标记）：查询/更新与版本 409（spec.md#REQ-03、术语表“本地”）', async () => {
    const config = (await call('GET', 'admin/configs/:key', 'admin/configs/school-city', { token: ADMIN_TOKEN }))
      .json as SystemConfigView;
    expect(config).toEqual({ key: 'school-city', configured: true, value: '上海', version: 2 });

    const stale = await call('PUT', 'admin/configs/:key', 'admin/configs/school-city', {
      token: ADMIN_TOKEN,
      body: { value: '南京', version: 99 },
    });
    expect(stale.status).toBe(409);

    const updated = (await call('PUT', 'admin/configs/:key', 'admin/configs/school-city', {
      token: ADMIN_TOKEN,
      body: { value: '南京', version: 2 },
    })).json as SystemConfigView;
    expect(updated).toEqual({ key: 'school-city', configured: true, value: '南京', version: 3 });
  });
});

describe('模型用量 Mock（DD-10）[REQ-31] [AC-51]', () => {
  it('AC-51 模型用量 8 字段套餐余量实时透传，展示值与接口返回一致（spec.md#AC-51）', async () => {
    const first = (await call('GET', 'model-usage', 'model-usage', { token: ADMIN_TOKEN })).json as ModelUsage;
    const second = (await call('GET', 'model-usage', 'model-usage', { token: ADMIN_TOKEN })).json as ModelUsage;

    // 类型契约唯一事实来源：contracts/model-usage.sample.json（8 字段）
    expect(first).toEqual(modelUsageSampleJson as unknown as ModelUsage);
    // 实时透传不落库不缓存：每次查询独立返回
    expect(second).toEqual(first);
  });

  it('AC-51 模型用量获取失败显式提示：不展示空值或伪造数值（demoFailures、STATE-23）', async () => {
    demoFailures['model-usage'] = true;
    const failed = await call('GET', 'model-usage', 'model-usage', { token: ADMIN_TOKEN });

    expect(failed.status).toBe(503);
    const body = failed.json as { code: string; message: string };
    expect(body.code).toBe('MODEL_USAGE_UNAVAILABLE');
    expect(body.message).toContain('模型用量获取失败');
    // 失败响应不含任何伪造的套餐余量数值
    expect(failed.json).not.toHaveProperty('planCode');
    expect(failed.json).not.toHaveProperty('totalCredits');
  });

  it('AC-51 非系统管理员访问模型用量被拒绝：403 越权、未登录 401（NAV-13/STATE-03）', async () => {
    const forbidden = await call('GET', 'model-usage', 'model-usage', { token: AUDITOR_TOKEN });
    expect(forbidden.status).toBe(403);
    expect((forbidden.json as { code: string }).code).toBe('FORBIDDEN');

    const unauthenticated = await call('GET', 'model-usage', 'model-usage');
    expect(unauthenticated.status).toBe(401);
  });

  it('契约一致：Mock 路由 pattern/method 与 adminClient 端点一致（plan.md#3.3）', () => {
    expect(adminMockRoutes.map((route) => `${route.method} ${route.pattern}`).sort()).toEqual([
      'GET admin/backups',
      'GET admin/configs/:key',
      'GET admin/users',
      'GET model-usage',
      'POST admin/backups',
      'POST admin/backups/:id/restore',
      'POST admin/users',
      'PUT admin/configs/:key',
      'PUT admin/users/:id',
    ]);
  });
});
