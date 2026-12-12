// Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程页组件测试（tasks.md T313，测试先行）
// Implements: [REQ-21] [AC-52] 课程体系删除交互测试（tasks.md T513，2026-12-11 用户裁决）：
//   确认后软删除并刷新列表；体系下仍有课程 409 显式提示不吞错（spec.md#AC-52）。
// 来源：spec.md#REQ-21（课程体系/课程/模块/知识点层次维护，必要信息不完整不得静默保存为正式内容）、
// spec.md#REQ-22（技能知识点字段：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签；名称不拆分）、
// spec.md#AC-27（课程模块作为课程内技能知识点分组保存；保存即生效〔2026-12-11 裁决：课程更新免审批〕）、
// spec.md#AC-28（技能知识点与技能标签作为不同对象展示且关联可追溯）、
// plan.md#3.3（版本令牌参数 409 防覆盖）、plan.md#3.7（409/422/503 显式分类，禁吞错）。
// 课程模块可见性（2026-12-12 用户报障「采纳建议后看不到生效」）：课程详情补「课程模块」展示区
//   （GET /courses/{id}/modules），并支持 /curricula?curriculumId&courseId 带参定位（调整页「查看课程」）。
// 课程体系切换健壮性（2026-12-12 用户报障「切换新增的课程体系切换不了」）：后端 remark/updatedAt 可为 null
//   （新建留空备注），systemMeta 空安全显式空态，切换不因渲染异常中断（plan.md#3.7 失败显式）。
// 所属模块下拉化（2026-12-12 用户裁决选项 B）：手输模块 ID 改为下拉选择本课程模块（名称+ID），
//   无模块显式提示先新建，杜绝「模块名称当 ID 手输」被 422 拒绝（spec.md#REQ-22、plan.md#3.7 失败显式）。
// 组件测试 mock Client 层（curriculumClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
// 原型操作复刻（curriculum.html）：switchCourseSystem→课程体系筛选下拉（system-filter）、
// submitCourse→新增课程弹窗、syncSkillTags→同步产业技能标签、
// filterCourseList→课程目录搜索（course-search）。「发起更新」与 /course-updates 审批页
// 随维护→建议→审批链路裁撤删除（2026-12-11 裁决）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { useRoute } from 'vue-router';
import knowledgePointSampleJson from '../../../../contracts/knowledge-point.sample.json';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import type {
  CourseModuleView,
  CourseView,
  CurriculumView as CurriculumViewDto,
  KnowledgePointView,
} from '../../services/curriculumClient';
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
} from '../../services/curriculumClient';
import { listSkillTags, type SkillTagView } from '../../services/tagAdminClient';
import CurriculumView from './CurriculumView.vue';

vi.mock('../../services/curriculumClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/curriculumClient')>();
  return {
    ...actual,
    listCurricula: vi.fn(),
    createCurriculum: vi.fn(),
    deleteCurriculum: vi.fn(),
    listCourses: vi.fn(),
    createCourse: vi.fn(),
    getCourse: vi.fn(),
    updateCourse: vi.fn(),
    createCourseModule: vi.fn(),
    listCourseModules: vi.fn(),
    listKnowledgePoints: vi.fn(),
    createKnowledgePoint: vi.fn(),
    updateKnowledgePoint: vi.fn(),
  };
});

vi.mock('../../services/tagAdminClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/tagAdminClient')>();
  return { ...actual, listSkillTags: vi.fn() };
});

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-router')>()),
  useRoute: vi.fn(),
}));

const listCurriculaMock = vi.mocked(listCurricula);
const createCurriculumMock = vi.mocked(createCurriculum);
const deleteCurriculumMock = vi.mocked(deleteCurriculum);
const listCoursesMock = vi.mocked(listCourses);
const createCourseMock = vi.mocked(createCourse);
const getCourseMock = vi.mocked(getCourse);
const updateCourseMock = vi.mocked(updateCourse);
const createCourseModuleMock = vi.mocked(createCourseModule);
const listCourseModulesMock = vi.mocked(listCourseModules);
const listKnowledgePointsMock = vi.mocked(listKnowledgePoints);
const createKnowledgePointMock = vi.mocked(createKnowledgePoint);
const updateKnowledgePointMock = vi.mocked(updateKnowledgePoint);
const listSkillTagsMock = vi.mocked(listSkillTags);
const useRouteMock = vi.mocked(useRoute);

function skillTag(id: string, tagName: string): SkillTagView {
  return {
    id,
    tagName,
    categoryName: '测试与质量',
    status: 'ACTIVE',
    version: 'tag-1',
    createdAt: '2026-12-01T08:00:00',
    updatedAt: '2026-12-01T08:00:00',
  };
}

// 类型契约唯一事实来源：contracts/knowledge-point.sample.json（AC-28 两对象分离：tagIds 仅存 ID 映射）
const knowledgePointSample = knowledgePointSampleJson as unknown as KnowledgePointView;

