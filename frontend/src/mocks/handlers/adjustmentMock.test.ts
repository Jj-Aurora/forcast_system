// Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34] 专业调整建议 Mock 数据层测试（DD-07，测试先行）
// 来源：spec.md#AC-30（建议集中展示，共 10~14 条，每条标注所属范围与高/中/低优先级，条数不足或超范围显式暴露）、
// spec.md#AC-31（可查看每项依据、调整影响和本轮评审进度，并作出采纳或不采纳决定）、
// spec.md#AC-34（AI 建议未采纳前新增内容显示待更新，采纳生效后显示新增标记）、
// spec.md#REQ-25 异常场景（依据不足时不得以已具备完整依据的状态展示）、
// plan.md#2.3（三态状态机与终态不可再评审）、plan.md#2.7（version 乐观并发 409 防丢失更新）。
import { describe, expect, it } from 'vitest';
import type {
  MajorSuggestionListView,
  MajorSuggestionView,
  SuggestionGenerationView,
} from '../../services/adjustmentClient';
import type { MockHandler, MockRequest, MockRoute } from '../types';
import { issueMockToken } from '../mockApi';
import { adjustmentMockRoutes } from './adjustmentMock';

const DIRECTOR_TOKEN = issueMockToken('director');
const TEACHER_TOKEN = issueMockToken('teacher');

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
  const route = adjustmentMockRoutes.find((item) => item.method === method && item.pattern === pattern);
  if (route === undefined) throw new Error(`Mock 路由未注册：${method} ${pattern}`);
  return route.handler;
}

function generationBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    curriculumId: '1',
    importId: '12',
    analysisPeriod: '2026 Q1-Q2',
    recommendedTypes: ['专业方向', '课程内容', '知识技能点'],
    ...overrides,
  };
}

async function generate(): Promise<SuggestionGenerationView> {
  const result = handlerFor('POST', 'adjustments/suggestions/generation')(
    makeRequest('POST', 'adjustments/suggestions/generation', { token: DIRECTOR_TOKEN, body: generationBody() }),
    {},
  );
  return (await result).json as SuggestionGenerationView;
}

async function list(): Promise<MajorSuggestionListView> {
  const result = handlerFor('GET', 'adjustments/suggestions')(makeRequest('GET', 'adjustments/suggestions', { token: DIRECTOR_TOKEN }), {});
  return (await result).json as MajorSuggestionListView;
}

