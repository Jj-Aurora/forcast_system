// Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程页组件测试（tasks.md T313，测试先行）
// 来源：spec.md#REQ-21（课程体系/课程/模块/知识点层次维护，必要信息不完整不得静默保存为正式内容）、
// spec.md#REQ-22（技能知识点字段：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签；名称不拆分）、
// spec.md#AC-27（课程模块作为课程内技能知识点分组保存；新建和修改经专业负责人审批后才成为正式内容）、
// spec.md#AC-28（技能知识点与技能标签作为不同对象展示且关联可追溯）、
// plan.md#3.3（版本令牌参数 409 防覆盖）、plan.md#3.7（409/422/503 显式分类，禁吞错）。
// 组件测试 mock Client 层（curriculumClient/courseUpdateClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
// 原型操作复刻（curriculum.html）：switchCourseSystem→课程体系筛选下拉（system-filter）、
// submitCourse→新增课程弹窗、syncSkillTags→同步产业技能标签、createUpdateTask→生成更新任务（差异裁决④）、
// filterCourseList→课程目录搜索（course-search）；演示按钮以 useToast 原型文案反馈。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import knowledgePointSampleJson from '../../../../contracts/knowledge-point.sample.json';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import type {
  CourseUpdateSuggestionReceipt,
  CourseView,
  CurriculumView as CurriculumViewDto,
  KnowledgePointView,
} from '../../services/curriculumClient';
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
} from '../../services/curriculumClient';
import { createCourseUpdate, type CourseUpdateSuggestionView } from '../../services/courseUpdateClient';
import { listSkillTags, type SkillTagView } from '../../services/tagAdminClient';
import CurriculumView from './CurriculumView.vue';

vi.mock('../../services/curriculumClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/curriculumClient')>();
  return {
    ...actual,
    listCurricula: vi.fn(),
    createCurriculum: vi.fn(),
    listCourses: vi.fn(),
    createCourse: vi.fn(),
    getCourse: vi.fn(),
    updateCourse: vi.fn(),
    createCourseModule: vi.fn(),
    listKnowledgePoints: vi.fn(),
    createKnowledgePoint: vi.fn(),
    updateKnowledgePoint: vi.fn(),
  };
});

vi.mock('../../services/tagAdminClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/tagAdminClient')>();
  return { ...actual, listSkillTags: vi.fn() };
});

vi.mock('../../services/courseUpdateClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/courseUpdateClient')>();
  return { ...actual, createCourseUpdate: vi.fn() };
});

const listCurriculaMock = vi.mocked(listCurricula);
const createCurriculumMock = vi.mocked(createCurriculum);
const listCoursesMock = vi.mocked(listCourses);
const createCourseMock = vi.mocked(createCourse);
const updateCourseMock = vi.mocked(updateCourse);
const createCourseModuleMock = vi.mocked(createCourseModule);
const listKnowledgePointsMock = vi.mocked(listKnowledgePoints);
const createKnowledgePointMock = vi.mocked(createKnowledgePoint);
const updateKnowledgePointMock = vi.mocked(updateKnowledgePoint);
const listSkillTagsMock = vi.mocked(listSkillTags);
const createCourseUpdateMock = vi.mocked(createCourseUpdate);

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

function receipt(overrides: Partial<CourseUpdateSuggestionReceipt> = {}): CourseUpdateSuggestionReceipt {
  return {
    suggestionId: '90',
    suggestionCode: 'CUS-202612050000000001',
    status: 'PENDING',
    changeType: 'INSERT',
    targetType: 'CURRICULUM',
    targetId: null,
    ...overrides,
  };
}