function curriculum(overrides: Partial<CurriculumViewDto> & Pick<CurriculumViewDto, 'id'>): CurriculumViewDto {
  return {
    majorName: '软件工程',
    academicYear: '2026',
    versionNo: 'V1.0',
    remark: '2026 级培养方案',
    createdAt: '2026-12-01T10:00:00',
    updatedAt: '2026-12-01T10:00:00',
    ...overrides,
  };
}

function course(overrides: Partial<CourseView> & Pick<CourseView, 'id'>): CourseView {
  return {
    curriculumId: '1',
    courseName: '单元测试设计',
    courseCode: 'SE-301',
    catalog: '专业核心',
    semester: '2026-2027-1',
    credit: '3',
    hours: 48,
    ownerUserId: 'u-teacher-1',
    objective: '能设计并执行单元测试用例',
    syllabus: '测试用例设计、断言与覆盖率',
    isNew: false,
    version: 'cv1',
    createdAt: '2026-12-01T10:00:00',
    updatedAt: '2026-12-01T10:00:00',
    ...overrides,
  };
}

function knowledgePoint(overrides: Partial<KnowledgePointView> & Pick<KnowledgePointView, 'id'>): KnowledgePointView {
  return { ...knowledgePointSample, ...overrides };
}

function courseModule(overrides: Partial<CourseModuleView> = {}): CourseModuleView {
  return {
    id: 'M9',
    courseId: 'C1',
    moduleName: '测试设计模块',
    sortNo: 2,
    isNew: true,
    createdAt: '2026-12-11T10:00:00',
    updatedAt: '2026-12-11T10:00:00',
    ...overrides,
  };
}

function mountView(): VueWrapper {
  return mount(CurriculumView, {
    global: { stubs: { 'router-link': { props: ['to'], template: '<a :href="to"><slot /></a>' } } },
  });
}

/** 选中课程体系（原型 switchCourseSystem：课程体系筛选下拉切换即加载课程） */
async function switchCurriculum(wrapper: VueWrapper, id = '1'): Promise<void> {
  const select = wrapper.get('[data-test="system-filter"]');
  await select.setValue(id);
  await flushPromises();
}

/** 选中课程体系与课程，进入技能知识点层 */
async function selectCurriculumAndCourse(wrapper: VueWrapper): Promise<void> {
  await switchCurriculum(wrapper);
  await wrapper.findAll('[data-test="course-select-button"]')[0].trigger('click');
  await flushPromises();
}

