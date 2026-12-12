// Implements: [REQ-07] [REQ-08] [AC-42] [AC-43] [AC-50] 打标状态与结果面板组件测试（tasks.md T305，测试先行）
// 来源：spec.md#AC-42（导入任务保持分析中/失败，分别展示导入任务与打标子任务状态，不得自动正式导入）、
// spec.md#AC-43（计数/比率/岗位分页 + 任务编码/文件名/导入人/创建时间/完成时间/导入状态/打标状态/异常原因）、
// spec.md#AC-50（不因处理时长终止或判失败，持续可见，最终按实际执行结果更新状态）、
// spec.md#REQ-08/AC-10（失败诊断显式、独立重试失败环节）、spec.md#非功能需求-易用性（失败/待确认/待更新明确可见）、
// plan.md#3.1（每个异步区块独立 loading/error/empty）。
// 组件测试 mock Client 层（importClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import resultSampleJson from '../../../../contracts/import-result-view.sample.json';
import taggingSampleJson from '../../../../contracts/tagging-task-view.sample.json';
import { ApiError } from '../../types/api';
import type { ImportResultView as ImportResultViewDto, TaggingTaskView } from '../../types/import';
import { getImportResult, listTaggingTasks, retryImportAnalysis } from '../../services/importClient';
import { useImportStore } from '../../stores/importStore';
import ImportResultView from './ImportResultView.vue';

vi.mock('../../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/importClient')>();
  return {
    ...actual,
    getImportTask: vi.fn(),
    confirmImportTask: vi.fn(),
    getImportResult: vi.fn(),
    listTaggingTasks: vi.fn(),
    retryImportAnalysis: vi.fn(),
  };
});

const getImportResultMock = vi.mocked(getImportResult);
const listTaggingTasksMock = vi.mocked(listTaggingTasks);
const retryImportAnalysisMock = vi.mocked(retryImportAnalysis);

const resultSample = resultSampleJson as unknown as ImportResultViewDto;
const taggingSample = taggingSampleJson as unknown as TaggingTaskView[];

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function resultFixture(mutate?: (view: ImportResultViewDto) => void): ImportResultViewDto {
  const view = clone(resultSample);
  view.task.importerName = '数据分析员张三';
  mutate?.(view);
  return view;
}

function taggingFixture(): TaggingTaskView[] {
  return clone(taggingSample);
}

function taggingTask(
  overrides: Partial<TaggingTaskView> & Pick<TaggingTaskView, 'id' | 'type' | 'status'>,
): TaggingTaskView {
  return { total: 3, succeeded: 0, failed: 0, diagnostic: null, ...overrides };
}

let pinia: Pinia;

/** 完成步跳转入口（原型 step5 查看产业看板/进入岗位分析/继续导入）：测试内以同名桩组件渲染为可断言的 <a> */
const RouterLinkStub = { props: ['to'], template: '<a :href="to"><slot /></a>' };

function mountView(): VueWrapper {
  pinia = createPinia();
  setActivePinia(pinia);
  useImportStore().setCurrentTaskId('10086');
  return mount(ImportResultView, { global: { plugins: [pinia], components: { RouterLink: RouterLinkStub } } });
}

