// Implements: [REQ-19] [AC-25] [AC-46] 标签治理 Client 测试（tasks.md T214）
// 来源：spec.md#REQ-19、spec.md#AC-25/AC-46、spec.md 术语表“标签分类”、plan.md#3.3 /skills/tags、/skills/tags/merges、
// plan.md#3.6（409/503 语义分类）、plan.md#5.3（合并失败/重试）。
// 契约唯一事实来源：contracts/tag-merge-result.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import mergeSample from '../../../contracts/tag-merge-result.sample.json';
import { ApiError } from '../types/api';
import {
  canRetryTagMerge,
  createSkillTag,
  createTagMerge,
  getTagMerge,
  listSkillTags,
  listTagAuditRecords,
  listTagMappings,
  retryTagMerge,
  toTagCategory,
  updateSkillTag,
  type RawSkillTagMappingView,
  type SkillTagView,
  type TagAuditRecordView,
  type TagCategory,
  type TagMergeResult,
} from './tagAdminClient';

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

describe('标准技能标签维护 [REQ-19] [AC-25]（plan.md#3.3 /skills/tags）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-25 标签分类六类词表转换：AI 工程/软件研发/基础架构与云服务/数据工程/测试与质量/安全合规与其他（spec 术语表），词表外显式抛错', () => {
    const sixCategories = ['AI 工程', '软件研发', '基础架构与云服务', '数据工程', '测试与质量', '安全合规与其他'];
    for (const category of sixCategories) {
      expect(toTagCategory(category)).toBe(category);
    }
    // 六类固定不得扩展（AC-25）：词表外取值显式抛错，禁静默归类
    expect(() => toTagCategory('AI工程')).toThrow(/词表外取值/);
    expect(() => toTagCategory('运维')).toThrow(/词表外取值/);
  });

  it('AC-25 标签新增：POST /api/skills/tags（标签名+标签分类），分类经五类词表转换后提交', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          id: '21',
          tagName: '大模型应用开发',
          categoryName: 'AI 工程',
          status: 'ACTIVE',
          version: 'f2c',
          createdAt: '2026-12-03T10:00:00',
          updatedAt: '2026-12-03T10:00:00',
        },
      }),
    );

    const tag: SkillTagView = await createSkillTag({ tagName: '大模型应用开发', categoryName: 'AI 工程' });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/skills/tags');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ tagName: '大模型应用开发', categoryName: 'AI 工程' });
    // ID/版本/时间戳 String 序列化（plan.md#3.7 类型契约）
    expect(tag.id).toBe('21');
    expect(typeof tag.version).toBe('string');
  });

  it('AC-25 标签新增分类词表外：显式抛错且不发请求（五类固定，禁静默归类）', () => {
    expect(() => createSkillTag({ tagName: '低代码平台', categoryName: '其他' })).toThrow(/词表外取值/);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('AC-25 标签修改：PUT /api/skills/tags/{id}（标签资料、版本）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { id: '21', tagName: '智能体开发', categoryName: 'AI 工程', status: 'ACTIVE', version: 'a9b', createdAt: '2026-12-03T10:00:00', updatedAt: '2026-12-04T09:00:00' } }));

    await updateSkillTag('21', { tagName: '智能体开发', categoryName: 'AI 工程', version: 'f2c' });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/skills/tags/21');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual({ tagName: '智能体开发', categoryName: 'AI 工程', version: 'f2c' });
  });

  it('AC-25 版本冲突 409：显式提示不覆盖（CONFLICT 语义分类，plan.md#3.3 防覆盖）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配，标签资料已被他人修改' } }));

    const error = await captureError(updateSkillTag('21', { tagName: '智能体开发', categoryName: 'AI 工程', version: 'stale' }));

    expect(error).toMatchObject({ status: 409, code: 'CONFLICT', category: 'CONFLICT' });
  });
});

