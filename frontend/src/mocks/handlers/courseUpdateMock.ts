// DD-08 课程更新建议与审批（prototype-plan.md §6.1 DD-08、§6.2「审批/采纳生效」内存状态流转）。
// 状态机（plan.md#2.3，与 courseUpdateClient.canPerformCourseUpdateAction 一致）：
//   待审批 PENDING→已生效 EFFECTIVE（审批通过）/已驳回 REJECTED（驳回）；已驳回→待审批（修改后重提）/已放弃 ABANDONED；
//   仅待审批可审批、仅已驳回可重提或放弃；已生效/已放弃为终态。
// 角色校验（STATE-03/AC-32）：提交/修改/重提/放弃仅 TEACHER，审批仅 PROGRAM_DIRECTOR，越权 403。
// 乐观并发（plan.md#2.7）：version 每次流转递增，版本失配/状态非法 → 409 显式可辨（plan.md#2.7/3.6），不吞错。
// 审批生效（AC-32/AC-33/AC-34）：通过后经 applyEffectiveChange 应用正式变更（新增 isNew 标记），
//   未审批/驳回保留原正式课程；审批留痕（AC-33）reviewedBy/reviewedAt/reviewComment 显式可追溯。
// 演示数据覆盖状态机全枚举（STATE-28）：可编辑草稿/待审批（PENDING）、已驳回、已生效、已放弃。
import type {
  CourseUpdateItemRequest,
  CourseUpdateStatus,
  CourseUpdateSuggestionView,
} from '../../services/courseUpdateClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { DEMO_ACCOUNTS, currentRoles, errorResult, jsonResult, requireRoles } from '../mockApi';
import { MockApplyError, applyEffectiveChange } from './curriculumMock';

const STATUS_VALUES: readonly CourseUpdateStatus[] = ['PENDING', 'EFFECTIVE', 'REJECTED', 'ABANDONED'];
const TARGET_TYPES = ['CURRICULUM', 'COURSE', 'COURSE_MODULE', 'SKILL_KNOWLEDGE_POINT'] as const;

let suggestions: CourseUpdateSuggestionView[] = [];
let idSeq = 20;

function nextId(): string {
  idSeq += 1;
  return String(idSeq);
}

function nowIso(): string {
  return new Date().toISOString().slice(0, 19);
}

/** 操作人标识（DD-01 演示账号 → demo-{username}，与 authMock /auth/me userId 口径一致） */
function currentDemoUser(req: MockRequest): string {
  const roles = currentRoles(req);
  const account = DEMO_ACCOUNTS.find((item) => roles.includes(item.role));
  return account === undefined ? 'demo-unknown' : `demo-${account.username}`;
}

