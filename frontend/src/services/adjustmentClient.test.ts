// Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] 专业调整建议 Client 测试（tasks.md T218）
// 来源：spec.md#REQ-24/REQ-25、spec.md 术语表“专业调整建议”、spec.md#AC-30/AC-31/AC-32、
//   plan.md#3.3（/adjustments/suggestions/generation、/adjustments/suggestions、/{id}、/{id}/review）、
//   plan.md#2.3（专业调整建议三态状态机）、plan.md#3.6。
// 契约唯一事实来源：contracts/major-suggestion-view.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import majorSuggestionSample from '../../../contracts/major-suggestion-view.sample.json';
import { ApiError } from '../types/api';
import {
  canReviewMajorSuggestion,
  generateMajorSuggestions,
  getMajorSuggestion,
  listMajorSuggestions,
  reviewMajorSuggestion,
  toSuggestionRange,
  type MajorSuggestionView,
} from './adjustmentClient';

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

describe('专业调整建议生成参数 [REQ-24] [AC-30]（plan.md#3.3 /adjustments/suggestions/generation）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-30 建议生成参数提交=目标课程体系（学年+版本号）+分析依据周期（可多季度合并）+建议范围（三类可多选）+补充说明 → 202 AI 任务', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 202,
        jsonBody: { batchId: '3', batchCode: 'MSB-3', taskStatus: 'RUNNING', suggestionCount: 12 },
      }),
    );

    const task = await generateMajorSuggestions({
      curriculumId: '3',
      importId: '12',
      analysisPeriod: '2026 Q1-Q2',
      recommendedTypes: ['专业方向', '课程内容'],
      notes: '面向大模型应用方向',
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/adjustments/suggestions/generation');
    expect(init.method).toBe('POST');
    // 目标课程体系（学年+版本号）经 GET /curricula?academicYear&versionNo 定位为 curriculumId 提交（spec 术语表）
    expect(JSON.parse(init.body as string)).toEqual({
      curriculumId: '3',
      importId: '12',
      analysisPeriod: '2026 Q1-Q2',
      recommendedTypes: ['专业方向', '课程内容'],
      notes: '面向大模型应用方向',
    });
    // 202 AI 任务（db-design.md#ENTITY-29 task_status：RUNNING/SUCCEEDED/FAILED）
    expect(task.taskStatus).toBe('RUNNING');
    expect(task.suggestionCount).toBe(12);
    expect(typeof task.batchId).toBe('string');
  });

  it('AC-30 建议范围三类词表（专业方向/课程内容/知识技能点，可多选）与后端枚举一致；词表外显式抛错不发请求', () => {
    expect(toSuggestionRange('专业方向')).toBe('专业方向');
    expect(toSuggestionRange('课程内容')).toBe('课程内容');
    expect(toSuggestionRange('知识技能点')).toBe('知识技能点');
    // 三类固定（spec.md 术语表“专业调整建议”）：词表外取值显式抛错，禁静默归类
    expect(() => toSuggestionRange('专业方向调整')).toThrow(/词表外取值/);

    expect(() =>
      generateMajorSuggestions({
        curriculumId: '3',
        importId: '12',
        analysisPeriod: '2026 Q1',
        recommendedTypes: ['其他'],
      }),
    ).toThrow(/词表外取值/);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('REQ-24 生成失败显式：数据不足 422 / 远程服务不可用 503 显式上抛（不落伪完整建议）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 422, jsonBody: { error: '数据不足' } }));
    const insufficient = await captureError(
      generateMajorSuggestions({ curriculumId: '3', importId: '12', analysisPeriod: '2026 Q1', recommendedTypes: ['专业方向'] }),
    );
    expect(insufficient.status).toBe(422);
    expect(insufficient.code).toBe('UNPROCESSABLE');

    fetchMock.mockResolvedValue(fakeResponse({ status: 503, jsonBody: { error: '快照获取失败' } }));
    const unavailable = await captureError(
      generateMajorSuggestions({ curriculumId: '3', importId: '12', analysisPeriod: '2026 Q1', recommendedTypes: ['专业方向'] }),
    );
    expect(unavailable.status).toBe(503);
    expect(unavailable.category).toBe('SERVICE_UNAVAILABLE');
  });
});