function courseUpdateView(overrides: Partial<CourseUpdateSuggestionView> = {}): CourseUpdateSuggestionView {
  return {
    id: '77',
    suggestionCode: 'CUS-202612070000000001',
    status: 'PENDING',
    createdBy: 'u-teacher-1',
    version: 1,
    reviewComment: null,
    reviewedBy: null,
    reviewedAt: null,
    items: [],
    createdAt: '2026-12-07T10:00:00',
    updatedAt: '2026-12-07T10:00:00',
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
    listCoursesMock.mockReset();
    createCourseMock.mockReset();
    updateCourseMock.mockReset();
    createCourseModuleMock.mockReset();
    listKnowledgePointsMock.mockReset();
    createKnowledgePointMock.mockReset();
    updateKnowledgePointMock.mockReset();
    listSkillTagsMock.mockReset();
    createCourseUpdateMock.mockReset();
    listSkillTagsMock.mockResolvedValue([
      skillTag('9001', '单元测试'),
      skillTag('9002', '测试覆盖率'),
      skillTag('9003', '接口测试'),
    ]);
    listCurriculaMock.mockResolvedValue([curriculum({ id: '1' }), curriculum({ id: '2', academicYear: '2027', versionNo: 'V2.0' })]);
    listCoursesMock.mockResolvedValue([course({ id: 'C1' })]);
    listKnowledgePointsMock.mockResolvedValue([
      knowledgePoint({ id: '31', moduleId: '12' }),
      knowledgePoint({ id: '32', moduleId: '13', skillPointCode: 'SKP-TDD-002', name: '测试覆盖率分析' }),
    ]);
  });

  it('AC-27 课程体系/课程/模块/知识点四层层次维护：课程模块作为课程内技能知识点分组保存（spec.md#AC-27）', async () => {
    createCourseModuleMock.mockResolvedValue(receipt({ targetType: 'COURSE_MODULE' }));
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

    // 新建课程内模块（模块名称、顺序）=课程更新建议（待审批）
    await wrapper.get('[data-test="module-name"]').setValue('测试设计模块');
    await wrapper.get('[data-test="module-sort-no"]').setValue('2');
    await wrapper.get('[data-test="module-create-button"]').trigger('click');
    await flushPromises();

    expect(createCourseModuleMock).toHaveBeenCalledWith('C1', { moduleName: '测试设计模块', sortNo: 2 });
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('待审批');
  });

  it('AC-27 新建/修改进入审批的提交交互：均返回待审批建议，不静默成为正式内容（spec.md#AC-27）', async () => {
    createCurriculumMock.mockResolvedValue(receipt({ targetType: 'CURRICULUM' }));
    updateCourseMock.mockResolvedValue(receipt({ changeType: 'UPDATE', targetType: 'COURSE', targetId: 'C1' }));
    const wrapper = mountView();
    await flushPromises();

    // 新建课程体系（专业名称、学年、版本号、备注）→ 课程更新建议受理（PENDING 待审批）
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
    expect(success).toContain('待审批');
    expect(success).toContain('CUS-202612050000000001');

    // 修改课程（维护未正式生效内容）→ 同样进入审批，版本令牌回传
    await selectCurriculumAndCourse(wrapper);
    await wrapper.get('[data-test="update-course-name"]').setValue('单元测试设计（修订）');
    await wrapper.get('[data-test="course-update-button"]').trigger('click');
    await flushPromises();

    expect(updateCourseMock).toHaveBeenCalledWith(
      'C1',
      expect.objectContaining({ courseName: '单元测试设计（修订）', version: 'cv1' }),
    );
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('待审批');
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
    await wrapper.get('[data-test="kp-input-module-id"]').setValue('12');
    await wrapper.get('[data-test="kp-input-name"]').setValue('测试用例评审');
    await wrapper.get('[data-test="kp-input-ability-goal"]').setValue('能评审测试用例质量');
    await wrapper.get('[data-test="kp-input-tag-ids"]').setValue('9001');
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
      receipt({ changeType: 'UPDATE', targetType: 'SKILL_KNOWLEDGE_POINT', targetId: '31' }),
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
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('待审批');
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

  it('AC-32 提交待审批入口（NAV-08）：课程维护页提供进入课程更新建议与审批的入口（prototype-plan.md NAV-08）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const entry = wrapper.get('[data-test="review-entry"]');
    expect(entry.text()).toContain('提交待审批');
    expect(entry.attributes('href')).toBe('/course-updates');
  });

  it('AC-34 审批生效后新增内容显示新增标记、既有内容不显示“已更新”（spec.md#AC-34）', async () => {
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

  // —— 原型操作复刻（curriculum.html）：submitCourse / syncSkillTags / createUpdateTask / filterCourseList / 演示按钮 ——

  it('原型 submitCourse 新增课程：弹窗字段映射既有 service 创建课程并进入待审批（spec.md#AC-27）', async () => {
    createCourseMock.mockResolvedValue(receipt({ changeType: 'INSERT', targetType: 'COURSE', targetId: null }));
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
    expect(wrapper.get('[data-test="submit-success"]').text()).toContain('待审批');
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

  it('原型 syncSkillTags 同步产业技能标签：重新对齐标准技能标签并更新最近同步时间（REQ-19 既有标签能力）', async () => {
    const wrapper = mountView();
    await flushPromises();
    expect(listSkillTagsMock).toHaveBeenCalledTimes(1);

    await wrapper.get('[data-test="sync-skill-tags"]').trigger('click');
    await flushPromises();

    expect(listSkillTagsMock).toHaveBeenCalledTimes(2);
    expect(wrapper.get('[data-test="sync-time"]').text()).toBe('刚刚');
    expect(useToast().message.value).toContain('已同步');
  });

  it('原型 createUpdateTask/发起更新 生成课程更新任务：差异裁决④ 提交动作走 courseUpdateClient 并刷新课程列表（spec.md#REQ-26）', async () => {
    createCourseUpdateMock.mockResolvedValue(courseUpdateView());
    const wrapper = mountView();
    await flushPromises();
    await selectCurriculumAndCourse(wrapper);
    listCoursesMock.mockClear();

    await wrapper.findAll('[data-test="hint-update-button"]')[0].trigger('click');
    await flushPromises();

    expect(createCourseUpdateMock).toHaveBeenCalledWith({
      items: [{ changeType: 'UPDATE', targetType: 'COURSE', targetId: 'C1', changePayload: { skillName: '大模型应用开发' } }],
    });
    expect(useToast().message.value).toBe('已创建「大模型应用开发」课程更新任务，并指派给课程组');
    expect(listCoursesMock).toHaveBeenCalledTimes(1);
    expect(listCoursesMock).toHaveBeenCalledWith('1');

    await wrapper.get('[data-test="initiate-update"]').trigger('click');
    await flushPromises();

    expect(createCourseUpdateMock).toHaveBeenLastCalledWith({
      items: [
        { changeType: 'UPDATE', targetType: 'COURSE', targetId: 'C1', changePayload: { courseName: '单元测试设计', courseCode: 'SE-301' } },
      ],
    });
    expect(useToast().message.value).toBe('课程更新任务已创建，已通知课程组');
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

  it('原型演示性操作（导出课程大纲/预览大纲）：useToast 原型文案反馈，不伪造导出（原型 showToast）', async () => {
    const wrapper = mountView();
    await flushPromises();
    const toast = useToast();

    await wrapper.get('[data-test="export-syllabus"]').trigger('click');
    expect(toast.message.value).toBe('课程大纲导出任务已创建');

    await selectCurriculumAndCourse(wrapper);
    await wrapper.get('[data-test="preview-syllabus"]').trigger('click');
    expect(toast.message.value).toBe('课程大纲预览已打开');
  });
});
