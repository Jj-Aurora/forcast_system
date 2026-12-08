<!-- Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程页（tasks.md T314，来源 spec.md#REQ-21/REQ-22、spec.md#AC-27/AC-28）
     课程体系/课程/课程模块/技能知识点四层层次维护；课程模块作为课程内技能知识点分组保存；
     技能知识点与技能标签作为不同对象展示（tagIds 仅存 ID 映射可追溯，名称单一字段不拆分）；
     新建/修改均返回课程更新建议（待审批，专业负责人审批后才成为正式内容）；
     必填不完整不静默提交（前端提示 + 后端 422 双重）；409/422/503 显式分类不吞错（plan.md#3.7）。
     视觉/交互：墨刀原型 curriculum.html <main> 内容区 + 弹窗复刻（Tailwind 工具类 + solar:* 图标）；
     原型脚本函数映射为 Vue 方法（switchCourseSystem→onSwitchCourseSystem、filterCourseList→courseKeyword 过滤、
     openCourseModal/submitCourse→openCourseModal/onCreateCourse、openSkillModal/submitSkillPoint→openSkillModal/onCreateKnowledgePoint、
     openModal/createCourseSystem→openSystemModal/onCreateCurriculum、syncSkillTags→onSyncSkillTags、
     createUpdateTask→createUpdateTask、预览大纲/导出课程大纲→useToast 原型文案反馈）。
     差异裁决④：课程更新任务提交动作落本页（createUpdateTask→courseUpdateClient.createCourseUpdate），
     审批在独立页 /course-updates（NAV-08 提交待审批入口）。 -->