describe('打标状态与结果面板 [REQ-07] [REQ-08] [AC-42] [AC-43] [AC-50]（tasks.md T305/T306）', () => {
  beforeEach(() => {
    getImportResultMock.mockReset();
    listTaggingTasksMock.mockReset();
    retryImportAnalysisMock.mockReset();
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-42 导入任务与打标子任务状态独立展示：导入任务字段与各子任务状态分别可见（spec.md#AC-42/AC-43）', async () => {
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.task.exceptionReason = 'AI 服务调用超时（ai-service）';
      }),
    );
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    const wrapper = mountView();
    await flushPromises();

    // 导入任务状态（AC-43 任务编码/文件名/导入人/创建时间/完成时间/导入状态/打标状态/异常原因）
    const taskSection = wrapper.get('[data-test="task-section"]').text();
    expect(taskSection).toContain('任务编码：IMP20261201000000001');
    expect(taskSection).toContain('文件名：2026届软件工程岗位.csv');
    expect(taskSection).toContain('导入人：数据分析员张三');
    expect(taskSection).toContain('创建时间：2026-12-01T10:00:00');
    expect(taskSection).toContain('完成时间：2026-12-03T18:00');
    expect(taskSection).toContain('导入状态：已完成');
    expect(taskSection).toContain('打标状态：成功');
    expect(taskSection).toContain('异常原因：AI 服务调用超时（ai-service）');

    // 打标子任务状态独立展示（AC-42 分别展示导入任务与打标子任务状态）
    const rows = wrapper.findAll('[data-test="tagging-task-row"]');
    expect(rows).toHaveLength(5);
    const taggingSection = wrapper.get('[data-test="tagging-section"]').text();
    expect(taggingSection).toContain('执行中');
    expect(taggingSection).toContain('成功');
    expect(taggingSection).toContain('失败');
    expect(taggingSection).toContain('待执行');
    // 失败诊断显式透出（REQ-08/AC-10）
    expect(taggingSection).toContain('AI 服务调用超时（ai-service，requestId=abc123，read timeout 120s）');
  });

  it('AC-43 质量面板：计数与比率按 REQ-07 口径展示', async () => {
    getImportResultMock.mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    const wrapper = mountView();
    await flushPromises();

    const panel = wrapper.get('[data-test="result-section"]').text();
    // 计数（spec.md#REQ-07：原始、有效、重复、废弃、软件相关记录数）
    expect(panel).toContain('原始记录数：5');
    expect(panel).toContain('有效记录数：3');
    expect(panel).toContain('重复记录数：1');
    expect(panel).toContain('废弃记录数：1');
    expect(panel).toContain('软件相关记录数：2');
    // 比率（spec.md#REQ-07：有效率、重复率、废弃率、软件岗位导入占比、AI 打标成功率）
    expect(panel).toContain('有效率：60.00%');
    expect(panel).toContain('重复率：20.00%');
    expect(panel).toContain('废弃率：20.00%');
    expect(panel).toContain('软件岗位导入占比：66.67%');
    expect(panel).toContain('AI 打标成功率：100.00%');
  });

  it('AC-43 岗位分页列表：分页切换按页加载岗位数据（spec.md#REQ-07 岗位分页列表）', async () => {
    const page1 = resultFixture((view) => {
      view.jobs = {
        items: [
          { rawRecordId: '9001', enterpriseName: '甲公司', jobName: 'Java开发工程师', status: 'VALID', diagnostic: null, skills: ['java'] },
          { rawRecordId: '9002', enterpriseName: '乙公司', jobName: '前端工程师', status: 'DUPLICATE', diagnostic: null, skills: [] },
          { rawRecordId: '9003', enterpriseName: '丙公司', jobName: '测试工程师', status: 'DISCARDED', diagnostic: '薪资', skills: [] },
        ],
        page: 1,
        size: 3,
        total: 5,
      };
    });
    const page2 = resultFixture((view) => {
      view.jobs = {
        items: [
          { rawRecordId: '9006', enterpriseName: '丁公司', jobName: '算法工程师', status: 'VALID', diagnostic: null, skills: [] },
          { rawRecordId: '9007', enterpriseName: '戊公司', jobName: '运维工程师', status: 'VALID', diagnostic: null, skills: [] },
        ],
        page: 2,
        size: 3,
        total: 5,
      };
    });
    getImportResultMock.mockResolvedValueOnce(page1).mockResolvedValueOnce(page2);
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    const wrapper = mountView();
    await flushPromises();

    // 岗位条目与状态词表（有效/重复/废弃）
    let panel = wrapper.get('[data-test="result-section"]').text();
    expect(panel).toContain('甲公司');
    expect(panel).toContain('有效');
    expect(panel).toContain('重复');
    expect(panel).toContain('废弃');
    expect(panel).toContain('第 1 页');

    await wrapper.get('[data-test="next-page"]').trigger('click');
    await flushPromises();

    // 翻页按页请求（AC-43 岗位分页列表）
    expect(getImportResultMock).toHaveBeenLastCalledWith('10086', { page: 2, size: 3 });
    panel = wrapper.get('[data-test="result-section"]').text();
    expect(panel).toContain('丁公司');
    expect(panel).not.toContain('甲公司');
    expect(panel).toContain('第 2 页');
  });

  it('REQ-16 比率分母为零明确显示无法计算，不伪造 0%（spec.md#REQ-16）', async () => {
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.counts = { raw: 0, valid: 0, duplicate: 0, discarded: 0, softwareRelated: 0 };
        view.rates = {
          valid: { numerator: 0, denominator: 0, value: null, available: false },
          duplicate: { numerator: 0, denominator: 0, value: null, available: false },
          discarded: { numerator: 0, denominator: 0, value: null, available: false },
          softwareImport: { numerator: 0, denominator: 0, value: null, available: false },
          aiTaggingSuccess: { numerator: 0, denominator: 0, value: null, available: false },
        };
      }),
    );
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    const wrapper = mountView();
    await flushPromises();

    const panel = wrapper.get('[data-test="result-section"]').text();
    expect(panel).toContain('有效率：无法计算');
    expect(panel).toContain('AI 打标成功率：无法计算');
    // 不得显示伪 0%
    expect(panel).not.toContain('0.00%');
    expect(panel).not.toContain('0%');
  });

  it('AC-42 重复完成回调不出现部分发布：存在失败/未完成打标子任务时保持分析中，不展示正式导入完成态', async () => {
    const analyzing = resultFixture((view) => {
      view.task.importStatus = 'ANALYZING';
      view.task.taggingStatus = 'RUNNING';
      view.task.completedAt = null;
    });
    const partialTagging = [
      taggingTask({ id: '3001', type: 'SKILL_EXTRACTION', status: 'SUCCEEDED', total: 3, succeeded: 3 }),
      taggingTask({ id: '3002', type: 'TAG_MAPPING', status: 'SUCCEEDED', total: 3, succeeded: 3 }),
      taggingTask({
        id: '3003',
        type: 'AI_COLLABORATION',
        status: 'FAILED',
        total: 3,
        succeeded: 1,
        failed: 2,
        diagnostic: 'AI 服务调用超时（ai-service）',
      }),
      taggingTask({ id: '3004', type: 'ENTERPRISE_MARKING', status: 'PENDING', total: 2, succeeded: 1 }),
    ];
    getImportResultMock.mockResolvedValue(analyzing);
    listTaggingTasksMock.mockResolvedValue(partialTagging);
    const wrapper = mountView();
    await flushPromises();

    // 导入任务保持“分析中”或转为“失败”，不得自动正式导入（spec.md#AC-42）
    expect(wrapper.text()).toContain('导入状态：分析中');
    expect(wrapper.text()).not.toContain('已完成');
    expect(wrapper.text()).not.toContain('正式导入');
    // 重复完成回调：重复刷新同一状态数据不出现部分发布、不重复累计子任务行
    await wrapper.get('[data-test="refresh-button"]').trigger('click');
    await wrapper.get('[data-test="refresh-button"]').trigger('click');
    await flushPromises();
    expect(wrapper.findAll('[data-test="tagging-task-row"]')).toHaveLength(4);
    expect(wrapper.text()).not.toContain('已完成');
    expect(wrapper.text()).not.toContain('正式导入');
    // 分别展示导入任务与打标子任务状态（AC-42）
    expect(wrapper.get('[data-test="task-section"]').text()).toContain('打标状态：执行中');
    expect(wrapper.get('[data-test="tagging-section"]').text()).toContain('失败');
  });

  it('AC-50 长运行状态持续可见：不按耗时自动终止或判失败，最终按实际执行结果更新状态', async () => {
    const analyzing = resultFixture((view) => {
      view.task.importStatus = 'ANALYZING';
      view.task.taggingStatus = 'RUNNING';
      view.task.completedAt = null;
    });
    const longRunning = [
      taggingTask({ id: '3001', type: 'SKILL_EXTRACTION', status: 'RUNNING', total: 3, succeeded: 2 }),
      taggingTask({ id: '3002', type: 'ENTERPRISE_MARKING', status: 'PENDING', total: 2, succeeded: 1 }),
    ];
    getImportResultMock.mockResolvedValue(analyzing);
    listTaggingTasksMock.mockResolvedValue(longRunning);
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.text()).toContain('执行中');
    expect(wrapper.text()).toContain('待更新');

    // 处理时长持续增加：真实状态持续可见，不因耗时自动终止或判失败（spec.md#AC-50、plan.md#4.1 无全局 watchdog）
    vi.useFakeTimers();
    try {
      vi.advanceTimersByTime(3 * 60 * 60 * 1000);
      await Promise.resolve();
      expect(wrapper.text()).toContain('执行中');
      expect(wrapper.text()).not.toContain('超时');
      expect(wrapper.text()).not.toContain('失败');
    } finally {
      vi.useRealTimers();
    }

    // 最终按实际执行结果更新状态（spec.md#AC-50）
    getImportResultMock.mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockResolvedValue([
      taggingTask({ id: '3001', type: 'SKILL_EXTRACTION', status: 'SUCCEEDED', total: 3, succeeded: 3 }),
      taggingTask({ id: '3002', type: 'ENTERPRISE_MARKING', status: 'SUCCEEDED', total: 2, succeeded: 2 }),
    ]);
    await wrapper.get('[data-test="refresh-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.text()).toContain('导入状态：已完成');
    expect(wrapper.text()).not.toContain('待更新');
  });

  it('AC-10 [REQ-08] 失败重试入口可见性：失败子任务必须可重试且诊断可见，全部成功无重试入口', async () => {
    getImportResultMock.mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(true);
    expect(wrapper.get('[data-test="tagging-section"]').text()).toContain('AI 服务调用超时');

    getImportResultMock.mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockResolvedValue([
      taggingTask({ id: '3001', type: 'SKILL_EXTRACTION', status: 'SUCCEEDED', total: 3, succeeded: 3 }),
    ]);
    const doneWrapper = mountView();
    await flushPromises();

    expect(doneWrapper.find('[data-test="retry-button"]').exists()).toBe(false);
  });

  it('AC-10 [REQ-08] 失败重试：仅重试失败/未完成环节并按实际执行结果更新状态', async () => {
    getImportResultMock.mockResolvedValueOnce(resultFixture((view) => {
      view.task.importStatus = 'FAILED';
      view.task.taggingStatus = 'FAILED';
      view.task.exceptionReason = 'AI 协同岗位打标失败';
    })).mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockResolvedValueOnce(taggingFixture()).mockResolvedValue([
      taggingTask({ id: '3001', type: 'SKILL_EXTRACTION', status: 'SUCCEEDED', total: 3, succeeded: 3 }),
    ]);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="retry-button"]').trigger('click');
    await flushPromises();

    // plan.md#3.3 POST /imports/{id}/analysis：仅重试失败任务的失败/未完成 AI 环节（版本 → 打标任务集合）
    expect(retryImportAnalysisMock).toHaveBeenCalledWith('10086', 1);
    // 重试后重新读取真实状态（最终按实际执行结果更新状态）
    expect(listTaggingTasksMock).toHaveBeenCalledTimes(2);
    expect(getImportResultMock).toHaveBeenCalledTimes(2);
    expect(wrapper.text()).toContain('导入状态：已完成');
  });

  it('AC-10 [REQ-08] 重试失败显式暴露（禁吞错）：不伪装成功', async () => {
    getImportResultMock.mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    retryImportAnalysisMock.mockRejectedValue(
      new ApiError(
        { code: 'SERVICE_UNAVAILABLE', message: 'AI 服务暂不可用', requestId: 'req-503', service: 'ai-service' },
        503,
        'SERVICE_UNAVAILABLE',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="retry-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="tagging-error"]').text()).toContain('AI 服务暂不可用');
    // 失败原因与恢复方式直接透出（prototype-plan.md §7 错误识别与帮助）
    expect(wrapper.get('[data-test="tagging-error"]').text()).toContain('恢复方式');
    expect(wrapper.text()).toContain('失败');
  });

  it('AC-43 失败/待确认/待更新状态明确可见（spec.md#非功能需求-易用性，tasks.md T306 完成判据）', async () => {
    // 待确认：任务待处理（等待人工确认）明确可见
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.task.importStatus = 'PENDING';
        view.task.taggingStatus = 'NOT_STARTED';
        view.task.completedAt = null;
      }),
    );
    listTaggingTasksMock.mockResolvedValue([]);
    const pendingWrapper = mountView();
    await flushPromises();
    expect(pendingWrapper.text()).toContain('待处理');
    expect(pendingWrapper.text()).toContain('待确认');

    // 失败：导入/打标失败与异常原因明确可见
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.task.importStatus = 'FAILED';
        view.task.taggingStatus = 'FAILED';
        view.task.completedAt = null;
        view.task.exceptionReason = 'AI 协同岗位打标失败';
      }),
    );
    listTaggingTasksMock.mockResolvedValue([
      taggingTask({ id: '3003', type: 'AI_COLLABORATION', status: 'FAILED', failed: 2, diagnostic: 'AI 服务调用超时' }),
    ]);
    const failedWrapper = mountView();
    await flushPromises();
    expect(failedWrapper.text()).toContain('导入状态：失败');
    expect(failedWrapper.text()).toContain('异常原因：AI 协同岗位打标失败');

    // 待更新：打标未结束结果待更新明确可见
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.task.importStatus = 'ANALYZING';
        view.task.taggingStatus = 'RUNNING';
        view.task.completedAt = null;
      }),
    );
    listTaggingTasksMock.mockResolvedValue([
      taggingTask({ id: '3001', type: 'SKILL_EXTRACTION', status: 'RUNNING', succeeded: 2 }),
    ]);
    const runningWrapper = mountView();
    await flushPromises();
    expect(runningWrapper.text()).toContain('待更新');
  });

  it('loading 独立展示：数据未返回时各区块显示加载中，返回后展示数据', async () => {
    let resolveResult!: (value: ImportResultViewDto) => void;
    let resolveTagging!: (value: TaggingTaskView[]) => void;
    getImportResultMock.mockReturnValue(new Promise<ImportResultViewDto>((resolve) => { resolveResult = resolve; }));
    listTaggingTasksMock.mockReturnValue(new Promise<TaggingTaskView[]>((resolve) => { resolveTagging = resolve; }));
    const wrapper = mountView();

    expect(wrapper.get('[data-test="tagging-section"]').text()).toContain('加载中');
    expect(wrapper.get('[data-test="result-section"]').text()).toContain('加载中');

    resolveResult(resultFixture());
    resolveTagging(taggingFixture());
    await flushPromises();

    expect(wrapper.text()).toContain('IMP20261201000000001');
    expect(wrapper.text()).not.toContain('加载中');
  });

  it('error 独立展示：打标子任务失败不影响质量面板展示，结果面板失败不影响打标状态展示', async () => {
    getImportResultMock.mockResolvedValue(resultFixture());
    listTaggingTasksMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '打标服务暂不可用', requestId: 'req-1', service: 'data-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="tagging-error"]').text()).toContain('打标服务暂不可用');
    // 错误提示含原因与恢复方式（prototype-plan.md §7）
    expect(wrapper.get('[data-test="tagging-error"]').text()).toContain('恢复方式');
    expect(wrapper.get('[data-test="result-section"]').text()).toContain('原始记录数：5');

    getImportResultMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-2', service: 'data-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    const wrapper2 = mountView();
    await flushPromises();

    expect(wrapper2.get('[data-test="result-error"]').text()).toContain('数据服务暂不可用');
    expect(wrapper2.get('[data-test="result-error"]').text()).toContain('恢复方式');
    expect(wrapper2.findAll('[data-test="tagging-task-row"]')).toHaveLength(5);
  });

  it('empty 独立展示：无打标子任务与无岗位数据明确显示空态，不伪造数据', async () => {
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.jobs = { items: [], page: 1, size: 10, total: 0 };
      }),
    );
    listTaggingTasksMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="tagging-section"]').text()).toContain('暂无打标子任务');
    expect(wrapper.get('[data-test="result-section"]').text()).toContain('暂无岗位数据');
    expect(wrapper.findAll('[data-test="job-row"]')).toHaveLength(0);
  });
});

