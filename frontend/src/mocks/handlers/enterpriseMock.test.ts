// Implements: [REQ-10] [AC-15] [AC-24] 目标企业清单 Mock 数据层测试（prototype-plan.md §6.1 DD-08 清单部分、§6.2 Mock 边界）
// 来源：spec.md#AC-15（手工/Excel 维护保存生效并保留审计记录；清单为空显式；Excel 逐行失败明细不吞错）、
// spec.md#AC-24/INV-04（软数智云归属 AI 自动判定三态、自动生效、无任何人工修正入口）、
// plan.md#3.3（/enterprises/targets：版本 → 204/409；imports 保存结果与失败明细）、
// prototype-plan.md §5 STATE-03（越权 403）/STATE-20（清单为空）/STATE-26（归属三态仅查看）。
// 直接调用 MockRoute handler（不发真实请求），DD-08 内存态逐例还原。
import { beforeEach, describe, expect, it } from 'vitest';
import type { TargetEnterpriseImportResult, TargetEnterpriseView } from '../../services/targetEnterpriseClient';
import { issueMockToken } from '../mockApi';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { targetEnterprises } from '../data/targetEnterprisesState';
import { enterpriseMockRoutes } from './enterpriseMock';

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

const seedTargets = clone(targetEnterprises);

function restore(): void {
  targetEnterprises.splice(0, targetEnterprises.length, ...clone(seedTargets));
}

function routeOf(method: MockRoute['method'], pattern: string): MockRoute {
  const found = enterpriseMockRoutes.find((item) => item.method === method && item.pattern === pattern);
  if (found === undefined) throw new Error(`未注册 Mock 路由：${method} ${pattern}`);
  return found;
}

function makeRequest(
  method: string,
  path: string,
  options: { username?: string; body?: unknown; query?: Record<string, string> } = {},
): MockRequest {
  const headers = new Headers();
  if (options.username !== undefined) {
    headers.set('authorization', `Bearer ${issueMockToken(options.username)}`);
  }
  return {
    method,
    path,
    segments: path.split('/').filter((part) => part !== ''),
    query: new URLSearchParams(options.query ?? {}),
    body: options.body,
    headers,
  };
}

function call(route: MockRoute, req: MockRequest, params: Record<string, string> = {}): Promise<MockResult> {
  return Promise.resolve(route.handler(req, params));
}