<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import { listSkillTags, type SkillTagView } from '../../services/tagAdminClient';
import { createCourseUpdate } from '../../services/courseUpdateClient';
import {
  createCourse,
  createCourseModule,
  createCurriculum,
  createKnowledgePoint,
  listCourses,
  listCurricula,
  listKnowledgePoints,
  updateCourse,
  updateKnowledgePoint,
  type CourseModuleSaveRequest,
  type CourseSaveRequest,
  type CourseUpdateRequest,
  type CourseUpdateSuggestionReceipt,
  type CourseView,
  type CurriculumSaveRequest,
  type CurriculumView,
  type KnowledgePointView,
} from '../../services/curriculumClient';

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 409/422/503 显式分类（plan.md#3.7 错误反馈），禁吞错；提示含原因与恢复方式（PD-04）
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.status === 422) return `校验未通过：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}；请稍后重试`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}；请修正后重试`;
}

const EMPTY_COURSE: CourseSaveRequest = {
  courseName: '',
  courseCode: '',
  catalog: '',
  semester: '',
  credit: '',
  hours: 0,
  ownerUserId: '',
  objective: '',
  syllabus: '',
};

/** 技能标签 ID 映射输入解析（AC-28 仅存 ID 映射，可追溯） */
function parseTagIds(text: string): string[] {
  return text
    .split(/[,，、\s]+/)
    .map((id) => id.trim())
    .filter((id) => id !== '');
}

const toast = useToast();

// —— 课程体系层（REQ-21：专业名称、学年、版本号、备注）——
const curriculaLoading = ref(true);
const curriculaError = ref('');
const curricula = ref<CurriculumView[]>([]);
const selectedCurriculumId = ref('');
const curriculumForm = ref<CurriculumSaveRequest>({
  majorName: '',
  academicYear: '',
  versionNo: '',
  remark: '',
});

// —— 课程层（REQ-21：名称、编码、目录、学期、学分、学时、负责人、目标、大纲）——
const coursesLoading = ref(false);
const coursesError = ref('');
const courses = ref<CourseView[]>([]);
const selectedCourseId = ref('');
const courseForm = ref<CourseSaveRequest>({ ...EMPTY_COURSE });
const courseUpdateForm = ref<CourseUpdateRequest>({ ...EMPTY_COURSE, version: '' });

// —— 课程模块层（REQ-21：模块位于课程内，用于分组技能知识点）——
const moduleForm = ref<CourseModuleSaveRequest>({ moduleName: '', sortNo: 1 });

// —— 技能知识点层（REQ-22：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签）——
const knowledgePointsLoading = ref(false);
const knowledgePointsError = ref('');
const knowledgePoints = ref<KnowledgePointView[]>([]);
const selectedKnowledgePointId = ref('');
const kpForm = ref({ skillPointCode: '', moduleId: '', name: '', abilityGoal: '', tagIdsText: '' });
const kpUpdateForm = ref({ name: '', abilityGoal: '', tagIdsText: '', version: '' });

// —— 标准技能标签对象（AC-28 两对象分离：技能标签独立展示，仅存 ID 映射可追溯）——
const skillTags = ref<SkillTagView[]>([]);
const tagsLoaded = ref(false);
const tagsError = ref('');

function tagNameOf(tagId: string): string {
  return skillTags.value.find((tag) => tag.id === tagId)?.tagName ?? '';
}

// Implements: [REQ-22] [AC-28] 关联标签不存在显式提示：不静默忽略缺失标签（标签列表未加载成功时不误判）
function missingTagIds(point: KnowledgePointView): string[] {
  if (!tagsLoaded.value) return [];
  return point.tagIds.filter((tagId) => skillTags.value.every((tag) => tag.id !== tagId));
}

async function loadTags(): Promise<void> {
  tagsError.value = '';
  try {
    skillTags.value = await listSkillTags();
    tagsLoaded.value = true;
  } catch (error) {
    // 标签服务失败显式暴露（禁吞错）：仍展示 ID 映射，但不误判「关联标签不存在」
    tagsError.value = `标准技能标签获取失败，关联标签可追溯性暂不可校验：${toUserMessage(error)}`;
  }
}

const submitError = ref('');
const submitSuccess = ref('');

const selectedCourse = computed<CourseView | null>(
  () => courses.value.find((course) => course.id === selectedCourseId.value) ?? null,
);

const selectedCurriculum = computed<CurriculumView | null>(
  () => curricula.value.find((item) => item.id === selectedCurriculumId.value) ?? null,
);

// —— 原型弹窗（openModal/closeModal 等价）：常驻 DOM 仅切换展示；Esc / 点击遮罩关闭（原型 keydown + overlay click）——
const systemModalOpen = ref(false);
const courseModalOpen = ref(false);
const courseEditModalOpen = ref(false);
const skillModalOpen = ref(false);
const skillEditModalOpen = ref(false);

function closeModals(): void {
  systemModalOpen.value = false;
  courseModalOpen.value = false;
  courseEditModalOpen.value = false;
  skillModalOpen.value = false;
  skillEditModalOpen.value = false;
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') closeModals();
}

// —— 原型课程体系信息栏（systemTitle/systemMeta/courseYearTag）——
const systemTitle = computed(() => {
  const item = selectedCurriculum.value;
  return item === null ? '未选择课程体系' : `${item.majorName} · ${item.academicYear} 学年课程体系`;
});

const systemMeta = computed(() => {
  const item = selectedCurriculum.value;
  if (item === null) return '请在「课程体系筛选」中选择课程体系';
  const remark = item.remark.trim() === '' ? '' : ` · 备注：${item.remark}`;
  return `版本 ${item.versionNo} · 最近一次课程更新 ${item.updatedAt.slice(0, 10)}${remark}`;
});

/** 原型 openCourseModal 的学年/版本标签：取自当前课程体系 */
const courseYearTag = computed(() => {
  const item = selectedCurriculum.value;
  return item === null ? '' : `${item.academicYear} 学年 · ${item.versionNo}`;
});

const courseUnitSubtitle = computed(() => {
  const course = selectedCourse.value;
  return course === null ? '《软件工程》64 学时 · 5 个教学单元' : `《${course.courseName}》${course.hours} 学时 · 5 个教学单元`;
});

// —— 课程目录（原型左侧课程列表：按目录分组 + courseSearch 前端过滤，filterCourseList 等价）——
const courseKeyword = ref('');

const filteredCourseGroups = computed(() => {
  const keyword = courseKeyword.value.trim().toLowerCase();
  const groups: Array<{ catalog: string; courses: CourseView[] }> = [];
  for (const item of courses.value) {
    const haystack = `${item.courseName} ${item.courseCode}`.toLowerCase();
    if (keyword !== '' && !haystack.includes(keyword)) continue;
    const group = groups.find((entry) => entry.catalog === item.catalog);
    if (group === undefined) groups.push({ catalog: item.catalog, courses: [item] });
    else group.courses.push(item);
  }
  return groups;
});

const filteredCourseCount = computed(() =>
  filteredCourseGroups.value.reduce((sum, group) => sum + group.courses.length, 0),
);

// —— 指标卡（原型 statCourseTotal/statSkillPoints 等数据位：以实际数据填充）——
const catalogStats = computed(() => {
  const counts = new Map<string, number>();
  for (const item of courses.value) counts.set(item.catalog, (counts.get(item.catalog) ?? 0) + 1);
  return [...counts.entries()].map(([catalog, count]) => ({ catalog, count }));
});

const skillPointNewCount = computed(() => knowledgePoints.value.filter((point) => point.isNew).length);
const courseTagCount = computed(() => new Set(knowledgePoints.value.flatMap((point) => point.tagIds)).size);

/** 原型「技能变化对课程更新提示」演示数据（curriculum.html 静态内容）；「生成更新任务」走 courseUpdateClient（差异裁决④） */
const skillHints = [
  {
    skill: '大模型应用开发',
    taskName: '大模型应用开发',
    growth: '+18.6%',
    high: true,
    text: '课程覆盖仅 38%，建议在「AI 协同开发」单元增加模型调用与提示词工程实验 2 学时。',
  },
  {
    skill: '智能体（Agent）开发',
    taskName: '智能体开发',
    growth: '+22.4%',
    high: true,
    text: '新增技能点 KP-AI-06，建议在《人工智能导论》中加入工具调用与智能体评测认知模块。',
  },
  {
    skill: '云原生可观测性',
    taskName: '云原生可观测性',
    growth: '+7.8%',
    high: false,
    text: '实验环境仍使用单机部署，建议补充日志追踪与基础监控实验。',
  },
];

const hintHighCount = computed(() => skillHints.filter((hint) => hint.high).length);

// —— 最近同步时间（原型 syncTime 数据位）——
const syncTime = ref('2026-11-12 02:30');

async function loadCurricula(): Promise<void> {
  curriculaLoading.value = true;
  curriculaError.value = '';
  try {
    curricula.value = await listCurricula();
  } catch (error) {
    curriculaError.value = toUserMessage(error);
  } finally {
    curriculaLoading.value = false;
  }
}

async function loadCourses(curriculumId: string): Promise<void> {
  coursesLoading.value = true;
  coursesError.value = '';
  try {
    courses.value = await listCourses(curriculumId);
  } catch (error) {
    coursesError.value = toUserMessage(error);
  } finally {
    coursesLoading.value = false;
  }
}

async function loadKnowledgePoints(courseId: string): Promise<void> {
  knowledgePointsLoading.value = true;
  knowledgePointsError.value = '';
  try {
    knowledgePoints.value = await listKnowledgePoints(courseId);
  } catch (error) {
    knowledgePointsError.value = toUserMessage(error);
  } finally {
    knowledgePointsLoading.value = false;
  }
}

// 原型 switchCourseSystem：按学年与版本号切换课程体系（下拉 change），切换后加载该体系课程
async function onSwitchCourseSystem(event: Event): Promise<void> {
  const curriculumId = (event.target as HTMLSelectElement).value;
  selectedCurriculumId.value = curriculumId;
  selectedCourseId.value = '';
  selectedKnowledgePointId.value = '';
  knowledgePoints.value = [];
  await loadCourses(curriculumId);
  const item = selectedCurriculum.value;
  if (item !== null) {
    toast.showToast(`已切换至《${item.majorName}》${item.academicYear} 学年 ${item.versionNo} 课程体系`);
  }
}

async function onSelectCourse(course: CourseView): Promise<void> {
  selectedCourseId.value = course.id;
  selectedKnowledgePointId.value = '';
  // 修改课程表单回填当前正式/未生效内容与版本令牌（plan.md#3.3 修改必填 version）
  courseUpdateForm.value = {
    courseName: course.courseName,
    courseCode: course.courseCode,
    catalog: course.catalog,
    semester: course.semester,
    credit: course.credit,
    hours: course.hours,
    ownerUserId: course.ownerUserId,
    objective: course.objective,
    syllabus: course.syllabus,
    version: course.version,
  };
  await loadKnowledgePoints(course.id);
}

function onSelectKnowledgePoint(point: KnowledgePointView): void {
  selectedKnowledgePointId.value = point.id;
  // tagIds 映射与知识点资料分离回填，版本令牌独立携带（AC-28/plan.md#3.3）
  kpUpdateForm.value = {
    name: point.name,
    abilityGoal: point.abilityGoal,
    tagIdsText: point.tagIds.join(','),
    version: point.version,
  };
}

function showReceipt(receipt: CourseUpdateSuggestionReceipt): void {
  // 新建/修改进入审批（AC-27）：受理结果为待审批，审批后才成为正式内容
  submitSuccess.value = `课程更新建议已提交（待审批，经专业负责人审批后才成为正式内容）：${receipt.suggestionCode}`;
}

// Implements: [REQ-21] [AC-27] 新建课程体系：必填不完整不静默提交（前端提示），受理为待审批课程更新建议
async function onCreateCurriculum(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = curriculumForm.value;
  if (input.majorName.trim() === '' || input.academicYear.trim() === '' || input.versionNo.trim() === '') {
    submitError.value = '必填信息不完整（专业名称、学年、版本号），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  // 原型 createCourseSystem 查重：同专业同学年同版本显式提示，不重复创建
  const key = `${input.majorName.trim()}|${input.academicYear.trim()}|${input.versionNo.trim().toUpperCase()}`;
  if (curricula.value.some((item) => `${item.majorName}|${item.academicYear}|${item.versionNo.toUpperCase()}` === key)) {
    submitError.value = `《${input.majorName.trim()}》${input.academicYear.trim()} 学年 ${input.versionNo.trim().toUpperCase()} 版本已存在`;
    return;
  }
  try {
    showReceipt(
      await createCurriculum({
        majorName: input.majorName.trim(),
        academicYear: input.academicYear.trim(),
        versionNo: input.versionNo.trim(),
        remark: input.remark.trim(),
      }),
    );
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  curriculumForm.value = { majorName: '', academicYear: '', versionNo: '', remark: '' };
  systemModalOpen.value = false;
  await loadCurricula();
}

function courseIncomplete(input: CourseSaveRequest): boolean {
  return (
    input.courseName.trim() === '' ||
    input.courseCode.trim() === '' ||
    input.catalog.trim() === '' ||
    input.semester.trim() === '' ||
    input.credit.trim() === '' ||
    !(input.hours >= 1) ||
    input.ownerUserId.trim() === '' ||
    input.objective.trim() === '' ||
    input.syllabus.trim() === ''
  );
}

// 原型 toggleNewDirectory：目录选择「＋ 新增目录…」时显示新目录名输入
const newCatalogName = ref('');

function onCatalogChange(): void {
  if (courseForm.value.catalog !== '__new') newCatalogName.value = '';
}

// Implements: [REQ-21] [AC-27] 新建课程（原型 submitCourse）：必填不完整不静默提交（前端提示），受理为待审批课程更新建议
async function onCreateCourse(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const catalog = courseForm.value.catalog === '__new' ? newCatalogName.value.trim() : courseForm.value.catalog.trim();
  const input: CourseSaveRequest = { ...courseForm.value, catalog };
  if (courseIncomplete(input)) {
    submitError.value = '必填信息不完整（名称、编码、目录、学期、学分、学时、负责人、目标、大纲），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  // 原型 submitCourse 编码查重：重复编码显式提示（原型文案），不重复创建
  const code = input.courseCode.trim().toUpperCase();
  if (courses.value.some((item) => item.courseCode.trim().toUpperCase() === code)) {
    submitError.value = `课程编码「${code}」已存在，请更换`;
    return;
  }
  try {
    showReceipt(await createCourse(selectedCurriculumId.value, input));
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  courseForm.value = { ...EMPTY_COURSE };
  newCatalogName.value = '';
  courseModalOpen.value = false;
  await loadCourses(selectedCurriculumId.value);
}

// Implements: [REQ-21] [AC-27] 修改课程（维护未正式生效内容）：版本令牌必填回传，409 显式防覆盖
async function onUpdateCourse(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const course = selectedCourse.value;
  if (course === null) return;
  if (courseIncomplete(courseUpdateForm.value)) {
    submitError.value = '必填信息不完整（名称、编码、目录、学期、学分、学时、负责人、目标、大纲），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  try {
    showReceipt(await updateCourse(course.id, { ...courseUpdateForm.value }));
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  courseEditModalOpen.value = false;
  await loadCourses(selectedCurriculumId.value);
}

// Implements: [REQ-21] [AC-27] 新建课程内模块（技能知识点分组）：受理为待审批课程更新建议
async function onCreateModule(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = moduleForm.value;
  if (input.moduleName.trim() === '' || !Number.isInteger(input.sortNo)) {
    submitError.value = '必填信息不完整（模块名称、顺序），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  try {
    showReceipt(
      await createCourseModule(selectedCourseId.value, { moduleName: input.moduleName.trim(), sortNo: input.sortNo }),
    );
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  moduleForm.value = { moduleName: '', sortNo: 1 };
}

/** 原型 nextSkillCode：按既有 KP-SE-NN 编码取最大序号 +1 预填技能点编码 */
function nextSkillCode(): string {
  const numbers = knowledgePoints.value
    .map((point) => point.skillPointCode.trim().toUpperCase())
    .filter((code) => /^KP-SE-\d+$/.test(code))
    .map((code) => Number(code.slice(6)));
  const next = numbers.length > 0 ? Math.max(...numbers) + 1 : 1;
  return `KP-SE-${String(next).padStart(2, '0')}`;
}

// 原型 openCourseModal：重置新增课程表单后打开弹窗（学年/版本标签取自当前课程体系）
function openCourseModal(): void {
  courseForm.value = { ...EMPTY_COURSE };
  newCatalogName.value = '';
  courseModalOpen.value = true;
}

// 原型 openSkillModal：预填下一技能点编码后打开弹窗
function openSkillModal(): void {
  kpForm.value = { skillPointCode: nextSkillCode(), moduleId: '', name: '', abilityGoal: '', tagIdsText: '' };
  skillModalOpen.value = true;
}

function openSkillEditModal(point: KnowledgePointView): void {
  onSelectKnowledgePoint(point);
  skillEditModalOpen.value = true;
}

// Implements: [REQ-22] [AC-27] 新建技能知识点及标签关联（原型 submitSkillPoint）：必填不完整不静默提交；关联标签 422 显式暴露不吞错
async function onCreateKnowledgePoint(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = kpForm.value;
  if (
    input.skillPointCode.trim() === '' ||
    input.moduleId.trim() === '' ||
    input.name.trim() === '' ||
    input.abilityGoal.trim() === ''
  ) {
    submitError.value = '必填信息不完整（技能点编码、所属模块、知识技能点名称、能力目标），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  // 原型 submitSkillPoint 编码查重：重复编码显式提示（原型文案），不重复创建
  const code = input.skillPointCode.trim().toUpperCase();
  if (knowledgePoints.value.some((point) => point.skillPointCode.trim().toUpperCase() === code)) {
    submitError.value = `技能点编码「${code}」已存在，请更换`;
    return;
  }
  try {
    showReceipt(
      await createKnowledgePoint(selectedCourseId.value, {
        skillPointCode: input.skillPointCode.trim(),
        moduleId: input.moduleId.trim(),
        name: input.name.trim(),
        abilityGoal: input.abilityGoal.trim(),
        tagIds: parseTagIds(input.tagIdsText),
      }),
    );
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  kpForm.value = { skillPointCode: '', moduleId: '', name: '', abilityGoal: '', tagIdsText: '' };
  skillModalOpen.value = false;
  await loadKnowledgePoints(selectedCourseId.value);
}

// Implements: [REQ-22] [AC-28] 修改技能知识点及关联：tagIds 映射与知识点资料分离提交、版本令牌独立携带（409 显式防覆盖）
async function onUpdateKnowledgePoint(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = kpUpdateForm.value;
  if (input.name.trim() === '' || input.abilityGoal.trim() === '') {
    submitError.value = '必填信息不完整（知识技能点名称、能力目标），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  try {
    showReceipt(
      await updateKnowledgePoint(selectedKnowledgePointId.value, {
        name: input.name.trim(),
        abilityGoal: input.abilityGoal.trim(),
        tagIds: parseTagIds(input.tagIdsText),
        version: input.version,
      }),
    );
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  skillEditModalOpen.value = false;
  await loadKnowledgePoints(selectedCourseId.value);
}

// Implements: [REQ-26] [AC-32] 生成/发起课程更新任务（原型 createUpdateTask 与「发起更新」，差异裁决④：提交动作落本页）：
//   走 courseUpdateClient 创建即提交（→待审批 PENDING），成功 toast 原型文案并刷新课程列表
async function submitUpdateTask(changePayload: Record<string, unknown>, notice: string): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  try {
    await createCourseUpdate({
      items: [
        {
          changeType: 'UPDATE',
          targetType: 'COURSE',
          targetId: selectedCourseId.value === '' ? null : selectedCourseId.value,
          changePayload,
        },
      ],
    });
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  toast.showToast(notice);
  if (selectedCurriculumId.value !== '') await loadCourses(selectedCurriculumId.value);
}

async function createUpdateTask(skill: string): Promise<void> {
  await submitUpdateTask({ skillName: skill }, `已创建「${skill}」课程更新任务，并指派给课程组`);
}

async function onInitiateUpdate(): Promise<void> {
  const course = selectedCourse.value;
  if (course === null) return;
  await submitUpdateTask(
    { courseName: course.courseName, courseCode: course.courseCode },
    '课程更新任务已创建，已通知课程组',
  );
}

// Implements: [REQ-19] [AC-28] 同步产业技能标签（原型 syncSkillTags）：重新拉取标准技能标签对齐映射，
//   既有能力无「标签同步」写接口，不伪造落库；失败显式走 tags-error，不报成功
async function onSyncSkillTags(): Promise<void> {
  await loadTags();
  if (tagsError.value !== '') return;
  syncTime.value = '刚刚';
  toast.showToast(`已同步 ${skillTags.value.length} 项产业技能标签，检测到 ${skillHints.length} 项课程更新提示`);
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown);
  void loadCurricula();
  void loadTags();
});

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown);
});
</script>

<template>
  <section>
    <!-- 页面标题与操作（原型 page-title 区） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#687e92]">
          <span class="rounded-sm bg-[#eaf3fc] px-2 py-1 font-medium text-[#195d91]">课程治理</span>
          <span>课程 → 知识技能点 → 能力目标 → 产业技能标签</span>
        </div>
        <h2 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">课程体系与知识技能点</h2>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">
          维护软件工程专业课程、课程大纲与知识技能点，追踪产业技能变化对课程内容的更新提示。
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          data-test="create-system"
          @click="systemModalOpen = true"
        >
          <iconify-icon class="text-[14px]" icon="solar:folder-with-files-linear"></iconify-icon>新建课程体系
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#bcd8ef] bg-[#f2f9ff] px-3 text-[11px] font-medium text-[#14598e] hover:bg-[#e7f3fd]"
          data-test="create-course"
          @click="openCourseModal"
        >
          <iconify-icon class="text-[14px]" icon="solar:add-circle-linear"></iconify-icon>新增课程
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          data-test="export-syllabus"
          @click="toast.showToast('课程大纲导出任务已创建')"
        >
          <iconify-icon class="text-[14px]" icon="solar:export-linear"></iconify-icon>导出课程大纲
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]"
          data-test="sync-skill-tags"
          @click="onSyncSkillTags"
        >
          <iconify-icon class="text-[14px]" icon="solar:refresh-circle-linear"></iconify-icon>同步产业技能标签
        </button>
        <!-- NAV-08 提交待审批入口：课程维护提交后进入课程更新建议与审批（SCR-16）跟踪，驳回后回本页修改重提 -->
        <router-link
          class="flex h-8 items-center gap-1 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          data-test="review-entry"
          to="/course-updates"
        >课程更新建议与审批（提交待审批跟踪）</router-link>
      </div>
    </section>

    <!-- 提交反馈（AC-27 受理结果 / 失败显式；AC-28 标签服务失败） -->
    <p
      v-if="submitSuccess !== ''"
      class="state-success mt-3 rounded-sm border border-[#bfe3d4] bg-[#f1faf6] px-3 py-2 text-[10px]"
      role="status"
      aria-live="polite"
      data-test="submit-success"
    >{{ submitSuccess }}</p>
    <p
      v-if="submitError !== ''"
      class="state-error mt-3 rounded-sm border border-[#f0c8c8] bg-[#fdf4f4] px-3 py-2 text-[10px]"
      role="alert"
      data-test="submit-error"
    >{{ submitError }}</p>
    <p
      v-if="tagsError !== ''"
      class="state-error mt-3 rounded-sm border border-[#f0c8c8] bg-[#fdf4f4] px-3 py-2 text-[10px]"
      role="alert"
      data-test="tags-error"
    >{{ tagsError }}</p>

    <!-- 课程体系信息栏（REQ-21：课程体系筛选按学年与版本号切换） -->
    <section
      class="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-md border border-[#cfe0ef] bg-[#f6fafe] px-4 py-3"
      data-test="curricula-section"
    >
      <div class="flex items-center gap-3">
        <div class="grid h-9 w-9 place-items-center rounded bg-[#e4f1fc]">
          <iconify-icon class="text-[20px] text-[#1b6498]" icon="solar:book-bookmark-bold-duotone"></iconify-icon>
        </div>
        <div>
          <div class="text-[11px] font-semibold text-[#234762]" data-test="system-title">{{ systemTitle }}</div>
          <div class="mt-0.5 text-[10px] text-[#6f8496]" data-test="system-meta">{{ systemMeta }}</div>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-3 text-[10px] text-[#5c758a]">
        <label class="flex items-center gap-1.5" for="systemFilter">
          <iconify-icon class="text-[13px] text-[#4b84aa]" icon="solar:filter-linear"></iconify-icon>课程体系筛选
        </label>
        <select
          id="systemFilter"
          class="h-7 rounded border border-[#c4d8e8] bg-white px-2 text-[10px] text-[#2f5674] outline-none focus:border-[#4b8fbf]"
          data-test="system-filter"
          :value="selectedCurriculumId"
          title="按学年与版本号筛选课程体系"
          @change="onSwitchCourseSystem"
        >
          <option value="" disabled>请选择课程体系</option>
          <option v-for="item in curricula" :key="item.id" :value="item.id" data-test="curriculum-row">
            {{ item.majorName }} · {{ item.academicYear }} 学年 · {{ item.versionNo }}
          </option>
        </select>
        <span class="flex items-center gap-1.5">
          <iconify-icon class="text-[13px] text-[#4b84aa]" icon="solar:checklist-minimalistic-bold-duotone"></iconify-icon>知识图谱覆盖率 86.4%
        </span>
        <span class="flex items-center gap-1.5">
          <iconify-icon class="text-[13px] text-[#4b84aa]" icon="solar:clock-circle-bold-duotone"></iconify-icon>最近同步
          <span data-test="sync-time">{{ syncTime }}</span>
        </span>
      </div>
      <p v-if="curriculaLoading" class="state-info w-full text-[10px]">课程体系加载中</p>
      <p v-if="curriculaError !== ''" class="state-error w-full text-[10px]" role="alert" data-test="curricula-error">
        {{ curriculaError }}
      </p>
      <p
        v-if="!curriculaLoading && curriculaError === '' && curricula.length === 0"
        class="state-info w-full text-[10px]"
        data-test="curricula-empty"
      >暂无课程体系，请先新建课程体系</p>
    </section>

    <!-- 指标卡（原型三张统计卡：数据位以实际数据填充） -->
    <section class="mt-4 grid grid-cols-3 gap-3.5">
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">课程总数</span>
          <iconify-icon class="text-[16px] text-[#2e76a7]" icon="solar:book-2-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#122d49]">
          <span data-test="stat-course-total">{{ courses.length }}</span>
          <span class="ml-1 text-[9px] font-normal text-[#8494a4]">门</span>
        </div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">
          <template v-if="catalogStats.length > 0">
            <span v-for="(stat, index) in catalogStats" :key="stat.catalog">
              {{ index > 0 ? ' · ' : '' }}{{ stat.catalog }} {{ stat.count }}
            </span>
          </template>
          <template v-else>暂无课程</template>
        </div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">知识技能点</span>
          <iconify-icon class="text-[16px] text-[#5b6db7]" icon="solar:checklist-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#122d49]">
          <span data-test="stat-skill-points">{{ knowledgePoints.length }}</span>
          <span class="ml-1 text-[9px] font-normal text-[#8494a4]">项</span>
        </div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">本版新增 <span data-test="stat-skill-points-new">{{ skillPointNewCount }}</span> 项</div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">待更新技能点</span>
          <iconify-icon class="text-[16px] text-[#b17b2b]" icon="solar:danger-triangle-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#a86d23]">
          <span data-test="stat-pending-updates">{{ skillHints.length }}</span>
          <span class="ml-1 text-[9px] font-normal text-[#8494a4]">项</span>
        </div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">高优先级 {{ hintHighCount }} 项</div>
      </div>
    </section>

    <!-- 课程目录 + 课程详情 -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <aside
        class="col-span-12 rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-3"
        data-test="courses-section"
      >
        <div class="border-b border-[#edf2f7] p-4">
          <div class="flex items-center justify-between">
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">课程目录</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">
                {{ selectedCurriculum === null ? '未选择课程体系' : `${selectedCurriculum.majorName}专业 · ${selectedCurriculum.academicYear}` }}
              </p>
            </div>
            <button
              type="button"
              class="grid h-6 w-6 place-items-center rounded border border-[#dbe5ee] text-[#6d8294] hover:bg-[#f4f8fb]"
              title="新增课程"
              data-test="course-list-create"
              @click="openCourseModal"
            >
              <iconify-icon class="text-[15px]" icon="solar:add-circle-linear"></iconify-icon>
            </button>
          </div>
          <div class="mt-3 flex h-7 items-center gap-1.5 rounded border border-[#dce5ee] bg-[#f9fbfc] px-2">
            <iconify-icon class="text-[13px] text-[#8999a8]" icon="solar:magnifer-linear"></iconify-icon>
            <input
              v-model="courseKeyword"
              class="w-full bg-transparent text-[10px] outline-none placeholder:text-[#a0acb8]"
              type="text"
              placeholder="筛选课程名称 / 编码"
              data-test="course-search"
            />
          </div>
        </div>
        <div class="course-scroll max-h-[560px] overflow-y-auto px-2 py-2">
          <p v-if="coursesLoading" class="state-info px-2 py-2 text-[10px]">课程加载中</p>
          <p v-if="coursesError !== ''" class="state-error px-2 py-2 text-[10px]" role="alert" data-test="courses-error">
            {{ coursesError }}
          </p>
          <p
            v-if="!coursesLoading && coursesError === '' && courses.length === 0"
            class="state-info px-2 py-2 text-[10px]"
            data-test="courses-empty"
          >暂无课程</p>
          <template v-for="group in filteredCourseGroups" :key="group.catalog">
            <div class="px-2 pb-1 pt-2 text-[9px] font-medium tracking-wide text-[#8898a7]">
              {{ group.catalog === '' ? '未分目录' : group.catalog }}
              <span class="ml-1 text-[#a8b4bf]">{{ group.courses.length }}</span>
            </div>
            <div class="space-y-0.5">
              <div
                v-for="item in group.courses"
                :key="item.id"
                class="course-item flex items-center gap-2 rounded px-2 py-2"
                :class="item.id === selectedCourseId ? 'bg-[#eaf4fc]' : 'hover:bg-[#f7fafc]'"
                data-test="course-row"
              >
                <button
                  type="button"
                  class="flex w-full items-center gap-2 text-left"
                  data-test="course-select-button"
                  @click="onSelectCourse(item)"
                >
                  <span
                    class="h-1.5 w-1.5 shrink-0 rounded-full"
                    :class="item.id === selectedCourseId ? 'bg-[#1768a1]' : 'bg-[#b8c8d4]'"
                  ></span>
                  <div class="min-w-0 flex-1">
                    <div
                      class="truncate text-[10.5px]"
                      :class="item.id === selectedCourseId ? 'font-semibold text-[#15557f]' : 'text-[#42596d]'"
                    >{{ item.courseName }}</div>
                    <div class="mt-0.5 text-[8px] text-[#93a1ae]">
                      {{ item.courseCode }} · {{ item.credit }} 学分 · {{ item.hours }} 学时
                    </div>
                  </div>
                  <!-- Implements: [AC-34] 审批生效后新增内容显示新增标记，既有内容不显示“已更新” -->
                  <span
                    v-if="item.isNew"
                    class="rounded-sm bg-[#fff8e8] px-1 text-[8px] text-[#9c6b23]"
                    data-test="course-new-marker"
                  >新增</span>
                  <iconify-icon
                    v-if="item.id === selectedCourseId"
                    class="text-[12px] text-[#4e7c9b]"
                    icon="solar:alt-arrow-right-linear"
                  ></iconify-icon>
                </button>
              </div>
            </div>
          </template>
          <p v-if="courseKeyword.trim() !== '' && filteredCourseCount === 0" class="state-info px-2 py-2 text-[10px]" data-test="course-filter-empty">
            无匹配课程
          </p>
        </div>
        <div class="border-t border-[#edf2f7] px-4 py-2.5 text-[9px] text-[#8f9daa]">
          共 <span data-test="course-total">{{ courses.length }}</span> 门课程 · 支持课程与知识图谱双向定位
        </div>
      </aside>

      <article
        class="col-span-12 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-9"
      >
        <p v-if="selectedCourse === null" class="state-info px-5 py-10 text-center text-[11px]" data-test="course-detail-empty">
          请在左侧「课程目录」中选择课程查看详情
        </p>
        <template v-else>
          <!-- 课程详情（REQ-21 课程资料 + REQ-22 技能知识点） -->
          <div class="flex flex-wrap items-start justify-between gap-3 border-b border-[#edf2f7] px-5 py-4">
            <div>
              <div class="flex flex-wrap items-center gap-2">
                <span class="rounded-sm border border-[#c8dff0] bg-[#f2f8fe] px-1.5 py-0.5 text-[9px] font-medium text-[#1b6395]">
                  {{ selectedCourse.catalog === '' ? '未分目录' : selectedCourse.catalog }}
                </span>
                <span class="text-[9px] text-[#8c9aa8]">课程编码 {{ selectedCourse.courseCode }}</span>
                <span class="rounded-sm bg-[#eef9f3] px-1.5 py-0.5 text-[9px] text-[#1a7b59]">已发布</span>
              </div>
              <h3 class="mt-2 text-[18px] font-semibold text-[#173650]">{{ selectedCourse.courseName }}</h3>
              <p class="mt-1 text-[10px] text-[#8594a3]">课程负责人：{{ selectedCourse.ownerUserId }}</p>
            </div>
            <div class="flex items-center gap-1.5">
              <button
                type="button"
                class="h-7 rounded border border-[#d3dfe9] px-2.5 text-[9px] text-[#48657c] hover:bg-[#f7fafc]"
                data-test="preview-syllabus"
                @click="toast.showToast('课程大纲预览已打开')"
              >预览大纲</button>
              <button
                type="button"
                class="h-7 rounded border border-[#d3dfe9] px-2.5 text-[9px] text-[#48657c] hover:bg-[#f7fafc]"
                data-test="edit-course"
                @click="courseEditModalOpen = true"
              >编辑课程</button>
              <button
                type="button"
                class="flex h-7 items-center gap-1 rounded bg-[#0f5b95] px-2.5 text-[9px] font-medium text-white hover:bg-[#0b4b7c]"
                data-test="initiate-update"
                @click="onInitiateUpdate"
              >
                <iconify-icon class="text-[12px]" icon="solar:pen-new-square-linear"></iconify-icon>发起更新
              </button>
            </div>
          </div>
          <div class="px-5 py-4">
            <div class="rounded-sm border border-[#e1eaf2] bg-[#f8fbfd] px-3.5 py-3">
              <div class="flex items-start gap-2">
                <iconify-icon class="mt-0.5 text-[15px] text-[#2f76a4]" icon="solar:target-bold-duotone"></iconify-icon>
                <div>
                  <div class="text-[10px] font-semibold text-[#2a4c66]">课程定位与能力目标</div>
                  <p class="mt-1 text-[9.5px] leading-5 text-[#667b8d]">{{ selectedCourse.objective }}</p>
                </div>
              </div>
            </div>
            <div class="mt-3 grid grid-cols-4 gap-2.5">
              <div class="rounded-sm border border-[#e5edf4] bg-white px-3 py-2.5">
                <div class="text-[9px] text-[#8998a6]">学分 / 学时</div>
                <div class="num mt-1 text-[13px] font-semibold text-[#25445d]">{{ selectedCourse.credit }} / {{ selectedCourse.hours }}</div>
              </div>
              <div class="rounded-sm border border-[#e5edf4] bg-white px-3 py-2.5">
                <div class="text-[9px] text-[#8998a6]">开课学期</div>
                <div class="mt-1 text-[12px] font-semibold text-[#25445d]">{{ selectedCourse.semester }}</div>
              </div>
              <div class="rounded-sm border border-[#e5edf4] bg-white px-3 py-2.5">
                <div class="text-[9px] text-[#8998a6]">知识技能点</div>
                <div class="num mt-1 text-[13px] font-semibold text-[#25445d]">
                  <span data-test="course-skill-point-stat">{{ knowledgePoints.length }}</span> 项
                </div>
              </div>
              <div class="rounded-sm border border-[#e5edf4] bg-white px-3 py-2.5">
                <div class="text-[9px] text-[#8998a6]">产业技能标签</div>
                <div class="num mt-1 text-[13px] font-semibold text-[#25445d]">{{ courseTagCount }} 个</div>
              </div>
            </div>

            <!-- 知识技能点（REQ-22：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签） -->
            <div class="mt-4 flex items-center justify-between" data-test="knowledge-points-section">
              <div class="flex items-center gap-2">
                <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
                <h4 class="text-[12px] font-semibold text-[#17344f]">知识技能点</h4>
                <span class="rounded-sm bg-[#fff6e8] px-1.5 py-0.5 text-[8px] text-[#9d6c25]">
                  <span data-test="kp-pending-badge">{{ skillHints.length }}</span> 项待更新
                </span>
              </div>
              <button
                type="button"
                class="flex items-center gap-1 text-[9px] text-[#236a9b] hover:underline"
                data-test="create-skill-point"
                @click="openSkillModal"
              >
                <iconify-icon class="text-[12px]" icon="solar:add-circle-linear"></iconify-icon>新增技能点
              </button>
            </div>

            <p v-if="knowledgePointsLoading" class="state-info mt-2 text-[10px]">技能知识点加载中</p>
            <p
              v-if="knowledgePointsError !== ''"
              class="state-error mt-2 text-[10px]"
              role="alert"
              data-test="knowledge-points-error"
            >{{ knowledgePointsError }}</p>
            <p
              v-if="!knowledgePointsLoading && knowledgePointsError === '' && knowledgePoints.length === 0"
              class="state-info mt-2 text-[10px]"
              data-test="knowledge-points-empty"
            >暂无技能知识点</p>

            <div class="mt-2 overflow-x-auto rounded border border-[#e3ebf3]">
              <table class="w-full min-w-[860px] border-collapse text-left" id="skillPointTable" data-test="skill-table">
                <thead class="bg-[#f6f9fb] text-[9px] text-[#718396]">
                  <tr>
                    <th class="px-3 py-2 font-medium">编码</th>
                    <th class="px-3 py-2 font-medium">知识技能点</th>
                    <th class="px-3 py-2 font-medium">所属模块</th>
                    <th class="px-3 py-2 font-medium">能力目标</th>
                    <th class="px-3 py-2 font-medium">关联技能标签</th>
                    <th class="px-3 py-2 font-medium">操作</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[#edf2f6] text-[9.5px] text-[#455b6f]">
                  <!-- 所属模块单元格承载 AC-27「课程模块作为课程内技能知识点分组」语义（原型表格列） -->
                  <tr
                    v-for="point in knowledgePoints"
                    :key="point.id"
                    class="hover:bg-[#fafcfe]"
                    :class="point.isNew ? 'bg-[#f8fbfe]' : ''"
                    data-test="knowledge-point-row"
                  >
                    <td class="px-3 py-2.5">
                      <span
                        class="rounded-sm px-1.5 py-0.5 font-mono text-[8.5px]"
                        :class="point.isNew ? 'bg-[#eaf1f6] text-[#4e6a80]' : 'bg-[#f1f5f8] text-[#4e6a80]'"
                        data-test="kp-skill-code"
                      >{{ point.skillPointCode }}</span>
                    </td>
                    <td class="px-3 py-2.5">
                      <span class="font-medium text-[#2b475d]" data-test="kp-name">{{ point.name }}</span>
                      <!-- Implements: [AC-34] 审批生效后新增内容显示新增标记，既有内容不显示“已更新” -->
                      <span
                        v-if="point.isNew"
                        class="ml-1 rounded-sm bg-[#fff8e8] px-1 text-[8px] text-[#9c6b23]"
                        data-test="kp-new-marker"
                      >新增</span>
                    </td>
                    <td class="px-3 py-2.5" data-test="module-group-id">{{ point.moduleId }}</td>
                    <td class="px-3 py-2.5 leading-4 text-[#677c8e]" data-test="kp-ability-goal">{{ point.abilityGoal }}</td>
                    <td class="px-3 py-2.5">
                      <!-- Implements: [REQ-22] [AC-28] 技能标签与技能知识点为不同对象：仅存 ID 映射，关联可追溯 -->
                      <div class="flex flex-wrap gap-1" data-test="kp-tag-list">
                        <template v-for="tagId in point.tagIds" :key="tagId">
                          <span class="rounded-sm bg-[#f1f5f8] px-1 py-0.5 font-mono text-[8px] text-[#4e6a80]" data-test="kp-tag-id">{{ tagId }}</span>
                          <span
                            v-if="tagNameOf(tagId) !== ''"
                            class="rounded-sm bg-[#eef5fb] px-1 py-0.5 text-[8px] text-[#34668a]"
                            data-test="kp-tag-name"
                          >{{ tagNameOf(tagId) }}</span>
                        </template>
                        <span v-if="point.tagIds.length === 0" class="text-[#a4b1bd]">—</span>
                        <!-- Implements: [REQ-22] [AC-28] 关联标签不存在显式提示：原因与恢复方式，不静默忽略 -->
                        <p v-if="missingTagIds(point).length > 0" class="basis-full" role="alert" data-test="kp-tag-missing">
                          关联标签不存在：{{ missingTagIds(point).join('、') }}；该关联不可追溯，请在标准技能标签治理中确认标签后重新关联（AC-28）
                        </p>
                      </div>
                    </td>
                    <td class="px-3 py-2.5">
                      <button
                        type="button"
                        class="flex items-center gap-1 text-[9px] text-[#236a9b] hover:underline"
                        data-test="kp-select-button"
                        @click="openSkillEditModal(point)"
                      >修改</button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="mt-2 flex items-center justify-between text-[8.5px] text-[#93a1ae]">
              <span>
                显示 <span data-test="skill-shown-count">{{ knowledgePoints.length }}</span> /
                <span data-test="skill-total-count">{{ knowledgePoints.length }}</span> 个知识技能点 · 能力目标采用布鲁姆认知层级校准
              </span>
              <router-link class="text-[#236a9b] hover:underline" to="/adjustments">查看关联调整建议</router-link>
            </div>
          </div>
        </template>
      </article>
    </section>

    <!-- 课程单元与课时结构 / 技能变化对课程更新提示 -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-7">
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">课程单元与课时结构</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]" data-test="course-unit-subtitle">{{ courseUnitSubtitle }}</p>
            </div>
          </div>
          <span class="text-[9px] text-[#7e8f9f]">2026 修订版</span>
        </div>
        <div class="mt-4 flex h-4 overflow-hidden rounded-sm">
          <div class="h-full w-[16%] bg-[#175d94]"></div>
          <div class="h-full w-[19%] bg-[#2f7dab]"></div>
          <div class="h-full w-[22%] bg-[#4f9c94]"></div>
          <div class="h-full w-[25%] bg-[#7baec6]"></div>
          <div class="h-full w-[18%] bg-[#b7cfdf]"></div>
        </div>
        <div class="mt-3 space-y-2">
          <div class="flex items-center justify-between text-[10px]">
            <span class="flex items-center gap-2 text-[#445e73]"><span class="h-2 w-2 rounded-sm bg-[#175d94]"></span>需求工程与 AI 辅助需求分析</span>
            <span class="num text-[#6b8092]">10 学时 · 15.6%</span>
          </div>
          <div class="flex items-center justify-between text-[10px]">
            <span class="flex items-center gap-2 text-[#445e73]"><span class="h-2 w-2 rounded-sm bg-[#2f7dab]"></span>软件体系结构与系统设计</span>
            <span class="num text-[#6b8092]">12 学时 · 18.8%</span>
          </div>
          <div class="flex items-center justify-between text-[10px]">
            <span class="flex items-center gap-2 text-[#445e73]"><span class="h-2 w-2 rounded-sm bg-[#4f9c94]"></span>AI 协同开发与代码评审</span>
            <span class="num text-[#6b8092]">14 学时 · 21.9%</span>
          </div>
          <div class="flex items-center justify-between text-[10px]">
            <span class="flex items-center gap-2 text-[#445e73]"><span class="h-2 w-2 rounded-sm bg-[#7baec6]"></span>测试验证与部署运维</span>
            <span class="num text-[#6b8092]">16 学时 · 25.0%</span>
          </div>
          <div class="flex items-center justify-between text-[10px]">
            <span class="flex items-center gap-2 text-[#445e73]"><span class="h-2 w-2 rounded-sm bg-[#b7cfdf]"></span>工程伦理与项目复盘</span>
            <span class="num text-[#6b8092]">12 学时 · 18.7%</span>
          </div>
        </div>
        <div class="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-[#edf2f6] pt-3"></div>
      </article>

      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-5">
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#b27b2d]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">技能变化对课程更新提示</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">基于 2026 Q3 技能热度自动生成</p>
            </div>
          </div>
          <span class="rounded-sm bg-[#fff7e8] px-2 py-1 text-[9px] text-[#9b6921]">{{ skillHints.length }} 项</span>
        </div>
        <div class="mt-3 divide-y divide-[#edf2f6]">
          <div v-for="hint in skillHints" :key="hint.skill" class="py-2.5">
            <div class="flex items-start justify-between gap-2">
              <div>
                <div class="text-[10.5px] font-medium text-[#345168]">
                  {{ hint.skill }}
                  <span class="ml-1 text-[8px]" :class="hint.high ? 'text-[#a35a3d]' : 'text-[#8a733e]'">{{ hint.growth }}</span>
                </div>
                <p class="mt-1 text-[9px] leading-4 text-[#788c9d]">{{ hint.text }}</p>
              </div>
              <span
                class="shrink-0 rounded-sm px-1.5 py-0.5 text-[8px]"
                :class="hint.high ? 'bg-[#fdeee8] text-[#a95a3b]' : 'bg-[#fff5e5] text-[#96661e]'"
              >{{ hint.high ? '高' : '中' }}</span>
            </div>
            <div class="mt-1.5 flex justify-end">
              <button
                type="button"
                class="rounded border border-[#cfdfea] px-2 py-1 text-[8px] text-[#2c6a91] hover:bg-[#f5fafd]"
                data-test="hint-update-button"
                @click="createUpdateTask(hint.taskName)"
              >生成更新任务</button>
            </div>
          </div>
        </div>
      </article>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#dde6ef] pt-3 text-[9px] text-[#8b99a7]">
      <span>产业数据库与人才需求预测系统 · 课程体系与知识技能点</span>
      <span>课程版本 {{ selectedCurriculum?.versionNo ?? '—' }} · 知识图谱依据 2026 Q3 产业技能标签</span>
    </footer>

    <!-- 新增课程弹窗（原型 courseModal） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#0b2238]/40 p-6"
      :class="courseModalOpen ? 'flex' : 'hidden'"
      @click.self="courseModalOpen = false"
    >
      <div class="w-full max-w-[720px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#17344f]">新增课程</h3>
              <span
                class="rounded-sm border border-[#cfe1f3] bg-[#f4f9ff] px-1.5 py-0.5 text-[9px] text-[#1d67a7]"
                title="学年与版本号由当前课程体系确定"
                data-test="course-year-tag"
              >{{ courseYearTag }}</span>
            </div>
            <p class="mt-1 text-[10px] text-[#8a99a7]">新增课程默认进入「草稿」状态，课程负责人确认提交后进入审核发布流程</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" @click="courseModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="course-form">
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseName">课程名称 <span class="text-[#c05252]">*</span></label>
            <input
              id="newCourseName"
              v-model="courseForm.courseName"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：智能体系统设计"
              data-test="course-input-name"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseCode">课程编码 <span class="text-[#c05252]">*</span></label>
            <input
              id="newCourseCode"
              v-model="courseForm.courseCode"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 font-mono text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：AI-313"
              data-test="course-input-code"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseDirectory">课程目录</label>
            <select
              id="newCourseDirectory"
              v-model="courseForm.catalog"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              data-test="course-input-catalog"
              @change="onCatalogChange"
            >
              <option value="">请选择目录</option>
              <option v-for="stat in catalogStats" :key="stat.catalog" :value="stat.catalog">{{ stat.catalog }}</option>
              <option value="__new">＋ 新增目录…</option>
            </select>
            <input
              v-if="courseForm.catalog === '__new'"
              v-model="newCatalogName"
              class="mt-1.5 h-8 w-full rounded border border-[#bcd8ef] bg-[#f7fbff] px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="输入新目录名称，如：跨专业选修课"
              data-test="course-input-catalog-new"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseTerm">开课学期</label>
            <select
              id="newCourseTerm"
              v-model="courseForm.semester"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              data-test="course-input-semester"
            >
              <option value="">请选择学期</option>
              <option v-for="term in 8" :key="term" :value="`第 ${term} 学期`">第 {{ term }} 学期</option>
            </select>
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseCredit">学分</label>
            <!-- 学分按 DTO 为字符串（'3.0'），用文本输入避免 number 输入自动转数值 -->
            <input
              id="newCourseCredit"
              v-model="courseForm.credit"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              inputmode="decimal"
              placeholder="如：3.0"
              data-test="course-input-credit"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseHours">学时</label>
            <input
              id="newCourseHours"
              v-model.number="courseForm.hours"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="number"
              min="0"
              step="8"
              placeholder="如：48"
              data-test="course-input-hours"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseOwner">课程负责人</label>
            <input
              id="newCourseOwner"
              v-model="courseForm.ownerUserId"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：陈明 · 软件工程课程组"
              data-test="course-input-owner"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseGoal">课程定位与能力目标</label>
            <textarea
              id="newCourseGoal"
              v-model="courseForm.objective"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              rows="3"
              placeholder="描述课程面向的岗位群、核心能力目标与产业技能要求"
              data-test="course-input-objective"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]" for="newCourseSyllabus">课程大纲</label>
            <textarea
              id="newCourseSyllabus"
              v-model="courseForm.syllabus"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              rows="4"
              placeholder="按教学单元列出主要内容、实验安排与考核方式，如：单元一 需求工程（10 学时，含 AI 辅助需求分析实验）"
              data-test="course-input-syllabus"
            ></textarea>
          </div>
          <div class="col-span-2 flex items-start gap-2 rounded-sm border border-[#e1eaf2] bg-[#f8fbfd] px-3 py-2.5">
            <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#2f76a4]" icon="solar:info-circle-bold-duotone"></iconify-icon>
            <p class="text-[9px] leading-4 text-[#72889a]">
              保存后将同步至课程目录与本学年课程体系，可在课程详情中继续补充知识技能点、关联产业技能标签，并生成待审核变更记录。
            </p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#eef3f8] px-5 py-3">
          <span class="text-[9px] text-[#8b9aa7]">带 <span class="text-[#c05252]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]"
              @click="courseModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b95] px-4 text-[10px] font-medium text-white hover:bg-[#0b4b7c]"
              data-test="course-create-button"
              @click="onCreateCourse"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>保存并创建课程
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 修改课程弹窗（原型无编辑弹窗，按原型弹窗样式适配 AC-27 修改进入审批） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#0b2238]/40 p-6"
      :class="courseEditModalOpen ? 'flex' : 'hidden'"
      @click.self="courseEditModalOpen = false"
    >
      <div class="w-full max-w-[720px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#17344f]">修改课程</h3>
              <span class="rounded-sm border border-[#cfe1f3] bg-[#f4f9ff] px-1.5 py-0.5 text-[9px] text-[#1d67a7]">
                {{ selectedCourse?.courseName }} · {{ selectedCourse?.courseCode }}
              </span>
            </div>
            <p class="mt-1 text-[10px] text-[#8a99a7]">维护未正式生效内容，提交后进入审批；版本令牌随修改回传（409 显式防覆盖）</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" @click="courseEditModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="course-update-form">
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">课程名称 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="courseUpdateForm.courseName"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-course-name"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">课程编码 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="courseUpdateForm.courseCode"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 font-mono text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-course-code"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">目录 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="courseUpdateForm.catalog"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-course-catalog"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">学期 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="courseUpdateForm.semester"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-course-semester"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">学分 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="courseUpdateForm.credit"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-course-credit"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">学时 <span class="text-[#c05252]">*</span></label>
            <input
              v-model.number="courseUpdateForm.hours"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="number"
              data-test="update-course-hours"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">负责人 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="courseUpdateForm.ownerUserId"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-course-owner"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">课程定位与能力目标 <span class="text-[#c05252]">*</span></label>
            <textarea
              v-model="courseUpdateForm.objective"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              rows="3"
              data-test="update-course-objective"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">课程大纲 <span class="text-[#c05252]">*</span></label>
            <textarea
              v-model="courseUpdateForm.syllabus"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              rows="4"
              data-test="update-course-syllabus"
            ></textarea>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#eef3f8] px-5 py-3">
          <span class="text-[9px] text-[#8b9aa7]">带 <span class="text-[#c05252]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]"
              @click="courseEditModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b95] px-4 text-[10px] font-medium text-white hover:bg-[#0b4b7c]"
              data-test="course-update-button"
              @click="onUpdateCourse"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>提交课程修改
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 新增知识技能点弹窗（原型 skillModal，含课程内模块新建块 AC-27） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#0b2238]/40 p-6"
      :class="skillModalOpen ? 'flex' : 'hidden'"
      @click.self="skillModalOpen = false"
    >
      <div class="w-full max-w-[680px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#17344f]">新增知识技能点</h3>
              <span class="rounded-sm border border-[#cfe1f3] bg-[#f4f9ff] px-1.5 py-0.5 text-[9px] text-[#1d67a7]">
                {{ selectedCourse?.courseName }} · {{ selectedCourse?.courseCode }}
              </span>
            </div>
            <p class="mt-1 text-[10px] text-[#8a99a7]">技能点将挂载到当前课程，保存后自动参与知识图谱与产业技能标签对齐</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" @click="skillModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="knowledge-point-form">
          <!-- 课程模块（AC-27 课程内技能知识点分组）：原型无模块新建入口，按原型控件样式适配 -->
          <div class="col-span-2 rounded-sm border border-[#e1eaf2] bg-[#f8fbfd] px-3 py-2.5" data-test="module-form">
            <div class="text-[10px] font-semibold text-[#2a4c66]">新建课程内模块（技能点分组）</div>
            <div class="mt-2 grid grid-cols-2 gap-3">
              <div>
                <label class="text-[10px] font-medium text-[#5b7286]">模块名称 <span class="text-[#c05252]">*</span></label>
                <input
                  v-model="moduleForm.moduleName"
                  class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
                  type="text"
                  placeholder="如：AI 协同开发"
                  data-test="module-name"
                />
              </div>
              <div>
                <label class="text-[10px] font-medium text-[#5b7286]">顺序 <span class="text-[#c05252]">*</span></label>
                <input
                  v-model.number="moduleForm.sortNo"
                  class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
                  type="number"
                  data-test="module-sort-no"
                />
              </div>
            </div>
            <button
              type="button"
              class="mt-2 flex h-7 items-center gap-1 rounded border border-[#cfdfea] bg-white px-2.5 text-[9px] font-medium text-[#2c6a91] hover:bg-[#f5fafd]"
              data-test="module-create-button"
              @click="onCreateModule"
            >
              <iconify-icon class="text-[12px]" icon="solar:add-circle-linear"></iconify-icon>新建模块
            </button>
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">技能点编码 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="kpForm.skillPointCode"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 font-mono text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：KP-SE-07"
              data-test="kp-input-skill-code"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">所属模块 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="kpForm.moduleId"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：12（课程内模块 ID）"
              data-test="kp-input-module-id"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">知识技能点名称 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="kpForm.name"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：提示词工程与模型调用规范"
              data-test="kp-input-name"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">能力目标 <span class="text-[#c05252]">*</span></label>
            <textarea
              v-model="kpForm.abilityGoal"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              rows="3"
              placeholder="用可观测的行为描述学生应达到的能力，如：能编写结构化提示词并评估模型输出质量"
              data-test="kp-input-ability-goal"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">关联技能标签 ID（逗号分隔）</label>
            <input
              v-model="kpForm.tagIdsText"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="多个标签 ID 用逗号分隔，如：9001, 9002"
              data-test="kp-input-tag-ids"
            />
          </div>
          <div class="col-span-2 flex items-start gap-2 rounded-sm border border-[#e1eaf2] bg-[#f8fbfd] px-3 py-2.5">
            <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#2f76a4]" icon="solar:info-circle-bold-duotone"></iconify-icon>
            <p class="text-[9px] leading-4 text-[#72889a]">
              保存后技能点会加入下方表格并计入课程知识技能点总数；可在课程调整建议页面继续追踪其与产业岗位要求的对齐情况。
            </p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#eef3f8] px-5 py-3">
          <span class="text-[9px] text-[#8b9aa7]">带 <span class="text-[#c05252]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]"
              @click="skillModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b95] px-4 text-[10px] font-medium text-white hover:bg-[#0b4b7c]"
              data-test="kp-create-button"
              @click="onCreateKnowledgePoint"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>保存技能点
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 修改知识技能点弹窗（原型无编辑弹窗，按原型弹窗样式适配 AC-28 修改进入审批） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#0b2238]/40 p-6"
      :class="skillEditModalOpen ? 'flex' : 'hidden'"
      @click.self="skillEditModalOpen = false"
    >
      <div class="w-full max-w-[680px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#17344f]">修改知识技能点</h3>
              <span class="rounded-sm border border-[#cfe1f3] bg-[#f4f9ff] px-1.5 py-0.5 text-[9px] text-[#1d67a7]">
                {{ selectedCourse?.courseName }} · {{ selectedCourse?.courseCode }}
              </span>
            </div>
            <p class="mt-1 text-[10px] text-[#8a99a7]">tagIds 映射与知识点资料分离提交、版本令牌独立携带（409 显式防覆盖），提交后进入审批</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" @click="skillEditModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="knowledge-point-update-form">
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">知识技能点名称 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="kpUpdateForm.name"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              type="text"
              data-test="update-kp-name"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">能力目标 <span class="text-[#c05252]">*</span></label>
            <textarea
              v-model="kpUpdateForm.abilityGoal"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none focus:border-[#4b8fbf]"
              rows="3"
              data-test="update-kp-ability-goal"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">关联技能标签 ID（逗号分隔）</label>
            <input
              v-model="kpUpdateForm.tagIdsText"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              data-test="update-kp-tag-ids"
            />
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#eef3f8] px-5 py-3">
          <span class="text-[9px] text-[#8b9aa7]">带 <span class="text-[#c05252]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]"
              @click="skillEditModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b95] px-4 text-[10px] font-medium text-white hover:bg-[#0b4b7c]"
              data-test="kp-update-button"
              @click="onUpdateKnowledgePoint"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>提交技能知识点修改
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 新建课程体系弹窗（原型 systemModal） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#0b2238]/40 p-6"
      :class="systemModalOpen ? 'flex' : 'hidden'"
      @click.self="systemModalOpen = false"
    >
      <div class="w-full max-w-[560px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#17344f]">新建课程体系</h3>
              <span class="rounded-sm border border-[#cfe1f3] bg-[#f4f9ff] px-1.5 py-0.5 text-[9px] text-[#1d67a7]">课程治理</span>
            </div>
            <p class="mt-1 text-[10px] text-[#8a99a7]">创建后可在页面顶部「课程体系筛选」中按学年与版本号切换查看</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" @click="systemModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid grid-cols-2 gap-3.5 px-5 py-4" data-test="curriculum-form">
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">专业名称 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="curriculumForm.majorName"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：人工智能技术应用"
              data-test="curriculum-major-name"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">学年 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="curriculumForm.academicYear"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：2027-2028"
              data-test="curriculum-academic-year"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#5b7286]">版本号 <span class="text-[#c05252]">*</span></label>
            <input
              v-model="curriculumForm.versionNo"
              class="mt-1.5 h-8 w-full rounded border border-[#d5e0ea] bg-white px-2.5 text-[11px] text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              type="text"
              placeholder="如：V4.0"
              data-test="curriculum-version-no"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#5b7286]">备注</label>
            <textarea
              v-model="curriculumForm.remark"
              class="mt-1.5 w-full resize-none rounded border border-[#d5e0ea] bg-white px-2.5 py-2 text-[11px] leading-5 text-[#2d4358] outline-none placeholder:text-[#a6b2be] focus:border-[#4b8fbf]"
              rows="3"
              placeholder="如：依据 2027 版人才培养方案修订，新增 AI 应用方向"
              data-test="curriculum-remark"
            ></textarea>
          </div>
          <div class="col-span-2 flex items-start gap-2 rounded-sm border border-[#e1eaf2] bg-[#f8fbfd] px-3 py-2.5">
            <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#2f76a4]" icon="solar:info-circle-bold-duotone"></iconify-icon>
            <p class="text-[9px] leading-4 text-[#72889a]">
              新课程体系默认从空目录开始，可在其中继续新增课程目录与知识技能点，并生成独立的版本变更记录。
            </p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#eef3f8] px-5 py-3">
          <span class="text-[9px] text-[#8b9aa7]">带 <span class="text-[#c05252]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]"
              @click="systemModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b95] px-4 text-[10px] font-medium text-white hover:bg-[#0b4b7c]"
              data-test="curriculum-create-button"
              @click="onCreateCurriculum"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>创建课程体系
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
/* 墨刀原型 curriculum.html <style> 内容区自定义类（.content-scroll/.side-scroll 属 App 外壳，由 App.vue 提供） */
.num {
  font-variant-numeric: tabular-nums;
}
.course-scroll {
  scrollbar-width: thin;
  scrollbar-color: #d9e3ed transparent;
}
.course-scroll::-webkit-scrollbar {
  width: 4px;
}
.course-scroll::-webkit-scrollbar-thumb {
  background: #d9e3ed;
  border-radius: 8px;
}
</style>