function seedSuggestions(): CourseUpdateSuggestionView[] {
  return [
    {
      // 可编辑草稿/待审批（PENDING：教师可修改未生效稿）
      id: '12',
      suggestionCode: 'CUS-12',
      status: 'PENDING',
      createdBy: 'demo-teacher',
      version: 1,
      reviewComment: null,
      reviewedBy: null,
      reviewedAt: null,
      items: [
        {
          id: '41',
          changeType: 'INSERT',
          targetType: 'COURSE_MODULE',
          targetId: null,
          changePayload: { courseId: '1', moduleName: '测试设计进阶', sortNo: 3 },
        },
      ],
      createdAt: '2026-12-05T09:00:00',
      updatedAt: '2026-12-05T09:00:00',
    },
    {
      // 待审批（PENDING：修改既有课程，审批通过前原正式课程不变）
      id: '13',
      suggestionCode: 'CUS-13',
      status: 'PENDING',
      createdBy: 'demo-teacher',
      version: 1,
      reviewComment: null,
      reviewedBy: null,
      reviewedAt: null,
      items: [{ id: '42', changeType: 'UPDATE', targetType: 'COURSE', targetId: '1', changePayload: { credit: '4' } }],
      createdAt: '2026-12-05T10:00:00',
      updatedAt: '2026-12-05T10:00:00',
    },
    {
      // 已驳回（REJECTED：原正式课程保持不变，教师可修改重提或放弃，AC-33）
      id: '14',
      suggestionCode: 'CUS-14',
      status: 'REJECTED',
      createdBy: 'demo-teacher',
      version: 2,
      reviewComment: '能力目标描述不完整，请补充后重新提交',
      reviewedBy: 'demo-director',
      reviewedAt: '2026-12-05T11:30:00',
      items: [
        {
          id: '43',
          changeType: 'UPDATE',
          targetType: 'SKILL_KNOWLEDGE_POINT',
          targetId: '32',
          changePayload: { abilityGoal: '能分析测试覆盖率并提出改进建议（修订）' },
        },
      ],
      createdAt: '2026-12-04T15:00:00',
      updatedAt: '2026-12-05T11:30:00',
    },
    {
      // 已通过生效（EFFECTIVE：新增技能知识点已应用为正式内容，isNew 新增标记，AC-34）
      id: '15',
      suggestionCode: 'CUS-15',
      status: 'EFFECTIVE',
      createdBy: 'demo-teacher',
      version: 2,
      reviewComment: '同意新增接口测试知识点',
      reviewedBy: 'demo-director',
      reviewedAt: '2026-12-05T14:00:00',
      items: [
        {
          id: '44',
          changeType: 'INSERT',
          targetType: 'SKILL_KNOWLEDGE_POINT',
          targetId: null,
          changePayload: {
            moduleId: '21',
            skillPointCode: 'SKP-API-001',
            name: '接口测试用例设计',
            abilityGoal: '能设计接口测试用例',
            tagIds: ['9003'],
          },
        },
      ],
      createdAt: '2026-12-04T09:00:00',
      updatedAt: '2026-12-05T14:00:00',
    },
    {
      // 已放弃（ABANDONED：驳回后放弃，原正式课程保持不变；曾驳回留痕可追溯）
      id: '16',
      suggestionCode: 'CUS-16',
      status: 'ABANDONED',
      createdBy: 'demo-teacher',
      version: 3,
      reviewComment: '学时调整依据不足，请补充行业对标数据',
      reviewedBy: 'demo-director',
      reviewedAt: '2026-12-03T16:00:00',
      items: [{ id: '45', changeType: 'UPDATE', targetType: 'COURSE', targetId: '2', changePayload: { hours: 36 } }],
      createdAt: '2026-12-02T09:00:00',
      updatedAt: '2026-12-04T09:00:00',
    },
  ];
}

export function resetCourseUpdateMockState(): void {
  suggestions = seedSuggestions();
  idSeq = 20;
}
resetCourseUpdateMockState();

// —— 变更项校验（不合法结构显式 422，不静默受理）——

function invalidItems(message: string): MockResult {
  return errorResult(422, 'UNPROCESSABLE', `${message}；请修正变更项后重新提交`);
}

function toItems(value: unknown): CourseUpdateItemRequest[] {
  if (!Array.isArray(value) || value.length === 0) throw new Error('变更项必须是非空数组');
  return value.map((entry) => {
    const record = (entry ?? {}) as Record<string, unknown>;
    const changeType = record.changeType;
    const targetType = record.targetType;
    if (changeType !== 'INSERT' && changeType !== 'UPDATE') throw new Error('变更项 changeType 词表外取值（INSERT/UPDATE）');
    if (!TARGET_TYPES.includes(record.targetType as (typeof TARGET_TYPES)[number])) {
      throw new Error('变更项 targetType 词表外取值（课程体系/课程/课程模块/技能知识点）');
    }
    const changePayload = record.changePayload;
    if (typeof changePayload !== 'object' || changePayload === null || Array.isArray(changePayload)) {
      throw new Error('变更项 changePayload 必须是对象');
    }
    const targetId = record.targetId == null ? null : String(record.targetId);
    if (changeType === 'UPDATE' && (targetId === null || targetId === '')) {
      throw new Error('修改变更项必须携带目标 ID（targetId）');
    }
    return {
      changeType,
      targetType: targetType as CourseUpdateItemRequest['targetType'],
      targetId: changeType === 'INSERT' ? null : targetId,
      changePayload: changePayload as Record<string, unknown>,
    };
  });
}

