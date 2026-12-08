// DD-08 课程体系/课程/课程模块/技能知识点与维护→建议→审批链路（prototype-plan.md §6.1 DD-08、§6.2「审批/采纳生效」内存状态流转）。
// 维护链路语义（curriculumClient.ts 附注、AC-27/AC-32）：新建/修改返回课程更新建议受理结果（status=PENDING 待审批），
//   未生效内容不落正式实体；专业负责人审批通过后由 applyEffectiveChange 应用正式变更（isNew 新增标记，AC-34）。
// 关联标签存在性校验（AC-28，用户裁决 2026-12-04 选项 B）：tagIds 必须存在且启用，不存在/已停用 → 422 点名无效 ID，不静默保存。
// 版本令牌（String 内容指纹）：修改课程/知识点必填 version，不匹配 → 409 显式防覆盖（plan.md#2.7/3.3）。
// 角色校验（STATE-03）：课程维护类仅 TEACHER，越权 403。数据全虚构（DD-08），内存态刷新即重置（PD-05）。
import type { CourseUpdateItemRequest, CourseUpdateSuggestionView } from '../../services/courseUpdateClient';
import type {
  CourseUpdateSuggestionReceipt,
  CourseView,
  CurriculumView,
  KnowledgePointView,
} from '../../services/curriculumClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { errorResult, jsonResult, requireRoles } from '../mockApi';
import { createCourseUpdateSuggestion } from './courseUpdateMock';

// —— 应用审批生效变更（§6.2「审批/采纳生效」内存状态流转；供 courseUpdateMock 审批通过时调用）——

/** 审批应用失败（显式可辨：409 变更目标不存在 / 422 变更内容不完整），由调用方转 errorResult */
export class MockApplyError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'MockApplyError';
    this.status = status;
  }
}

// —— DD-08 内存态（全虚构，刷新即重置）——

interface CourseModuleEntity {
  id: string;
  courseId: string;
  moduleName: string;
  sortNo: number;
}

/** 标签存在性登记（AC-28 关联标签校验口径：存在且启用） */
interface TagRegistryEntry {
  id: string;
  tagName: string;
  status: 'ACTIVE' | 'DISABLED';
}

let curricula: CurriculumView[] = [];
let courses: CourseView[] = [];
let modules: CourseModuleEntity[] = [];
let knowledgePoints: KnowledgePointView[] = [];
let tags: TagRegistryEntry[] = [];
let idSeq = 50;
let fingerprintSeq = 0x1000;

function nextId(): string {
  idSeq += 1;
  return String(idSeq);
}

/** 版本令牌（String 内容指纹，plan.md#2.7）：递增指纹，修改即更新 */
function nextFingerprint(): string {
  fingerprintSeq += 1;
  return fingerprintSeq.toString(16).padStart(16, '0');
}

function nowIso(): string {
  return new Date().toISOString().slice(0, 19);
}

function seedCurricula(): CurriculumView[] {
  return [
    {
      id: '1',
      majorName: '软件工程',
      academicYear: '2026-2027',
      versionNo: 'V1.0',
      remark: '2026 级软件工程专业培养方案',
      createdAt: '2026-12-01T09:00:00',
      updatedAt: '2026-12-01T09:00:00',
    },
  ];
}

function seedCourses(): CourseView[] {
  return [
    {
      id: '1',
      curriculumId: '1',
      courseName: '单元测试设计',
      courseCode: 'SE-301',
      catalog: '专业核心',
      semester: '2026-2027-1',
      credit: '3',
      hours: 48,
      ownerUserId: 'demo-teacher',
      objective: '能设计并执行单元测试用例',
      syllabus: '测试用例设计、断言与覆盖率',
      isNew: false,
      version: '0123456789abcd00',
      createdAt: '2026-12-01T09:10:00',
      updatedAt: '2026-12-01T09:10:00',
    },
    {
      // isNew 新增标记（AC-34 审批生效后保留）：来自已生效建议 CUS-15
      id: '2',
      curriculumId: '1',
      courseName: '接口测试实践',
      courseCode: 'SE-302',
      catalog: '专业选修',
      semester: '2026-2027-2',
      credit: '2',
      hours: 32,
      ownerUserId: 'demo-teacher',
      objective: '能设计并执行接口测试',
      syllabus: '接口用例设计、断言与测试数据构造',
      isNew: true,
      version: '0123456789abcd01',
      createdAt: '2026-12-05T14:00:00',
      updatedAt: '2026-12-05T14:00:00',
    },
  ];
}