describe('SCR-06 原始/重复/废弃明细与 AI 标记 [REQ-07] [AC-08] [AC-41]（STATE-11/12/26）', () => {
  beforeEach(() => {
    getImportResultMock.mockReset();
    listTaggingTasksMock.mockReset();
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-08/AC-41 [REQ-07] 原始/重复/废弃明细与标记说明可见：缺失标记/判重说明/废弃原因区分标注（STATE-11/12）', async () => {
    const custom = clone(resultSample as unknown as ImportResultViewDto);
    // 判重命中说明（STATE-12：后出现者标重复、原始保留、不入统计与分析）
    custom.jobs.items[1].diagnostic =
      '判重命中：与记录 9001 公司名称与岗位名称清洗后一致、发布时间相同；后出现者标记重复，原始记录保留，不进入统计与 AI 分析';
    getImportResultMock.mockResolvedValue(custom);
    listTaggingTasksMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="result-section"]').text();
    // 标记口径说明（STATE-11/12）
    expect(section).toContain('重复标记：后出现者标记重复');
    expect(section).toContain('保留 90 天');
    expect(section).toContain('缺失标记：薪资或发布时间缺失');

    // 明细行按标记类别区分标注：缺失标记/判重说明/废弃原因
    const rows = wrapper.findAll('[data-test="job-row"]');
    expect(rows[0].text()).toContain('缺失标记：薪资');
    expect(rows[1].text()).toContain('判重说明：判重命中');
    expect(rows[2].text()).toContain('废弃原因：发布日期');
  });

  it('AC-23/AC-24 [REQ-07] AI 标记自动生效无修改入口仅查看（STATE-26）', async () => {
    getImportResultMock.mockResolvedValue(resultSample as unknown as ImportResultViewDto);
    listTaggingTasksMock.mockResolvedValue([
      { id: '6', type: 'AI_COLLABORATION', status: 'RUNNING', total: 5, succeeded: 1, failed: 0, diagnostic: null },
      { id: '7', type: 'ENTERPRISE_MARKING', status: 'PENDING', total: 2, succeeded: 0, failed: 0, diagnostic: null },
    ]);
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="ai-mark-note"]').text()).toContain('无修改入口，仅查看');
    // AI 标记行无修改控件（仅展示状态/进度/诊断）
    expect(wrapper.find('[data-test="tagging-section"] select').exists()).toBe(false);
    expect(wrapper.find('[data-test="tagging-section"] input').exists()).toBe(false);

    // 无 AI 标记环节时不显示该说明
    listTaggingTasksMock.mockResolvedValue([
      { id: '8', type: 'TAG_MAPPING', status: 'SUCCEEDED', total: 5, succeeded: 5, failed: 0, diagnostic: null },
    ]);
    const wrapper2 = mountView();
    await flushPromises();
    expect(wrapper2.find('[data-test="ai-mark-note"]').exists()).toBe(false);
  });

  it('原型完成步：已完成任务展示完成面板与查看入口，未完成任务不展示完成态（import.html importStep5）', async () => {
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.task.importStatus = 'COMPLETED';
      }),
    );
    listTaggingTasksMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();

    const panel = wrapper.get('[data-test="complete-panel"]').text();
    expect(panel).toContain('数据导入与分析已完成');
    expect(panel).toContain('IMP20261201000000001');
    // 完成步跳转入口（原型：查看产业看板 / 进入岗位分析 / 继续导入）
    expect(wrapper.get('[data-test="complete-dashboard-link"]').attributes('href')).toBe('/dashboard');
    expect(wrapper.get('[data-test="complete-analysis-link"]').attributes('href')).toBe('/analysis/jobs');
    expect(wrapper.get('[data-test="complete-restart-link"]').attributes('href')).toBe('/imports');

    // 未完成任务不得出现完成态（spec.md#AC-42）
    getImportResultMock.mockResolvedValue(
      resultFixture((view) => {
        view.task.importStatus = 'ANALYZING';
      }),
    );
    const running = mountView();
    await flushPromises();
    expect(running.find('[data-test="complete-panel"]').exists()).toBe(false);
  });
});