describe('专业调整建议 Mock（DD-07）[REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34]', () => {
  it('AC-30 建议生成 202 模拟 AI 任务且本轮 12 条（10~14 内）：三范围三优先级集中展示（spec.md#AC-30）', async () => {
    const generation = await generate();

    // 202 模拟 AI 生成任务；条数落在每次生成 10~14 条范围
    expect(generation.taskStatus).toBe('SUCCEEDED');
    expect(generation.suggestionCount).toBe(12);
    expect(generation.suggestionCount).toBeGreaterThanOrEqual(10);
    expect(generation.suggestionCount).toBeLessThanOrEqual(14);

    const view = await list();
    expect(view.items).toHaveLength(12);
    // 每条标注所属建议范围（三类之一）与高/中/低优先级，且三范围、三级优先级均有覆盖（DD-07）
    expect(new Set(view.items.map((item) => item.recommendedType))).toEqual(
      new Set(['MAJOR_DIRECTION', 'COURSE_CONTENT', 'SKILL_POINT']),
    );
    expect(new Set(view.items.map((item) => item.priority))).toEqual(new Set(['HIGH', 'MEDIUM', 'LOW']));
    for (const item of view.items) {
      expect(item.title).not.toBe('');
      expect(item.affectedDesc).not.toBe('');
    }
    // 本轮评审进度（待更新/已生效/不采纳三态计数）
    expect(view.reviewProgress).toEqual({ pendingUpdate: 12, effective: 0, notAdopted: 0 });
  });

  it('AC-30 生成参数必填缺失/建议范围词表外显式 422 不静默提交（spec.md#REQ-24 三类固定词表）', async () => {
    const generationHandler = handlerFor('POST', 'adjustments/suggestions/generation');

    const missing = await generationHandler(
      makeRequest('POST', 'adjustments/suggestions/generation', { token: DIRECTOR_TOKEN, body: generationBody({ analysisPeriod: '' }) }),
      {},
    );
    expect(missing.status).toBe(422);

    const noRange = await generationHandler(
      makeRequest('POST', 'adjustments/suggestions/generation', { token: DIRECTOR_TOKEN, body: generationBody({ recommendedTypes: [] }) }),
      {},
    );
    expect(noRange.status).toBe(422);

    const outOfVocabulary = await generationHandler(
      makeRequest('POST', 'adjustments/suggestions/generation', {
        token: DIRECTOR_TOKEN,
        body: generationBody({ recommendedTypes: ['就业方向'] }),
      }),
      {},
    );
    // 词表外取值禁静默归类（AC-30）
    expect(outOfVocabulary.status).toBe(422);
  });

  it('AC-31 依据可追溯（INV-11）与依据不足不得伪装完整（spec.md#REQ-25 异常场景）', async () => {
    await generate();
    const view = await list();

    // 依据快照可追溯：岗位需求总数、来源导入批次
    for (const item of view.items) {
      expect(item.snapshot.jobDemandTotal).toBeGreaterThan(0);
      expect(item.snapshot.sourceImportBatches.length).toBeGreaterThan(0);
      expect(item.snapshot.sourceImportBatches[0].taskCode).toContain('12');
      expect(item.basisSummary).not.toBe('');
    }

    // 至少 1 条依据不足样例：显式标注原因，不得以完整依据状态展示
    const insufficient = view.items.filter((item) => !item.basisSufficient);
    expect(insufficient.length).toBeGreaterThanOrEqual(1);
    expect(insufficient[0].basisInsufficientReason).not.toBeNull();
    expect(insufficient[0].snapshot.dataSufficient).toBe(false);

    // 详情返回依据快照与依据充分性（同形）
    const detail = await handlerFor('GET', 'adjustments/suggestions/:id')(
      makeRequest('GET', `adjustments/suggestions/${insufficient[0].id}`, { token: DIRECTOR_TOKEN }),
      { id: insufficient[0].id },
    );
    expect((detail.json as MajorSuggestionView).basisSufficient).toBe(false);
  });

  it('AC-34 采纳直接生效「新增」标记、不采纳「待更新」后关闭（spec.md#AC-34、STATE-28）', async () => {
    await generate();
    const items = (await list()).items;
    const adoptedVersion = items[0].version;
    const reviewHandler = handlerFor('POST', 'adjustments/suggestions/:id/review');

    const adopted = await reviewHandler(
      makeRequest('POST', `adjustments/suggestions/${items[0].id}/review`, {
        token: DIRECTOR_TOKEN,
        body: { decision: '采纳', comment: '同意增设', version: adoptedVersion },
      }),
      { id: items[0].id },
    );
    const adoptedView = adopted.json as MajorSuggestionView;
    // 采纳后直接生效（已生效 → 前端显示「新增」标记）
    expect(adoptedView.status).toBe('EFFECTIVE');
    expect(adoptedView.version).toBe(adoptedVersion + 1);
    expect(adoptedView.reviewComment).toBe('同意增设');
    expect(adoptedView.reviewedBy).not.toBeNull();
    expect(adoptedView.reviewedAt).not.toBeNull();

    const rejected = await reviewHandler(
      makeRequest('POST', `adjustments/suggestions/${items[1].id}/review`, {
        token: DIRECTOR_TOKEN,
        body: { decision: '不采纳', version: items[1].version },
      }),
      { id: items[1].id },
    );
    // 不采纳：「待更新」后关闭（留痕可追溯）
    expect((rejected.json as MajorSuggestionView).status).toBe('NOT_ADOPTED');

    const progress = (await list()).reviewProgress;
    expect(progress).toEqual({ pendingUpdate: 10, effective: 1, notAdopted: 1 });
  });

  it('AC-31 评审 version 乐观并发 409：版本失配/重复评审显式防丢失更新（plan.md#2.7）', async () => {
    await generate();
    const items = (await list()).items;
    const reviewHandler = handlerFor('POST', 'adjustments/suggestions/:id/review');

    const stale = await reviewHandler(
      makeRequest('POST', `adjustments/suggestions/${items[0].id}/review`, {
        token: DIRECTOR_TOKEN,
        body: { decision: '采纳', version: items[0].version + 9 },
      }),
      { id: items[0].id },
    );
    expect(stale.status).toBe(409);
    expect((stale.json as { code: string }).code).toBe('CONFLICT');

    await reviewHandler(
      makeRequest('POST', `adjustments/suggestions/${items[0].id}/review`, {
        token: DIRECTOR_TOKEN,
        body: { decision: '采纳', version: items[0].version },
      }),
      { id: items[0].id },
    );

    // 终态不可再评审：重复评审 409
    const repeated = await reviewHandler(
      makeRequest('POST', `adjustments/suggestions/${items[0].id}/review`, {
        token: DIRECTOR_TOKEN,
        body: { decision: '不采纳', version: items[0].version + 1 },
      }),
      { id: items[0].id },
    );
    expect(repeated.status).toBe(409);
  });

  it('STATE-03 越权访问建议端点显式拒绝：非专业负责人 403、未登录 401（NAV-13）', async () => {
    const listHandler = handlerFor('GET', 'adjustments/suggestions');

    const forbidden = await listHandler(makeRequest('GET', 'adjustments/suggestions', { token: TEACHER_TOKEN }), {});
    expect(forbidden.status).toBe(403);
    expect((forbidden.json as { code: string }).code).toBe('FORBIDDEN');

    const unauthenticated = await listHandler(makeRequest('GET', 'adjustments/suggestions'), {});
    expect(unauthenticated.status).toBe(401);
  });

  it('契约一致：Mock 路由 pattern/method 与 adjustmentClient 端点一致（plan.md#3.3）', () => {
    expect(adjustmentMockRoutes.map((route) => `${route.method} ${route.pattern}`).sort()).toEqual([
      'GET adjustments/suggestions',
      'GET adjustments/suggestions/:id',
      'POST adjustments/suggestions/:id/review',
      'POST adjustments/suggestions/generation',
    ]);
  });
});
