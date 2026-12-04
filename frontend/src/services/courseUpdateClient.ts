// Implements: [REQ-26] [AC-32] [AC-33] [AC-34] 课程更新建议 Client（tasks.md T218/T219）
// 后端路由：course-service CourseUpdateController（GET/POST /course-updates、GET/PUT /course-updates/{id}、
//   POST /{id}/submission、/{id}/abandonment、/{id}/approval）实际 @RequestMapping + plan.md#3.3。
// 状态机（plan.md#2.3）：待审批 PENDING→已生效 EFFECTIVE（审批通过）/已驳回 REJECTED（驳回）；
//   已驳回→待审批（修改后重新提交）/已放弃 ABANDONED（放弃）；仅待审批可审批、仅已驳回可重提或放弃。
// 审批前置语义（AC-32/AC-33/INV-12）：审批通过前正式课程不变，驳回退回教师可修改重提或放弃；
//   状态非法/版本失配 409 显式可辨（plan.md#2.7/3.6），不吞错。
// 类型契约唯一事实来源：contracts/course-update-suggestion-view.sample.json（CourseUpdateSuggestionView）。
import { request } from './httpClient';

// —— 课程更新建议 DTO（plan.md#3.5；ID/时间戳 String 序列化）——

/** 课程更新建议状态（plan.md#2.3：待审批/已生效/已驳回/已放弃） */
export type CourseUpdateStatus = 'PENDING' | 'EFFECTIVE' | 'REJECTED' | 'ABANDONED';

/** 变更项类型（db-design.md#ENTITY-27，与建议范围解绑） */
export type CourseUpdateChangeType = 'INSERT' | 'UPDATE';

/** 变更目标对象（课程体系/课程/课程模块/技能知识点） */
export type CourseUpdateTargetType = 'CURRICULUM' | 'COURSE' | 'COURSE_MODULE' | 'SKILL_KNOWLEDGE_POINT';

/** 审批决定（spec.md#REQ-26 用语：通过/驳回） */
export type CourseUpdateDecision = '通过' | '驳回';

/** 状态机动作（plan.md#2.3：修改/重新提交/放弃/审批） */
export type CourseUpdateAction = 'MODIFY' | 'RESUBMIT' | 'ABANDON' | 'APPROVE';

/** 课程更新变更项（plan.md#3.3 变更项：变更内容与维护链路 payload 同源） */
export interface CourseUpdateItemRequest {
  changeType: CourseUpdateChangeType;
  targetType: CourseUpdateTargetType;
  /** 修改时定位对象；INSERT 时为空 */
  targetId?: string | null;
  changePayload: Record<string, unknown>;
}

/** 课程更新变更项视图 */
export interface CourseUpdateItemView {
  id: string;
  changeType: CourseUpdateChangeType;
  targetType: CourseUpdateTargetType;
  targetId: string | null;
  changePayload: Record<string, unknown>;
}

/** 课程更新建议视图（含变更项；契约样例 contracts/course-update-suggestion-view.sample.json） */
export interface CourseUpdateSuggestionView {
  id: string;
  suggestionCode: string;
  status: CourseUpdateStatus;
  createdBy: string;
  /** 乐观锁版本（plan.md#2.7 防丢失更新） */
  version: number;
  /** 审批留痕（AC-33） */
  reviewComment: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  items: CourseUpdateItemView[];
  createdAt: string;
  updatedAt: string;
}

/** 提交请求（plan.md#3.3 POST /course-updates：变更项；创建即提交→待审批） */
export interface CourseUpdateSaveRequest {
  items: CourseUpdateItemRequest[];
}

/** 修改可编辑或驳回稿请求（plan.md#3.3 PUT /course-updates/{id}：变更项、版本） */
export interface CourseUpdateEditRequest extends CourseUpdateSaveRequest {
  /** 乐观锁版本（失配 → 409 防覆盖） */
  version: number;
}

/** 重新提交/放弃请求（plan.md#3.3 submission、abandonment：版本） */
export interface CourseUpdateActionRequest {
  version: number;
}

