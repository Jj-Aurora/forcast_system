// Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程 Client（tasks.md T216/T217）
// 后端路由：course-service CurriculumController/KnowledgePointController 实际 @RequestMapping + plan.md#3.3
// （/curricula、/curricula/{id}/courses、/courses/{id}、/courses/{id}/modules、/courses/{id}/knowledge-points、
//   /knowledge-points/{id}，经网关 /api）。
// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改直接落正式实体并即时生效（AC-27），
//   返回实体视图（CurriculumView/CourseView/CourseModuleView/KnowledgePointView），
//   不再生成课程更新建议（维护→建议→审批链路裁撤）。
// 标签存在性校验触发点（用户裁决 2026-12-04 选项 B，REQ-22）：关联标签 tagIds 经数据服务存在性校验，
//   不存在/已停用 → 422 点名无效 ID、标签服务不可用 → 503 显式报错，不静默保存（plan.md#1.5 失败显式）。
// 版本令牌参数（String 内容指纹）：修改课程/知识点必填 version，不匹配 → 409 显式防覆盖（plan.md#3.3/2.7）。
// 类型契约唯一事实来源：contracts/knowledge-point.sample.json（KnowledgePointView）。
import { request } from './httpClient';

// —— 课程体系 DTO（plan.md#3.5；ID/时间戳 String 序列化）——

/** 课程体系（spec.md 术语表：按专业名称、学年、版本号、备注管理的一组课程） */
export interface CurriculumView {
  id: string;
  majorName: string;
  academicYear: string;
  versionNo: string;
  /** 备注（后端新建留空时为 null，如实编码可空） */
  remark: string | null;
  createdAt: string;
  /** 最近更新时间（后端 formatTime 可返回 null，如实编码可空） */
  updatedAt: string | null;
}

/** 课程体系新建请求（plan.md#3.3 POST /curricula：专业、学年、版本等；REQ-21 必填） */
export interface CurriculumSaveRequest {
  majorName: string;
  academicYear: string;
  versionNo: string;
  remark: string;
}

/** 课程（spec.md 术语表：名称、编码、目录、学期、学分、学时、负责人、目标、大纲） */
export interface CourseView {
  id: string;
  curriculumId: string;
  courseName: string;
  courseCode: string;
  catalog: string;
  semester: string;
  credit: string;
  hours: number;
  ownerUserId: string;
  /** 课程定位与能力目标（与大纲分列不合并） */
  objective: string;
  /** 课程大纲 */
  syllabus: string;
  /** 新增标记（AC-34 采纳/审批生效后保留） */
  isNew: boolean;
  /** 版本令牌（String 内容指纹，修改时回传） */
  version: string;
  createdAt: string;
  updatedAt: string;
}

/** 课程新建请求（plan.md#3.3 POST /curricula/{id}/courses：课程资料） */
export interface CourseSaveRequest {
  courseName: string;
  courseCode: string;
  catalog: string;
  semester: string;
  credit: string;
  hours: number;
  ownerUserId: string;
  objective: string;
  syllabus: string;
}

/** 课程修改请求（保存即生效；带版本令牌防覆盖） */
export interface CourseUpdateRequest extends CourseSaveRequest {
  /** 版本令牌（String 内容指纹，必填；不匹配 → 409 防覆盖） */
  version: string;
}

/** 课程模块（REQ-21 课程内技能知识点分组；保存即生效返回的实体视图） */
export interface CourseModuleView {
  id: string;
  courseId: string;
  moduleName: string;
  sortNo: number;
  /** 新增标记（AC-34） */
  isNew: boolean;
  createdAt: string;
  updatedAt: string;
}

/** 课程模块新建请求（plan.md#3.3 POST /courses/{id}/modules：模块名称、顺序；REQ-21 课程内技能知识点分组） */
export interface CourseModuleSaveRequest {
  moduleName: string;
  sortNo: number;
}

// —— 技能知识点 DTO（REQ-22/AC-28；契约样例 contracts/knowledge-point.sample.json）——

/** 技能知识点视图（spec.md 术语表“技能知识点”；ID/时间戳 String 序列化） */
export interface KnowledgePointView {
  id: string;
  moduleId: string;
  skillPointCode: string;
  /** 知识技能点名称（REQ-22 名称只使用一个字段，不拆分） */
  name: string;
  abilityGoal: string;
  /** 关联标准技能标签 ID（AC-28/INV-06 与知识点为不同对象，仅存 ID 映射可追溯） */
  tagIds: string[];
  /** 新增标记（AC-34 采纳/审批生效后保留） */
  isNew: boolean;
  /** 版本令牌（String 内容指纹，修改时回传） */
  version: string;
  createdAt: string;
  updatedAt: string;
}

