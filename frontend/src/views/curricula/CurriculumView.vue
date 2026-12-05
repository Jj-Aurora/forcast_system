<!-- Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程页（tasks.md T314，来源 spec.md#REQ-21/REQ-22、spec.md#AC-27/AC-28）
     课程体系/课程/课程模块/技能知识点四层层次维护；课程模块作为课程内技能知识点分组保存；
     技能知识点与技能标签作为不同对象展示（tagIds 仅存 ID 映射可追溯，名称单一字段不拆分）；
     新建/修改均返回课程更新建议（待审批，专业负责人审批后才成为正式内容）；
     必填不完整不静默提交（前端提示 + 后端 422 双重）；409/422/503 显式分类不吞错（plan.md#3.7）。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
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
    // 409/422/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.status === 422) return `校验未通过：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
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

const submitError = ref('');
const submitSuccess = ref('');

const selectedCourse = computed<CourseView | null>(
  () => courses.value.find((course) => course.id === selectedCourseId.value) ?? null,
);

/** 课程模块作为课程内技能知识点分组（AC-27） */
const moduleGroups = computed<Array<{ moduleId: string; points: KnowledgePointView[] }>>(() => {
  const groups: Array<{ moduleId: string; points: KnowledgePointView[] }> = [];
  for (const point of knowledgePoints.value) {
    const group = groups.find((item) => item.moduleId === point.moduleId);
    if (group === undefined) groups.push({ moduleId: point.moduleId, points: [point] });
    else group.points.push(point);
  }
  return groups;
});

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

