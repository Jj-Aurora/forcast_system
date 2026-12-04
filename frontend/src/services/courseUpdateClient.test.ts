// Implements: [REQ-26] [AC-32] [AC-33] [AC-34] 课程更新建议 Client 测试（tasks.md T218）
// 来源：spec.md#REQ-26、spec.md#AC-32/AC-33/AC-34、plan.md#3.3（/course-updates、/{id}、/{id}/submission、
//   /{id}/abandonment、/{id}/approval）、plan.md#2.3（课程更新建议状态机）、plan.md#3.6。
// 契约唯一事实来源：contracts/course-update-suggestion-view.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import courseUpdateSample from '../../../contracts/course-update-suggestion-view.sample.json';
import { ApiError } from '../types/api';
import {
  abandonCourseUpdate,
  approveCourseUpdate,
  canPerformCourseUpdateAction,
  createCourseUpdate,
  getCourseUpdate,
  listCourseUpdates,
  resubmitCourseUpdate,
  updateCourseUpdate,
  type CourseUpdateItemRequest,
  type CourseUpdateSuggestionView,
} from './courseUpdateClient';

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

const curriculumInsertItem: CourseUpdateItemRequest = {
  changeType: 'INSERT',
  targetType: 'CURRICULUM',
  targetId: null,
  changePayload: {
    majorName: '软件工程',
    academicYear: '2026-2027',
    versionNo: 'V1',
    remark: '新增 2026 版',
  },
};

describe('课程更新建议提交与维护 [REQ-26] [AC-32]（plan.md#3.3 /course-updates）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-32 教师提交课程更新建议（创建即提交→待审批 PENDING）：POST /api/course-updates 变更项（类型断言 contracts/course-update-suggestion-view.sample.json）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: courseUpdateSample }));

    const suggestion: CourseUpdateSuggestionView = await createCourseUpdate({ items: [curriculumInsertItem] });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/course-updates');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ items: [curriculumInsertItem] });
    // 类型断言：CourseUpdateSuggestionView 与契约样例同形（唯一事实来源 contracts/course-update-suggestion-view.sample.json）
    assertSameShape(courseUpdateSample, suggestion);
    // 审批前置语义在数据层表达（AC-32）：提交即待审批 PENDING，审批通过前正式课程不变
    expect(suggestion.status).toBe('PENDING');
    expect(typeof suggestion.version).toBe('number');
  });

  it('AC-32 建议列表按状态筛选获取：GET /api/course-updates?status=PENDING；详情含变更项：GET /api/course-updates/{id}', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: [courseUpdateSample] }));

    const list = await listCourseUpdates('PENDING');

    const [url] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/course-updates?status=PENDING');
    expect(list.length).toBe(1);
    expect(list[0].items[0].changePayload).toEqual(curriculumInsertItem.changePayload);

    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: courseUpdateSample }));
    const detail = await getCourseUpdate('12');
    expect(fetchMock.mock.calls[1][0]).toBe('/api/course-updates/12');
    expect(detail.items.length).toBe(1);
  });

  it('AC-33 修改可编辑或驳回稿（变更项、版本）：PUT /api/course-updates/{id}；版本不匹配 409 显式可辨', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...courseUpdateSample, status: 'REJECTED', version: 2 } }),
    );

    const revised = await updateCourseUpdate('12', { items: [curriculumInsertItem], version: 1 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/course-updates/12');
    expect(init.method).toBe('PUT');
    // 版本令牌参数（乐观锁）随变更项提交，防丢失更新（plan.md#2.7）
    expect(JSON.parse(init.body as string)).toEqual({ items: [curriculumInsertItem], version: 1 });
    expect(revised.status).toBe('REJECTED');

    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配' } }));
    const conflict = await captureError(updateCourseUpdate('12', { items: [curriculumInsertItem], version: 9 }));
    expect(conflict.status).toBe(409);
    expect(conflict.category).toBe('CONFLICT');
  });

  it('AC-33 驳回后重新提交（REJECTED→待审批 PENDING）：POST /api/course-updates/{id}/submission 携带版本', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...courseUpdateSample, status: 'PENDING', version: 3 } }),
    );

    const resubmitted = await resubmitCourseUpdate('12', 2);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/course-updates/12/submission');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ version: 2 });
    expect(resubmitted.status).toBe('PENDING');
  });

  it('AC-33 放弃已驳回建议（REJECTED→已放弃 ABANDONED）：POST /api/course-updates/{id}/abandonment', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...courseUpdateSample, status: 'ABANDONED' } }),
    );

    const abandoned = await abandonCourseUpdate('12', 2);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/course-updates/12/abandonment');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ version: 2 });
    expect(abandoned.status).toBe('ABANDONED');
  });
});