function withItems(view: CourseUpdateSuggestionView, items: CourseUpdateItemRequest[]): CourseUpdateSuggestionView {
  return {
    ...view,
    items: items.map((item) => ({
      id: nextId(),
      changeType: item.changeType,
      targetType: item.targetType,
      targetId: item.targetId ?? null,
      changePayload: item.changePayload,
    })),
  };
}

/** 维护链路受理（curriculumMock 调用）：创建即提交→待审批 PENDING（AC-27/AC-32 未生效语义） */
export function createCourseUpdateSuggestion(req: MockRequest, items: CourseUpdateItemRequest[]): CourseUpdateSuggestionView {
  const id = nextId();
  const created = withItems(
    {
      id,
      suggestionCode: `CUS-${id}`,
      status: 'PENDING',
      createdBy: currentDemoUser(req),
      version: 1,
      reviewComment: null,
      reviewedBy: null,
      reviewedAt: null,
      items: [],
      createdAt: nowIso(),
      updatedAt: nowIso(),
    },
    items,
  );
  suggestions.unshift(created);
  return created;
}

// —— 路由 handler（pattern 不含 /api 前缀，与 courseUpdateClient path 一致）——

function bodyOf(req: MockRequest): Record<string, unknown> {
  return (req.body ?? {}) as Record<string, unknown>;
}

function notFound(id: string): MockResult {
  return errorResult(404, 'NOT_FOUND', `课程更新建议不存在：${id}`);
}

function conflict(message: string): MockResult {
  return errorResult(409, 'CONFLICT', message);
}

/** 版本令牌（乐观锁，plan.md#2.7）：缺失 422、失配 409 显式防覆盖 */
function versionMismatch(req: MockRequest, view: CourseUpdateSuggestionView): MockResult | null {
  const version = bodyOf(req).version;
  if (typeof version !== 'number') {
    return errorResult(422, 'UNPROCESSABLE', '请求必须携带乐观锁版本（version）；请刷新后基于最新内容重试');
  }
  if (version !== view.version) {
    return conflict(`版本令牌不匹配（当前 version=${view.version}），未保存以防覆盖并发变更；请刷新后重试`);
  }
  return null;
}

function listHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['TEACHER', 'PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const status = req.query.get('status');
  if (status !== null && !STATUS_VALUES.includes(status as CourseUpdateStatus)) {
    return errorResult(422, 'UNPROCESSABLE', `状态筛选词表外取值（待审批/已生效/已驳回/已放弃）：${status}`);
  }
  return jsonResult(
    status === null ? suggestions : suggestions.filter((item) => item.status === (status as CourseUpdateStatus)),
  );
}

function getHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['TEACHER', 'PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const view = suggestions.find((item) => item.id === params.id);
  return view === undefined ? notFound(params.id ?? '') : jsonResult(view);
}

// Implements: [AC-32] 教师提交课程更新建议（创建即提交→待审批 PENDING），仅 TEACHER
function createHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['TEACHER']);
  if (denied !== null) return denied;
  let items: CourseUpdateItemRequest[];
  try {
    items = toItems(bodyOf(req).items);
  } catch (error) {
    return invalidItems((error as Error).message);
  }
  return jsonResult(createCourseUpdateSuggestion(req, items));
}

// Implements: [AC-33] 修改可编辑或驳回稿（PENDING/REJECTED 可修改），仅 TEACHER；状态非法/版本失配 409
function updateHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['TEACHER']);
  if (denied !== null) return denied;
  const view = suggestions.find((item) => item.id === params.id);
  if (view === undefined) return notFound(params.id ?? '');
  if (view.status !== 'PENDING' && view.status !== 'REJECTED') {
    return conflict(`当前状态（${view.status}）不可修改：仅待审批/已驳回可修改`);
  }
  const mismatch = versionMismatch(req, view);
  if (mismatch !== null) return mismatch;
  let items: CourseUpdateItemRequest[];
  try {
    items = toItems(bodyOf(req).items);
  } catch (error) {
    return invalidItems((error as Error).message);
  }
  const updated: CourseUpdateSuggestionView = {
    ...withItems(view, items),
    version: view.version + 1,
    updatedAt: nowIso(),
  };
  suggestions.splice(suggestions.indexOf(view), 1, updated);
  return jsonResult(updated);
}