async function onSelectCurriculum(curriculumId: string): Promise<void> {
  selectedCurriculumId.value = curriculumId;
  selectedCourseId.value = '';
  selectedKnowledgePointId.value = '';
  knowledgePoints.value = [];
  await loadCourses(curriculumId);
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
    submitError.value = '必填信息不完整（专业名称、学年、版本号），不得静默保存为正式内容（AC-27）';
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

// Implements: [REQ-21] [AC-27] 新建课程：必填不完整不静默提交（前端提示），受理为待审批课程更新建议
async function onCreateCourse(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  if (courseIncomplete(courseForm.value)) {
    submitError.value = '必填信息不完整（名称、编码、目录、学期、学分、学时、负责人、目标、大纲），不得静默保存为正式内容（AC-27）';
    return;
  }
  try {
    showReceipt(await createCourse(selectedCurriculumId.value, { ...courseForm.value }));
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  courseForm.value = { ...EMPTY_COURSE };
  await loadCourses(selectedCurriculumId.value);
}

// Implements: [REQ-21] [AC-27] 修改课程（维护未正式生效内容）：版本令牌必填回传，409 显式防覆盖
async function onUpdateCourse(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const course = selectedCourse.value;
  if (course === null) return;
  if (courseIncomplete(courseUpdateForm.value)) {
    submitError.value = '必填信息不完整（名称、编码、目录、学期、学分、学时、负责人、目标、大纲），不得静默保存为正式内容（AC-27）';
    return;
  }
  try {
    showReceipt(await updateCourse(course.id, { ...courseUpdateForm.value }));
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  await loadCourses(selectedCurriculumId.value);
}

// Implements: [REQ-21] [AC-27] 新建课程内模块（技能知识点分组）：受理为待审批课程更新建议
async function onCreateModule(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = moduleForm.value;
  if (input.moduleName.trim() === '' || !Number.isInteger(input.sortNo)) {
    submitError.value = '必填信息不完整（模块名称、顺序），不得静默保存为正式内容（AC-27）';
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

// Implements: [REQ-22] [AC-27] 新建技能知识点及标签关联：必填不完整不静默提交；关联标签 422 显式暴露不吞错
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
    submitError.value = '必填信息不完整（技能点编码、所属模块、知识技能点名称、能力目标），不得静默保存为正式内容（AC-27）';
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
  await loadKnowledgePoints(selectedCourseId.value);
}

// Implements: [REQ-22] [AC-28] 修改技能知识点及关联：tagIds 映射与知识点资料分离提交、版本令牌独立携带（409 显式防覆盖）
async function onUpdateKnowledgePoint(): Promise<void> {
  submitError.value = '';
  submitSuccess.value = '';
  const input = kpUpdateForm.value;
  if (input.name.trim() === '' || input.abilityGoal.trim() === '') {
    submitError.value = '必填信息不完整（知识技能点名称、能力目标），不得静默保存为正式内容（AC-27）';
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
  await loadKnowledgePoints(selectedCourseId.value);
}

onMounted(() => {
  void loadCurricula();
});
</script>

<template>
  <section>
    <h1>课程维护</h1>

    <!-- 课程体系层（REQ-21：专业名称、学年、版本号、备注） -->
    <section data-test="curricula-section">
      <h2>课程体系</h2>
      <p v-if="curriculaLoading">加载中</p>
      <p v-if="curriculaError !== ''" role="alert" data-test="curricula-error">{{ curriculaError }}</p>
      <p v-if="!curriculaLoading && curriculaError === '' && curricula.length === 0" data-test="curricula-empty">暂无课程体系</p>
      <ul>
        <li v-for="item in curricula" :key="item.id" data-test="curriculum-row">
          <button type="button" data-test="curriculum-select-button" @click="onSelectCurriculum(item.id)">查看课程</button>
          <span>{{ item.majorName }} / {{ item.academicYear }} / {{ item.versionNo }} / {{ item.remark }}</span>
        </li>
      </ul>
      <section data-test="curriculum-form">
        <h3>新建课程体系</h3>
        <label>专业名称<input v-model="curriculumForm.majorName" data-test="curriculum-major-name" /></label>
        <label>学年<input v-model="curriculumForm.academicYear" data-test="curriculum-academic-year" /></label>
        <label>版本号<input v-model="curriculumForm.versionNo" data-test="curriculum-version-no" /></label>
        <label>备注<input v-model="curriculumForm.remark" data-test="curriculum-remark" /></label>
        <button type="button" data-test="curriculum-create-button" @click="onCreateCurriculum">新建课程体系</button>
      </section>
    </section>

    <!-- 课程层（REQ-21：名称、编码、目录、学期、学分、学时、负责人、目标、大纲） -->
    <section v-if="selectedCurriculumId !== ''" data-test="courses-section">
      <h2>课程</h2>
      <p v-if="coursesLoading">加载中</p>
      <p v-if="coursesError !== ''" role="alert" data-test="courses-error">{{ coursesError }}</p>
      <p v-if="!coursesLoading && coursesError === '' && courses.length === 0" data-test="courses-empty">暂无课程</p>
      <ul>
        <li v-for="item in courses" :key="item.id" data-test="course-row">
          <button type="button" data-test="course-select-button" @click="onSelectCourse(item)">查看技能知识点</button>
          <span>{{ item.courseName }} / {{ item.courseCode }} / {{ item.catalog }} / {{ item.semester }} / {{ item.credit }} 学分 / {{ item.hours }} 学时 / {{ item.ownerUserId }}</span>
        </li>
      </ul>
      <section data-test="course-form">
        <h3>新建课程</h3>
        <label>课程名称<input v-model="courseForm.courseName" data-test="course-input-name" /></label>
        <label>课程编码<input v-model="courseForm.courseCode" data-test="course-input-code" /></label>
        <label>目录<input v-model="courseForm.catalog" data-test="course-input-catalog" /></label>
        <label>学期<input v-model="courseForm.semester" data-test="course-input-semester" /></label>
        <label>学分<input v-model="courseForm.credit" data-test="course-input-credit" /></label>
        <label>学时<input v-model.number="courseForm.hours" type="number" data-test="course-input-hours" /></label>
        <label>负责人<input v-model="courseForm.ownerUserId" data-test="course-input-owner" /></label>
        <label>课程定位与能力目标<textarea v-model="courseForm.objective" data-test="course-input-objective" /></label>
        <label>课程大纲<textarea v-model="courseForm.syllabus" data-test="course-input-syllabus" /></label>
        <button type="button" data-test="course-create-button" @click="onCreateCourse">新建课程</button>
      </section>
      <section v-if="selectedCourse !== null" data-test="course-update-form">
        <h3>修改课程（未正式生效内容，进入审批）</h3>
        <label>课程名称<input v-model="courseUpdateForm.courseName" data-test="update-course-name" /></label>
        <label>课程编码<input v-model="courseUpdateForm.courseCode" data-test="update-course-code" /></label>
        <label>目录<input v-model="courseUpdateForm.catalog" data-test="update-course-catalog" /></label>
        <label>学期<input v-model="courseUpdateForm.semester" data-test="update-course-semester" /></label>
        <label>学分<input v-model="courseUpdateForm.credit" data-test="update-course-credit" /></label>
        <label>学时<input v-model.number="courseUpdateForm.hours" type="number" data-test="update-course-hours" /></label>
        <label>负责人<input v-model="courseUpdateForm.ownerUserId" data-test="update-course-owner" /></label>
        <label>课程定位与能力目标<textarea v-model="courseUpdateForm.objective" data-test="update-course-objective" /></label>
        <label>课程大纲<textarea v-model="courseUpdateForm.syllabus" data-test="update-course-syllabus" /></label>
        <button type="button" data-test="course-update-button" @click="onUpdateCourse">提交课程修改</button>
      </section>
    </section>

    <!-- 课程模块层（AC-27：课程模块作为课程内技能知识点分组保存） -->
    <section v-if="selectedCourseId !== ''" data-test="modules-section">
      <h2>课程模块（课程内技能知识点分组）</h2>
      <section data-test="module-form">
        <h3>新建课程内模块</h3>
        <label>模块名称<input v-model="moduleForm.moduleName" data-test="module-name" /></label>
        <label>顺序<input v-model.number="moduleForm.sortNo" type="number" data-test="module-sort-no" /></label>
        <button type="button" data-test="module-create-button" @click="onCreateModule">新建模块</button>
      </section>
      <p v-if="knowledgePointsLoading">加载中</p>
      <p v-if="knowledgePointsError !== ''" role="alert" data-test="knowledge-points-error">{{ knowledgePointsError }}</p>
      <p v-if="!knowledgePointsLoading && knowledgePointsError === '' && knowledgePoints.length === 0" data-test="knowledge-points-empty">
        暂无技能知识点
      </p>
      <section v-for="group in moduleGroups" :key="group.moduleId" data-test="module-group">
        <h3>模块：<span data-test="module-group-id">{{ group.moduleId }}</span></h3>
        <ul>
          <li v-for="point in group.points" :key="point.id" data-test="knowledge-point-row">
            <button type="button" data-test="kp-select-button" @click="onSelectKnowledgePoint(point)">修改</button>
            <span data-test="kp-skill-code">{{ point.skillPointCode }}</span>
            <!-- 名称只使用一个字段，不拆分为知识点名称和技能点名称（REQ-22） -->
            <span data-test="kp-name">{{ point.name }}</span>
            <span data-test="kp-ability-goal">{{ point.abilityGoal }}</span>
            <!-- Implements: [REQ-22] [AC-28] 技能标签与技能知识点为不同对象：仅存 ID 映射，关联可追溯 -->
            <span data-test="kp-tag-list">
              关联技能标签（独立对象，仅 ID 映射可追溯）：
              <ul>
                <li v-for="tagId in point.tagIds" :key="tagId" data-test="kp-tag-id">{{ tagId }}</li>
              </ul>
            </span>
          </li>
        </ul>
      </section>
    </section>

    <!-- 技能知识点维护（REQ-22：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签） -->
    <section v-if="selectedCourseId !== ''" data-test="knowledge-points-section">
      <h2>技能知识点维护</h2>
      <section data-test="knowledge-point-form">
        <h3>新建技能知识点</h3>
        <label>技能点编码<input v-model="kpForm.skillPointCode" data-test="kp-input-skill-code" /></label>
        <label>所属模块<input v-model="kpForm.moduleId" data-test="kp-input-module-id" /></label>
        <label>知识技能点名称<input v-model="kpForm.name" data-test="kp-input-name" /></label>
        <label>能力目标<textarea v-model="kpForm.abilityGoal" data-test="kp-input-ability-goal" /></label>
        <label>关联技能标签 ID（逗号分隔）<input v-model="kpForm.tagIdsText" data-test="kp-input-tag-ids" /></label>
        <button type="button" data-test="kp-create-button" @click="onCreateKnowledgePoint">新建技能知识点</button>
      </section>
      <section v-if="selectedKnowledgePointId !== ''" data-test="knowledge-point-update-form">
        <h3>修改技能知识点（tagIds 映射与资料分离，进入审批）</h3>
        <label>知识技能点名称<input v-model="kpUpdateForm.name" data-test="update-kp-name" /></label>
        <label>能力目标<textarea v-model="kpUpdateForm.abilityGoal" data-test="update-kp-ability-goal" /></label>
        <label>关联技能标签 ID（逗号分隔）<input v-model="kpUpdateForm.tagIdsText" data-test="update-kp-tag-ids" /></label>
        <button type="button" data-test="kp-update-button" @click="onUpdateKnowledgePoint">提交技能知识点修改</button>
      </section>
    </section>

    <p v-if="submitSuccess !== ''" data-test="submit-success">{{ submitSuccess }}</p>
    <p v-if="submitError !== ''" role="alert" data-test="submit-error">{{ submitError }}</p>
  </section>
</template>
