// Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34] 专业调整页组件测试（tasks.md T315，测试先行）
// 来源：spec.md#REQ-24（生成参数：目标课程体系（学年+版本号）、分析依据周期（可多季度合并分析）、
//   建议范围（专业方向/课程内容/知识技能点，可多选）、补充说明；每次生成 10~14 条，条数不足或超范围显式暴露）、
// spec.md#REQ-25（每项建议可追溯依据、采纳后直接生效、未采纳前显示待更新、呈现本轮评审进度和影响评估；
//   依据不足时不得以已具备完整依据的状态展示）、
// spec.md#AC-30（建议集中展示，每条标注所属范围与高/中/低优先级）、
// spec.md#AC-31（可查看每项依据、调整影响和本轮评审进度，并作出采纳或不采纳决定）、
// spec.md#AC-34（AI 建议未采纳前新增内容显示待更新，采纳生效后显示新增标记，既有课程内容不显示“已更新”）、
// plan.md#2.3（状态三态：待更新 PENDING_UPDATE/已生效 EFFECTIVE/不采纳 NOT_ADOPTED，终态不可再评审）、
// plan.md#3.7（409/503 显式分类，禁吞错）。
// 组件测试 mock Client 层（adjustmentClient/curriculumClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
// 视觉/交互按墨刀原型 adjustments.html <main> 内容区复刻：filterRecommendations/toggleEvidence/acceptRecommendation/
// openGenerateModal/closeGenerateModal/generatePlan 映射为 Vue 方法；router-link 以 stub 渲染（同 CurriculumView.test.ts）；
// 原型演示按钮以 useToast 原型文案反馈。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { useToast } from '../../composables/useToast';
import suggestionSampleJson from '../../../../contracts/major-suggestion-view.sample.json';
import { ApiError } from '../../types/api';
import type {
  MajorSuggestionListView,
  MajorSuggestionView,
  SuggestionGenerationView,
} from '../../services/adjustmentClient';
import {
  generateMajorSuggestions,
  listMajorSuggestions,
  reviewMajorSuggestion,
  SUGGESTION_RANGES,
} from '../../services/adjustmentClient';
import type { CurriculumView } from '../../services/curriculumClient';
import { listCurricula } from '../../services/curriculumClient';
import type { ImportResultView, ImportTaskView } from '../../types/import';
import { getImportResult, listImportTasks } from '../../services/importClient';
import AdjustmentView from './AdjustmentView.vue';

vi.mock('../../services/adjustmentClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/adjustmentClient')>();
  return {
    ...actual,
    generateMajorSuggestions: vi.fn(),
    listMajorSuggestions: vi.fn(),
    getMajorSuggestion: vi.fn(),
    reviewMajorSuggestion: vi.fn(),
  };
});

vi.mock('../../services/curriculumClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/curriculumClient')>();
  return {
    ...actual,
    listCurricula: vi.fn(),
  };
});

vi.mock('../../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/importClient')>();
  return {
    ...actual,
    listImportTasks: vi.fn(),
    getImportResult: vi.fn(),
  };
});

const generateMock = vi.mocked(generateMajorSuggestions);
const listSuggestionsMock = vi.mocked(listMajorSuggestions);
const reviewMock = vi.mocked(reviewMajorSuggestion);
const listCurriculaMock = vi.mocked(listCurricula);
const listImportTasksMock = vi.mocked(listImportTasks);
const getImportResultMock = vi.mocked(getImportResult);

/** 导入任务夹具（plan.md#3.5 ImportTaskView；INV-11 来源导入批次下拉数据源） */
const importTaskFixture: ImportTaskView = {
  id: '12',
  taskCode: 'IMP-20260410-001',
  fileName: '2026春季招聘数据.csv',
  importerName: '张老师',
  createdAt: '2026-04-10T10:00:00Z',
  pendingAt: null,
  completedAt: '2026-04-10T10:05:00Z',
  importStatus: 'COMPLETED',
  taggingStatus: 'SUCCEEDED',
  exceptionReason: null,
  confirmation: null,
  version: 1,
};

// 导入结果契约（plan.md#3.5 ImportResultView，contracts/import-result-view.sample.json）：
// 本视图仅消费 publishRange（2026-12-11 用户裁决：按批次有效记录发布日期范围自动推导分析依据周期）
// 与 analysisCompanies（2026-12-11 用户裁决：批次分析范围内公司清单提示，REQ-24 软数智云企业，INV-11 依据可追溯）
function importResultViewFixture(publishRange: ImportResultView['publishRange']): ImportResultView {
  return {
    task: importTaskFixture,
    counts: { raw: 0, valid: 0, duplicate: 0, discarded: 0, softwareRelated: 0 },
    rates: {
      valid: { numerator: 0, denominator: 0, available: false },
      duplicate: { numerator: 0, denominator: 0, available: false },
      discarded: { numerator: 0, denominator: 0, available: false },
      softwareImport: { numerator: 0, denominator: 0, available: false },
      aiTaggingSuccess: { numerator: 0, denominator: 0, available: false },
    },
    publishRange,
    analysisCompanies: ['示例甲公司', '示例乙公司'],
    jobs: { items: [], page: 1, size: 1, total: 0 },
  };
}

// 类型契约唯一事实来源：contracts/major-suggestion-view.sample.json（MajorSuggestionView）
const suggestionSample = suggestionSampleJson as unknown as MajorSuggestionView;

function suggestion(overrides: Partial<MajorSuggestionView> & Pick<MajorSuggestionView, 'id'>): MajorSuggestionView {
  return { ...suggestionSample, ...overrides };
}