describe('课程页 [REQ-21] [REQ-22] [AC-27] [AC-28]（tasks.md T313/T314）', () => {
  beforeEach(() => {
    listCurriculaMock.mockReset();
    createCurriculumMock.mockReset();
    deleteCurriculumMock.mockReset();
    listCoursesMock.mockReset();
    createCourseMock.mockReset();
    getCourseMock.mockReset();
    updateCourseMock.mockReset();
    createCourseModuleMock.mockReset();
    listCourseModulesMock.mockReset();
    listKnowledgePointsMock.mockReset();
    createKnowledgePointMock.mockReset();
    updateKnowledgePointMock.mockReset();
    listSkillTagsMock.mockReset();
    listSkillTagsMock.mockResolvedValue([
      skillTag('9001', '单元测试'),
      skillTag('9002', '测试覆盖率'),
      skillTag('9003', '接口测试'),
    ]);
    listCurriculaMock.mockResolvedValue([curriculum({ id: '1' }), curriculum({ id: '2', academicYear: '2027', versionNo: 'V2.0' })]);
    listCoursesMock.mockResolvedValue([course({ id: 'C1' })]);
    listCourseModulesMock.mockResolvedValue([
      courseModule({ id: 'M1', courseId: 'C1', moduleName: '测试设计模块', sortNo: 1, isNew: true }),
    ]);
    listKnowledgePointsMock.mockResolvedValue([
      knowledgePoint({ id: '31', moduleId: '12' }),
      knowledgePoint({ id: '32', moduleId: '13', skillPointCode: 'SKP-TDD-002', name: '测试覆盖率分析' }),
    ]);
    useRouteMock.mockReturnValue({ query: {} } as unknown as ReturnType<typeof useRoute>);
  });

  it('AC-27 课程体系/课程/模块/知识点四层层次维护：课程模块作为课程内技能知识点分组保存（spec.md#AC-27）', async () => {
    createCourseModuleMock.mockResolvedValue(courseModule());
    const wrapper = mountView();
    await flushPromises();

    // 课程体系层（原型「课程体系筛选」下拉：每个体系一个可选项）
    expect(wrapper.findAll('[data-test="curriculum-row"]')).toHaveLength(2);
    await switchCurriculum(wrapper);
    expect(listCoursesMock).toHaveBeenCalledWith('1');

    // 课程层
    expect(wrapper.findAll('[data-test="course-row"]')).toHaveLength(1);
    await wrapper.findAll('[data-test="course-select-button"]')[0].trigger('click');
    await flushPromises();
    expect(listKnowledgePointsMock).toHaveBeenCalledWith('C1');

    // 课程模块层：模块作为课程内技能知识点分组展示
    const moduleGroups = wrapper.findAll('[data-test="module-group-id"]').map((el) => el.text());
    expect(moduleGroups).toEqual(['12', '13']);
    // 技能知识点层
    expect(wrapper.findAll('[data-test="knowledge-point-row"]')).toHaveLength(2);

    // 新建课程内模块（模块名称、顺序）保存即生效
    await wrapper.get('[data-test="module-name"]').setValue('测试设计模块');
    await wrapper.get('[data-test="module-sort-no"]').setValue('2');
    await wrapper.get('[data-test="module-create-button"]').trigger('click');
    await flushPromises();

    expect(createCourseModuleMock).toHaveBeenCalledWith('C1', { moduleName: '测试设计模块', sortNo: 2 });
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('REQ-21 课程详情「课程模块」区：采纳建议落库的模块在课程详情可见（moduleName/sortNo/新增标记）', async () => {
    listCoursesMock.mockResolvedValue([course({ id: '14', courseName: '大模型应用开发' })]);
    listCourseModulesMock.mockResolvedValue([
      courseModule({ id: '18', courseId: '14', moduleName: '大模型基础与提示词工程', sortNo: 1, isNew: true }),
      courseModule({ id: '19', courseId: '14', moduleName: 'RAG与Agent应用工程', sortNo: 2, isNew: true }),
    ]);
    const wrapper = mountView();
    await flushPromises();

    await switchCurriculum(wrapper);
    await wrapper.findAll('[data-test="course-select-button"]')[0].trigger('click');
    await flushPromises();

    expect(listCourseModulesMock).toHaveBeenCalledWith('14');
    expect(wrapper.get('[data-test="course-modules-section"]').text()).toContain('课程模块');
    const rows = wrapper.findAll('[data-test="course-module-row"]');
    expect(rows).toHaveLength(2);
    expect(rows[0].text()).toContain('大模型基础与提示词工程');
    expect(rows[0].text()).toContain('模块 1');
    expect(rows[0].find('[data-test="course-module-new"]').exists()).toBe(true);
    expect(rows[1].text()).toContain('RAG与Agent应用工程');
    expect(rows[1].text()).toContain('模块 2');
  });

  it('REQ-21 课程模块区空态与失败显式：无模块显式空态，加载失败不吞错（plan.md#3.7）', async () => {
    listCourseModulesMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();

    await selectCurriculumAndCourse(wrapper);
    expect(wrapper.get('[data-test="course-modules-empty"]').text()).toContain('暂无课程模块');

    listCourseModulesMock.mockRejectedValue(new Error('course-service unavailable'));
    const wrapper2 = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper2);
    expect(wrapper2.get('[data-test="course-modules-error"]').text()).toContain('操作失败');
  });

  it('REQ-21 「查看课程」带参定位：query.curriculumId/courseId 自动选中课程体系与课程并加载模块', async () => {
    useRouteMock.mockReturnValue({
      query: { curriculumId: '1', courseId: '14' },
    } as unknown as ReturnType<typeof useRoute>);
    listCoursesMock.mockResolvedValue([course({ id: '14', courseName: '大模型应用开发' }), course({ id: 'C1' })]);
    const wrapper = mountView();
    await flushPromises();

    expect(listCoursesMock).toHaveBeenCalledWith('1');
    expect(listCourseModulesMock).toHaveBeenCalledWith('14');
    expect(listKnowledgePointsMock).toHaveBeenCalledWith('14');
    expect((wrapper.get('[data-test="system-filter"]').element as HTMLSelectElement).value).toBe('1');
    expect(wrapper.find('[data-test="course-detail-empty"]').exists()).toBe(false);
    expect(wrapper.text()).toContain('大模型应用开发');
  });

  it('REQ-21 带参定位仅给 courseId：经课程详情回查所属课程体系后定位；目标不存在显式提示不静默', async () => {
    useRouteMock.mockReturnValue({ query: { courseId: '14' } } as unknown as ReturnType<typeof useRoute>);
    getCourseMock.mockResolvedValue(course({ id: '14', curriculumId: '1', courseName: '大模型应用开发' }));
    listCoursesMock.mockResolvedValue([course({ id: '14', curriculumId: '1', courseName: '大模型应用开发' })]);
    const wrapper = mountView();
    await flushPromises();

    expect(getCourseMock).toHaveBeenCalledWith('14');
    expect(listCoursesMock).toHaveBeenCalledWith('1');
    expect(listCourseModulesMock).toHaveBeenCalledWith('14');
    expect(wrapper.text()).toContain('大模型应用开发');

    getCourseMock.mockRejectedValue(new Error('课程不存在：999'));
    useRouteMock.mockReturnValue({ query: { courseId: '999' } } as unknown as ReturnType<typeof useRoute>);
    const wrapper2 = mountView();
    await flushPromises();
    expect(wrapper2.get('[data-test="courses-error"]').text()).toContain('课程不存在');
  });

  it('REQ-21 课程体系切换健壮性：备注为空（remark 为 null）的体系可正常切换（spec.md#REQ-21、plan.md#3.7 失败显式）', async () => {
    listCurriculaMock.mockResolvedValue([
      curriculum({ id: '1' }),
      curriculum({
        id: '9',
        majorName: '智能科学与技术',
        academicYear: '2027-2028',
        versionNo: '1',
        remark: null,
        updatedAt: '2026-12-12T02:55:21',
      }),
    ]);
    const wrapper = mountView();
    await flushPromises();

    await switchCurriculum(wrapper, '9');

    // 渲染不因 remark 为 null 中断：标题/信息栏切到目标体系
    expect(wrapper.get('[data-test="system-title"]').text()).toBe('智能科学与技术 · 2027-2028 学年课程体系');
    expect(wrapper.get('[data-test="system-meta"]').text()).toContain('版本 1');
    expect(wrapper.get('[data-test="system-meta"]').text()).not.toContain('备注');
    expect(listCoursesMock).toHaveBeenCalledWith('9');

    // updatedAt 为 null 同类风险：时间位显式空态「—」而非渲染崩溃
    listCurriculaMock.mockResolvedValue([
      curriculum({ id: '1' }),
      curriculum({
        id: '9',
        majorName: '智能科学与技术',
        academicYear: '2027-2028',
        versionNo: '1',
        remark: null,
        updatedAt: null,
      }),
    ]);
    const wrapper2 = mountView();
    await flushPromises();
    await switchCurriculum(wrapper2, '9');
    expect(wrapper2.get('[data-test="system-meta"]').text()).toContain('—');
  });

  it('AC-52 删除课程体系（软删除，仅限无课程体系）：确认后删除并刷新列表，仍有课程 409 显式提示（spec.md#AC-52）', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true);
    deleteCurriculumMock.mockResolvedValue(undefined);
    const wrapper = mountView();
    await flushPromises();

    // 选中课程体系 → 删除按钮可用 → 确认后调用删除（软删除），随后刷新体系列表
    await switchCurriculum(wrapper);
    expect(wrapper.get('[data-test="delete-system"]').attributes('disabled')).toBeUndefined();
    await wrapper.get('[data-test="delete-system"]').trigger('click');
    await flushPromises();

    expect(confirmSpy).toHaveBeenCalled();
    expect(deleteCurriculumMock).toHaveBeenCalledWith('1');
    expect(listCurriculaMock).toHaveBeenCalledTimes(2);

    // 体系下仍有课程 → 409 显式提示，不吞错、不静默删除课程内容
    deleteCurriculumMock.mockRejectedValue(
      new ApiError(
        { code: 'CONFLICT', message: '课程体系下仍有课程，禁止删除（请先处理课程）：2', requestId: 'req-del-1' },
        409,
        'CONFLICT',
      ),
    );
    await switchCurriculum(wrapper, '2');
    await wrapper.get('[data-test="delete-system"]').trigger('click');
    await flushPromises();
    expect(wrapper.get('[data-test="curricula-error"]').text()).toContain('仍有课程');
    confirmSpy.mockRestore();
  });

  it('AC-27 新建/修改保存即生效的提交交互：均直接成为正式内容（2026-12-11 裁决：课程更新免审批）', async () => {
    createCurriculumMock.mockResolvedValue(curriculum({ id: '90', majorName: '数据科学', academicYear: '2028' }));
    updateCourseMock.mockResolvedValue(course({ id: 'C1', courseName: '单元测试设计（修订）' }));
    const wrapper = mountView();
    await flushPromises();

    // 新建课程体系（专业名称、学年、版本号、备注）→ 保存即生效（返回实体视图）
    await wrapper.get('[data-test="curriculum-major-name"]').setValue('数据科学');
    await wrapper.get('[data-test="curriculum-academic-year"]').setValue('2028');
    await wrapper.get('[data-test="curriculum-version-no"]').setValue('V1.0');
    await wrapper.get('[data-test="curriculum-remark"]').setValue('新增方向');
    await wrapper.get('[data-test="curriculum-create-button"]').trigger('click');
    await flushPromises();

    expect(createCurriculumMock).toHaveBeenCalledWith({
      majorName: '数据科学',
      academicYear: '2028',
      versionNo: 'V1.0',
      remark: '新增方向',
    });
    const success = wrapper.get('[data-test="submit-success"]').text();
    expect(success).toContain('即时生效');

    // 修改课程 → 同样保存即生效，版本令牌回传
    await selectCurriculumAndCourse(wrapper);
    await wrapper.get('[data-test="update-course-name"]').setValue('单元测试设计（修订）');
    await wrapper.get('[data-test="course-update-button"]').trigger('click');
    await flushPromises();

    expect(updateCourseMock).toHaveBeenCalledWith(
      'C1',
      expect.objectContaining({ courseName: '单元测试设计（修订）', version: 'cv1' }),
    );
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('AC-27 必填不完整不静默提交：前端提示且不发起请求（spec.md#AC-27、tasks.md T314 完成判据）', async () => {
    const wrapper = mountView();
    await flushPromises();
    await switchCurriculum(wrapper);

    // 课程必填缺课程名称：不静默保存为正式内容，前端显式提示
    await wrapper.get('[data-test="course-create-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="submit-error"]').text()).toContain('必填');
    expect(createCourseMock).not.toHaveBeenCalled();
  });

  it('AC-27 后端 422 显式暴露（前端提示+后端 422 双重）：校验失败不报成功不吞错（spec.md#AC-27）', async () => {
    createKnowledgePointMock.mockRejectedValue(
      new ApiError(
        { code: 'UNPROCESSABLE', message: '关联技能标签不存在或不可用：9001', requestId: 'req-422', service: 'course-service' },
        422,
        'CLIENT_ERROR',
      ),
    );
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    await wrapper.get('[data-test="kp-input-skill-code"]').setValue('SKP-TDD-003');
    await wrapper.get('[data-test="kp-input-module-id"]').setValue('M1');
    await wrapper.get('[data-test="kp-input-name"]').setValue('测试用例评审');
    await wrapper.get('[data-test="kp-input-ability-goal"]').setValue('能评审测试用例质量');
    await wrapper.get('[data-test="kp-input-tag-ids"] input[value="9001"]').setValue(true);
    await wrapper.get('[data-test="kp-create-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="submit-error"]').text();
    expect(error).toContain('校验未通过');
    expect(error).toContain('关联技能标签不存在或不可用：9001');
    expect(wrapper.find('[data-test="submit-success"]').exists()).toBe(false);
  });

  it('AC-28 技能标签关联展示：技能知识点与技能标签作为不同对象展示且关联可追溯（spec.md#AC-28）', async () => {
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    // 知识点对象：技能点编码、单一名称（不拆分）、能力目标
    const firstRow = wrapper.findAll('[data-test="knowledge-point-row"]')[0];
    expect(firstRow.get('[data-test="kp-skill-code"]').text()).toContain('SKP-TDD-001');
    expect(firstRow.get('[data-test="kp-name"]').text()).toBe('单元测试用例设计');
    expect(firstRow.get('[data-test="kp-ability-goal"]').text()).toContain('能设计并执行单元测试用例');

    // 技能标签对象：独立展示且仅存 ID 映射（关联可追溯，两对象分离）
    // 适配原型表格呈现：「关联技能标签」语义由表头承载，行内标签单元格为独立标签对象
    const tagList = firstRow.get('[data-test="kp-tag-list"]');
    expect(wrapper.get('[data-test="skill-table"]').text()).toContain('关联技能标签');
    expect(tagList.findAll('[data-test="kp-tag-id"]').map((el) => el.text())).toEqual(['9001', '9002']);
    // 标签 ID 不混入知识点名称对象（两对象分离）
    expect(firstRow.get('[data-test="kp-name"]').text()).not.toContain('9001');
  });

  it('AC-28 修改技能知识点：tagIds 映射与知识点资料分离提交、版本令牌回传（spec.md#AC-28、plan.md#3.3）', async () => {
    updateKnowledgePointMock.mockResolvedValue(
      knowledgePoint({ id: '31', moduleId: '12', name: '单元测试用例设计（修订）' }),
    );
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    await wrapper.findAll('[data-test="kp-select-button"]')[0].trigger('click');
    await flushPromises();
    await wrapper.get('[data-test="update-kp-name"]').setValue('单元测试用例设计（修订）');
    await wrapper.get('[data-test="kp-update-button"]').trigger('click');
    await flushPromises();

    // tagIds 与知识点资料分离、版本令牌参数独立携带
    expect(updateKnowledgePointMock).toHaveBeenCalledWith('31', {
      name: '单元测试用例设计（修订）',
      abilityGoal: '能设计并执行单元测试用例',
      tagIds: ['9001', '9002'],
      version: '0123456789abcdef',
    });
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('AC-28 修改技能知识点 409 版本冲突显式分类：不覆盖并发变更（plan.md#2.7、plan.md#3.7）', async () => {
    updateKnowledgePointMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '知识点版本令牌不匹配', requestId: 'req-409', service: 'course-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    await wrapper.findAll('[data-test="kp-select-button"]')[0].trigger('click');
    await flushPromises();
    await wrapper.get('[data-test="kp-update-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="submit-error"]').text();
    expect(error).toContain('版本冲突');
    expect(error).toContain('知识点版本令牌不匹配');
    expect(wrapper.find('[data-test="submit-success"]').exists()).toBe(false);
  });

  it('AC-28 关联标签不存在显式提示：不静默忽略缺失标签，提示含原因与恢复方式（spec.md#AC-28）', async () => {
    listKnowledgePointsMock.mockResolvedValue([
      knowledgePoint({ id: '33', moduleId: '12', tagIds: ['9001', '9999'] }),
    ]);
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    // 已存在标签展示为独立标签对象（名称可追溯）
    expect(wrapper.findAll('[data-test="kp-tag-name"]').map((el) => el.text())).toEqual(['单元测试']);
    // 「关联标签不存在」显式提示：点名缺失 ID + 恢复方式
    const missing = wrapper.get('[data-test="kp-tag-missing"]');
    expect(missing.text()).toContain('关联标签不存在');
    expect(missing.text()).toContain('9999');
    expect(missing.text()).toContain('重新关联');
  });

  it('REQ-22 关联技能标签名称多选：全部标准标签按名称列出可自主勾选，提交 tagIds 映射（spec.md#REQ-22）', async () => {
    createKnowledgePointMock.mockResolvedValue(
      knowledgePoint({ id: '35', moduleId: '12', skillPointCode: 'SKP-TDD-003', name: '测试用例评审', tagIds: ['9001', '9003'] }),
    );
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    await wrapper.get('[data-test="kp-input-skill-code"]').setValue('SKP-TDD-003');
    await wrapper.get('[data-test="kp-input-module-id"]').setValue('M1');
    await wrapper.get('[data-test="kp-input-name"]').setValue('测试用例评审');
    await wrapper.get('[data-test="kp-input-ability-goal"]').setValue('能评审测试用例质量');

    // 全部标准技能标签按名称列出可选（替代逗号分隔 ID 输入）
    const tagOptions = wrapper.findAll('[data-test="kp-input-tag-ids"] label');
    expect(tagOptions.map((el) => el.text())).toEqual(['单元测试', '测试覆盖率', '接口测试']);
    // 自主勾选任意标签 → 提交 tagIds 映射
    await wrapper.get('[data-test="kp-input-tag-ids"] input[value="9001"]').setValue(true);
    await wrapper.get('[data-test="kp-input-tag-ids"] input[value="9003"]').setValue(true);
    await wrapper.get('[data-test="kp-create-button"]').trigger('click');
    await flushPromises();

    expect(createKnowledgePointMock).toHaveBeenCalledWith('C1', expect.objectContaining({ tagIds: ['9001', '9003'] }));
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('REQ-22 所属模块下拉选择：按名称+ID 列出本课程模块，选中即为提交 moduleId（spec.md#REQ-22）', async () => {
    createKnowledgePointMock.mockResolvedValue(
      knowledgePoint({ id: '35', moduleId: 'M1', skillPointCode: 'KP-SE-01', name: '测试用例评审', tagIds: ['9001'] }),
    );
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    // 下拉列出本课程模块（名称 + ID），不再手输 ID
    const options = wrapper.findAll('[data-test="kp-input-module-id"] option');
    expect(options.map((el) => el.text())).toEqual(['请选择所属模块（课程内模块）', '测试设计模块（M1）']);

    await wrapper.get('[data-test="kp-input-skill-code"]').setValue('KP-SE-01');
    await wrapper.get('[data-test="kp-input-module-id"]').setValue('M1');
    await wrapper.get('[data-test="kp-input-name"]').setValue('测试用例评审');
    await wrapper.get('[data-test="kp-input-ability-goal"]').setValue('能评审测试用例质量');
    await wrapper.get('[data-test="kp-input-tag-ids"] input[value="9001"]').setValue(true);
    await wrapper.get('[data-test="kp-create-button"]').trigger('click');
    await flushPromises();

    // 选中项即提交 moduleId（选哪个模块挂哪个，杜绝手输名称当 ID）
    expect(createKnowledgePointMock).toHaveBeenCalledWith('C1', expect.objectContaining({ moduleId: 'M1' }));
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('REQ-22 所属模块无模块显式空态：提示先新建模块且不静默提交（spec.md#REQ-22、plan.md#3.7 失败显式）', async () => {
    listCourseModulesMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    const options = wrapper.findAll('[data-test="kp-input-module-id"] option');
    expect(options.map((el) => el.text())).toEqual(['暂无课程模块，请先新建课程内模块']);
    expect(options[0].attributes('disabled')).toBeDefined();

    await wrapper.get('[data-test="kp-input-skill-code"]').setValue('KP-SE-01');
    await wrapper.get('[data-test="kp-input-name"]').setValue('测试用例评审');
    await wrapper.get('[data-test="kp-input-ability-goal"]').setValue('能评审测试用例质量');
    await wrapper.get('[data-test="kp-input-tag-ids"] input[value="9001"]').setValue(true);
    await wrapper.get('[data-test="kp-create-button"]').trigger('click');
    await flushPromises();

    // 无模块可选时必填校验显式拦截，不静默提交
    expect(createKnowledgePointMock).not.toHaveBeenCalled();
    expect(wrapper.get('[data-test="submit-error"]').text()).toContain('必填信息不完整');
  });

  it('REQ-22 建模块→选模块→保存闭环：新建模块后下拉刷新可选中，随后保存技能点（spec.md#REQ-22、AC-27）', async () => {
    createCourseModuleMock.mockResolvedValue(courseModule({ id: 'M9', courseId: 'C1', moduleName: 'AI 协同开发', sortNo: 1 }));
    listCourseModulesMock.mockResolvedValueOnce([]).mockResolvedValue([
      courseModule({ id: 'M9', courseId: 'C1', moduleName: 'AI 协同开发', sortNo: 1 }),
    ]);
    createKnowledgePointMock.mockResolvedValue(
      knowledgePoint({ id: '35', moduleId: 'M9', skillPointCode: 'KP-SE-01', name: '智能体协同开发', tagIds: ['9001'] }),
    );
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    // 弹窗内新建模块（保存即生效）→ 下拉刷新出现新模块
    await wrapper.get('[data-test="module-name"]').setValue('AI 协同开发');
    await wrapper.get('[data-test="module-sort-no"]').setValue('1');
    await wrapper.get('[data-test="module-create-button"]').trigger('click');
    await flushPromises();
    expect(createCourseModuleMock).toHaveBeenCalledWith('C1', { moduleName: 'AI 协同开发', sortNo: 1 });
    expect(wrapper.findAll('[data-test="kp-input-module-id"] option').map((el) => el.text())).toContain(
      'AI 协同开发（M9）',
    );

    await wrapper.get('[data-test="kp-input-skill-code"]').setValue('KP-SE-01');
    await wrapper.get('[data-test="kp-input-module-id"]').setValue('M9');
    await wrapper.get('[data-test="kp-input-name"]').setValue('智能体协同开发');
    await wrapper.get('[data-test="kp-input-ability-goal"]').setValue('能搭建智能体应用');
    await wrapper.get('[data-test="kp-input-tag-ids"] input[value="9001"]').setValue(true);
    await wrapper.get('[data-test="kp-create-button"]').trigger('click');
    await flushPromises();

    expect(createKnowledgePointMock).toHaveBeenCalledWith('C1', expect.objectContaining({ moduleId: 'M9' }));
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('AC-27 必填错误提示含原因与恢复方式：不完整不保存且提示可恢复（spec.md#AC-27、PD-04）', async () => {
    const wrapper = mountView();
    await flushPromises();
    await switchCurriculum(wrapper);

    await wrapper.get('[data-test="course-create-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="submit-error"]').text();
    expect(error).toContain('必填');
    expect(error).toContain('请补全后重新提交');
    expect(createCourseMock).not.toHaveBeenCalled();
  });

  it('REQ-21 新增课程入口守卫：未选课程体系禁用入口且提交显式拦截不发请求（spec.md#REQ-21、AC-27、plan.md#3.7 失败显式）', async () => {
    const wrapper = mountView();
    await flushPromises();

    // 未选课程体系：两个新增课程入口均禁用（空体系提交会拼出 /curricula/courses 撞 405→500 误导）
    expect(wrapper.get('[data-test="create-course"]').attributes('disabled')).toBeDefined();
    expect(wrapper.get('[data-test="course-list-create"]').attributes('disabled')).toBeDefined();

    // 表单填满直达提交：显式提示请先选择体系且不发请求
    await wrapper.get('[data-test="course-input-name"]').setValue('智能体系统设计');
    await wrapper.get('[data-test="course-input-code"]').setValue('AI-313');
    await wrapper.get('[data-test="course-input-catalog"]').setValue('__new');
    await wrapper.get('[data-test="course-input-catalog-new"]').setValue('跨专业选修课');
    await wrapper.get('[data-test="course-input-semester"]').setValue('第 5 学期');
    await wrapper.get('[data-test="course-input-credit"]').setValue('3.0');
    await wrapper.get('[data-test="course-input-hours"]').setValue('48');
    await wrapper.get('[data-test="course-input-owner"]').setValue('陈明');
    await wrapper.get('[data-test="course-input-objective"]').setValue('能完成智能体系统设计与评测');
    await wrapper.get('[data-test="course-input-syllabus"]').setValue('工具调用、智能体评测与提示词工程');
    await wrapper.get('[data-test="course-create-button"]').trigger('click');
    await flushPromises();

    expect(createCourseMock).not.toHaveBeenCalled();
    expect(wrapper.get('[data-test="submit-error"]').text()).toContain('选择课程体系');
    expect(wrapper.get('[data-test="submit-error"]').text()).toContain('重新提交');

    // 选中体系后入口恢复可用
    await switchCurriculum(wrapper);
    expect(wrapper.get('[data-test="create-course"]').attributes('disabled')).toBeUndefined();
    expect(wrapper.get('[data-test="course-list-create"]').attributes('disabled')).toBeUndefined();
  });

  it('AC-34 保存生效后新增内容显示新增标记、既有内容不显示“已更新”（spec.md#AC-34）', async () => {
    listCoursesMock.mockResolvedValue([course({ id: 'C1' }), course({ id: 'C2', isNew: true })]);
    listKnowledgePointsMock.mockResolvedValue([
      knowledgePoint({ id: '31', moduleId: '12', isNew: false }),
      knowledgePoint({ id: '34', moduleId: '21', isNew: true, skillPointCode: 'SKP-API-001', name: '接口测试用例设计' }),
    ]);
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    // 生效后新增内容显示新增标记
    expect(wrapper.findAll('[data-test="course-new-marker"]')).toHaveLength(1);
    expect(wrapper.findAll('[data-test="kp-new-marker"]')).toHaveLength(1);
    // 既有内容不显示“已更新”
    expect(wrapper.text()).not.toContain('已更新');
  });

  it('AC-28 标签服务失败显式暴露：不误判「关联标签不存在」且不吞错（plan.md#3.7 禁吞错）', async () => {
    listSkillTagsMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '标签服务不可用', requestId: 'req-503', service: 'data-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    listKnowledgePointsMock.mockResolvedValue([knowledgePoint({ id: '31', moduleId: '12' })]);
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);

    expect(wrapper.get('[data-test="tags-error"]').text()).toContain('标签');
    // 标签服务不可用时不误判缺失标签
    expect(wrapper.find('[data-test="kp-tag-missing"]').exists()).toBe(false);
    // ID 映射仍可追溯
    expect(wrapper.findAll('[data-test="kp-tag-id"]').map((el) => el.text())).toEqual(['9001', '9002']);
  });

  // —— 原型操作复刻（curriculum.html）：submitCourse / syncSkillTags / 发起更新 / filterCourseList ——

  it('原型 submitCourse 新增课程：弹窗字段映射既有 service 创建课程并保存即生效（spec.md#AC-27）', async () => {
    createCourseMock.mockResolvedValue(course({ id: 'C9', courseName: '智能体系统设计', courseCode: 'AI-313' }));
    const wrapper = mountView();
    await flushPromises();
    await switchCurriculum(wrapper);

    await wrapper.get('[data-test="course-input-name"]').setValue('智能体系统设计');
    await wrapper.get('[data-test="course-input-code"]').setValue('AI-313');
    await wrapper.get('[data-test="course-input-catalog"]').setValue('专业核心');
    await wrapper.get('[data-test="course-input-semester"]').setValue('第 5 学期');
    await wrapper.get('[data-test="course-input-credit"]').setValue('3.0');
    await wrapper.get('[data-test="course-input-hours"]').setValue('48');
    await wrapper.get('[data-test="course-input-owner"]').setValue('陈明');
    await wrapper.get('[data-test="course-input-objective"]').setValue('能完成智能体系统设计与评测');
    await wrapper.get('[data-test="course-input-syllabus"]').setValue('工具调用、智能体评测与提示词工程');
    await wrapper.get('[data-test="course-create-button"]').trigger('click');
    await flushPromises();

    expect(createCourseMock).toHaveBeenCalledWith('1', {
      courseName: '智能体系统设计',
      courseCode: 'AI-313',
      catalog: '专业核心',
      semester: '第 5 学期',
      credit: '3.0',
      hours: 48,
      ownerUserId: '陈明',
      objective: '能完成智能体系统设计与评测',
      syllabus: '工具调用、智能体评测与提示词工程',
    });
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('即时生效');
  });

  it('原型 submitCourse 课程编码查重：重复编码显式提示且不发起创建（spec.md#AC-27 失败显式）', async () => {
    const wrapper = mountView();
    await flushPromises();
    await switchCurriculum(wrapper);

    await wrapper.get('[data-test="course-input-name"]').setValue('重复编码课程');
    await wrapper.get('[data-test="course-input-code"]').setValue('se-301');
    await wrapper.get('[data-test="course-input-catalog"]').setValue('专业核心');
    await wrapper.get('[data-test="course-input-semester"]').setValue('第 5 学期');
    await wrapper.get('[data-test="course-input-credit"]').setValue('3.0');
    await wrapper.get('[data-test="course-input-hours"]').setValue('48');
    await wrapper.get('[data-test="course-input-owner"]').setValue('陈明');
    await wrapper.get('[data-test="course-input-objective"]').setValue('能完成重复编码课程目标');
    await wrapper.get('[data-test="course-input-syllabus"]').setValue('重复编码课程大纲');
    await wrapper.get('[data-test="course-create-button"]').trigger('click');
    await flushPromises();

    expect(createCourseMock).not.toHaveBeenCalled();
    const error = wrapper.get('[data-test="submit-error"]').text();
    expect(error).toContain('SE-301');
    expect(error).toContain('已存在');
  });

  it('原型 syncSkillTags 同步产业技能标签：重新对齐标准技能标签并显式反馈（REQ-19 既有标签能力）', async () => {
    const wrapper = mountView();
    await flushPromises();
    expect(listSkillTagsMock).toHaveBeenCalledTimes(1);

    await wrapper.get('[data-test="sync-skill-tags"]').trigger('click');
    await flushPromises();

    expect(listSkillTagsMock).toHaveBeenCalledTimes(2);
    expect(useToast().message.value).toContain('已同步');
  });

  it('原型 filterCourseList 课程筛选：按名称/编码前端过滤课程目录（原型 courseSearch）', async () => {
    listCoursesMock.mockResolvedValue([
      course({ id: 'C1' }),
      course({ id: 'C2', courseName: '数据结构与算法', courseCode: 'SE-202' }),
    ]);
    const wrapper = mountView();
    await flushPromises();
    await switchCurriculum(wrapper);
    expect(wrapper.findAll('[data-test="course-row"]')).toHaveLength(2);

    await wrapper.get('[data-test="course-search"]').setValue('SE-202');
    expect(wrapper.findAll('[data-test="course-row"]')).toHaveLength(1);
    expect(wrapper.get('[data-test="course-row"]').text()).toContain('数据结构与算法');

    await wrapper.get('[data-test="course-search"]').setValue('不存在的课程');
    expect(wrapper.findAll('[data-test="course-row"]')).toHaveLength(0);
    expect(wrapper.find('[data-test="course-filter-empty"]').exists()).toBe(true);
  });
});