function seedModules(): CourseModuleEntity[] {
  return [
    { id: '12', courseId: '1', moduleName: '测试设计基础', sortNo: 1 },
    { id: '13', courseId: '1', moduleName: '覆盖率与质量', sortNo: 2 },
    { id: '21', courseId: '2', moduleName: '接口测试基础', sortNo: 1 },
  ];
}

function seedKnowledgePoints(): KnowledgePointView[] {
  return [
    // 契约样例同源（contracts/knowledge-point.sample.json）
    {
      id: '31',
      moduleId: '12',
      skillPointCode: 'SKP-TDD-001',
      name: '单元测试用例设计',
      abilityGoal: '能设计并执行单元测试用例',
      tagIds: ['9001', '9002'],
      isNew: false,
      version: '0123456789abcdef',
      createdAt: '2026-12-04T10:00:00',
      updatedAt: '2026-12-04T10:00:00',
    },
    {
      id: '32',
      moduleId: '13',
      skillPointCode: 'SKP-TDD-002',
      name: '测试覆盖率分析',
      abilityGoal: '能分析测试覆盖率并提出改进建议',
      tagIds: ['9002'],
      isNew: false,
      version: '0123456789abcde0',
      createdAt: '2026-12-04T10:05:00',
      updatedAt: '2026-12-04T10:05:00',
    },
    {
      // 「关联标签不存在」样例（AC-28 显式提示）：9999 不在标签登记中
      id: '33',
      moduleId: '12',
      skillPointCode: 'SKP-TDD-003',
      name: '测试用例评审',
      abilityGoal: '能评审测试用例质量',
      tagIds: ['9001', '9999'],
      isNew: false,
      version: '0123456789abcde1',
      createdAt: '2026-12-04T10:10:00',
      updatedAt: '2026-12-04T10:10:00',
    },
    {
      // isNew 新增标记（AC-34 审批生效后保留）：来自已生效建议 CUS-15
      id: '34',
      moduleId: '21',
      skillPointCode: 'SKP-API-001',
      name: '接口测试用例设计',
      abilityGoal: '能设计接口测试用例',
      tagIds: ['9003'],
      isNew: true,
      version: '0123456789abcde2',
      createdAt: '2026-12-05T14:00:00',
      updatedAt: '2026-12-05T14:00:00',
    },
  ];
}

function seedTags(): TagRegistryEntry[] {
  return [
    { id: '9001', tagName: '单元测试', status: 'ACTIVE' },
    { id: '9002', tagName: '测试覆盖率', status: 'ACTIVE' },
    { id: '9003', tagName: '接口测试', status: 'ACTIVE' },
    { id: '9005', tagName: '敏捷开发', status: 'DISABLED' },
  ];
}

export function resetCurriculumMockState(): void {
  curricula = seedCurricula();
  courses = seedCourses();
  modules = seedModules();
  knowledgePoints = seedKnowledgePoints();
  tags = seedTags();
  idSeq = 50;
  fingerprintSeq = 0x1000;
}
resetCurriculumMockState();

// —— 变更内容校验（AC-27 不完整不保存；INSERT 全量必填、UPDATE 增量合并）——

const COURSE_TEXT_FIELDS = [
  'courseName',
  'courseCode',
  'catalog',
  'semester',
  'credit',
  'ownerUserId',
  'objective',
  'syllabus',
] as const;

type CourseContent = Pick<
  CourseView,
  'courseName' | 'courseCode' | 'catalog' | 'semester' | 'credit' | 'hours' | 'ownerUserId' | 'objective' | 'syllabus'
>;

