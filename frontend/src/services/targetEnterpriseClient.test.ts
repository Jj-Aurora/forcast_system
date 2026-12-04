// Implements: [REQ-10] [AC-15] [INV-04] 目标企业清单 Client 测试（tasks.md T214）
// 来源：spec.md#REQ-10、spec.md#AC-15、plan.md#3.3 /enterprises/targets、plan.md#3.6（409/415/503 语义分类）。
// INV-04：软数智云归属由 AI 自动判定、自动生效、不可人工修正，Client 不提供任何归属写入口。
// 类型契约 [plan.md#3.7]：ID/版本/时间戳 String 序列化。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../types/api';
import {
  createTargetEnterprise,
  deleteTargetEnterprise,
  importTargetEnterprises,
  listTargetEnterprises,
  toSoftDataIntelCloudDisplay,
  type TargetEnterpriseView,
} from './targetEnterpriseClient';

interface FakeResponseOptions {
  status: number;
  jsonBody?: unknown;
}

function fakeResponse(options: FakeResponseOptions): Response {
  return {
    status: options.status,
    headers: { get: (): string | null => null },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      return JSON.parse('<html>not json</html>');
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

const fetchMock = vi.fn();

const targetSample: TargetEnterpriseView = {
  id: '9',
  enterpriseName: '示例科技有限公司',
  source: 'MANUAL',
  status: 'ACTIVE',
  createdBy: '3',
  softDataIntelCloud: 1,
  version: 'v3',
  createdAt: '2026-12-03T10:00:00',
  updatedAt: '2026-12-03T10:00:00',
};

describe('目标企业清单维护 [REQ-10] [AC-15]（plan.md#3.3 /enterprises/targets）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-15 清单查询：GET /api/enterprises/targets（keyword=企业名模糊）→ 目标企业清单映射', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: [targetSample] }));

    const targets = await listTargetEnterprises('示例');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/enterprises/targets?keyword=%E7%A4%BA%E4%BE%8B');
    expect(init.method).toBe('GET');
    // ID/版本/时间戳 String 序列化（plan.md#3.7 类型契约）
    expect(targets[0].id).toBe('9');
    expect(typeof targets[0].version).toBe('string');
    expect(targets[0].softDataIntelCloud).toBe(1);
  });

  it('AC-15 手工新增：POST /api/enterprises/targets（仅企业名称），软数智云归属无任何人工修正入口（INV-04）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { ...targetSample, softDataIntelCloud: null } }));

    const created = await createTargetEnterprise({ enterpriseName: '示例科技有限公司' });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/enterprises/targets');
    expect(init.method).toBe('POST');
    const body = JSON.parse(init.body as string) as Record<string, unknown>;
    expect(body).toEqual({ enterpriseName: '示例科技有限公司' });
    // INV-04：AI 协同/软数智云标记不可人工修正，请求体不含归属字段
    expect('softDataIntelCloud' in body).toBe(false);
    // 未判定不置值，不以 0 冒充未判定
    expect(created.softDataIntelCloud).toBeNull();
  });

  it('AC-15 删除目标企业并留审计：DELETE /api/enterprises/targets/{id}（版本 → 204）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 204 }));

    await expect(deleteTargetEnterprise('9', 'v3')).resolves.toBeUndefined();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/enterprises/targets/9?version=v3');
    expect(init.method).toBe('DELETE');
  });

  it('AC-15 删除版本冲突 409：显式提示不覆盖（CONFLICT 语义分类，plan.md#3.3 防覆盖）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '目标企业版本不匹配' } }));

    const error = await captureError(deleteTargetEnterprise('9', 'stale'));

    expect(error).toMatchObject({ status: 409, code: 'CONFLICT', category: 'CONFLICT' });
  });
});