describe('建议依据/影响/评审进度与评审 [REQ-25] [AC-31] [AC-32]（plan.md#3.3 /adjustments/suggestions）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-31 建议列表与本轮评审进度获取（待更新/已生效/不采纳计数）：GET /api/adjustments/suggestions?batchId&status&recommendedType', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          items: [majorSuggestionSample],
          reviewProgress: { pendingUpdate: 8, effective: 2, notAdopted: 2 },
        },
      }),
    );

    const list = await listMajorSuggestions({ batchId: '3', status: 'PENDING_UPDATE', recommendedType: 'MAJOR_DIRECTION' });

    const [url] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/adjustments/suggestions?batchId=3&status=PENDING_UPDATE&recommendedType=MAJOR_DIRECTION');
    expect(list.items.length).toBe(1);
    // 本轮评审进度：待更新/已生效/不采纳三态计数（spec.md#REQ-25）
    expect(list.reviewProgress).toEqual({ pendingUpdate: 8, effective: 2, notAdopted: 2 });
  });

  it('AC-31 [INV-11] 建议详情=依据快照+影响评估+依据充分性获取（类型断言 contracts/major-suggestion-view.sample.json）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: majorSuggestionSample }));

    const suggestion: MajorSuggestionView = await getMajorSuggestion('12');

    const [url] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/adjustments/suggestions/12');
    // 类型断言：MajorSuggestionView 与契约样例同形（唯一事实来源 contracts/major-suggestion-view.sample.json）
    assertSameShape(majorSuggestionSample, suggestion);
    // INV-11 依据可追溯：依据快照 snapshot（岗位需求总量、来源导入批次）
    expect(suggestion.snapshot.jobDemandTotal).toBe(1280);
    expect(suggestion.snapshot.sourceImportBatches).toEqual([{ taskId: '12', taskCode: 'IMP-2026-001' }]);
    // 影响评估（AC-31 调整影响）
    expect(suggestion.affectedDesc).toBe('影响 2027 级 2 个教学班共 80 名学生');
    expect(suggestion.basisSufficient).toBe(true);
    expect(typeof suggestion.aiConfidence).toBe('string');
  });

  it('[plan.md#3.5][2026-12-12 方案 A] changeItems 变更明细透传：targetId String/null 与 changePayload 同形（契约样例）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: majorSuggestionSample }));

    const detail: MajorSuggestionView = await getMajorSuggestion('12');

    expect(detail.changeItems).toHaveLength(2);
    expect(detail.changeItems[0].targetType).toBe('COURSE');
    expect(detail.changeItems[0].targetId).toBeNull();
    expect(detail.changeItems[0].changePayload.courseCode).toBe('AI-402');
    expect(detail.changeItems[1].targetId).toBe('4');
    expect(detail.changeItems[1].changePayload.syllabus).toBe('Spring Boot 与微服务基础，含实战项目');
  });

  it('REQ-25 依据不足显式标注：basisSufficient=false + basisInsufficientReason，不得以完整依据状态展示', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          ...majorSuggestionSample,
          aiDiagnostic: '模型返回依据字段缺失',
          basisSufficient: false,
          basisInsufficientReason: '快照数据不足，无法形成完整依据',
        },
      }),
    );

    const suggestion = await getMajorSuggestion('12');

    expect(suggestion.basisSufficient).toBe(false);
    expect(suggestion.aiDiagnostic).toBe('模型返回依据字段缺失');
    expect(suggestion.basisInsufficientReason).toBe('快照数据不足，无法形成完整依据');
  });

  it('AC-31 [AC-32] 评审决定提交（decision/comment/version）：采纳 → 已生效 EFFECTIVE；不采纳 → 不采纳 NOT_ADOPTED', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...majorSuggestionSample, status: 'EFFECTIVE' } }),
    );

    const adopted = await reviewMajorSuggestion('12', { decision: '采纳', comment: '同意采纳', version: 1 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/adjustments/suggestions/12/review');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ decision: '采纳', comment: '同意采纳', version: 1 });
    expect(adopted.status).toBe('EFFECTIVE');

    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...majorSuggestionSample, status: 'NOT_ADOPTED' } }),
    );
    const notAdopted = await reviewMajorSuggestion('12', { decision: '不采纳', comment: '依据不足', version: 1 });
    expect(notAdopted.status).toBe('NOT_ADOPTED');

    // 决定词表（spec.md#REQ-25 采纳/不采纳）外取值显式抛错不发请求
    expect(() => reviewMajorSuggestion('12', { decision: '待定', comment: null, version: 1 })).toThrow(/词表外取值/);
  });

  it('AC-32/plan.md#2.7 版本失配与重复评审 409 显式可辨（防丢失更新）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配' } }));

    const conflict = await captureError(
      reviewMajorSuggestion('12', { decision: '采纳', comment: null, version: 2 }),
    );
    expect(conflict.status).toBe(409);
    expect(conflict.category).toBe('CONFLICT');
  });

  it('状态机 [REQ-25] 专业调整建议三态：待更新 PENDING_UPDATE→已生效 EFFECTIVE/不采纳 NOT_ADOPTED，终态不可再评审', () => {
    // 未采纳前显示待更新（spec.md#REQ-25），仅待更新可评审；已生效/不采纳为终态
    expect(canReviewMajorSuggestion('PENDING_UPDATE')).toBe(true);
    expect(canReviewMajorSuggestion('EFFECTIVE')).toBe(false);
    expect(canReviewMajorSuggestion('NOT_ADOPTED')).toBe(false);
  });
});