function incompleteError(missing: string[]): MockApplyError {
  return new MockApplyError(422, `必填信息不完整（${missing.join('、')}），不得静默保存为正式内容（AC-27）`);
}

function textContent(payload: Record<string, unknown>, keys: readonly string[], partial: boolean): Record<string, string> {
  const out: Record<string, string> = {};
  const missing: string[] = [];
  for (const key of keys) {
    const value = payload[key];
    if (value === undefined) {
      if (!partial) missing.push(key);
      continue;
    }
    if (typeof value !== 'string' || value.trim() === '') {
      throw new MockApplyError(422, `变更内容字段不正确（${key} 应为非空字符串）`);
    }
    out[key] = value.trim();
  }
  if (missing.length > 0) throw incompleteError(missing);
  return out;
}

function curriculumContent(payload: Record<string, unknown>, partial: boolean): Record<string, string> {
  const out = textContent(payload, ['majorName', 'academicYear', 'versionNo'], partial);
  const remark = payload.remark;
  if (remark === undefined) {
    if (!partial) out.remark = '';
  } else if (typeof remark !== 'string') {
    throw new MockApplyError(422, '变更内容字段不正确（remark 应为字符串）');
  } else {
    out.remark = remark.trim();
  }
  return out;
}

function courseContent(payload: Record<string, unknown>, partial: boolean): Partial<CourseContent> {
  const out = textContent(payload, COURSE_TEXT_FIELDS, partial) as Partial<CourseContent>;
  const hours = payload.hours;
  if (hours === undefined) {
    if (!partial) throw incompleteError(['hours']);
  } else if (typeof hours !== 'number' || !Number.isInteger(hours) || hours < 1) {
    throw new MockApplyError(422, '变更内容字段不正确（hours 应为不小于 1 的整数）');
  } else {
    out.hours = hours;
  }
  return out;
}

function moduleContent(payload: Record<string, unknown>, partial: boolean): { moduleName?: string; sortNo?: number } {
  const name = textContent(payload, ['moduleName'], partial).moduleName;
  const sortNo = payload.sortNo;
  if (sortNo === undefined) {
    if (!partial) throw incompleteError(['sortNo']);
  } else if (typeof sortNo !== 'number' || !Number.isInteger(sortNo) || sortNo < 1) {
    throw new MockApplyError(422, '变更内容字段不正确（sortNo 应为不小于 1 的整数）');
  }
  return { moduleName: name, sortNo: typeof sortNo === 'number' ? sortNo : undefined };
}

/** tagIds 与知识点资料分离（AC-28）：缺省视为未携带（UPDATE 不改关联），形状非法显式 422 */
function tagIdsFrom(payload: Record<string, unknown>): { present: boolean; tagIds: string[] } {
  const value = payload.tagIds;
  if (value === undefined) return { present: false, tagIds: [] };
  if (!Array.isArray(value) || !value.every((entry) => typeof entry === 'string')) {
    throw new MockApplyError(422, '变更内容字段不正确（tagIds 应为字符串数组）');
  }
  return { present: true, tagIds: value as string[] };
}

function assertTagsExist(tagIds: string[]): void {
  const invalid = tagIds.filter((id) => !tags.some((tag) => tag.id === id && tag.status === 'ACTIVE'));
  if (invalid.length > 0) {
    throw new MockApplyError(422, `关联技能标签不存在或不可用：${invalid.join('、')}`);
  }
}

// —— 审批生效应用（AC-32 通过即生效；INSERT 带 isNew 新增标记，AC-34）——

function missingTarget(targetType: string, targetId: string | null): MockApplyError {
  return new MockApplyError(409, `变更目标不存在或不可定位（${targetType} ${targetId ?? '—'}），审批未生效`);
}