function transition(
  req: MockRequest,
  params: Record<string, string>,
  action: 'RESUBMIT' | 'ABANDON',
): MockResult {
  const denied = requireRoles(req, ['TEACHER']);
  if (denied !== null) return denied;
  const view = suggestions.find((item) => item.id === params.id);
  if (view === undefined) return notFound(params.id ?? '');
  if (view.status !== 'REJECTED') {
    return conflict(
      action === 'RESUBMIT'
        ? `当前状态（${view.status}）不可重新提交：仅已驳回可修改后重新提交`
        : `当前状态（${view.status}）不可放弃：仅已驳回可放弃`,
    );
  }
  const mismatch = versionMismatch(req, view);
  if (mismatch !== null) return mismatch;
  const updated: CourseUpdateSuggestionView = {
    ...view,
    status: action === 'RESUBMIT' ? 'PENDING' : 'ABANDONED',
    version: view.version + 1,
    updatedAt: nowIso(),
  };
  suggestions.splice(suggestions.indexOf(view), 1, updated);
  return jsonResult(updated);
}

function resubmitHandler(req: MockRequest, params: Record<string, string>): MockResult {
  return transition(req, params, 'RESUBMIT');
}

function abandonHandler(req: MockRequest, params: Record<string, string>): MockResult {
  return transition(req, params, 'ABANDON');
}

// Implements: [AC-32] [AC-33] 专业负责人最终审批：仅 PROGRAM_DIRECTOR、仅待审批可审批；
//   通过→已生效（单事务应用正式变更，失败整体不生效）/驳回→已驳回留痕（原正式课程保持不变）
function approvalHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const view = suggestions.find((item) => item.id === params.id);
  if (view === undefined) return notFound(params.id ?? '');
  if (view.status !== 'PENDING') return conflict(`当前状态（${view.status}）不可审批：仅待审批可最终审批`);
  const mismatch = versionMismatch(req, view);
  if (mismatch !== null) return mismatch;
  const body = bodyOf(req);
  const decision = body.decision;
  if (decision !== '通过' && decision !== '驳回') {
    return errorResult(422, 'UNPROCESSABLE', `审批决定词表外取值（通过/驳回）：${String(decision)}；请修正后重新提交`);
  }
  if (decision === '通过') {
    try {
      applyEffectiveChange(view.items.map((item) => ({
        changeType: item.changeType,
        targetType: item.targetType,
        targetId: item.targetId,
        changePayload: item.changePayload,
      })));
    } catch (error) {
      if (error instanceof MockApplyError) {
        return errorResult(error.status, error.status === 409 ? 'CONFLICT' : 'UNPROCESSABLE', `${error.message}；审批未生效，原正式内容保持不变`);
      }
      throw error;
    }
  }
  const comment = typeof body.comment === 'string' ? body.comment.trim() : null;
  const updated: CourseUpdateSuggestionView = {
    ...view,
    status: decision === '通过' ? 'EFFECTIVE' : 'REJECTED',
    version: view.version + 1,
    reviewComment: comment === '' ? null : comment,
    reviewedBy: currentDemoUser(req),
    reviewedAt: nowIso(),
    updatedAt: nowIso(),
  };
  suggestions.splice(suggestions.indexOf(view), 1, updated);
  return jsonResult(updated);
}

export const courseUpdateMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'course-updates', handler: listHandler },
  { method: 'POST', pattern: 'course-updates', handler: createHandler },
  { method: 'GET', pattern: 'course-updates/:id', handler: getHandler },
  { method: 'PUT', pattern: 'course-updates/:id', handler: updateHandler },
  { method: 'POST', pattern: 'course-updates/:id/submission', handler: resubmitHandler },
  { method: 'POST', pattern: 'course-updates/:id/abandonment', handler: abandonHandler },
  { method: 'POST', pattern: 'course-updates/:id/approval', handler: approvalHandler },
];