describe('Excel 批量维护目标企业 [REQ-10] [AC-15]（plan.md#3.3 POST /enterprises/targets/imports）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-15 Excel 导入：multipart file 提交，保存结果与逐行失败明细显式透出', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          total: 3,
          successCount: 2,
          failureCount: 1,
          successes: [targetSample, { ...targetSample, id: '10', enterpriseName: '示例数据有限公司', source: 'IMPORT', softDataIntelCloud: null }],
          failures: [{ row: 3, enterpriseName: '', reason: '企业名称为空' }],
        },
      }),
    );
    const file = new File([new Uint8Array([1, 2, 3])], '目标企业.xlsx');

    const result = await importTargetEnterprises(file);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/enterprises/targets/imports');
    expect(init.method).toBe('POST');
    // multipart 由 fetch 按 FormData 自带 boundary 设置 Content-Type，不预设 octet-stream（plan.md#3.3 multipart file）
    expect(init.body).toBeInstanceOf(FormData);
    expect((init.body as FormData).get('file')).toBe(file);
    expect((init.headers as Record<string, string>)['Content-Type']).toBeUndefined();
    // 保存结果（成功/失败明细逐行给出原因，不吞错）
    expect(result.total).toBe(3);
    expect(result.successCount).toBe(2);
    expect(result.successes[1].source).toBe('IMPORT');
    expect(result.failures).toEqual([{ row: 3, enterpriseName: '', reason: '企业名称为空' }]);
  });

  it('AC-15 导入失败明细显式：失败行含 Excel 行号与原因，failureCount 与明细一致', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          total: 2,
          successCount: 1,
          failureCount: 1,
          successes: [targetSample],
          failures: [{ row: 4, enterpriseName: '重复企业', reason: '文件内重复（第 2 行已出现）' }],
        },
      }),
    );

    const result = await importTargetEnterprises(new File([new Uint8Array([1])], '目标企业.xlsx'));

    expect(result.failureCount).toBe(result.failures.length);
    expect(result.failures[0].row).toBe(4);
    expect(result.failures[0].reason).toContain('已出现');
  });

  it('REQ-10 导入 415 非 Excel 显式拒绝：不静默丢弃（plan.md#3.3 413/415）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 415, jsonBody: { error: '仅支持 Excel 文件（.xlsx/.xls）：目标企业.txt' } }));

    const error = await captureError(importTargetEnterprises(new File([new Uint8Array([1])], '目标企业.txt')));

    expect(error).toMatchObject({ status: 415, code: 'UNSUPPORTED_MEDIA_TYPE', category: 'CLIENT_ERROR' });
  });
});

describe('软数智云归属展示 [REQ-10] [INV-04]（AI 自动判定、自动生效、不可人工修正）', () => {
  it('INV-04 归属三态显式可区分：1=是 / 0=否 / null=未判定，不得以 0 冒充未判定', () => {
    expect(toSoftDataIntelCloudDisplay({ ...targetSample, softDataIntelCloud: 1 })).toEqual({ state: 'YES' });
    expect(toSoftDataIntelCloudDisplay({ ...targetSample, softDataIntelCloud: 0 })).toEqual({ state: 'NO' });
    const undetermined = toSoftDataIntelCloudDisplay({ ...targetSample, softDataIntelCloud: null });
    expect(undetermined).toEqual({ state: 'UNDETERMINED' });
    expect(undetermined).not.toEqual({ state: 'NO' });
  });

  it('INV-04 归属契约违背显式失败，不静默归类', () => {
    expect(() => toSoftDataIntelCloudDisplay({ ...targetSample, softDataIntelCloud: 2 })).toThrow(/契约违背/);
  });
});

describe('类型契约 [plan.md#3.7]（目标企业清单类型映射）', () => {
  it('目标企业类型映射：ID/版本/时间戳 String 序列化，来源 MANUAL/IMPORT，归属 1/0/null', () => {
    const target: TargetEnterpriseView = targetSample;
    expect(typeof target.id).toBe('string');
    expect(typeof target.version).toBe('string');
    expect(typeof target.createdAt).toBe('string');
    expect(['MANUAL', 'IMPORT']).toContain(target.source);
  });
});
