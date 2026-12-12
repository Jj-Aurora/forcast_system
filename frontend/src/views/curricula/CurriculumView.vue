<!-- Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程页（tasks.md T314，来源 spec.md#REQ-21/REQ-22、spec.md#AC-27/AC-28）
     Implements: [REQ-21] [AC-52] 课程体系删除（tasks.md T513，2026-12-11 用户裁决）：软删除，
     仅限无课程体系，确认后执行；已删除体系从筛选列表移除（后端置已删除状态，数据保留可追溯）。
     课程体系/课程/课程模块/技能知识点四层层次维护；课程模块作为课程内技能知识点分组保存；
     技能知识点与技能标签作为不同对象展示（tagIds 仅存 ID 映射可追溯，名称单一字段不拆分）；
     保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改直接成为正式内容，不再进入审批流；
     必填不完整不静默提交（前端提示 + 后端 422 双重）；409/422/503 显式分类不吞错（plan.md#3.7）。
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） curriculum.html <main> 内容区 + 弹窗复刻（Tailwind 工具类 + solar:* 图标）；
     原型脚本函数映射为 Vue 方法（switchCourseSystem→onSwitchCourseSystem、filterCourseList→courseKeyword 过滤、
     openCourseModal/submitCourse→openCourseModal/onCreateCourse、openSkillModal/submitSkillPoint→openSkillModal/onCreateKnowledgePoint、
     openModal/createCourseSystem→openSystemModal/onCreateCurriculum、syncSkillTags→onSyncSkillTags；
     「发起更新」与 /course-updates 审批页随维护→建议→审批链路裁撤删除）。 -->
<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import { listSkillTags, type SkillTagView } from '../../services/tagAdminClient';
import {
  createCourse,
  createCourseModule,
  createCurriculum,
  createKnowledgePoint,
  deleteCurriculum,
  getCourse,
  listCourseModules,
  listCourses,
  listCurricula,
  listKnowledgePoints,
  updateCourse,
  updateKnowledgePoint,
  type CourseModuleSaveRequest,
  type CourseModuleView,
  type CourseSaveRequest,
  type CourseUpdateRequest,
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

const toast = useToast();
const route = useRoute();

// —— 课程体系层（REQ-21：专业名称、学年、版本号、备注）——
const curriculaLoading = ref(true);
const curriculaError = ref('');
const curricula = ref<CurriculumView[]>([]);
const selectedCurriculumId = ref('');
const curriculumDeleting = ref(false);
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

// —— 课程模块层（REQ-21：模块位于课程内，用于分组技能知识点；课程详情「课程模块」区可见性）——
const moduleForm = ref<CourseModuleSaveRequest>({ moduleName: '', sortNo: 1 });
const modulesLoading = ref(false);
const modulesError = ref('');
const modules = ref<CourseModuleView[]>([]);

// —— 技能知识点层（REQ-22：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签）——
const knowledgePointsLoading = ref(false);
const knowledgePointsError = ref('');
const knowledgePoints = ref<KnowledgePointView[]>([]);
const selectedKnowledgePointId = ref('');
const kpForm = ref({ skillPointCode: '', moduleId: '', name: '', abilityGoal: '', tagIds: [] as string[] });
const kpUpdateForm = ref({ name: '', abilityGoal: '', tagIds: [] as string[], version: '' });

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
  // 后端 remark/updatedAt 可为 null（新建留空备注、formatTime 未落值）：空安全展示，不中断渲染（plan.md#3.7）
  const remark = (item.remark ?? '').trim() === '' ? '' : ` · 备注：${item.remark}`;
  const updatedAtText = item.updatedAt == null ? '—' : item.updatedAt.slice(0, 10);
  return `版本 ${item.versionNo} · 最近一次课程更新 ${updatedAtText}${remark}`;
});