/** 审批请求（plan.md#3.3 approval：decision、comment、version；decision 提交前经词表转换） */
export interface CourseUpdateApprovalRequest {
  decision: string;
  comment?: string | null;
  /** 乐观锁版本（失配 → 409 防覆盖） */
  version: number;
}

/** 审批决定词表转换：取值 → 通过/驳回（spec.md#REQ-26）；词表外显式抛错 */
export function toCourseUpdateDecision(value: string): CourseUpdateDecision {
  if (value === '通过' || value === '驳回') return value;
  throw new Error(`审批决定词表外取值（spec.md#REQ-26：通过/驳回）：${value}`);
}

/** 状态机前置语义（plan.md#2.3）：待审批→审批/修改；已驳回→修改/重提/放弃；已生效/已放弃为终态 */
export function canPerformCourseUpdateAction(status: CourseUpdateStatus, action: CourseUpdateAction): boolean {
  if (status === 'EFFECTIVE' || status === 'ABANDONED') return false;
  if (action === 'APPROVE') return status === 'PENDING';
  if (action === 'RESUBMIT' || action === 'ABANDON') return status === 'REJECTED';
  return status === 'PENDING' || status === 'REJECTED';
}

function toQuery(params: Record<string, string | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = value;
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

/** 查询课程更新建议（状态可筛选，REQ-26） */
export function listCourseUpdates(status?: CourseUpdateStatus): Promise<CourseUpdateSuggestionView[]> {
  return request<CourseUpdateSuggestionView[]>({ path: 'course-updates', query: toQuery({ status }) });
}

// Implements: [REQ-26] [AC-32] 教师提交课程更新建议（创建即提交→待审批 PENDING，审批通过前正式课程不变）
export function createCourseUpdate(input: CourseUpdateSaveRequest): Promise<CourseUpdateSuggestionView> {
  return request<CourseUpdateSuggestionView>({ path: 'course-updates', method: 'POST', body: input });
}

/** 查看课程更新建议详情（含变更项与审批留痕，AC-33） */
export function getCourseUpdate(suggestionId: string): Promise<CourseUpdateSuggestionView> {
  return request<CourseUpdateSuggestionView>({ path: `course-updates/${suggestionId}` });
}

// Implements: [REQ-26] [AC-33] 修改可编辑或驳回稿（变更项、版本；版本失配 409 显式防覆盖）
export function updateCourseUpdate(suggestionId: string, input: CourseUpdateEditRequest): Promise<CourseUpdateSuggestionView> {
  return request<CourseUpdateSuggestionView>({ path: `course-updates/${suggestionId}`, method: 'PUT', body: input });
}

// Implements: [REQ-26] [AC-33] 驳回后重新提交（REJECTED→PENDING，携带版本令牌）
export function resubmitCourseUpdate(suggestionId: string, version: number): Promise<CourseUpdateSuggestionView> {
  return request<CourseUpdateSuggestionView>({
    path: `course-updates/${suggestionId}/submission`,
    method: 'POST',
    body: { version } satisfies CourseUpdateActionRequest,
  });
}

// Implements: [REQ-26] [AC-33] 放弃已驳回建议（REJECTED→ABANDONED，携带版本令牌）
export function abandonCourseUpdate(suggestionId: string, version: number): Promise<CourseUpdateSuggestionView> {
  return request<CourseUpdateSuggestionView>({
    path: `course-updates/${suggestionId}/abandonment`,
    method: 'POST',
    body: { version } satisfies CourseUpdateActionRequest,
  });
}

// Implements: [REQ-26] [AC-32] [AC-33] 专业负责人最终审批（decision=通过/驳回、comment、version）：
//   通过→已生效 EFFECTIVE（单事务应用正式变更）/驳回→已驳回 REJECTED 退回教师；决定经词表转换，词表外显式抛错
export function approveCourseUpdate(suggestionId: string, input: CourseUpdateApprovalRequest): Promise<CourseUpdateSuggestionView> {
  return request<CourseUpdateSuggestionView>({
    path: `course-updates/${suggestionId}/approval`,
    method: 'POST',
    body: {
      decision: toCourseUpdateDecision(input.decision),
      comment: input.comment ?? null,
      version: input.version,
    },
  });
}
