// Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程页组件测试（tasks.md T313，测试先行）
// 来源：spec.md#REQ-21（课程体系/课程/模块/知识点层次维护，必要信息不完整不得静默保存为正式内容）、
// spec.md#REQ-22（技能知识点字段：技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签；名称不拆分）、
// spec.md#AC-27（课程模块作为课程内技能知识点分组保存；新建和修改经专业负责人审批后才成为正式内容）、
// spec.md#AC-28（技能知识点与技能标签作为不同对象展示且关联可追溯）、
// plan.md#3.3（版本令牌参数 409 防覆盖）、plan.md#3.7（409/422/503 显式分类，禁吞错）。
// 组件测试 mock Client 层（curriculumClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import knowledgePointSampleJson from '../../../../contracts/knowledge-point.sample.json';
import { ApiError } from '../../types/api';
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

const listCurriculaMock = vi.mocked(listCurricula);
const createCurriculumMock = vi.mocked(createCurriculum);
const listCoursesMock = vi.mocked(listCourses);
const createCourseMock = vi.mocked(createCourse);
const updateCourseMock = vi.mocked(updateCourse);
const createCourseModuleMock = vi.mocked(createCourseModule);
const listKnowledgePointsMock = vi.mocked(listKnowledgePoints);
const createKnowledgePointMock = vi.mocked(createKnowledgePoint);
const updateKnowledgePointMock = vi.mocked(updateKnowledgePoint);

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

function mountView(): VueWrapper {
  return mount(CurriculumView);
}

/** 选中课程体系与课程，进入技能知识点层 */
async function selectCurriculumAndCourse(wrapper: VueWrapper): Promise<void> {
  await wrapper.findAll('[data-test="curriculum-select-button"]')[0].trigger('click');
  await flushPromises();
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

    // 课程体系层
    expect(wrapper.findAll('[data-test="curriculum-row"]')).toHaveLength(2);
    await wrapper.findAll('[data-test="curriculum-select-button"]')[0].trigger('click');
    await flushPromises();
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
    await wrapper.findAll('[data-test="curriculum-select-button"]')[0].trigger('click');
    await flushPromises();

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
    const tagList = firstRow.get('[data-test="kp-tag-list"]');
    expect(tagList.text()).toContain('关联技能标签');
    expect(firstRow.findAll('[data-test="kp-tag-id"]').map((el) => el.text())).toEqual(['9001', '9002']);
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
});
