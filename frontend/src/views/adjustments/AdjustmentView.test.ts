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

const generateMock = vi.mocked(generateMajorSuggestions);
const listSuggestionsMock = vi.mocked(listMajorSuggestions);
const reviewMock = vi.mocked(reviewMajorSuggestion);
const listCurriculaMock = vi.mocked(listCurricula);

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
    global: { stubs: { 'router-link': { props: ['to'], template: '<a :href="to"><slot /></a>' } } },
  });
}

describe('专业调整页 [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34]（tasks.md T315/T316）', () => {
  beforeEach(() => {
    generateMock.mockReset();
    listSuggestionsMock.mockReset();
    reviewMock.mockReset();
    listCurriculaMock.mockReset();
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

    // 目标课程体系（学年+版本号）定位
    expect(wrapper.get('[data-test="gen-academic-year"]').findAll('option').map((o) => o.text())).toEqual(['2026', '2027']);
    await wrapper.get('[data-test="gen-academic-year"]').setValue('2026');
    expect(wrapper.get('[data-test="gen-version-no"]').findAll('option').map((o) => o.text())).toEqual(['V1.0']);
    await wrapper.get('[data-test="gen-version-no"]').setValue('V1.0');

    // 分析依据周期（可多个季度合并分析）
    expect(wrapper.get('[data-test="generation-form"]').text()).toContain('可多个季度合并分析');
    // 建议范围三类多选（spec.md 术语表“专业调整建议”词表固定）
    const rangeValues = wrapper.findAll('[data-test="gen-range"]').map((el) => (el.element as HTMLInputElement).value);
    expect(rangeValues).toEqual([...SUGGESTION_RANGES]);

    await wrapper.get('[data-test="gen-analysis-period"]').setValue('2026 Q1-Q2');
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
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('待更新');
    expect(wrapper.find('[data-test="adopt-button"]').exists()).toBe(true);
  });

  it('REQ-24 生成失败 503 显式分类：不伪装成功、不展示伪造结果（plan.md#3.7、spec.md#REQ-24）', async () => {
    generateMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: 'AI 服务暂不可用', requestId: 'req-503', service: 'ai-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="gen-academic-year"]').setValue('2026');
    await wrapper.get('[data-test="gen-version-no"]').setValue('V1.0');
    await wrapper.get('[data-test="gen-analysis-period"]').setValue('2026 Q1-Q2');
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

  it('原型演示性操作（导出清单/加载全部）：useToast 原型文案反馈，不伪造导出（原型 showToast）', async () => {
    const wrapper = mountView();
    await flushPromises();
    const toast = useToast();

    await wrapper.get('[data-test="export-list-button"]').trigger('click');
    expect(toast.message.value).toBe('建议清单导出任务已创建');

    await wrapper.get('[data-test="load-all-button"]').trigger('click');
    expect(toast.message.value).toBe('已加载全部建议清单');
  });
});