/** 技能知识点新建请求（plan.md#3.3：技能点编码、所属模块、单一名称、目标、tagIds） */
export interface KnowledgePointSaveRequest {
  skillPointCode: string;
  moduleId: string;
  /** 知识技能点名称（单一名称字段，不拆分） */
  name: string;
  abilityGoal: string;
  /** 关联标准技能标签 ID（AC-28 两对象分离，仅提交 ID 映射） */
  tagIds: string[];
}

/** 技能知识点修改请求（plan.md#3.3：知识点资料、版本；tagIds 与版本令牌参数独立携带） */
export interface KnowledgePointUpdateRequest {
  name: string;
  abilityGoal: string;
  tagIds: string[];
  /** 版本令牌（String 内容指纹，必填；不匹配 → 409 防覆盖） */
  version: string;
}

function toQuery(params: Record<string, string | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = value;
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

/** 查询已生效课程体系（目标课程体系（学年+版本号）可选筛选，REQ-21/REQ-24 生成参数定位） */
export function listCurricula(academicYear?: string, versionNo?: string): Promise<CurriculumView[]> {
  return request<CurriculumView[]>({ path: 'curricula', query: toQuery({ academicYear, versionNo }) });
}

// Implements: [REQ-21] [AC-27] 新建课程体系保存即生效，直接落正式表（2026-12-11 裁决：课程更新免审批）
export function createCurriculum(input: CurriculumSaveRequest): Promise<CurriculumView> {
  return request<CurriculumView>({ path: 'curricula', method: 'POST', body: input });
}

// Implements: [REQ-21] [AC-52] 删除课程体系（软删除，仅限无课程体系，2026-12-11 用户裁决）：204 无响应体
export function deleteCurriculum(id: string): Promise<void> {
  return request<void>({ path: `curricula/${id}`, method: 'DELETE' });
}

/** 查询课程体系下的课程（plan.md#3.3 GET /curricula/{id}/courses） */
export function listCourses(curriculumId: string): Promise<CourseView[]> {
  return request<CourseView[]>({ path: `curricula/${curriculumId}/courses` });
}

// Implements: [REQ-21] [AC-27] 新建课程（名称、编码、目录、学期、学分、学时、负责人、目标、大纲）保存即生效
export function createCourse(curriculumId: string, input: CourseSaveRequest): Promise<CourseView> {
  return request<CourseView>({ path: `curricula/${curriculumId}/courses`, method: 'POST', body: input });
}

/** 查看课程详情（含未生效内容标记 isNew 与版本令牌） */
export function getCourse(courseId: string): Promise<CourseView> {
  return request<CourseView>({ path: `courses/${courseId}` });
}

// Implements: [REQ-21] [AC-27] 修改课程保存即生效：版本令牌参数必填，不匹配 → 409 显式防覆盖
export function updateCourse(courseId: string, input: CourseUpdateRequest): Promise<CourseView> {
  return request<CourseView>({ path: `courses/${courseId}`, method: 'PUT', body: input });
}

// Implements: [REQ-21] [AC-27] 新建课程内模块（技能知识点分组）保存即生效
export function createCourseModule(courseId: string, input: CourseModuleSaveRequest): Promise<CourseModuleView> {
  return request<CourseModuleView>({ path: `courses/${courseId}/modules`, method: 'POST', body: input });
}

/** 查询课程内模块列表（课程详情「课程模块」区；plan.md#3.3 GET /courses/{id}/modules） */
export function listCourseModules(courseId: string): Promise<CourseModuleView[]> {
  return request<CourseModuleView[]>({ path: `courses/${courseId}/modules` });
}

/** 查询课程下的技能知识点页（AC-28 两对象分离：tagIds 为独立 ID 映射，可追溯） */
export function listKnowledgePoints(courseId: string): Promise<KnowledgePointView[]> {
  return request<KnowledgePointView[]>({ path: `courses/${courseId}/knowledge-points` });
}

// Implements: [REQ-22] [AC-27] 新建技能知识点及标签关联保存即生效；关联标签存在性校验失败显式暴露不静默保存
export function createKnowledgePoint(courseId: string, input: KnowledgePointSaveRequest): Promise<KnowledgePointView> {
  return request<KnowledgePointView>({ path: `courses/${courseId}/knowledge-points`, method: 'POST', body: input });
}

// Implements: [REQ-22] [AC-28] 修改技能知识点及关联：tagIds 映射与知识点资料分离、版本令牌参数独立携带（409 防覆盖）
export function updateKnowledgePoint(knowledgePointId: string, input: KnowledgePointUpdateRequest): Promise<KnowledgePointView> {
  return request<KnowledgePointView>({ path: `knowledge-points/${knowledgePointId}`, method: 'PUT', body: input });
}