function applyItem(item: CourseUpdateItemRequest): void {
  const payload = (item.changePayload ?? {}) as Record<string, unknown>;
  const insert = item.changeType === 'INSERT';
  if (item.targetType === 'CURRICULUM') {
    const content = curriculumContent(payload, !insert);
    if (insert) {
      curricula.push({
        id: nextId(),
        majorName: content.majorName ?? '',
        academicYear: content.academicYear ?? '',
        versionNo: content.versionNo ?? '',
        remark: content.remark ?? '',
        createdAt: nowIso(),
        updatedAt: nowIso(),
      });
      return;
    }
    const target = curricula.find((entry) => entry.id === item.targetId);
    if (target === undefined) throw missingTarget(item.targetType, item.targetId ?? null);
    Object.assign(target, content, { updatedAt: nowIso() });
    return;
  }
  if (item.targetType === 'COURSE') {
    const content = courseContent(payload, !insert);
    if (insert) {
      const curriculumId = typeof payload.curriculumId === 'string' ? payload.curriculumId.trim() : '';
      if (!curricula.some((entry) => entry.id === curriculumId)) throw missingTarget('CURRICULUM', curriculumId || null);
      const full = content as CourseContent;
      courses.push({
        id: nextId(),
        curriculumId,
        courseName: full.courseName,
        courseCode: full.courseCode,
        catalog: full.catalog,
        semester: full.semester,
        credit: full.credit,
        hours: full.hours,
        ownerUserId: full.ownerUserId,
        objective: full.objective,
        syllabus: full.syllabus,
        isNew: true,
        version: nextFingerprint(),
        createdAt: nowIso(),
        updatedAt: nowIso(),
      });
      return;
    }
    const target = courses.find((entry) => entry.id === item.targetId);
    if (target === undefined) throw missingTarget(item.targetType, item.targetId ?? null);
    Object.assign(target, content, { version: nextFingerprint(), updatedAt: nowIso() });
    return;
  }
  if (item.targetType === 'COURSE_MODULE') {
    const content = moduleContent(payload, !insert);
    if (insert) {
      const courseId = typeof payload.courseId === 'string' ? payload.courseId.trim() : '';
      if (!courses.some((entry) => entry.id === courseId)) throw missingTarget('COURSE', courseId || null);
      modules.push({ id: nextId(), courseId, moduleName: content.moduleName ?? '', sortNo: content.sortNo ?? 1 });
      return;
    }
    const target = modules.find((entry) => entry.id === item.targetId);
    if (target === undefined) throw missingTarget(item.targetType, item.targetId ?? null);
    if (content.moduleName !== undefined) target.moduleName = content.moduleName;
    if (content.sortNo !== undefined) target.sortNo = content.sortNo;
    return;
  }
  // SKILL_KNOWLEDGE_POINT（tagIds 与资料分离，AC-28）
  const { present, tagIds } = tagIdsFrom(payload);
  if (insert) {
    const text = textContent(payload, ['skillPointCode', 'moduleId', 'name', 'abilityGoal'], false);
    const moduleId = text.moduleId ?? '';
    if (!modules.some((entry) => entry.id === moduleId)) throw missingTarget('COURSE_MODULE', moduleId || null);
    assertTagsExist(tagIds);
    knowledgePoints.push({
      id: nextId(),
      moduleId,
      skillPointCode: text.skillPointCode ?? '',
      name: text.name ?? '',
      abilityGoal: text.abilityGoal ?? '',
      tagIds,
      isNew: true,
      version: nextFingerprint(),
      createdAt: nowIso(),
      updatedAt: nowIso(),
    });
    return;
  }
  const target = knowledgePoints.find((entry) => entry.id === item.targetId);
  if (target === undefined) throw missingTarget(item.targetType, item.targetId ?? null);
  const text = textContent(payload, ['name', 'abilityGoal'], true);
  if (present) assertTagsExist(tagIds);
  Object.assign(target, {
    ...(text.name === undefined ? {} : { name: text.name }),
    ...(text.abilityGoal === undefined ? {} : { abilityGoal: text.abilityGoal }),
    ...(present ? { tagIds } : {}),
    version: nextFingerprint(),
    updatedAt: nowIso(),
  });
}

/** 审批通过后应用正式变更（courseUpdateMock 调用；失败抛 MockApplyError，不静默生效） */
export function applyEffectiveChange(items: CourseUpdateItemRequest[]): void {
  for (const item of items) applyItem(item);
}