describe('课程更新建议审批与状态机 [REQ-26] [AC-32] [AC-33]（plan.md#2.3）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-32 专业负责人审批（decision=通过/驳回、comment、version）：通过→已生效 EFFECTIVE；驳回→已驳回 REJECTED', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...courseUpdateSample, status: 'EFFECTIVE' } }),
    );

    const approved = await approveCourseUpdate('12', { decision: '通过', comment: '同意', version: 1 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/course-updates/12/approval');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ decision: '通过', comment: '同意', version: 1 });
    expect(approved.status).toBe('EFFECTIVE');

    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...courseUpdateSample, status: 'REJECTED' } }),
    );
    const rejected = await approveCourseUpdate('12', { decision: '驳回', comment: '依据不足', version: 1 });
    expect(rejected.status).toBe('REJECTED');

    // 决定词表（spec.md#REQ-26 通过/驳回）外取值显式抛错不发请求
    expect(() => approveCourseUpdate('12', { decision: '待定', comment: null, version: 1 })).toThrow(/词表外取值/);
  });

  it('AC-32 状态非法显式可辨（状态推进与后端状态机一致）：非待审批审批/非已驳回重提 → 409 CONFLICT 显式上抛', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '仅待审批可审批' } }));

    const conflict = await captureError(approveCourseUpdate('12', { decision: '通过', comment: null, version: 1 }));
    expect(conflict.status).toBe(409);
    expect(conflict.category).toBe('CONFLICT');

    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '仅已驳回可重新提交' } }));
    const resubmitConflict = await captureError(resubmitCourseUpdate('12', 1));
    expect(resubmitConflict.status).toBe(409);
    expect(resubmitConflict.category).toBe('CONFLICT');
  });

  it('状态机 [REQ-26] [AC-32] [AC-33]：待审批 PENDING→已生效 EFFECTIVE/已驳回 REJECTED→重提 PENDING/已放弃 ABANDONED', () => {
    // 待审批：可修改、可审批；不可重提/放弃
    expect(canPerformCourseUpdateAction('PENDING', 'MODIFY')).toBe(true);
    expect(canPerformCourseUpdateAction('PENDING', 'APPROVE')).toBe(true);
    expect(canPerformCourseUpdateAction('PENDING', 'RESUBMIT')).toBe(false);
    expect(canPerformCourseUpdateAction('PENDING', 'ABANDON')).toBe(false);
    // 已驳回：退回教师，可修改后重新提交或放弃（AC-33）；不可再审批
    expect(canPerformCourseUpdateAction('REJECTED', 'MODIFY')).toBe(true);
    expect(canPerformCourseUpdateAction('REJECTED', 'RESUBMIT')).toBe(true);
    expect(canPerformCourseUpdateAction('REJECTED', 'ABANDON')).toBe(true);
    expect(canPerformCourseUpdateAction('REJECTED', 'APPROVE')).toBe(false);
    // 终态：已生效/已放弃不可再推进
    for (const action of ['MODIFY', 'RESUBMIT', 'ABANDON', 'APPROVE'] as const) {
      expect(canPerformCourseUpdateAction('EFFECTIVE', action)).toBe(false);
      expect(canPerformCourseUpdateAction('ABANDONED', action)).toBe(false);
    }
  });
});