function listView(items: MajorSuggestionView[], progress?: MajorSuggestionListView['reviewProgress']): MajorSuggestionListView {
  return {
    items,
    reviewProgress: progress ?? {
      pendingUpdate: items.filter((item) => item.status === 'PENDING_UPDATE').length,
      effective: items.filter((item) => item.status === 'EFFECTIVE').length,
      notAdopted: items.filter((item) => item.status === 'NOT_ADOPTED').length,
    },
  };
}

function curriculum(overrides: Partial<CurriculumView> & Pick<CurriculumView, 'id'>): CurriculumView {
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

function mountView(): VueWrapper {
  return mount(AdjustmentView, {
    global: {
      stubs: {
        // 对象 to（path+query 带参定位）序列化到 data-to，字符串 to 仍走 href（既有断言兼容）
        'router-link': {
          props: ['to'],
          template:
            '<a :href="typeof to === \'string\' ? to : to.path" :data-to="typeof to === \'string\' ? to : JSON.stringify(to)"><slot /></a>',
        },
      },
    },
  });
}

/** 打开生成弹窗并选中来源导入批次 #12（INV-11 依据可追溯必填） */
async function openGenModal(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('[data-test="open-generate-button"]').trigger('click');
  await flushPromises();
  await wrapper.get('[data-test="gen-import-id"]').setValue('12');
}

function selectValue(wrapper: VueWrapper, testId: string): string {
  return (wrapper.get(`[data-test="${testId}"]`).element as HTMLSelectElement).value;
}

describe('专业调整页 [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34]（tasks.md T315/T316）', () => {
  beforeEach(() => {
    generateMock.mockReset();
    listSuggestionsMock.mockReset();
    reviewMock.mockReset();
    listCurriculaMock.mockReset();
    listImportTasksMock.mockReset();
    listImportTasksMock.mockResolvedValue({ items: [importTaskFixture], page: 1, size: 50, total: 1 });
    getImportResultMock.mockReset();
    // 默认批次无发布日期范围：不自动填充、显式提示（失败显式）；自动填充用例内单独覆盖
    getImportResultMock.mockResolvedValue(importResultViewFixture(null));
    listCurriculaMock.mockResolvedValue([
      curriculum({ id: '1' }),
      curriculum({ id: '2', academicYear: '2027', versionNo: 'V2.0' }),
    ]);
    listSuggestionsMock.mockResolvedValue(
      listView([
        suggestion({ id: '11', recommendedType: 'MAJOR_DIRECTION', priority: 'HIGH' }),
        suggestion({ id: '12', recommendedType: 'COURSE_CONTENT', priority: 'MEDIUM' }),
        suggestion({ id: '13', recommendedType: 'SKILL_POINT', priority: 'LOW' }),
      ]),
    );
  });

  it('AC-30 生成参数表单：目标课程体系（学年+版本号）、分析依据周期（可多季度合并）、建议范围三类多选、补充说明（spec.md#REQ-24）', async () => {
    const generation: SuggestionGenerationView = { batchId: '3', batchCode: 'MSB-3', taskStatus: 'RUNNING', suggestionCount: 0 };
    generateMock.mockResolvedValue(generation);
    const wrapper = mountView();
    await flushPromises();

    // 目标课程体系（学年+版本号）定位：单下拉全称展示（2026-12-12 用户裁决 B，与课程页「课程体系筛选」文案一致），提交仍定位 curriculumId（REQ-24）
    expect(wrapper.get('[data-test="gen-target-curriculum"]').findAll('option').map((o) => o.text())).toEqual([
      '软件工程 · 2026 学年 · V1.0',
      '软件工程 · 2027 学年 · V2.0',
    ]);
    await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');

    // 分析依据周期（可多个季度合并分析）：年份+起止季度双下拉选择，拼装「2026 Q1-Q2」（REQ-24）
    expect(wrapper.get('[data-test="generation-form"]').text()).toContain('可多个季度合并分析');
    expect(wrapper.get('[data-test="gen-period-year"]').findAll('option').map((o) => o.text())).toEqual([
      '选择年份', '2024', '2025', '2026', '2027', '2028',
    ]);
    await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
    await wrapper.get('[data-test="gen-period-start"]').setValue('Q1');
    await wrapper.get('[data-test="gen-period-end"]').setValue('Q2');
    expect(wrapper.get('[data-test="gen-period-preview"]').text()).toContain('2026 Q1-Q2');
    // 建议范围三类多选（spec.md 术语表“专业调整建议”词表固定）
    const rangeValues = wrapper.findAll('[data-test="gen-range"]').map((el) => (el.element as HTMLInputElement).value);
    expect(rangeValues).toEqual([...SUGGESTION_RANGES]);
    await wrapper.get('[data-test="gen-import-id"]').setValue('12');
    const ranges = wrapper.findAll('[data-test="gen-range"]');
    await ranges[0].setValue(true);
    await ranges[2].setValue(true);
    await wrapper.get('[data-test="gen-notes"]').setValue('聚焦大模型方向');
    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();

    expect(generateMock).toHaveBeenCalledWith({
      curriculumId: '1',
      importId: '12',
      analysisPeriod: '2026 Q1-Q2',
      recommendedTypes: ['专业方向', '知识技能点'],
      notes: '聚焦大模型方向',
    });
    const result = wrapper.get('[data-test="gen-result"]').text();
    expect(result).toContain('MSB-3');
    expect(result).toContain('生成中');
    expect(listSuggestionsMock).toHaveBeenCalledTimes(2);
  });

  it('AC-30 生成参数必填不完整不静默提交：显式提示且不发起生成（spec.md#REQ-24、plan.md#3.3）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="gen-error"]').text()).toContain('必填');
    expect(generateMock).not.toHaveBeenCalled();
    expect(wrapper.find('[data-test="gen-result"]').exists()).toBe(false);
  });

  it('AC-30 分析依据周期起止季度选择拼装：单季度「2026 Q2」、多季度合并「2026 Q2-Q3」（spec.md#REQ-24 可多个季度合并分析）', async () => {
    const generation: SuggestionGenerationView = { batchId: '3', batchCode: 'MSB-3', taskStatus: 'RUNNING', suggestionCount: 0 };
    generateMock.mockResolvedValue(generation);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');
    await wrapper.get('[data-test="gen-import-id"]').setValue('12');
    await wrapper.findAll('[data-test="gen-range"]')[0].setValue(true);
    await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
    await wrapper.get('[data-test="gen-period-start"]').setValue('Q2');

    // 单季度：起止相同 → 「2026 Q2」
    await wrapper.get('[data-test="gen-period-end"]').setValue('Q2');
    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();
    expect(generateMock).toHaveBeenLastCalledWith(expect.objectContaining({ analysisPeriod: '2026 Q2' }));

    // 多季度合并：「2026 Q2-Q3」
    await wrapper.get('[data-test="gen-period-end"]').setValue('Q3');
    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();
    expect(generateMock).toHaveBeenLastCalledWith(expect.objectContaining({ analysisPeriod: '2026 Q2-Q3' }));
    expect(generateMock).toHaveBeenCalledTimes(2);
  });

  it('AC-30 分析依据周期区间非法（起始季度晚于结束季度）→ 显式提示且不发起生成（spec.md#REQ-24）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');
    await wrapper.get('[data-test="gen-import-id"]').setValue('12');
    await wrapper.findAll('[data-test="gen-range"]')[0].setValue(true);
    await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
    await wrapper.get('[data-test="gen-period-start"]').setValue('Q3');
    await wrapper.get('[data-test="gen-period-end"]').setValue('Q1');
    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="gen-error"]').text()).toContain('起始季度晚于结束季度');
    expect(generateMock).not.toHaveBeenCalled();
  });

  it('AC-30 来源导入批次为导入任务下拉：加载批次清单，选中批次以任务 ID 提交（INV-11 依据可追溯）', async () => {
    const generation: SuggestionGenerationView = { batchId: '5', batchCode: 'MSB-5', taskStatus: 'RUNNING', suggestionCount: 0 };
    generateMock.mockResolvedValue(generation);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="open-generate-button"]').trigger('click');
    await flushPromises();
    const optionTexts = wrapper.get('[data-test="gen-import-id"]').findAll('option').map((option) => option.text());
    expect(optionTexts).toContain('#12 · 2026春季招聘数据.csv（已完成）');

    await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');
    await wrapper.get('[data-test="gen-import-id"]').setValue('12');
    await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
    await wrapper.get('[data-test="gen-period-start"]').setValue('Q1');
    await wrapper.get('[data-test="gen-period-end"]').setValue('Q2');
    await wrapper.findAll('[data-test="gen-range"]')[0].setValue(true);
    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();

    expect(generateMock).toHaveBeenCalledWith(expect.objectContaining({ importId: '12' }));
  });

  it('AC-30 导入批次清单加载失败 → 显式提示且不静默（INV-11）', async () => {
    listImportTasksMock.mockRejectedValue(new Error('data-service unavailable'));
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="open-generate-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="gen-import-load-error"]').text()).toContain('导入批次清单加载失败');
    expect(wrapper.get('[data-test="gen-import-load-error"]').text()).toContain('data-service unavailable');
  });

  it('AC-30 建议集中展示：一卡一范围（专业方向/课程内容/知识技能点）、优先级高/中/低（spec.md#AC-30）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const cards = wrapper.findAll('[data-test="suggestion-card"]');
    expect(cards).toHaveLength(3);
    expect(cards[0].get('[data-test="suggestion-range"]').text()).toContain('专业方向');
    expect(cards[1].get('[data-test="suggestion-range"]').text()).toContain('课程内容');
    expect(cards[2].get('[data-test="suggestion-range"]').text()).toContain('知识技能点');
    expect(cards[0].get('[data-test="suggestion-priority"]').text()).toContain('高');
    expect(cards[1].get('[data-test="suggestion-priority"]').text()).toContain('中');
    expect(cards[2].get('[data-test="suggestion-priority"]').text()).toContain('低');
  });

  it('AC-30 条数不足或超范围显式暴露：超出每次生成 10~14 条范围显式提示（spec.md#AC-30）', async () => {
    listSuggestionsMock.mockResolvedValueOnce(
      listView([suggestion({ id: '11' }), suggestion({ id: '12' }), suggestion({ id: '13' })]),
    );
    const smallWrapper = mountView();
    await flushPromises();

    const warning = smallWrapper.get('[data-test="count-warning"]').text();
    expect(warning).toContain('10~14');
    expect(warning).toContain('3');

    listSuggestionsMock.mockResolvedValue(
      listView(Array.from({ length: 12 }, (_, index) => suggestion({ id: `1${index}` }))),
    );
    const fullWrapper = mountView();
    await flushPromises();
    expect(fullWrapper.find('[data-test="count-warning"]').exists()).toBe(false);
  });

  it('AC-31 依据快照、调整影响评估与本轮评审进度可查看（spec.md#AC-31、INV-11）', async () => {
    listSuggestionsMock.mockResolvedValue(
      listView([suggestion({ id: '11' })], { pendingUpdate: 2, effective: 3, notAdopted: 1 }),
    );
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="suggestion-card"]');
    // 依据快照可追溯（INV-11）：岗位需求总数、来源导入批次
    const basis = card.get('[data-test="suggestion-basis"]').text();
    expect(basis).toContain('1280');
    expect(basis).toContain('IMP-2026-001');
    // 调整影响评估（AC-31）
    expect(card.get('[data-test="suggestion-affected"]').text()).toContain('影响 2027 级 2 个教学班共 80 名学生');
    // 本轮评审进度（三态计数取服务端口径）
    const progress = wrapper.get('[data-test="progress-text"]').text();
    expect(progress).toContain('待更新 2');
    expect(progress).toContain('已生效 3');
    expect(progress).toContain('不采纳 1');
  });

  it('AC-31 依据不足不得以完整依据状态展示：显式标注依据不足及原因（spec.md#REQ-25 异常场景）', async () => {
    listSuggestionsMock.mockResolvedValue(
      listView([
        suggestion({
          id: '11',
          basisSufficient: false,
          basisInsufficientReason: '来源导入批次仅 1 个，不足形成完整依据',
          snapshot: { jobDemandTotal: 30, sourceImportBatches: [{ taskId: '1', taskCode: 'IMP-2026-001' }], dataSufficient: false },
        }),
      ]),
    );
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="suggestion-card"]');
    const sufficiency = card.get('[data-test="suggestion-basis-sufficiency"]').text();
    expect(sufficiency).toContain('依据不足');
    expect(sufficiency).toContain('来源导入批次仅 1 个，不足形成完整依据');
    // 依据不足时不得以已具备完整依据的状态展示
    expect(card.text()).not.toContain('依据充分');
  });

  it('[plan.md#2.3][2026-12-12 方案 A] 变更明细展示：对象类型中文、新增/修改、载荷摘要（采纳回放载荷可查看）', async () => {
    listSuggestionsMock.mockResolvedValue(
      listView([
        suggestion({
          id: '11',
          changeItems: [
            {
              targetType: 'COURSE',
              targetId: null,
              changePayload: { curriculumId: '27', courseName: 'Agent 应用开发', courseCode: 'AI-402' },
            },
            {
              targetType: 'SKILL_KNOWLEDGE_POINT',
              targetId: '42',
              changePayload: { abilityGoal: '具备容器编排能力' },
            },
          ],
        }),
      ]),
    );
    const wrapper = mountView();
    await flushPromises();

    const changes = wrapper.get('[data-test="suggestion-change-items"]');
    expect(changes.text()).toContain('变更明细');
    const rows = changes.findAll('[data-test="change-item"]');
    expect(rows).toHaveLength(2);
    // 对象类型中文（plan.md#2.3 四类）+ 新增/修改（targetId 空=新增）
    expect(rows[0].get('[data-test="change-item-type"]').text()).toBe('课程');
    expect(rows[0].get('[data-test="change-item-mode"]').text()).toBe('新增');
    expect(rows[1].get('[data-test="change-item-type"]').text()).toBe('技能知识点');
    expect(rows[1].get('[data-test="change-item-mode"]').text()).toBe('修改');
    // 载荷摘要（行字段变更一览）
    expect(rows[0].get('[data-test="change-item-payload"]').text()).toContain('courseName：Agent 应用开发');
    expect(rows[1].get('[data-test="change-item-payload"]').text()).toContain('abilityGoal：具备容器编排能力');
  });

  it('[plan.md#2.3] 空变更明细显式标注「无变更明细」（采纳仅记录决策，不冒充生效）', async () => {
    listSuggestionsMock.mockResolvedValue(listView([suggestion({ id: '11', changeItems: [] })]));
    const wrapper = mountView();
    await flushPromises();

    const changes = wrapper.get('[data-test="suggestion-change-items"]');
    expect(changes.get('[data-test="change-items-empty"]').text()).toContain('无变更明细');
    expect(changes.findAll('[data-test="change-item"]')).toHaveLength(0);
  });

  it('REQ-21 「查看课程」带参定位：从变更明细推导 curriculumId/courseId 带 query 跳转课程页（2026-12-12 采纳后可见性）', async () => {
    listSuggestionsMock.mockResolvedValue(
      listView([
        suggestion({
          id: '11',
          status: 'EFFECTIVE',
          changeItems: [
            {
              targetType: 'COURSE_MODULE',
              targetId: null,
              changePayload: { courseId: '14', moduleName: 'RAG与Agent应用工程', sortNo: '2' },
            },
          ],
        }),
        suggestion({
          id: '12',
          status: 'EFFECTIVE',
          changeItems: [
            { targetType: 'COURSE', targetId: '6', changePayload: { syllabus: '新大纲' } },
          ],
        }),
        suggestion({
          id: '13',
          status: 'EFFECTIVE',
          changeItems: [
            { targetType: 'COURSE', targetId: null, changePayload: { curriculumId: '27', courseName: 'Agent 应用开发' } },
          ],
        }),
        suggestion({ id: '14', status: 'PENDING_UPDATE', changeItems: [] }),
      ]),
    );
    const wrapper = mountView();
    await flushPromises();

    const links = wrapper.findAll('[data-test="view-course-link"]');
    // 待更新（可评审）不显示查看课程；已生效 3 张各一条定位链接
    expect(links).toHaveLength(3);
    expect(links[0].attributes('href')).toBe('/curricula');
    expect(JSON.parse(links[0].attributes('data-to') ?? '{}').query).toEqual({ courseId: '14' });
    expect(JSON.parse(links[1].attributes('data-to') ?? '{}').query).toEqual({ courseId: '6' });
    expect(JSON.parse(links[2].attributes('data-to') ?? '{}').query).toEqual({ curriculumId: '27' });
  });

  it('AC-34 待更新/新增标记展示：未采纳前待更新、采纳生效后新增、不显示“已更新”（spec.md#AC-34）', async () => {
    listSuggestionsMock.mockResolvedValue(listView([suggestion({ id: '11' })]));
    reviewMock.mockResolvedValue(
      suggestion({ id: '11', status: 'EFFECTIVE', version: 2, reviewedBy: 'u-owner-1', reviewedAt: '2026-12-05T10:00:00' }),
    );
    const wrapper = mountView();
    await flushPromises();

    // AI 建议未采纳前新增内容显示待更新
    expect(wrapper.get('[data-test="suggestion-marker"]').text()).toContain('待更新');
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('待更新');

    await wrapper.get('[data-test="adopt-button"]').trigger('click');
    // 采纳为生效操作：PD-07 二次确认后才提交
    await wrapper.get('[data-test="confirm-review-button"]').trigger('click');
    await flushPromises();

    // 采纳生效后新增内容显示新增标记
    expect(wrapper.get('[data-test="suggestion-marker"]').text()).toContain('新增');
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('已生效');
    // 既有课程内容不显示“已更新”（AC-34）
    expect(wrapper.text()).not.toContain('已更新');
  });

  it('PD-07 采纳/不采纳生效操作二次确认：说明后果、可取消不生效、原生按钮可键盘完成（AC-31）', async () => {
    listSuggestionsMock.mockResolvedValue(listView([suggestion({ id: '11' })]));
    const wrapper = mountView();
    await flushPromises();

    // 点击采纳进入二次确认，确认前不提交
    await wrapper.get('[data-test="adopt-button"]').trigger('click');
    const confirmText = wrapper.get('[data-test="review-confirm-text"]').text();
    expect(confirmText).toContain('采纳');
    expect(confirmText).toContain('直接生效');
    expect(confirmText).toContain('新增');
    expect(reviewMock).not.toHaveBeenCalled();
    // 二次确认可键盘完成：确认/取消均为原生按钮（Tab+Enter 可达）
    expect(wrapper.get('[data-test="confirm-review-button"]').element.tagName).toBe('BUTTON');
    expect(wrapper.get('[data-test="cancel-review-button"]').element.tagName).toBe('BUTTON');

    // 取消不生效，建议保持待更新可评审
    await wrapper.get('[data-test="cancel-review-button"]').trigger('click');
    await flushPromises();
    expect(reviewMock).not.toHaveBeenCalled();
    expect(wrapper.find('[data-test="review-confirm-text"]').exists()).toBe(false);
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('待更新');

    // 不采纳的确认文案说明关闭与留痕后果
    await wrapper.get('[data-test="reject-button"]').trigger('click');
    const rejectText = wrapper.get('[data-test="review-confirm-text"]').text();
    expect(rejectText).toContain('不采纳');
    expect(rejectText).toContain('关闭');
  });

  it('AC-31 采纳/不采纳操作：采纳后生效结果可见、不采纳留痕（spec.md#AC-31、tasks.md T316 完成判据）', async () => {
    listSuggestionsMock.mockResolvedValue(
      listView([suggestion({ id: '11', version: 1 }), suggestion({ id: '12', version: 4 })]),
    );
    reviewMock.mockImplementation(async (suggestionId, input) => {
      if (input.decision === '采纳') {
        return suggestion({ id: suggestionId, status: 'EFFECTIVE', version: 2, reviewedBy: 'u-owner-1', reviewedAt: '2026-12-05T10:00:00' });
      }
      return suggestion({
        id: suggestionId,
        status: 'NOT_ADOPTED',
        version: 5,
        reviewedBy: 'u-owner-1',
        reviewedAt: '2026-12-05T11:00:00',
        reviewComment: '依据不足，暂不调整',
      });
    });
    const wrapper = mountView();
    await flushPromises();

    const cards = wrapper.findAll('[data-test="suggestion-card"]');
    // 采纳（decision/comment/version，版本令牌回传）：PD-07 二次确认后提交
    await cards[0].get('[data-test="review-comment"]').setValue('同意增设');
    await cards[0].get('[data-test="adopt-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-review-button"]').trigger('click');
    await flushPromises();

    expect(reviewMock).toHaveBeenCalledWith('11', { decision: '采纳', comment: '同意增设', version: 1 });
    const adopted = wrapper.findAll('[data-test="suggestion-card"]')[0];
    expect(adopted.get('[data-test="suggestion-status"]').text()).toContain('已生效');
    // 终态不可再评审（plan.md#2.3）
    expect(adopted.find('[data-test="adopt-button"]').exists()).toBe(false);

    // 不采纳留痕：状态、评审意见与评审人显式（PD-07 二次确认后提交）
    const pending = wrapper.findAll('[data-test="suggestion-card"]')[1];
    await pending.get('[data-test="review-comment"]').setValue('依据不足，暂不调整');
    await pending.get('[data-test="reject-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-review-button"]').trigger('click');
    await flushPromises();

    expect(reviewMock).toHaveBeenCalledWith('12', { decision: '不采纳', comment: '依据不足，暂不调整', version: 4 });
    const rejected = wrapper.findAll('[data-test="suggestion-card"]')[1];
    expect(rejected.get('[data-test="suggestion-status"]').text()).toContain('不采纳');
    const trace = rejected.get('[data-test="review-trace"]').text();
    expect(trace).toContain('依据不足，暂不调整');
    expect(trace).toContain('u-owner-1');
    expect(rejected.find('[data-test="reject-button"]').exists()).toBe(false);

    // 本轮评审进度随评审推进（待更新 0 / 已生效 1 / 不采纳 1）
    const progress = wrapper.get('[data-test="progress-text"]').text();
    expect(progress).toContain('待更新 0');
    expect(progress).toContain('已生效 1');
    expect(progress).toContain('不采纳 1');
  });

  it('AC-31 评审 409 版本冲突显式分类：失败不覆盖并发变更、保持待更新可评审（plan.md#2.7、plan.md#3.7）', async () => {
    listSuggestionsMock.mockResolvedValue(listView([suggestion({ id: '11' })]));
    reviewMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '建议版本不匹配', requestId: 'req-409', service: 'course-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="adopt-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-review-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="review-error"]').text();
    expect(error).toContain('版本冲突');
    expect(error).toContain('建议版本不匹配');
    // 失败显式必须出现在卡片内评审区（2026-12-12 用户报障：错误条渲染在列表底部视区外，误判按钮失效）
    expect(wrapper.get('[data-test="suggestion-card"]').find('[data-test="review-error"]').exists()).toBe(true);
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('待更新');
    expect(wrapper.find('[data-test="adopt-button"]').exists()).toBe(true);
  });

  it('REQ-24 生成失败 503 显式分类：不伪装成功、不展示伪造结果（plan.md#3.7、spec.md#REQ-24）', async () => {
    generateMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: 'AI 服务暂不可用', requestId: 'req-503', service: 'ai-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');
    await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
    await wrapper.get('[data-test="gen-period-start"]').setValue('Q1');
    await wrapper.get('[data-test="gen-period-end"]').setValue('Q2');
    await wrapper.get('[data-test="gen-import-id"]').setValue('12');
    await wrapper.findAll('[data-test="gen-range"]')[0].setValue(true);
    await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="gen-error"]').text();
    expect(error).toContain('服务暂不可用');
    expect(error).toContain('AI 服务暂不可用');
    expect(wrapper.find('[data-test="gen-result"]').exists()).toBe(false);
  });

  it('原型 filterRecommendations 建议筛选：按建议范围页签前端过滤建议清单（原型 rec-tab）', async () => {
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.findAll('[data-test="suggestion-card"]')).toHaveLength(3);
    const tabs = wrapper.findAll('[data-test="filter-tab"]');
    await tabs[2].trigger('click');
    const cards = wrapper.findAll('[data-test="suggestion-card"]');
    expect(cards).toHaveLength(1);
    expect(cards[0].get('[data-test="suggestion-range"]').text()).toContain('课程内容');
    expect(wrapper.get('[data-test="visible-count"]').text()).toContain('1 / 3');

    await tabs[0].trigger('click');
    expect(wrapper.findAll('[data-test="suggestion-card"]')).toHaveLength(3);
    expect(wrapper.get('[data-test="visible-count"]').text()).toContain('3 / 3');
  });

  it('原型 toggleEvidence 展开/收起依据：切换建议数据依据与影响分析区块（原型 evidence-rec）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="suggestion-card"]');
    expect(card.find('[data-test="evidence-panel"]').exists()).toBe(false);
    expect(card.get('[data-test="evidence-toggle"]').text()).toBe('查看依据');

    await card.get('[data-test="evidence-toggle"]').trigger('click');
    expect(card.get('[data-test="evidence-panel"]').text()).toContain('数据依据与影响分析');
    expect(card.get('[data-test="evidence-toggle"]').text()).toBe('收起依据');

    await card.get('[data-test="evidence-toggle"]').trigger('click');
    expect(card.find('[data-test="evidence-panel"]').exists()).toBe(false);
    expect(card.get('[data-test="evidence-toggle"]').text()).toBe('查看依据');
  });

  it('原型 acceptRecommendation 采纳建议：reviewMajorSuggestion 真实提交生效并以原型文案反馈（spec.md#REQ-25）', async () => {
    listSuggestionsMock.mockResolvedValue(listView([suggestion({ id: '11' })]));
    reviewMock.mockResolvedValue(
      suggestion({ id: '11', status: 'EFFECTIVE', version: 2, reviewedBy: 'u-owner-1', reviewedAt: '2026-12-05T10:00:00' }),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="adopt-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-review-button"]').trigger('click');
    await flushPromises();

    expect(reviewMock).toHaveBeenCalledWith('11', { decision: '采纳', comment: null, version: 1 });
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('已生效');
    expect(useToast().message.value).toBe('建议已采纳，已同步至培养方案修订任务');
  });

  it('原型 openGenerateModal/closeGenerateModal 生成弹窗：生成新建议打开、取消关闭（原型 generateModal）', async () => {
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="generate-modal"]').attributes('aria-hidden')).toBe('true');
    await wrapper.get('[data-test="open-generate-button"]').trigger('click');
    expect(wrapper.get('[data-test="generate-modal"]').attributes('aria-hidden')).toBe('false');
    await wrapper.get('[data-test="cancel-generate-button"]').trigger('click');
    expect(wrapper.get('[data-test="generate-modal"]').attributes('aria-hidden')).toBe('true');
  });

  // —— 分析依据周期自动推导（2026-12-11 用户裁决）：选中来源导入批次后按批次有效记录发布日期范围自动填充 ——
  describe('分析依据周期自动推导（2026-12-11 用户裁决：按来源导入批次发布日期范围自动填充）', () => {
    it('[REQ-24][INV-11] 生成弹窗字段顺序：先选来源导入批次、后选分析依据周期（2026-12-11 用户反馈）', async () => {
      const wrapper = mountView();
      await flushPromises();
      await wrapper.get('[data-test="open-generate-button"]').trigger('click');
      await flushPromises();

      const modalHtml = wrapper.get('[data-test="generate-modal"]').html();
      expect(modalHtml).toContain('data-test="gen-import-id"');
      expect(modalHtml).toContain('data-test="gen-period-year"');
      expect(modalHtml.indexOf('data-test="gen-import-id"')).toBeLessThan(modalHtml.indexOf('data-test="gen-period-year"'));
    });

    it('[REQ-24][INV-11] 同年批次：自动填充年份+起止季度，手放下拉仍可手动调整', async () => {
      getImportResultMock.mockResolvedValue(importResultViewFixture({ min: '2026-05-02', max: '2026-08-19' }));
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      expect(selectValue(wrapper, 'gen-period-year')).toBe('2026');
      expect(selectValue(wrapper, 'gen-period-start')).toBe('Q2');
      expect(selectValue(wrapper, 'gen-period-end')).toBe('Q3');
      const hint = wrapper.get('[data-test="gen-period-auto-hint"]').text();
      expect(hint).toContain('2026-05-02');
      expect(hint).toContain('2026 Q2-Q3');
      expect(hint).toContain('可手动调整');

      // 手放下拉保留：自动填充后仍可手动调整（用户裁决 2026-12-11）
      await wrapper.get('[data-test="gen-period-end"]').setValue('Q4');
      expect(wrapper.get('[data-test="gen-period-preview"]').text()).toContain('2026 Q2-Q4');
    });

    it('[REQ-24][INV-11] 跨年批次：按覆盖月份更多的一年截断填充并显式提示跨年', async () => {
      getImportResultMock.mockResolvedValue(importResultViewFixture({ min: '2025-11-03', max: '2026-06-20' }));
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      // 2025 覆盖 11~12 月（2 个月）、2026 覆盖 1~6 月（6 个月）→ 取 2026 截断为 Q1-Q2
      expect(selectValue(wrapper, 'gen-period-year')).toBe('2026');
      expect(selectValue(wrapper, 'gen-period-start')).toBe('Q1');
      expect(selectValue(wrapper, 'gen-period-end')).toBe('Q2');
      const hint = wrapper.get('[data-test="gen-period-auto-hint"]').text();
      expect(hint).toContain('跨年');
      expect(hint).toContain('2025-11-03');
      expect(hint).toContain('2026 Q1-Q2');
      expect(hint).toContain('可手动调整');
    });

    it('[REQ-24][REQ-25] 批次无发布日期范围：显式提示且不自动填充（失败显式）', async () => {
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      expect(selectValue(wrapper, 'gen-period-year')).toBe('');
      expect(selectValue(wrapper, 'gen-period-start')).toBe('');
      expect(selectValue(wrapper, 'gen-period-end')).toBe('');
      expect(wrapper.get('[data-test="gen-period-auto-error"]').text()).toContain('无发布日期范围');
    });

    it('[REQ-24][REQ-25] 接口未返回 publishRange 字段（旧后端）：显式提示且不静默（失败显式）', async () => {
      getImportResultMock.mockResolvedValue({} as ImportResultView);
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      expect(selectValue(wrapper, 'gen-period-year')).toBe('');
      expect(wrapper.get('[data-test="gen-period-auto-error"]').text()).toContain('publishRange');
    });

    it('[REQ-24][REQ-25] 批次数据范围获取失败：显式提示且不自动填充（失败显式）', async () => {
      getImportResultMock.mockRejectedValue(new Error('网络异常'));
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      expect(selectValue(wrapper, 'gen-period-year')).toBe('');
      expect(wrapper.get('[data-test="gen-period-auto-error"]').text()).toContain('获取失败');
    });

    it('[REQ-24][INV-11] 换批次重新自动填充覆盖此前选择', async () => {
      getImportResultMock.mockResolvedValueOnce(importResultViewFixture({ min: '2026-05-02', max: '2026-08-19' }));
      getImportResultMock.mockResolvedValueOnce(importResultViewFixture({ min: '2024-02-10', max: '2024-03-08' }));
      listImportTasksMock.mockResolvedValue({
        items: [importTaskFixture, { ...importTaskFixture, id: '13', taskCode: 'IMP-20260411-002' }],
        page: 1,
        size: 50,
        total: 2,
      });
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();
      expect(selectValue(wrapper, 'gen-period-year')).toBe('2026');

      await wrapper.get('[data-test="gen-period-year"]').setValue('2025'); // 先手动改
      await wrapper.get('[data-test="gen-import-id"]').setValue('13'); // 换批次
      await flushPromises();

      expect(selectValue(wrapper, 'gen-period-year')).toBe('2024');
      expect(selectValue(wrapper, 'gen-period-start')).toBe('Q1');
      expect(selectValue(wrapper, 'gen-period-end')).toBe('Q1');
    });
  });

  describe('来源导入批次分析范围内公司提示（2026-12-11 用户裁决：软数智云企业清单，INV-11 依据可追溯）', () => {
    it('[REQ-24][INV-11] 批次有分析范围内公司：提示公司清单与家数', async () => {
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      const hint = wrapper.get('[data-test="gen-import-companies-hint"]').text();
      expect(hint).toContain('共 2 家');
      expect(hint).toContain('示例甲公司');
      expect(hint).toContain('示例乙公司');
    });

    it('[REQ-24][INV-11] 批次无分析范围内公司：显式提示无（不以空清单冒充）', async () => {
      getImportResultMock.mockResolvedValue({ ...importResultViewFixture(null), analysisCompanies: [] });
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      expect(wrapper.get('[data-test="gen-import-companies-hint"]').text()).toContain('无分析范围内公司');
    });

    it('[REQ-24][REQ-25] 接口未返回 analysisCompanies 字段（旧后端）：显式提示且不静默（失败显式）', async () => {
      getImportResultMock.mockResolvedValue({} as ImportResultView);
      const wrapper = mountView();
      await flushPromises();
      await openGenModal(wrapper);
      await flushPromises();

      expect(wrapper.get('[data-test="gen-import-companies-error"]').text()).toContain('analysisCompanies');
    });
  });

  // —— 生成进度条（2026-12-12 用户反馈：点击「开始生成」后加进度条）——
  // 后端 POST /adjustments/suggestions/generation 同步生成、无中间进度端点（plan.md#3.3 202 任务），
  // 真实百分比不可得：不确定态进度条 + 真实已耗时，禁伪造百分比冒充（宪法：不渲染假数据）
  describe('生成进度条（2026-12-12 用户反馈：点击开始生成后展示进度）', () => {
    /** 未决 Promise：生成请求在测试内手动完成/失败，用于观察生成中状态 */
    function deferredGeneration(): {
      promise: Promise<SuggestionGenerationView>;
      resolve: (value: SuggestionGenerationView) => void;
      reject: (reason: unknown) => void;
    } {
      let resolve!: (value: SuggestionGenerationView) => void;
      let reject!: (reason: unknown) => void;
      const promise = new Promise<SuggestionGenerationView>((res, rej) => {
        resolve = res;
        reject = rej;
      });
      return { promise, resolve, reject };
    }

    /** 填写最小必填生成参数并点击开始生成（spec.md#REQ-24 必填集） */
    async function fillAndSubmit(wrapper: VueWrapper): Promise<void> {
      await wrapper.get('[data-test="open-generate-button"]').trigger('click');
      await flushPromises();
      await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');
      await wrapper.get('[data-test="gen-import-id"]').setValue('12');
      await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
      await wrapper.get('[data-test="gen-period-start"]').setValue('Q1');
      await wrapper.get('[data-test="gen-period-end"]').setValue('Q2');
      await wrapper.findAll('[data-test="gen-range"]')[0].setValue(true);
      await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
      await flushPromises();
    }

    it('[REQ-24] 生成中展示不确定态进度条与已耗时、不伪造百分比；禁用提交/取消/关闭防重复提交（2026-12-12 用户反馈）', async () => {
      const generation = deferredGeneration();
      generateMock.mockReturnValue(generation.promise);
      const wrapper = mountView();
      await flushPromises();
      await fillAndSubmit(wrapper);

      // 进度条（不确定态）+ 已耗时真实计时文案；无中间进度接口，禁伪造完成百分比
      const progress = wrapper.get('[data-test="gen-progress"]');
      expect(wrapper.find('[data-test="gen-progress-bar"]').exists()).toBe(true);
      expect(progress.get('[data-test="gen-progress-elapsed"]').text()).toMatch(/已耗时 \d+ 秒/);
      expect(progress.text()).not.toMatch(/\d+(\.\d+)?\s*%/);

      // 生成期间禁用提交/取消/关闭（防重复提交）；重复点击不重复发起
      expect((wrapper.get('[data-test="gen-submit-button"]').element as HTMLButtonElement).disabled).toBe(true);
      expect((wrapper.get('[data-test="cancel-generate-button"]').element as HTMLButtonElement).disabled).toBe(true);
      expect((wrapper.get('[data-test="close-generate-button"]').element as HTMLButtonElement).disabled).toBe(true);
      await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
      expect(generateMock).toHaveBeenCalledTimes(1);

      // 生成完成：进度消失、弹窗关闭、生成结果显式反馈
      generation.resolve({ batchId: '3', batchCode: 'MSB-3', taskStatus: 'SUCCEEDED', suggestionCount: 12 });
      await flushPromises();
      expect(wrapper.find('[data-test="gen-progress"]').exists()).toBe(false);
      expect(wrapper.get('[data-test="generate-modal"]').attributes('aria-hidden')).toBe('true');
      expect(wrapper.get('[data-test="gen-result"]').text()).toContain('MSB-3');
    });

    it('[REQ-24] 已耗时为真实计时：随等待时间递增，不伪造（2026-12-12 用户反馈）', async () => {
      const generation = deferredGeneration();
      generateMock.mockReturnValue(generation.promise);
      const wrapper = mountView();
      await flushPromises();

      vi.useFakeTimers();
      try {
        await wrapper.get('[data-test="open-generate-button"]').trigger('click');
        await wrapper.get('[data-test="gen-target-curriculum"]').setValue('1');
        await wrapper.get('[data-test="gen-import-id"]').setValue('12');
        await wrapper.get('[data-test="gen-period-year"]').setValue('2026');
        await wrapper.get('[data-test="gen-period-start"]').setValue('Q1');
        await wrapper.get('[data-test="gen-period-end"]').setValue('Q2');
        await wrapper.findAll('[data-test="gen-range"]')[0].setValue(true);
        await wrapper.get('[data-test="gen-submit-button"]').trigger('click');
        vi.advanceTimersByTime(2500);
        await nextTick();
        expect(wrapper.get('[data-test="gen-progress-elapsed"]').text()).toContain('已耗时 2 秒');
      } finally {
        vi.useRealTimers();
      }
      generation.resolve({ batchId: '3', batchCode: 'MSB-3', taskStatus: 'SUCCEEDED', suggestionCount: 12 });
      await flushPromises();
    });

    it('[REQ-24] 生成失败进度消失、按钮恢复可用，错误显式展示不冒充成功（plan.md#3.7 失败显式）', async () => {
      const generation = deferredGeneration();
      generateMock.mockReturnValue(generation.promise);
      const wrapper = mountView();
      await flushPromises();
      await fillAndSubmit(wrapper);
      expect(wrapper.find('[data-test="gen-progress"]').exists()).toBe(true);

      generation.reject(
        new ApiError({ code: 'SERVICE_UNAVAILABLE', message: 'AI 服务暂不可用', requestId: 'req-503', service: 'ai-service' }, 503, 'SERVICE_UNAVAILABLE'),
      );
      await flushPromises();

      expect(wrapper.find('[data-test="gen-progress"]').exists()).toBe(false);
      expect(wrapper.get('[data-test="gen-error"]').text()).toContain('服务暂不可用');
      expect(wrapper.get('[data-test="gen-error"]').text()).toContain('AI 服务暂不可用');
      // 失败后弹窗保持打开可修正重试，按钮恢复可用
      expect(wrapper.get('[data-test="generate-modal"]').attributes('aria-hidden')).toBe('false');
      expect((wrapper.get('[data-test="gen-submit-button"]').element as HTMLButtonElement).disabled).toBe(false);
      expect((wrapper.get('[data-test="cancel-generate-button"]').element as HTMLButtonElement).disabled).toBe(false);
      expect(wrapper.find('[data-test="gen-result"]').exists()).toBe(false);
    });
  });
});