describe('目标企业清单 Mock 数据层 [REQ-10] [AC-15] [AC-24]（prototype-plan.md DD-08 清单部分）', () => {
  beforeEach(() => {
    restore();
  });

  it('AC-24 软数智云归属三态演示数据（STATE-26）：是/否/未判定齐备且不可人工修正（spec.md#AC-24、INV-04）', async () => {
    const result = await call(routeOf('GET', 'enterprises/targets'), makeRequest('GET', 'enterprises/targets', { username: 'analyst' }));
    const items = result.json as TargetEnterpriseView[];
    expect(items.map((item) => item.softDataIntelCloud)).toContain(1);
    expect(items.map((item) => item.softDataIntelCloud)).toContain(0);
    expect(items.map((item) => item.softDataIntelCloud)).toContain(null);

    // INV-04 无修正入口（硬保证）：请求体携带归属字段一律忽略，新增归属保持 null=未判定
    const created = await call(routeOf('POST', 'enterprises/targets'), makeRequest('POST', 'enterprises/targets', {
      username: 'analyst',
      body: { enterpriseName: '新程软件有限公司', softDataIntelCloud: 1 },
    }));
    expect((created.json as TargetEnterpriseView).softDataIntelCloud).toBeNull();
  });

  it('AC-15 手工新增与删除目标企业：保存生效、版本 409 防覆盖（plan.md#3.3）', async () => {
    const created = await call(routeOf('POST', 'enterprises/targets'), makeRequest('POST', 'enterprises/targets', {
      username: 'analyst',
      body: { enterpriseName: '新程软件有限公司' },
    }));
    expect(created.status).toBe(200);
    const item = created.json as TargetEnterpriseView;
    expect(item.source).toBe('MANUAL');
    expect(targetEnterprises.some((row) => row.id === item.id)).toBe(true);

    // 重名 409（基础清洗后精确匹配）
    const duplicate = await call(routeOf('POST', 'enterprises/targets'), makeRequest('POST', 'enterprises/targets', {
      username: 'analyst',
      body: { enterpriseName: ' 星河智联科技有限公司 ' },
    }));
    expect(duplicate.status).toBe(409);

    // 名称缺失显式拒绝
    const empty = await call(routeOf('POST', 'enterprises/targets'), makeRequest('POST', 'enterprises/targets', {
      username: 'analyst',
      body: { enterpriseName: '   ' },
    }));
    expect(empty.status).toBe(400);

    // 版本不匹配 → 409 显式不覆盖
    const conflict = await call(
      routeOf('DELETE', 'enterprises/targets/:id'),
      makeRequest('DELETE', `enterprises/targets/${item.id}`, { username: 'analyst', query: { version: 'stale' } }),
      { id: item.id },
    );
    expect(conflict.status).toBe(409);

    const deleted = await call(
      routeOf('DELETE', 'enterprises/targets/:id'),
      makeRequest('DELETE', `enterprises/targets/${item.id}`, { username: 'analyst', query: { version: item.version } }),
      { id: item.id },
    );
    expect(deleted.status).toBe(204);
    expect(targetEnterprises.some((row) => row.id === item.id)).toBe(false);
  });

  it('AC-15 Excel 批量导入返回成功与逐行失败明细（plan.md#3.3 保存结果、失败明细，不吞错）', async () => {
    const form = new FormData();
    form.append('file', new File(['x'], '目标企业清单.xlsx'));
    const result = await call(routeOf('POST', 'enterprises/targets/imports'), makeRequest('POST', 'enterprises/targets/imports', {
      username: 'analyst',
      body: form,
    }));

    expect(result.status).toBe(200);
    const imported = result.json as TargetEnterpriseImportResult;
    // 保存结果显式：总数/成功/失败
    expect(imported.total).toBe(5);
    expect(imported.successCount).toBe(3);
    expect(imported.failureCount).toBe(2);
    // 成功明细入库（来源 Excel 导入）
    expect(imported.successes.map((item) => item.enterpriseName)).toEqual([
      '鼎新智能科技有限公司',
      '晨曦数字技术有限公司',
      '博远软件工程有限公司',
    ]);
    expect(targetEnterprises.filter((item) => item.source === 'IMPORT').length).toBeGreaterThan(2);
    // 逐行失败明细显式给出原因
    expect(imported.failures[0]).toMatchObject({ row: 3 });
    expect(imported.failures[0].reason).toContain('企业名称缺失');
    expect(imported.failures[1]).toMatchObject({ row: 5, enterpriseName: '星河智联科技有限公司' });
    expect(imported.failures[1].reason).toContain('重名');
  });

  it('AC-15 Excel 导入失败显式：非 xlsx 415、缺文件 400，不伪造成功结果', async () => {
    const bad = new FormData();
    bad.append('file', new File(['x'], '目标企业清单.csv'));
    const rejected = await call(routeOf('POST', 'enterprises/targets/imports'), makeRequest('POST', 'enterprises/targets/imports', {
      username: 'analyst',
      body: bad,
    }));
    expect(rejected.status).toBe(415);
    expect((rejected.json as { message: string }).message).toContain('仅支持 xlsx 文件');

    const missing = await call(routeOf('POST', 'enterprises/targets/imports'), makeRequest('POST', 'enterprises/targets/imports', {
      username: 'analyst',
      body: new FormData(),
    }));
    expect(missing.status).toBe(400);
  });

  it('AC-15 全部删除后列表为空（STATE-20）：清单为空显式返回空数组', async () => {
    for (const item of [...targetEnterprises]) {
      await call(
        routeOf('DELETE', 'enterprises/targets/:id'),
        makeRequest('DELETE', `enterprises/targets/${item.id}`, { username: 'analyst', query: { version: item.version } }),
        { id: item.id },
      );
    }
    const result = await call(routeOf('GET', 'enterprises/targets'), makeRequest('GET', 'enterprises/targets', { username: 'analyst' }));
    expect(result.json).toEqual([]);
  });

  it('STATE-03 越权 403：非 DATA_ANALYST 维护目标企业被显式拒绝', async () => {
    const forbidden = await call(routeOf('GET', 'enterprises/targets'), makeRequest('GET', 'enterprises/targets', { username: 'auditor' }));
    expect(forbidden.status).toBe(403);
    expect((forbidden.json as { code: string }).code).toBe('FORBIDDEN');
  });
});