// —— 维护链路受理（返回待审批建议受理结果，AC-27/AC-32 未生效不落正式实体）——

function receiptOf(view: CourseUpdateSuggestionView): CourseUpdateSuggestionReceipt {
  const item = view.items[0];
  return {
    suggestionId: view.id,
    suggestionCode: view.suggestionCode,
    status: view.status,
    changeType: item.changeType,
    targetType: item.targetType,
    targetId: item.targetId,
  };
}

function incompleteResult(missing: string[]): MockResult {
  return errorResult(422, 'UNPROCESSABLE', `必填信息不完整（${missing.join('、')}），不得静默保存为正式内容（AC-27）；请补全后重新提交`);
}

function bodyOf(req: MockRequest): Record<string, unknown> {
  return (req.body ?? {}) as Record<string, unknown>;
}

function str(body: Record<string, unknown>, key: string): string {
  const value = body[key];
  return typeof value === 'string' ? value.trim() : '';
}

function missingOf(body: Record<string, unknown>, keys: readonly string[]): string[] {
  return keys.filter((key) => str(body, key) === '');
}

function tagIdsOf(body: Record<string, unknown>): string[] {
  const value = body.tagIds;
  return Array.isArray(value) ? value.filter((entry): entry is string => typeof entry === 'string') : [];
}

/** 关联标签存在性校验失败显式 422，点名无效 ID（AC-28，不静默保存） */
function invalidTagsResult(tagIds: string[]): MockResult | null {
  const invalid = tagIds.filter((id) => !tags.some((tag) => tag.id === id && tag.status === 'ACTIVE'));
  return invalid.length > 0
    ? errorResult(422, 'UNPROCESSABLE', `关联技能标签不存在或不可用：${invalid.join('、')}；请改用存在且可用的标准技能标签后重新提交`)
    : null;
}

function deniedForNonTeacher(req: MockRequest): MockResult | null {
  return requireRoles(req, ['TEACHER']);
}

/** 课程域只读端点放行三业务角色（用户裁决 2026-12-07 选项 A）：专业负责人生成调整建议（REQ-24 目标课程体系）、
 * 课程匹配分析（REQ-27）均需读取课程结构；spec.md#用户与角色 专业负责人=全校业务数据。维护端点仍限教师（AC-27）。 */
function deniedForNonReader(req: MockRequest): MockResult | null {
  return requireRoles(req, ['TEACHER', 'PROGRAM_DIRECTOR', 'DATA_ANALYST']);
}

// —— 路由 handler（pattern 不含 /api 前缀，与 curriculumClient path 一致）——

function listCurriculaHandler(req: MockRequest): MockResult {
  const denied = deniedForNonReader(req);
  if (denied !== null) return denied;
  const academicYear = req.query.get('academicYear');
  const versionNo = req.query.get('versionNo');
  return jsonResult(
    curricula.filter(
      (item) => (academicYear === null || item.academicYear === academicYear) && (versionNo === null || item.versionNo === versionNo),
    ),
  );
}

function createCurriculumHandler(req: MockRequest): MockResult {
  const denied = deniedForNonTeacher(req);
  if (denied !== null) return denied;
  const body = bodyOf(req);
  const missing = missingOf(body, ['majorName', 'academicYear', 'versionNo']);
  if (missing.length > 0) return incompleteResult(missing);
  const view = createCourseUpdateSuggestion(req, [
    {
      changeType: 'INSERT',
      targetType: 'CURRICULUM',
      targetId: null,
      changePayload: {
        majorName: str(body, 'majorName'),
        academicYear: str(body, 'academicYear'),
        versionNo: str(body, 'versionNo'),
        remark: str(body, 'remark'),
      },
    },
  ]);
  return jsonResult(receiptOf(view));
}

function listCoursesHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonReader(req);
  if (denied !== null) return denied;
  const curriculumId = params.curriculumId ?? '';
  if (!curricula.some((item) => item.id === curriculumId)) {
    return errorResult(404, 'NOT_FOUND', `课程体系不存在：${curriculumId}`);
  }
  return jsonResult(courses.filter((item) => item.curriculumId === curriculumId));
}

function createCourseHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonTeacher(req);
  if (denied !== null) return denied;
  const curriculumId = params.curriculumId ?? '';
  if (!curricula.some((item) => item.id === curriculumId)) {
    return errorResult(404, 'NOT_FOUND', `课程体系不存在：${curriculumId}`);
  }
  const body = bodyOf(req);
  try {
    courseContent(body, false);
  } catch (error) {
    if (error instanceof MockApplyError) return errorResult(error.status, 'UNPROCESSABLE', `${error.message}；请补全后重新提交`);
    throw error;
  }
  const view = createCourseUpdateSuggestion(req, [
    {
      changeType: 'INSERT',
      targetType: 'COURSE',
      targetId: null,
      changePayload: {
        curriculumId,
        courseName: str(body, 'courseName'),
        courseCode: str(body, 'courseCode'),
        catalog: str(body, 'catalog'),
        semester: str(body, 'semester'),
        credit: str(body, 'credit'),
        hours: body.hours,
        ownerUserId: str(body, 'ownerUserId'),
        objective: str(body, 'objective'),
        syllabus: str(body, 'syllabus'),
      },
    },
  ]);
  return jsonResult(receiptOf(view));
}

function getCourseHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonReader(req);
  if (denied !== null) return denied;
  const course = courses.find((item) => item.id === params.courseId);
  if (course === undefined) return errorResult(404, 'NOT_FOUND', `课程不存在：${params.courseId}`);
  return jsonResult(course);
}

function updateCourseHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonTeacher(req);
  if (denied !== null) return denied;
  const course = courses.find((item) => item.id === params.courseId);
  if (course === undefined) return errorResult(404, 'NOT_FOUND', `课程不存在：${params.courseId}`);
  const body = bodyOf(req);
  const version = str(body, 'version');
  if (version === '') return errorResult(422, 'UNPROCESSABLE', '修改课程必须携带版本令牌（version）；请刷新后基于最新内容重试');
  if (version !== course.version) {
    return errorResult(409, 'CONFLICT', `课程版本令牌不匹配（当前 ${course.version}），未保存以防覆盖并发变更；请刷新后重试`);
  }
  try {
    courseContent(body, false);
  } catch (error) {
    if (error instanceof MockApplyError) return errorResult(error.status, 'UNPROCESSABLE', `${error.message}；请补全后重新提交`);
    throw error;
  }
  const view = createCourseUpdateSuggestion(req, [
    {
      changeType: 'UPDATE',
      targetType: 'COURSE',
      targetId: course.id,
      changePayload: {
        courseName: str(body, 'courseName'),
        courseCode: str(body, 'courseCode'),
        catalog: str(body, 'catalog'),
        semester: str(body, 'semester'),
        credit: str(body, 'credit'),
        hours: body.hours,
        ownerUserId: str(body, 'ownerUserId'),
        objective: str(body, 'objective'),
        syllabus: str(body, 'syllabus'),
      },
    },
  ]);
  return jsonResult(receiptOf(view));
}

function createModuleHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonTeacher(req);
  if (denied !== null) return denied;
  const courseId = params.courseId ?? '';
  if (!courses.some((item) => item.id === courseId)) return errorResult(404, 'NOT_FOUND', `课程不存在：${courseId}`);
  const body = bodyOf(req);
  try {
    moduleContent(body, false);
  } catch (error) {
    if (error instanceof MockApplyError) return errorResult(error.status, 'UNPROCESSABLE', `${error.message}；请补全后重新提交`);
    throw error;
  }
  const view = createCourseUpdateSuggestion(req, [
    {
      changeType: 'INSERT',
      targetType: 'COURSE_MODULE',
      targetId: null,
      changePayload: { courseId, moduleName: str(body, 'moduleName'), sortNo: body.sortNo },
    },
  ]);
  return jsonResult(receiptOf(view));
}

function listKnowledgePointsHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonReader(req);
  if (denied !== null) return denied;
  const courseId = params.courseId ?? '';
  if (!courses.some((item) => item.id === courseId)) return errorResult(404, 'NOT_FOUND', `课程不存在：${courseId}`);
  const moduleIds = new Set(modules.filter((item) => item.courseId === courseId).map((item) => item.id));
  return jsonResult(knowledgePoints.filter((item) => moduleIds.has(item.moduleId)));
}

function createKnowledgePointHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonTeacher(req);
  if (denied !== null) return denied;
  const courseId = params.courseId ?? '';
  if (!courses.some((item) => item.id === courseId)) return errorResult(404, 'NOT_FOUND', `课程不存在：${courseId}`);
  const body = bodyOf(req);
  const missing = missingOf(body, ['skillPointCode', 'moduleId', 'name', 'abilityGoal']);
  if (missing.length > 0) return incompleteResult(missing);
  const moduleId = str(body, 'moduleId');
  if (!modules.some((item) => item.id === moduleId && item.courseId === courseId)) {
    return errorResult(422, 'UNPROCESSABLE', `所属模块不存在：${moduleId}；请填写本课程已保存的模块后重新提交`);
  }
  const tagIds = tagIdsOf(body);
  const invalidTags = invalidTagsResult(tagIds);
  if (invalidTags !== null) return invalidTags;
  const view = createCourseUpdateSuggestion(req, [
    {
      changeType: 'INSERT',
      targetType: 'SKILL_KNOWLEDGE_POINT',
      targetId: null,
      changePayload: {
        skillPointCode: str(body, 'skillPointCode'),
        moduleId,
        name: str(body, 'name'),
        abilityGoal: str(body, 'abilityGoal'),
        tagIds,
      },
    },
  ]);
  return jsonResult(receiptOf(view));
}

function updateKnowledgePointHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = deniedForNonTeacher(req);
  if (denied !== null) return denied;
  const point = knowledgePoints.find((item) => item.id === params.knowledgePointId);
  if (point === undefined) return errorResult(404, 'NOT_FOUND', `技能知识点不存在：${params.knowledgePointId}`);
  const body = bodyOf(req);
  const missing = missingOf(body, ['name', 'abilityGoal']);
  if (missing.length > 0) return incompleteResult(missing);
  const version = str(body, 'version');
  if (version === '') return errorResult(422, 'UNPROCESSABLE', '修改技能知识点必须携带版本令牌（version）；请刷新后基于最新内容重试');
  if (version !== point.version) {
    return errorResult(409, 'CONFLICT', `知识点版本令牌不匹配（当前 ${point.version}），未保存以防覆盖并发变更；请刷新后重试`);
  }
  const tagIds = tagIdsOf(body);
  const invalidTags = invalidTagsResult(tagIds);
  if (invalidTags !== null) return invalidTags;
  const view = createCourseUpdateSuggestion(req, [
    {
      changeType: 'UPDATE',
      targetType: 'SKILL_KNOWLEDGE_POINT',
      targetId: point.id,
      changePayload: { name: str(body, 'name'), abilityGoal: str(body, 'abilityGoal'), tagIds },
    },
  ]);
  return jsonResult(receiptOf(view));
}

export const curriculumMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'curricula', handler: listCurriculaHandler },
  { method: 'POST', pattern: 'curricula', handler: createCurriculumHandler },
  { method: 'GET', pattern: 'curricula/:curriculumId/courses', handler: listCoursesHandler },
  { method: 'POST', pattern: 'curricula/:curriculumId/courses', handler: createCourseHandler },
  { method: 'GET', pattern: 'courses/:courseId', handler: getCourseHandler },
  { method: 'PUT', pattern: 'courses/:courseId', handler: updateCourseHandler },
  { method: 'POST', pattern: 'courses/:courseId/modules', handler: createModuleHandler },
  { method: 'GET', pattern: 'courses/:courseId/knowledge-points', handler: listKnowledgePointsHandler },
  { method: 'POST', pattern: 'courses/:courseId/knowledge-points', handler: createKnowledgePointHandler },
  { method: 'PUT', pattern: 'knowledge-points/:knowledgePointId', handler: updateKnowledgePointHandler },
];