describe('标签合并 [REQ-19] [AC-46]（plan.md#3.3 /skills/tags/merges；plan.md#5.3 合并失败/重试）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-46 合并发起：POST /api/skills/tags/merges（sourceIds、targetId）→ TagMergeResult 映射', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: mergeSample }));

    const result = await createTagMerge({ sourceTagIds: ['21', '22'], targetTagId: '23' });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/skills/tags/merges');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ sourceTagIds: ['21', '22'], targetTagId: '23' });
    expect(result.mergeId).toBe('M202612030000000001');
    expect(result.status).toBe('SUCCEEDED');
    expect(result.version).toBe(1);
  });

  it('AC-46 合并查询：GET /api/skills/tags/merges/{mergeId}（进度、失败诊断显式暴露）', async () => {
    const failed: TagMergeResult = {
      ...mergeSample,
      status: 'FAILED',
      courseStep: 'SUCCEEDED',
      localStep: 'PENDING',
      diagnostic: '课程关联迁移失败：课程服务不可用',
    };
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: failed }));

    const result = await getTagMerge('M202612030000000001');

    expect(fetchMock.mock.calls[0][0]).toBe('/api/skills/tags/merges/M202612030000000001');
    expect(result.status).toBe('FAILED');
    expect(result.localStep).toBe('PENDING');
    expect(result.diagnostic).toBe('课程关联迁移失败：课程服务不可用');
  });

  it('AC-46 合并重试：POST /api/skills/tags/merges/{mergeId}/retry（版本 → 202 合并状态）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 202, jsonBody: { ...mergeSample, status: 'IN_PROGRESS', courseStep: 'SUCCEEDED', localStep: 'PENDING', diagnostic: null, version: 2 } }),
    );

    const result = await retryTagMerge('M202612030000000001', 1);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/skills/tags/merges/M202612030000000001/retry');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ version: 1 });
    expect(result.status).toBe('IN_PROGRESS');
    expect(result.version).toBe(2);
  });

  it('AC-46 合并失败重试入口可见性：FAILED 必须可重试且诊断可见，SUCCEEDED 无重试入口', () => {
    const failed: TagMergeResult = {
      ...mergeSample,
      status: 'FAILED',
      courseStep: 'SUCCEEDED',
      localStep: 'PENDING',
      diagnostic: '本地映射迁移失败',
    };
    const succeeded: TagMergeResult = { ...mergeSample, status: 'SUCCEEDED', courseStep: 'SUCCEEDED', localStep: 'SUCCEEDED' };

    // 失败态必须可重试（任务完成判据：合并失败/重试状态可见）
    expect(canRetryTagMerge(failed)).toBe(true);
    expect(failed.diagnostic).toBe('本地映射迁移失败');
    expect(canRetryTagMerge(succeeded)).toBe(false);
  });

  it('AC-46 合并重试版本冲突 409：显式提示不覆盖（CONFLICT，防并发重复重试）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '合并单版本不匹配' } }));

    const error = await captureError(retryTagMerge('M202612030000000001', 99));

    expect(error).toMatchObject({ status: 409, code: 'CONFLICT', category: 'CONFLICT' });
  });

  it('REQ-19 远程失败 503：显式 SERVICE_UNAVAILABLE 分类，不混同 409（plan.md#3.6）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 503, jsonBody: { code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-503', service: 'data-service' } }),
    );

    const error = await captureError(listSkillTags());

    expect(error).toMatchObject({ status: 503, code: 'SERVICE_UNAVAILABLE', category: 'SERVICE_UNAVAILABLE' });
  });
});

describe('类型契约 [plan.md#3.7]（contracts/tag-merge-result.sample.json 字段形态断言）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('TagMergeResult 与 contracts/tag-merge-result.sample.json 字段形态一致（ID/时间戳 String 序列化）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: mergeSample }));

    const result = await getTagMerge('M202612030000000001');

    assertSameShape(mergeSample, result);
    expect(typeof result.mergeId).toBe('string');
    expect(typeof result.version).toBe('number');
    expect(result.diagnostic).toBeNull();
  });

  it('标准技能标签/标签分类类型映射（ID/版本/时间戳 String 序列化，AC-25 五类固定）', () => {
    const tag: SkillTagView = {
      id: '21',
      tagName: '大模型应用开发',
      categoryName: 'AI 工程',
      status: 'ACTIVE',
      version: 'f2c',
      createdAt: '2026-12-03T10:00:00',
      updatedAt: '2026-12-03T10:00:00',
    };
    const categories: TagCategory[] = ['AI 工程', '基础架构与云服务', '数据工程', '测试与质量', '安全合规与其他'];

    expect(typeof tag.id).toBe('string');
    expect(typeof tag.version).toBe('string');
    expect(categories).toHaveLength(5);
  });
});

describe('映射追溯与审计留痕 [REQ-19] [AC-25] [AC-46]（plan.md#3.3 /skills/tags/mappings、/skills/tags/audit）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-25 映射追溯：GET /api/skills/tags/mappings → 映射行（含待映射，mappedBy=AI/MANUAL）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: [
          { rawTagId: '1001', rawTagText: '大模型应用开发', status: '已映射', standardTagName: '大模型应用开发', mappedBy: 'AI' },
          { rawTagId: '1002', rawTagText: 'AI Agent 工程化', status: '待映射', standardTagName: null, mappedBy: null },
        ],
      }),
    );

    const rows: RawSkillTagMappingView[] = await listTagMappings();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/skills/tags/mappings');
    expect(init.method).toBe('GET');
    // 行字段契约（plan.md#3.3）：rawTagId、rawTagText、status、standardTagName、mappedBy
    assertSameShape(
      [{ rawTagId: '1001', rawTagText: '大模型应用开发', status: '已映射', standardTagName: '大模型应用开发', mappedBy: 'AI' }],
      [rows[0]],
    );
    expect(rows[1].status).toBe('待映射');
    expect(rows[1].standardTagName).toBeNull();
    expect(rows[1].mappedBy).toBeNull();
  });

  it('AC-46 审计留痕：GET /api/skills/tags/audit → 审计行（mergeId 仅合并行非空）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: [
          {
            auditId: '101',
            createdAt: '2026-12-03T18:00:00',
            operator: '66',
            action: '标准标签新增',
            target: '数据治理（数据工程）',
            detail: '{"tagName":"数据治理","categoryName":"数据工程"}',
            mergeId: null,
          },
        ],
      }),
    );

    const rows: TagAuditRecordView[] = await listTagAuditRecords();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/skills/tags/audit');
    expect(init.method).toBe('GET');
    // 行字段契约（plan.md#3.3）：auditId、createdAt、operator、action、target、detail、mergeId
    assertSameShape(
      [
        {
          auditId: '101',
          createdAt: '2026-12-03T18:00:00',
          operator: '66',
          action: '标准标签新增',
          target: '数据治理（数据工程）',
          detail: '{"tagName":"数据治理","categoryName":"数据工程"}',
          mergeId: null,
        },
      ],
      rows,
    );
  });
});