/** 原型 openCourseModal 的学年/版本标签：取自当前课程体系 */
const courseYearTag = computed(() => {
  const item = selectedCurriculum.value;
  return item === null ? '' : `${item.academicYear} 学年 · ${item.versionNo}`;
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

/** 课程内模块列表（GET /courses/{id}/modules，课程详情「课程模块」区） */
async function loadModules(courseId: string): Promise<void> {
  modulesLoading.value = true;
  modulesError.value = '';
  try {
    modules.value = await listCourseModules(courseId);
  } catch (error) {
    modulesError.value = toUserMessage(error);
  } finally {
    modulesLoading.value = false;
  }
}

// 原型 switchCourseSystem：按学年与版本号切换课程体系（下拉 change），切换后加载该体系课程
async function onSwitchCourseSystem(event: Event): Promise<void> {
  const curriculumId = (event.target as HTMLSelectElement).value;
  selectedCurriculumId.value = curriculumId;
  selectedCourseId.value = '';
  selectedKnowledgePointId.value = '';
  knowledgePoints.value = [];
  modules.value = [];
  await loadCourses(curriculumId);
  const item = selectedCurriculum.value;
  if (item !== null) {
    toast.showToast(`已切换至《${item.majorName}》${item.academicYear} 学年 ${item.versionNo} 课程体系`);
  }
}

// Implements: [REQ-21] [AC-52] 删除课程体系（软删除，仅限无课程体系）：确认后执行，409/404 显式提示不吞错
async function onDeleteCurriculum(): Promise<void> {
  const item = selectedCurriculum.value;
  if (item === null || curriculumDeleting.value) return;
  if (
    !window.confirm(
      `确认删除课程体系《${item.majorName}》${item.academicYear} 学年 ${item.versionNo}？删除后从列表移除（软删除保留数据），体系下有课程时将被拒绝。`,
    )
  ) {
    return;
  }
  curriculumDeleting.value = true;
  curriculaError.value = '';
  try {
    await deleteCurriculum(item.id);
  } catch (error) {
    // 删除 409（仍有课程）/404 显式分类提示（plan.md#3.7），不套"版本冲突"前缀
    curriculaError.value =
      error instanceof ApiError ? error.message : `操作失败：${(error as Error).message}；请修正后重试`;
    curriculumDeleting.value = false;
    return;
  }
  curriculumDeleting.value = false;
  toast.showToast('课程体系已删除');
  selectedCurriculumId.value = '';
  selectedCourseId.value = '';
  selectedKnowledgePointId.value = '';
  courses.value = [];
  knowledgePoints.value = [];
  modules.value = [];
  await loadCurricula();
}

async function onSelectCourse(course: CourseView): Promise<void> {
  selectedCourseId.value = course.id;
  selectedKnowledgePointId.value = '';
  // 修改课程表单回填当前正式内容与版本令牌（plan.md#3.3 修改必填 version）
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
  await Promise.all([loadModules(course.id), loadKnowledgePoints(course.id)]);
}

function onSelectKnowledgePoint(point: KnowledgePointView): void {
  selectedKnowledgePointId.value = point.id;
  // tagIds 映射与知识点资料分离回填，版本令牌独立携带（AC-28/plan.md#3.3）
  kpUpdateForm.value = {
    name: point.name,
    abilityGoal: point.abilityGoal,
    tagIds: [...point.tagIds],
    version: point.version,
  };
}

// Implements: [AC-27] 保存即生效（2026-12-11 裁决：课程更新免审批）：新建/修改直接成为正式内容
function showSaved(kind: string): void {
  submitSuccess.value = `${kind}已保存，即时生效`;
}

// Implements: [REQ-21] [AC-27] 新建课程体系：必填不完整不静默提交（前端提示），保存即生效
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
    await createCurriculum({
      majorName: input.majorName.trim(),
      academicYear: input.academicYear.trim(),
      versionNo: input.versionNo.trim(),
      remark: input.remark.trim(),
    });
    showSaved('课程体系');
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

// Implements: [REQ-21] [AC-27] 新建课程（原型 submitCourse）：必填不完整不静默提交（前端提示），保存即生效
// 入口守卫（2026-12-12 用户报障「未选课程体系提交新增课程报服务器内部错误」）：空体系 ID 会拼出
//   /curricula/courses 撞 405 被 500 兜底误导，故未选体系禁用入口且提交前显式拦截（plan.md#3.7 失败显式）
async function onCreateCourse(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  if (selectedCurriculumId.value === '') {
    submitError.value = '请先在「课程体系筛选」中选择课程体系，再新建课程（课程必须归属于某个课程体系）；选择后重新提交';
    return;
  }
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
    await createCourse(selectedCurriculumId.value, input);
    showSaved('课程');
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  courseForm.value = { ...EMPTY_COURSE };
  newCatalogName.value = '';
  courseModalOpen.value = false;
  await loadCourses(selectedCurriculumId.value);
}

// Implements: [REQ-21] [AC-27] 修改课程（保存即生效）：版本令牌必填回传，409 显式防覆盖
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
    await updateCourse(course.id, { ...courseUpdateForm.value });
    showSaved('课程');
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  courseEditModalOpen.value = false;
  await loadCourses(selectedCurriculumId.value);
}

// Implements: [REQ-21] [AC-27] 新建课程内模块（技能知识点分组）：保存即生效
async function onCreateModule(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = moduleForm.value;
  if (input.moduleName.trim() === '' || !Number.isInteger(input.sortNo)) {
    submitError.value = '必填信息不完整（模块名称、顺序），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  try {
    await createCourseModule(selectedCourseId.value, { moduleName: input.moduleName.trim(), sortNo: input.sortNo });
    showSaved('课程模块');
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  moduleForm.value = { moduleName: '', sortNo: 1 };
  await loadModules(selectedCourseId.value);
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
  kpForm.value = { skillPointCode: nextSkillCode(), moduleId: '', name: '', abilityGoal: '', tagIds: [] };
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
    input.abilityGoal.trim() === '' ||
    input.tagIds.length === 0
  ) {
    submitError.value = '必填信息不完整（技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  // 原型 submitSkillPoint 编码查重：重复编码显式提示（原型文案），不重复创建
  const code = input.skillPointCode.trim().toUpperCase();
  if (knowledgePoints.value.some((point) => point.skillPointCode.trim().toUpperCase() === code)) {
    submitError.value = `技能点编码「${code}」已存在，请更换`;
    return;
  }
  try {
    await createKnowledgePoint(selectedCourseId.value, {
      skillPointCode: input.skillPointCode.trim(),
      moduleId: input.moduleId.trim(),
      name: input.name.trim(),
      abilityGoal: input.abilityGoal.trim(),
      tagIds: input.tagIds,
    });
    showSaved('技能知识点');
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  kpForm.value = { skillPointCode: '', moduleId: '', name: '', abilityGoal: '', tagIds: [] };
  skillModalOpen.value = false;
  await loadKnowledgePoints(selectedCourseId.value);
}

// Implements: [REQ-22] [AC-28] 修改技能知识点及关联：tagIds 映射与知识点资料分离提交、版本令牌独立携带（409 显式防覆盖）
async function onUpdateKnowledgePoint(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = kpUpdateForm.value;
  if (input.name.trim() === '' || input.abilityGoal.trim() === '' || input.tagIds.length === 0) {
    submitError.value = '必填信息不完整（知识技能点名称、能力目标、关联技能标签），不得静默保存为正式内容（AC-27）；请补全后重新提交';
    return;
  }
  try {
    await updateKnowledgePoint(selectedKnowledgePointId.value, {
      name: input.name.trim(),
      abilityGoal: input.abilityGoal.trim(),
      tagIds: input.tagIds,
      version: input.version,
    });
    showSaved('技能知识点');
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  skillEditModalOpen.value = false;
  await loadKnowledgePoints(selectedCourseId.value);
}

// Implements: [REQ-19] [AC-28] 同步产业技能标签（原型 syncSkillTags）：重新拉取标准技能标签对齐映射，
//   既有能力无「标签同步」写接口，不伪造落库；失败显式走 tags-error，不报成功
async function onSyncSkillTags(): Promise<void> {
  await loadTags();
  if (tagsError.value !== '') return;
  toast.showToast(`已同步 ${skillTags.value.length} 项产业技能标签`);
}

// Implements: [REQ-21] 「查看课程」带参定位（调整页跳转 ?curriculumId&courseId）：自动选中课程体系与课程，
//   目标不存在显式提示不静默；仅给 courseId 时经课程详情回查所属课程体系（GET /courses/{id}）
async function applyRouteTarget(): Promise<void> {
  const curriculumIdParam = route.query.curriculumId;
  const courseIdParam = route.query.courseId;
  const courseId = typeof courseIdParam === 'string' ? courseIdParam : '';
  let curriculumId = typeof curriculumIdParam === 'string' ? curriculumIdParam : '';
  if (courseId !== '' && curriculumId === '') {
    try {
      curriculumId = (await getCourse(courseId)).curriculumId;
    } catch (error) {
      coursesError.value = toUserMessage(error);
      return;
    }
  }
  if (curriculumId !== '') {
    if (!curricula.value.some((item) => item.id === curriculumId)) {
      curriculaError.value = `定位目标课程体系 ${curriculumId} 不在当前可维护列表（可能已删除），请手动选择课程体系`;
      return;
    }
    selectedCurriculumId.value = curriculumId;
    await loadCourses(curriculumId);
  }
  if (courseId === '') return;
  const target = courses.value.find((item) => item.id === courseId);
  if (target == null) {
    coursesError.value = `定位目标课程 ${courseId} 不在所选课程体系下，请手动选择课程`;
    return;
  }
  await onSelectCourse(target);
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown);
  void (async () => {
    await loadCurricula();
    await applyRouteTarget();
  })();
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
        <div class="flex items-center gap-2 text-[10px] text-[#9daab7]">
          <span class="rounded-sm bg-[#172a3d] px-2 py-1 font-medium text-[#a1c2db]">课程治理</span>
          <span>课程 → 知识技能点 → 能力目标 → 产业技能标签</span>
        </div>
        <h2 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#c1d3e7]">课程体系与知识技能点</h2>
        <p class="mt-1.5 text-[12px] text-[#9eaab5]">
          维护软件工程专业课程、课程大纲与知识技能点，追踪产业技能变化对课程内容的更新提示。
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]"
          data-test="create-system"
          @click="systemModalOpen = true"
        >
          <iconify-icon class="text-[14px]" icon="solar:folder-with-files-linear"></iconify-icon>新建课程体系
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#243849] bg-[#102435] px-3 text-[11px] font-medium text-[#a4c4dd] hover:bg-[#102637] disabled:cursor-not-allowed disabled:opacity-50"
          data-test="create-course"
          :disabled="selectedCurriculumId === ''"
          :title="selectedCurriculumId === '' ? '请先在「课程体系筛选」中选择课程体系' : '新增课程'"
          @click="openCourseModal"
        >
          <iconify-icon class="text-[14px]" icon="solar:add-circle-linear"></iconify-icon>新增课程
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]"
          data-test="sync-skill-tags"
          @click="onSyncSkillTags"
        >
          <iconify-icon class="text-[14px]" icon="solar:refresh-circle-linear"></iconify-icon>同步产业技能标签
        </button>
      </div>
    </section>

    <!-- 提交反馈（AC-27 保存结果 / 失败显式；AC-28 标签服务失败） -->
    <p
      v-if="submitSuccess !== ''"
      class="state-success mt-3 rounded-sm border border-[#24493a] bg-[#123425] px-3 py-2 text-[10px]"
      role="status"
      aria-live="polite"
      data-test="submit-success"
    >{{ submitSuccess }}</p>
    <p
      v-if="submitError !== ''"
      class="state-error mt-3 rounded-sm border border-[#c05959] bg-[#351010] px-3 py-2 text-[10px]"
      role="alert"
      data-test="submit-error"
    >{{ submitError }}</p>
    <p
      v-if="tagsError !== ''"
      class="state-error mt-3 rounded-sm border border-[#c05959] bg-[#351010] px-3 py-2 text-[10px]"
      role="alert"
      data-test="tags-error"
    >{{ tagsError }}</p>

    <!-- 课程体系信息栏（REQ-21：课程体系筛选按学年与版本号切换） -->
    <section
      class="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-md border border-[#243849] bg-[#0f2235] px-4 py-3"
      data-test="curricula-section"
    >
      <div class="flex items-center gap-3">
        <div class="grid h-9 w-9 place-items-center rounded bg-[#172c3d]">
          <iconify-icon class="text-[20px] text-[#9ec1da]" icon="solar:book-bookmark-bold-duotone"></iconify-icon>
        </div>
        <div>
          <div class="text-[11px] font-semibold text-[#b1cbdf]" data-test="system-title">{{ systemTitle }}</div>
          <div class="mt-0.5 text-[10px] text-[#9aa8b3]" data-test="system-meta">{{ systemMeta }}</div>
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-3 text-[10px] text-[#a0b0bd]">
        <label class="flex items-center gap-1.5" for="systemFilter">
          <iconify-icon class="text-[13px] text-[#8eb1c8]" icon="solar:filter-linear"></iconify-icon>课程体系筛选
        </label>
        <select
          id="systemFilter"
          class="h-7 rounded border border-[#243949] bg-[#101c30e6] px-2 text-[10px] text-[#a8c3d8] outline-none focus:border-[#2e5f82]"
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
        <button
          type="button"
          class="flex h-7 items-center gap-1 rounded border border-[#bc5c5c] bg-[#101c30e6] px-2.5 text-[10px] font-medium text-[#cf8888] hover:bg-[#351010] disabled:cursor-not-allowed disabled:opacity-50"
          data-test="delete-system"
          :disabled="selectedCurriculumId === '' || curriculumDeleting"
          title="删除当前课程体系（仅限无课程的体系，软删除）"
          @click="onDeleteCurriculum"
        >
          <iconify-icon class="text-[12px]" icon="solar:trash-bin-trash-linear"></iconify-icon>删除课程体系
        </button>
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

    <!-- 指标卡（原型统计卡；数据位以实际数据填充） -->
    <section class="mt-4 grid grid-cols-2 gap-3.5">
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#9daab7]">课程总数</span>
          <iconify-icon class="text-[16px] text-[#91bad5]" icon="solar:book-2-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#bfd3e7]">
          <span data-test="stat-course-total">{{ courses.length }}</span>
          <span class="ml-1 text-[9px] font-normal text-[#919eab]">门</span>
        </div>
        <div class="mt-1 text-[9px] text-[#8d9aa7]">
          <template v-if="catalogStats.length > 0">
            <span v-for="(stat, index) in catalogStats" :key="stat.catalog">
              {{ index > 0 ? ' · ' : '' }}{{ stat.catalog }} {{ stat.count }}
            </span>
          </template>
          <template v-else>暂无课程</template>
        </div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#9daab7]">知识技能点</span>
          <iconify-icon class="text-[16px] text-[#8390c4]" icon="solar:checklist-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#bfd3e7]">
          <span data-test="stat-skill-points">{{ knowledgePoints.length }}</span>
          <span class="ml-1 text-[9px] font-normal text-[#919eab]">项</span>
        </div>
        <div class="mt-1 text-[9px] text-[#8d9aa7]">本版新增 <span data-test="stat-skill-points-new">{{ skillPointNewCount }}</span> 项</div>
      </div>
    </section>

    <!-- 课程目录 + 课程详情 -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <aside
        class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)] xl:col-span-3"
        data-test="courses-section"
      >
        <div class="border-b border-[#243749] p-4">
          <div class="flex items-center justify-between">
            <div>
              <h3 class="text-[13px] font-semibold text-[#bbd1e5]">课程目录</h3>
              <p class="mt-0.5 text-[10px] text-[#8d9ba8]">
                {{ selectedCurriculum === null ? '未选择课程体系' : `${selectedCurriculum.majorName}专业 · ${selectedCurriculum.academicYear}` }}
              </p>
            </div>
            <button
              type="button"
              class="grid h-6 w-6 place-items-center rounded border border-[#243849] text-[#9ca9b4] hover:bg-[#122533] disabled:cursor-not-allowed disabled:opacity-50"
              data-test="course-list-create"
              :disabled="selectedCurriculumId === ''"
              :title="selectedCurriculumId === '' ? '请先在「课程体系筛选」中选择课程体系' : '新增课程'"
              @click="openCourseModal"
            >
              <iconify-icon class="text-[15px]" icon="solar:add-circle-linear"></iconify-icon>
            </button>
          </div>
          <div class="mt-3 flex h-7 items-center gap-1.5 rounded border border-[#243749] bg-[#17262d] px-2">
            <iconify-icon class="text-[13px] text-[#8e9ca9]" icon="solar:magnifer-linear"></iconify-icon>
            <input
              v-model="courseKeyword"
              class="w-full bg-transparent text-[10px] outline-none placeholder:text-[#83919f]"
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
            <div class="px-2 pb-1 pt-2 text-[9px] font-medium tracking-wide text-[#8e9ca9]">
              {{ group.catalog === '' ? '未分目录' : group.catalog }}
              <span class="ml-1 text-[#7e8e9d]">{{ group.courses.length }}</span>
            </div>
            <div class="space-y-0.5">
              <div
                v-for="item in group.courses"
                :key="item.id"
                class="course-item flex items-center gap-2 rounded px-2 py-2"
                :class="item.id === selectedCourseId ? 'bg-[#172c3d]' : 'hover:bg-[#132532]'"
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
                    :class="item.id === selectedCourseId ? 'bg-[#182f3f]' : 'bg-[#1f2d37]'"
                  ></span>
                  <div class="min-w-0 flex-1">
                    <div
                      class="truncate text-[10.5px]"
                      :class="item.id === selectedCourseId ? 'font-semibold text-[#aacadf]' : 'text-[#afbecc]'"
                    >{{ item.courseName }}</div>
                    <div class="mt-0.5 text-[8px] text-[#8a98a4]">
                      {{ item.courseCode }} · {{ item.credit }} 学分 · {{ item.hours }} 学时
                    </div>
                  </div>
                  <!-- Implements: [AC-34] 保存生效后新增内容显示新增标记，既有内容不显示“已更新” -->
                  <span
                    v-if="item.isNew"
                    class="rounded-sm bg-[#3d3117] px-1 text-[8px] text-[#d8bf99]"
                    data-test="course-new-marker"
                  >新增</span>
                  <iconify-icon
                    v-if="item.id === selectedCourseId"
                    class="text-[12px] text-[#96b3c6]"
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
        <div class="border-t border-[#243749] px-4 py-2.5 text-[9px] text-[#8d9aa6]">
          共 <span data-test="course-total">{{ courses.length }}</span> 门课程 · 支持课程与知识图谱双向定位
        </div>
      </aside>

      <article
        class="col-span-12 overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)] xl:col-span-9"
      >
        <p v-if="selectedCourse === null" class="state-info px-5 py-10 text-center text-[11px]" data-test="course-detail-empty">
          请在左侧「课程目录」中选择课程查看详情
        </p>
        <template v-else>
          <!-- 课程详情（REQ-21 课程资料 + REQ-22 技能知识点） -->
          <div class="flex flex-wrap items-start justify-between gap-3 border-b border-[#243749] px-5 py-4">
            <div>
              <div class="flex flex-wrap items-center gap-2">
                <span class="rounded-sm border border-[#243a49] bg-[#102336] px-1.5 py-0.5 text-[9px] font-medium text-[#9fc2db]">
                  {{ selectedCourse.catalog === '' ? '未分目录' : selectedCourse.catalog }}
                </span>
                <span class="text-[9px] text-[#8e9ba7]">课程编码 {{ selectedCourse.courseCode }}</span>
                <span class="rounded-sm bg-[#183c28] px-1.5 py-0.5 text-[9px] text-[#a9decc]">已发布</span>
              </div>
              <h3 class="mt-2 text-[18px] font-semibold text-[#bbd2e5]">{{ selectedCourse.courseName }}</h3>
              <p class="mt-1 text-[10px] text-[#919eaa]">课程负责人：{{ selectedCourse.ownerUserId }}</p>
            </div>
            <div class="flex items-center gap-1.5">
              <button
                type="button"
                class="h-7 rounded border border-[#243849] px-2.5 text-[9px] text-[#a7bac9] hover:bg-[#132532]"
                data-test="edit-course"
                @click="courseEditModalOpen = true"
              >编辑课程</button>
            </div>
          </div>
          <div class="px-5 py-4">
            <div class="rounded-sm border border-[#243849] bg-[#0f2635] px-3.5 py-3">
              <div class="flex items-start gap-2">
                <iconify-icon class="mt-0.5 text-[15px] text-[#92bbd6]" icon="solar:target-bold-duotone"></iconify-icon>
                <div>
                  <div class="text-[10px] font-semibold text-[#afc8db]">课程定位与能力目标</div>
                  <p class="mt-1 text-[9.5px] leading-5 text-[#9facb7]">{{ selectedCourse.objective }}</p>
                </div>
              </div>
            </div>
            <div class="mt-3 grid grid-cols-4 gap-2.5">
              <div class="rounded-sm border border-[#243849] bg-[#101c30e6] px-3 py-2.5">
                <div class="text-[9px] text-[#8f9ca8]">学分 / 学时</div>
                <div class="num mt-1 text-[13px] font-semibold text-[#b4cbde]">{{ selectedCourse.credit }} / {{ selectedCourse.hours }}</div>
              </div>
              <div class="rounded-sm border border-[#243849] bg-[#101c30e6] px-3 py-2.5">
                <div class="text-[9px] text-[#8f9ca8]">开课学期</div>
                <div class="mt-1 text-[12px] font-semibold text-[#b4cbde]">{{ selectedCourse.semester }}</div>
              </div>
              <div class="rounded-sm border border-[#243849] bg-[#101c30e6] px-3 py-2.5">
                <div class="text-[9px] text-[#8f9ca8]">知识技能点</div>
                <div class="num mt-1 text-[13px] font-semibold text-[#b4cbde]">
                  <span data-test="course-skill-point-stat">{{ knowledgePoints.length }}</span> 项
                </div>
              </div>
              <div class="rounded-sm border border-[#243849] bg-[#101c30e6] px-3 py-2.5">
                <div class="text-[9px] text-[#8f9ca8]">产业技能标签</div>
                <div class="num mt-1 text-[13px] font-semibold text-[#b4cbde]">{{ courseTagCount }} 个</div>
              </div>
            </div>

            <!-- 课程模块（REQ-21 课程内技能知识点分组；采纳建议后模块可见性，GET /courses/{id}/modules） -->
            <div class="mt-4 flex items-center justify-between" data-test="course-modules-section">
              <div class="flex items-center gap-2">
                <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
                <h4 class="text-[12px] font-semibold text-[#bbd1e5]">课程模块</h4>
              </div>
            </div>
            <p v-if="modulesLoading" class="state-info mt-2 text-[10px]">课程模块加载中</p>
            <p
              v-if="modulesError !== ''"
              class="state-error mt-2 text-[10px]"
              role="alert"
              data-test="course-modules-error"
            >{{ modulesError }}</p>
            <p
              v-if="!modulesLoading && modulesError === '' && modules.length === 0"
              class="state-info mt-2 text-[10px]"
              data-test="course-modules-empty"
            >暂无课程模块</p>
            <ul v-if="modules.length > 0" class="m-0 mt-2 list-none space-y-1 p-0" data-test="course-module-list">
              <li
                v-for="entry in modules"
                :key="entry.id"
                class="flex flex-wrap items-center gap-2 rounded-sm border border-[#243749] px-2.5 py-1.5 text-[9.5px]"
                :class="entry.isNew ? 'bg-[#172a3d]' : ''"
                data-test="course-module-row"
              >
                <span class="rounded-sm bg-[#172b3d] px-1.5 py-0.5 font-medium text-[#a1c5db]" data-test="course-module-sort">模块 {{ entry.sortNo }}</span>
                <span class="font-medium text-[#b5c9da]" data-test="course-module-name">{{ entry.moduleName }}</span>
                <!-- Implements: [AC-34] 采纳/审批生效后新增内容显示新增标记 -->
                <span
                  v-if="entry.isNew"
                  class="rounded-sm bg-[#3d3117] px-1 text-[8px] text-[#d8bf99]"
                  data-test="course-module-new"
                >新增</span>
                <span class="text-[#8e9ba7]">#{{ entry.id }}</span>
              </li>
            </ul>

            <!-- 知识技能点（REQ-22：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签） -->
            <div class="mt-4 flex items-center justify-between" data-test="knowledge-points-section">
              <div class="flex items-center gap-2">
                <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
                <h4 class="text-[12px] font-semibold text-[#bbd1e5]">知识技能点</h4>
              </div>
              <button
                type="button"
                class="flex items-center gap-1 text-[9px] text-[#9abfd9] hover:underline"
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

            <div class="mt-2 overflow-x-auto rounded border border-[#243749]">
              <table class="w-full min-w-[860px] border-collapse text-left" id="skillPointTable" data-test="skill-table">
                <thead class="bg-[#1c2d39] text-[9px] text-[#9aa6b2]">
                  <tr>
                    <th class="px-3 py-2 font-medium">编码</th>
                    <th class="px-3 py-2 font-medium">知识技能点</th>
                    <th class="px-3 py-2 font-medium">所属模块</th>
                    <th class="px-3 py-2 font-medium">能力目标</th>
                    <th class="px-3 py-2 font-medium">关联技能标签</th>
                    <th class="px-3 py-2 font-medium">操作</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[#243949] text-[9.5px] text-[#aebcca]">
                  <!-- 所属模块单元格承载 AC-27「课程模块作为课程内技能知识点分组」语义（原型表格列） -->
                  <tr
                    v-for="point in knowledgePoints"
                    :key="point.id"
                    class="hover:bg-[#203953]"
                    :class="point.isNew ? 'bg-[#172a3d]' : ''"
                    data-test="knowledge-point-row"
                  >
                    <td class="px-3 py-2.5">
                      <span
                        class="rounded-sm px-1.5 py-0.5 font-mono text-[8.5px]"
                        :class="point.isNew ? 'bg-[#1b2c39] text-[#a5b7c5]' : 'bg-[#17252f] text-[#a5b7c5]'"
                        data-test="kp-skill-code"
                      >{{ point.skillPointCode }}</span>
                    </td>
                    <td class="px-3 py-2.5">
                      <span class="font-medium text-[#b5c9da]" data-test="kp-name">{{ point.name }}</span>
                      <!-- Implements: [AC-34] 保存生效后新增内容显示新增标记，既有内容不显示“已更新” -->
                      <span
                        v-if="point.isNew"
                        class="ml-1 rounded-sm bg-[#3d3117] px-1 text-[8px] text-[#d8bf99]"
                        data-test="kp-new-marker"
                      >新增</span>
                    </td>
                    <td class="px-3 py-2.5" data-test="module-group-id">{{ point.moduleId }}</td>
                    <td class="px-3 py-2.5 leading-4 text-[#9facb7]" data-test="kp-ability-goal">{{ point.abilityGoal }}</td>
                    <td class="px-3 py-2.5">
                      <!-- Implements: [REQ-22] [AC-28] 技能标签与技能知识点为不同对象：仅存 ID 映射，关联可追溯 -->
                      <div class="flex flex-wrap gap-1" data-test="kp-tag-list">
                        <template v-for="tagId in point.tagIds" :key="tagId">
                          <span class="rounded-sm bg-[#17252f] px-1 py-0.5 font-mono text-[8px] text-[#a5b7c5]" data-test="kp-tag-id">{{ tagId }}</span>
                          <span
                            v-if="tagNameOf(tagId) !== ''"
                            class="rounded-sm bg-[#172b3d] px-1 py-0.5 text-[8px] text-[#9dbed6]"
                            data-test="kp-tag-name"
                          >{{ tagNameOf(tagId) }}</span>
                        </template>
                        <span v-if="point.tagIds.length === 0" class="text-[#7f8f9f]">—</span>
                        <!-- Implements: [REQ-22] [AC-28] 关联标签不存在显式提示：原因与恢复方式，不静默忽略 -->
                        <p v-if="missingTagIds(point).length > 0" class="basis-full" role="alert" data-test="kp-tag-missing">
                          关联标签不存在：{{ missingTagIds(point).join('、') }}；该关联不可追溯，请在标准技能标签治理中确认标签后重新关联（AC-28）
                        </p>
                      </div>
                    </td>
                    <td class="px-3 py-2.5">
                      <button
                        type="button"
                        class="flex items-center gap-1 text-[9px] text-[#9abfd9] hover:underline"
                        data-test="kp-select-button"
                        @click="openSkillEditModal(point)"
                      >修改</button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="mt-2 flex items-center justify-between text-[8.5px] text-[#8a98a4]">
              <span>
                显示 <span data-test="skill-shown-count">{{ knowledgePoints.length }}</span> /
                <span data-test="skill-total-count">{{ knowledgePoints.length }}</span> 个知识技能点 · 能力目标采用布鲁姆认知层级校准
              </span>
              <router-link class="text-[#9abfd9] hover:underline" to="/adjustments">查看关联调整建议</router-link>
            </div>
          </div>
        </template>
      </article>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#243749] pt-3 text-[9px] text-[#8f9ba7]">
      <span>产业数据库与人才需求预测系统 · 课程体系与知识技能点</span>
      <span>课程版本 {{ selectedCurriculum?.versionNo ?? '—' }} · 知识图谱依据 2026 Q3 产业技能标签</span>
    </footer>

    <!-- 新增课程弹窗（原型 courseModal） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#182c3f]/40 p-6"
      :class="courseModalOpen ? 'flex' : 'hidden'"
      @click.self="courseModalOpen = false"
    >
      <div class="w-full max-w-[720px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#243849] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#bbd1e5]">新增课程</h3>
              <span
                class="rounded-sm border border-[#243749] bg-[#0f2135] px-1.5 py-0.5 text-[9px] text-[#98bad8]"
                title="学年与版本号由当前课程体系确定"
                data-test="course-year-tag"
              >{{ courseYearTag }}</span>
            </div>
            <p class="mt-1 text-[10px] text-[#8f9ca8]">新增课程默认进入「草稿」状态，课程负责人确认提交后进入审核发布流程</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#162530]" @click="courseModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="course-form">
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseName">课程名称 <span class="text-[#ca7d7d]">*</span></label>
            <input
              id="newCourseName"
              v-model="courseForm.courseName"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：智能体系统设计"
              data-test="course-input-name"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseCode">课程编码 <span class="text-[#ca7d7d]">*</span></label>
            <input
              id="newCourseCode"
              v-model="courseForm.courseCode"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 font-mono text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：AI-313"
              data-test="course-input-code"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseDirectory">课程目录</label>
            <select
              id="newCourseDirectory"
              v-model="courseForm.catalog"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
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
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#0f2235] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="输入新目录名称，如：跨专业选修课"
              data-test="course-input-catalog-new"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseTerm">开课学期</label>
            <select
              id="newCourseTerm"
              v-model="courseForm.semester"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              data-test="course-input-semester"
            >
              <option value="">请选择学期</option>
              <option v-for="term in 8" :key="term" :value="`第 ${term} 学期`">第 {{ term }} 学期</option>
            </select>
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseCredit">学分</label>
            <!-- 学分按 DTO 为字符串（'3.0'），用文本输入避免 number 输入自动转数值 -->
            <input
              id="newCourseCredit"
              v-model="courseForm.credit"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              inputmode="decimal"
              placeholder="如：3.0"
              data-test="course-input-credit"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseHours">学时</label>
            <input
              id="newCourseHours"
              v-model.number="courseForm.hours"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="number"
              min="0"
              step="8"
              placeholder="如：48"
              data-test="course-input-hours"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseOwner">课程负责人</label>
            <input
              id="newCourseOwner"
              v-model="courseForm.ownerUserId"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：陈明 · 软件工程课程组"
              data-test="course-input-owner"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseGoal">课程定位与能力目标</label>
            <textarea
              id="newCourseGoal"
              v-model="courseForm.objective"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              rows="3"
              placeholder="描述课程面向的岗位群、核心能力目标与产业技能要求"
              data-test="course-input-objective"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]" for="newCourseSyllabus">课程大纲</label>
            <textarea
              id="newCourseSyllabus"
              v-model="courseForm.syllabus"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              rows="4"
              placeholder="按教学单元列出主要内容、实验安排与考核方式，如：单元一 需求工程（10 学时，含 AI 辅助需求分析实验）"
              data-test="course-input-syllabus"
            ></textarea>
          </div>
          <div class="col-span-2 flex items-start gap-2 rounded-sm border border-[#243849] bg-[#0f2635] px-3 py-2.5">
            <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#92bbd6]" icon="solar:info-circle-bold-duotone"></iconify-icon>
            <p class="text-[9px] leading-4 text-[#98a6b2]">
              保存后将同步至课程目录与本学年课程体系，可在课程详情中继续补充知识技能点、关联产业技能标签，并生成待审核变更记录。
            </p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#243749] px-5 py-3">
          <span class="text-[9px] text-[#8f9ca7]">带 <span class="text-[#ca7d7d]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#132532]"
              @click="courseModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#427fad] px-4 text-[10px] font-medium text-white hover:bg-[#528fbc]"
              data-test="course-create-button"
              @click="onCreateCourse"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>保存并创建课程
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 修改课程弹窗（原型无编辑弹窗，按原型弹窗样式适配 AC-27 修改保存即生效） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#182c3f]/40 p-6"
      :class="courseEditModalOpen ? 'flex' : 'hidden'"
      @click.self="courseEditModalOpen = false"
    >
      <div class="w-full max-w-[720px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#243849] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#bbd1e5]">修改课程</h3>
              <span class="rounded-sm border border-[#243749] bg-[#0f2135] px-1.5 py-0.5 text-[9px] text-[#98bad8]">
                {{ selectedCourse?.courseName }} · {{ selectedCourse?.courseCode }}
              </span>
            </div>
            <p class="mt-1 text-[10px] text-[#8f9ca8]">修改保存即生效；版本令牌随修改回传（409 显式防覆盖）</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#162530]" @click="courseEditModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="course-update-form">
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">课程名称 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="courseUpdateForm.courseName"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-course-name"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">课程编码 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="courseUpdateForm.courseCode"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 font-mono text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-course-code"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">目录 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="courseUpdateForm.catalog"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-course-catalog"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">学期 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="courseUpdateForm.semester"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-course-semester"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">学分 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="courseUpdateForm.credit"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-course-credit"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">学时 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model.number="courseUpdateForm.hours"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="number"
              data-test="update-course-hours"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">负责人 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="courseUpdateForm.ownerUserId"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-course-owner"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">课程定位与能力目标 <span class="text-[#ca7d7d]">*</span></label>
            <textarea
              v-model="courseUpdateForm.objective"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              rows="3"
              data-test="update-course-objective"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">课程大纲 <span class="text-[#ca7d7d]">*</span></label>
            <textarea
              v-model="courseUpdateForm.syllabus"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              rows="4"
              data-test="update-course-syllabus"
            ></textarea>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#243749] px-5 py-3">
          <span class="text-[9px] text-[#8f9ca7]">带 <span class="text-[#ca7d7d]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#132532]"
              @click="courseEditModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#427fad] px-4 text-[10px] font-medium text-white hover:bg-[#528fbc]"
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
      class="fixed inset-0 z-50 items-center justify-center bg-[#182c3f]/40 p-6"
      :class="skillModalOpen ? 'flex' : 'hidden'"
      @click.self="skillModalOpen = false"
    >
      <div class="w-full max-w-[680px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#243849] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#bbd1e5]">新增知识技能点</h3>
              <span class="rounded-sm border border-[#243749] bg-[#0f2135] px-1.5 py-0.5 text-[9px] text-[#98bad8]">
                {{ selectedCourse?.courseName }} · {{ selectedCourse?.courseCode }}
              </span>
            </div>
            <p class="mt-1 text-[10px] text-[#8f9ca8]">技能点将挂载到当前课程，保存后自动参与知识图谱与产业技能标签对齐</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#162530]" @click="skillModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="knowledge-point-form">
          <!-- 课程模块（AC-27 课程内技能知识点分组）：原型无模块新建入口，按原型控件样式适配 -->
          <div class="col-span-2 rounded-sm border border-[#243849] bg-[#0f2635] px-3 py-2.5" data-test="module-form">
            <div class="text-[10px] font-semibold text-[#afc8db]">新建课程内模块（技能点分组）</div>
            <div class="mt-2 grid grid-cols-2 gap-3">
              <div>
                <label class="text-[10px] font-medium text-[#a3b1be]">模块名称 <span class="text-[#ca7d7d]">*</span></label>
                <input
                  v-model="moduleForm.moduleName"
                  class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
                  type="text"
                  placeholder="如：AI 协同开发"
                  data-test="module-name"
                />
              </div>
              <div>
                <label class="text-[10px] font-medium text-[#a3b1be]">顺序 <span class="text-[#ca7d7d]">*</span></label>
                <input
                  v-model.number="moduleForm.sortNo"
                  class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
                  type="number"
                  data-test="module-sort-no"
                />
              </div>
            </div>
            <button
              type="button"
              class="mt-2 flex h-7 items-center gap-1 rounded border border-[#243a49] bg-[#101c30e6] px-2.5 text-[9px] font-medium text-[#9ac1d9] hover:bg-[#0f2735]"
              data-test="module-create-button"
              @click="onCreateModule"
            >
              <iconify-icon class="text-[12px]" icon="solar:add-circle-linear"></iconify-icon>新建模块
            </button>
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">技能点编码 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="kpForm.skillPointCode"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 font-mono text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：KP-SE-07"
              data-test="kp-input-skill-code"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">所属模块 <span class="text-[#ca7d7d]">*</span></label>
            <!-- 所属模块下拉化（2026-12-12 用户裁决选项 B）：按名称+ID 列出本课程模块，替代手输 ID 被 422 拒绝 -->
            <select
              v-model="kpForm.moduleId"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              data-test="kp-input-module-id"
            >
              <option v-if="modules.length === 0" value="" disabled>暂无课程模块，请先新建课程内模块</option>
              <option v-if="modules.length > 0" value="" disabled>请选择所属模块（课程内模块）</option>
              <option v-for="entry in modules" :key="entry.id" :value="entry.id">{{ entry.moduleName }}（{{ entry.id }}）</option>
            </select>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">知识技能点名称 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="kpForm.name"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：提示词工程与模型调用规范"
              data-test="kp-input-name"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">能力目标 <span class="text-[#ca7d7d]">*</span></label>
            <textarea
              v-model="kpForm.abilityGoal"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              rows="3"
              placeholder="用可观测的行为描述学生应达到的能力，如：能编写结构化提示词并评估模型输出质量"
              data-test="kp-input-ability-goal"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">关联技能标签 <span class="text-[#ca7d7d]">*</span></label>
            <div
              class="mt-1.5 grid max-h-[168px] grid-cols-2 gap-1 overflow-y-auto rounded border border-[#243849] bg-[#101c30e6] p-2"
              data-test="kp-input-tag-ids"
            >
              <label
                v-for="tag in skillTags"
                :key="tag.id"
                class="flex cursor-pointer items-center gap-1.5 rounded px-1.5 py-1 text-[11px] text-[#b8c8d8] hover:bg-[#102336]"
                :class="kpForm.tagIds.includes(tag.id) ? 'bg-[#172b3d]' : ''"
              >
                <input
                  v-model="kpForm.tagIds"
                  :value="tag.id"
                  type="checkbox"
                  class="h-3 w-3 accent-[#a4c4dc]"
                />
                <span class="truncate" :data-test="`kp-tag-option-${tag.id}`">{{ tag.tagName }}</span>
              </label>
              <p v-if="skillTags.length === 0" class="col-span-2 px-1.5 py-1 text-[10px] text-[#8f9ca7]">
                {{ tagsLoaded ? '暂无标准技能标签可选' : '标准技能标签加载中…' }}
              </p>
            </div>
          </div>
          <div class="col-span-2 flex items-start gap-2 rounded-sm border border-[#243849] bg-[#0f2635] px-3 py-2.5">
            <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#92bbd6]" icon="solar:info-circle-bold-duotone"></iconify-icon>
            <p class="text-[9px] leading-4 text-[#98a6b2]">
              保存后技能点会加入下方表格并计入课程知识技能点总数；可在课程调整建议页面继续追踪其与产业岗位要求的对齐情况。
            </p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#243749] px-5 py-3">
          <span class="text-[9px] text-[#8f9ca7]">带 <span class="text-[#ca7d7d]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#132532]"
              @click="skillModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#427fad] px-4 text-[10px] font-medium text-white hover:bg-[#528fbc]"
              data-test="kp-create-button"
              @click="onCreateKnowledgePoint"
            >
              <iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>保存技能点
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 修改知识技能点弹窗（原型无编辑弹窗，按原型弹窗样式适配 AC-28 修改保存即生效） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#182c3f]/40 p-6"
      :class="skillEditModalOpen ? 'flex' : 'hidden'"
      @click.self="skillEditModalOpen = false"
    >
      <div class="w-full max-w-[680px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#243849] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#bbd1e5]">修改知识技能点</h3>
              <span class="rounded-sm border border-[#243749] bg-[#0f2135] px-1.5 py-0.5 text-[9px] text-[#98bad8]">
                {{ selectedCourse?.courseName }} · {{ selectedCourse?.courseCode }}
              </span>
            </div>
            <p class="mt-1 text-[10px] text-[#8f9ca8]">tagIds 映射与知识点资料分离提交、版本令牌独立携带（409 显式防覆盖），修改保存即生效</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#162530]" @click="skillEditModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid max-h-[66vh] grid-cols-2 gap-3.5 overflow-y-auto px-5 py-4" data-test="knowledge-point-update-form">
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">知识技能点名称 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="kpUpdateForm.name"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              type="text"
              data-test="update-kp-name"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">能力目标 <span class="text-[#ca7d7d]">*</span></label>
            <textarea
              v-model="kpUpdateForm.abilityGoal"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none focus:border-[#2e5f82]"
              rows="3"
              data-test="update-kp-ability-goal"
            ></textarea>
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">关联技能标签 <span class="text-[#ca7d7d]">*</span></label>
            <div
              class="mt-1.5 grid max-h-[168px] grid-cols-2 gap-1 overflow-y-auto rounded border border-[#243849] bg-[#101c30e6] p-2"
              data-test="update-kp-tag-ids"
            >
              <label
                v-for="tag in skillTags"
                :key="tag.id"
                class="flex cursor-pointer items-center gap-1.5 rounded px-1.5 py-1 text-[11px] text-[#b8c8d8] hover:bg-[#102336]"
                :class="kpUpdateForm.tagIds.includes(tag.id) ? 'bg-[#172b3d]' : ''"
              >
                <input
                  v-model="kpUpdateForm.tagIds"
                  :value="tag.id"
                  type="checkbox"
                  class="h-3 w-3 accent-[#a4c4dc]"
                />
                <span class="truncate" :data-test="`update-kp-tag-option-${tag.id}`">{{ tag.tagName }}</span>
              </label>
              <p v-if="skillTags.length === 0" class="col-span-2 px-1.5 py-1 text-[10px] text-[#8f9ca7]">
                {{ tagsLoaded ? '暂无标准技能标签可选' : '标准技能标签加载中…' }}
              </p>
            </div>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#243749] px-5 py-3">
          <span class="text-[9px] text-[#8f9ca7]">带 <span class="text-[#ca7d7d]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#132532]"
              @click="skillEditModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#427fad] px-4 text-[10px] font-medium text-white hover:bg-[#528fbc]"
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
      class="fixed inset-0 z-50 items-center justify-center bg-[#182c3f]/40 p-6"
      :class="systemModalOpen ? 'flex' : 'hidden'"
      @click.self="systemModalOpen = false"
    >
      <div class="w-full max-w-[560px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-start justify-between border-b border-[#243849] px-5 py-3.5">
          <div>
            <div class="flex items-center gap-2">
              <h3 class="text-[14px] font-semibold text-[#bbd1e5]">新建课程体系</h3>
              <span class="rounded-sm border border-[#243749] bg-[#0f2135] px-1.5 py-0.5 text-[9px] text-[#98bad8]">课程治理</span>
            </div>
            <p class="mt-1 text-[10px] text-[#8f9ca8]">创建后可在页面顶部「课程体系筛选」中按学年与版本号切换查看</p>
          </div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#162530]" @click="systemModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="grid grid-cols-2 gap-3.5 px-5 py-4" data-test="curriculum-form">
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">专业名称 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="curriculumForm.majorName"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：人工智能技术应用"
              data-test="curriculum-major-name"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">学年 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="curriculumForm.academicYear"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：2027-2028"
              data-test="curriculum-academic-year"
            />
          </div>
          <div class="col-span-1">
            <label class="text-[10px] font-medium text-[#a3b1be]">版本号 <span class="text-[#ca7d7d]">*</span></label>
            <input
              v-model="curriculumForm.versionNo"
              class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              type="text"
              placeholder="如：V4.0"
              data-test="curriculum-version-no"
            />
          </div>
          <div class="col-span-2">
            <label class="text-[10px] font-medium text-[#a3b1be]">备注</label>
            <textarea
              v-model="curriculumForm.remark"
              class="mt-1.5 w-full resize-none rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[11px] leading-5 text-[#b8c8d8] outline-none placeholder:text-[#7e8e9e] focus:border-[#2e5f82]"
              rows="3"
              placeholder="如：依据 2027 版人才培养方案修订，新增 AI 应用方向"
              data-test="curriculum-remark"
            ></textarea>
          </div>
          <div class="col-span-2 flex items-start gap-2 rounded-sm border border-[#243849] bg-[#0f2635] px-3 py-2.5">
            <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#92bbd6]" icon="solar:info-circle-bold-duotone"></iconify-icon>
            <p class="text-[9px] leading-4 text-[#98a6b2]">
              新课程体系默认从空目录开始，可在其中继续新增课程目录与知识技能点，并生成独立的版本变更记录。
            </p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3 border-t border-[#243749] px-5 py-3">
          <span class="text-[9px] text-[#8f9ca7]">带 <span class="text-[#ca7d7d]">*</span> 为必填项</span>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#132532]"
              @click="systemModalOpen = false"
            >取消</button>
            <button
              type="button"
              class="flex h-8 items-center gap-1.5 rounded bg-[#427fad] px-4 text-[10px] font-medium text-white hover:bg-[#528fbc]"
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
  scrollbar-color: #678cb1 transparent;
}
.course-scroll::-webkit-scrollbar {
  width: 4px;
}
.course-scroll::-webkit-scrollbar-thumb {
  background: #678cb1;
  border-radius: 8px;
}
</style>
