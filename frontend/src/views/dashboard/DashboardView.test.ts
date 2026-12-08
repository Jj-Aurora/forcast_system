// Implements: [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [REQ-15] [REQ-27] [AC-12] [AC-17] [AC-19] [AC-22] 产业数据看板页组件测试（tasks.md T307，测试先行）
// 来源：spec.md#REQ-10~15（四指标卡与六板块口径）、spec.md#AC-12/13/14/15/16/17/18/19/20/22、
// spec.md#REQ-17/INV-13/INV-14（零基期“暂无对比”、PP 为后端格式化字符串透传、两 AI 协同指标分母隔离，前端不重算）、
// spec.md#REQ-27/AC-35（课程覆盖与缺口、数据不足明确提示）、plan.md#3.1（统一筛选、每个异步区块独立 loading/error/empty）、
// plan.md#3.5 附注（无数据/不可计算/远程失败三态显式可区分，禁伪 0%）。
// 组件测试 mock Client 层（dashboardClient/analysisClient），
// 空态/不可计算分支真实断言（tasks.md T308 完成判据）。契约唯一事实来源：contracts/*.sample.json。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, RouterLinkStub, type VueWrapper } from '@vue/test-utils';
import metricsSampleJson from '../../../../contracts/dashboard-metrics.sample.json';
import trendSampleJson from '../../../../contracts/software-trend-view.sample.json';
import hotnessSampleJson from '../../../../contracts/skill-hotness-item.sample.json';
import regionSampleJson from '../../../../contracts/region-comparison.sample.json';
import ringSampleJson from '../../../../contracts/ai-collaboration-ring.sample.json';
import jobDemandSampleJson from '../../../../contracts/job-demand-view.sample.json';
import courseMatchingSampleJson from '../../../../contracts/course-matching-view.sample.json';
import type { AnalysisFilter } from '../../types/api';
import { ApiError } from '../../types/api';
import type { JobDemandView, CourseMatchingView } from '../../services/analysisClient';
import type {
  AiCollaborationRing,
  DashboardMetrics,
  RegionComparison,
  SkillHotnessItem,
  SoftwareTrendView,
} from '../../services/dashboardClient';
import type { Page } from '../../types/api';
import {
  getAiCollaborationRing,
  getDashboardMetrics,
  getRegionComparison,
  getSkillHotness,
  getSoftwareTrend,
} from '../../services/dashboardClient';
import { getCourseMatching, getJobDemand } from '../../services/analysisClient';
import DashboardView from './DashboardView.vue';

vi.mock('../../services/dashboardClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/dashboardClient')>();
  return {
    ...actual,
    getDashboardMetrics: vi.fn(),
    getSoftwareTrend: vi.fn(),
    getSkillHotness: vi.fn(),
    getRegionComparison: vi.fn(),
    getAiCollaborationRing: vi.fn(),
  };
});

vi.mock('../../services/analysisClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/analysisClient')>();
  return {
    ...actual,
    getJobDemand: vi.fn(),
    getCourseMatching: vi.fn(),
  };
});

const getDashboardMetricsMock = vi.mocked(getDashboardMetrics);
const getSoftwareTrendMock = vi.mocked(getSoftwareTrend);
const getSkillHotnessMock = vi.mocked(getSkillHotness);
const getRegionComparisonMock = vi.mocked(getRegionComparison);
const getAiCollaborationRingMock = vi.mocked(getAiCollaborationRing);
const getJobDemandMock = vi.mocked(getJobDemand);
const getCourseMatchingMock = vi.mocked(getCourseMatching);

const metricsSample = metricsSampleJson as unknown as DashboardMetrics;
const trendSample = trendSampleJson as unknown as SoftwareTrendView;
const hotnessSample = hotnessSampleJson as unknown as SkillHotnessItem;
const regionSample = regionSampleJson as unknown as RegionComparison;
const ringSample = ringSampleJson as unknown as AiCollaborationRing;
const jobDemandSample = jobDemandSampleJson as unknown as JobDemandView;
const courseMatchingSample = courseMatchingSampleJson as unknown as CourseMatchingView;

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function metricsFixture(mutate?: (view: DashboardMetrics) => void): DashboardMetrics {
  const view = clone(metricsSample);
  mutate?.(view);
  return view;
}

function trendFixture(mutate?: (view: SoftwareTrendView) => void): SoftwareTrendView {
  const view = clone(trendSample);
  mutate?.(view);
  return view;
}

function hotnessPageFixture(items: SkillHotnessItem[], total = items.length): Page<SkillHotnessItem> {
  return { items, page: 1, size: 10, total };
}

function regionFixture(mutate?: (view: RegionComparison) => void): RegionComparison {
  const view = clone(regionSample);
  mutate?.(view);
  return view;
}

function jobDemandFixture(mutate?: (view: JobDemandView) => void): JobDemandView {
  const view = clone(jobDemandSample);
  mutate?.(view);
  return view;
}

function courseFixture(mutate?: (view: CourseMatchingView) => void): CourseMatchingView {
  const view = clone(courseMatchingSample);
  mutate?.(view);
  return view;
}

function serviceUnavailable(message: string): ApiError {
  return new ApiError(
    { code: 'SERVICE_UNAVAILABLE', message, requestId: 'req-503', service: 'data-service' },
    503,
    'SERVICE_UNAVAILABLE',
  );
}

/** 默认数据（契约样例）：四指标卡与六板块均有数据，个别用例再覆写为空/不可计算/失败 */
function mockDefaultData(): void {
  getDashboardMetricsMock.mockResolvedValue(metricsFixture());
  getSoftwareTrendMock.mockResolvedValue(trendFixture());
  getSkillHotnessMock.mockResolvedValue(hotnessPageFixture([clone(hotnessSample)]));
  getRegionComparisonMock.mockResolvedValue(regionFixture());
  getAiCollaborationRingMock.mockResolvedValue(clone(ringSample));
  getJobDemandMock.mockResolvedValue(jobDemandFixture());
  getCourseMatchingMock.mockResolvedValue(courseFixture());
}

function mountView(): VueWrapper {
  return mount(DashboardView, { global: { stubs: { 'router-link': RouterLinkStub } } });
}

describe('产业数据看板 [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [REQ-15] [AC-12] [AC-17] [AC-19] [AC-22]（tasks.md T307/T308）', () => {
  beforeEach(() => {
    getDashboardMetricsMock.mockReset();
    getSoftwareTrendMock.mockReset();
    getSkillHotnessMock.mockReset();
    getRegionComparisonMock.mockReset();
    getAiCollaborationRingMock.mockReset();
    getJobDemandMock.mockReset();
    getCourseMatchingMock.mockReset();
    mockDefaultData();
  });

  it('统一筛选：时间/企业/区域/岗位/技能条件变化后四指标卡与六板块按同一 AnalysisFilter 重新查询（spec.md#SCN-03 选择筛选范围）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="filter-from"]').setValue('2026-01-01');
    await wrapper.get('[data-test="filter-to"]').setValue('2026-06-30');
    await wrapper.get('[data-test="filter-enterprises"]').setValue('示例科技有限公司,示例数据有限公司');
    await wrapper.get('[data-test="filter-cities"]').setValue('上海');
    await wrapper.get('[data-test="filter-jobs"]').setValue('Java开发');
    await wrapper.get('[data-test="filter-tags"]').setValue('9001');
    await wrapper.get('[data-test="filter-apply"]').trigger('click');
    await flushPromises();

    const filter: AnalysisFilter = {
      from: '2026-01-01',
      to: '2026-06-30',
      enterpriseNames: ['示例科技有限公司', '示例数据有限公司'],
      cities: ['上海'],
      jobNames: ['Java开发'],
      standardTagIds: ['9001'],
    };
    expect(getDashboardMetricsMock).toHaveBeenLastCalledWith(filter);
    expect(getSoftwareTrendMock).toHaveBeenLastCalledWith(12, filter);
    expect(getSkillHotnessMock).toHaveBeenLastCalledWith(filter, 1, 10);
    expect(getRegionComparisonMock).toHaveBeenLastCalledWith(filter);
    expect(getAiCollaborationRingMock).toHaveBeenLastCalledWith(filter);
    expect(getJobDemandMock).toHaveBeenLastCalledWith(filter, 1, 10);
    expect(getCourseMatchingMock).toHaveBeenLastCalledWith(filter);

    await wrapper.get('[data-test="filter-cities"]').setValue('北京');
    await wrapper.get('[data-test="filter-apply"]').trigger('click');
    await flushPromises();

    const changed: AnalysisFilter = { ...filter, cities: ['北京'] };
    expect(getDashboardMetricsMock).toHaveBeenLastCalledWith(changed);
    expect(getSoftwareTrendMock).toHaveBeenLastCalledWith(12, changed);
    expect(getSkillHotnessMock).toHaveBeenLastCalledWith(changed, 1, 10);
    expect(getRegionComparisonMock).toHaveBeenLastCalledWith(changed);
    expect(getAiCollaborationRingMock).toHaveBeenLastCalledWith(changed);
    expect(getJobDemandMock).toHaveBeenLastCalledWith(changed, 1, 10);
    expect(getCourseMatchingMock).toHaveBeenLastCalledWith(changed);
  });

  it('AC-12 岗位需求总量卡：展示本期数量、同比和环比，rate 为后端格式化字符串透传（INV-13/14 前端不重算）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="card-job-demand"]').text();
    expect(card).toContain('岗位需求总量');
    expect(card).toContain('本期数量：128');
    expect(card).toContain('同比：28.00%');
    expect(card).toContain('环比：16.36%');
  });

  it('AC-22/AC-12 零基期：同比/环比展示本期数量和“暂无对比”，不计算增长率不伪 0%（spec.md#REQ-17/INV-13）', async () => {
    getDashboardMetricsMock.mockResolvedValue(
      metricsFixture((view) => {
        view.jobDemandTotal = {
          count: 5,
          yearOnYear: { current: '5', baseline: '0', rate: null, comparisonAvailable: false },
          monthOnMonth: { current: '5', baseline: '0', rate: null, comparisonAvailable: false },
        };
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="card-job-demand"]').text();
    expect(card).toContain('本期数量：5');
    expect(card).toContain('同比：暂无对比');
    expect(card).toContain('环比：暂无对比');
    expect(card).not.toContain('0%');
  });

  it('AC-13 技能标签热度卡：去重标签数、对应期间新增数、课程未覆盖标签数和按月数量柱状图', async () => {
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="card-skill-tags"]').text();
    expect(card).toContain('技能标签热度');
    expect(card).toContain('去重标签数：42');
    expect(card).toContain('新增标签数：6');
    expect(card).toContain('课程未覆盖标签数：3');
    // 按月数量柱状图（图表渲染 mock，容器真实渲染）
    expect(wrapper.find('[data-test="card-skill-tags"] [data-test="chart-host"]').exists()).toBe(true);
  });

  it('AC-14 AI 协同岗位占比卡：以全部岗位为分母展示占比、进度和 PP 差值“+X.XX个百分点”透传（INV-13/14 不重算）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="card-ai-collaboration"]').text();
    expect(card).toContain('AI 协同岗位占比');
    // 分母=当期全部岗位需求总量（spec.md 术语表“AI 协同岗位占比（指标卡）”）
    expect(card).toContain('AI 协同岗位：26 / 128');
    expect(card).toContain('AI 协同岗位占比：20.31%');
    // PP 为后端格式化字符串“+X.XX个百分点”透传，不得换算为百分比
    expect(card).toContain('PP 差值：+5.00个百分点');
    expect(card).not.toContain('5.00%');
    // 进度（AC-14 展示进度）
    expect(wrapper.find('[data-test="card-ai-collaboration"] [data-test="ai-progress"]').exists()).toBe(true);
  });

  it('AC-22/AC-14 零基期：PP 差值展示“暂无对比”，不给增长率（spec.md#REQ-17/AC-22）', async () => {
    getDashboardMetricsMock.mockResolvedValue(
      metricsFixture((view) => {
        view.aiCollaboration = {
          numerator: 26,
          denominator: 128,
          ratio: '20.31%',
          ppToLastYear: null,
          comparisonAvailable: false,
        };
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="card-ai-collaboration"]').text();
    expect(card).toContain('PP 差值：暂无对比');
    expect(card).toContain('AI 协同岗位占比：20.31%');
  });

  it('AC-15 数据覆盖企业卡：去重企业数、季度新增数、覆盖城市数和目标企业覆盖率；目标企业清单为空显示“暂无覆盖率”', async () => {
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="card-enterprises"]').text();
    expect(card).toContain('数据覆盖企业');
    expect(card).toContain('去重企业数：37');
    expect(card).toContain('季度新增数：9');
    expect(card).toContain('覆盖城市数：4');
    expect(card).toContain('目标企业覆盖率：80.00%');

    getDashboardMetricsMock.mockResolvedValue(
      metricsFixture((view) => {
        view.enterprises = {
          distinctCount: 0,
          quarterlyNewCount: 0,
          cityCount: 0,
          targetCoverageRate: null,
          targetCoverageAvailable: false,
        };
      }),
    );
    const emptyWrapper = mountView();
    await flushPromises();

    const emptyCard = emptyWrapper.get('[data-test="card-enterprises"]').text();
    expect(emptyCard).toContain('目标企业覆盖率：暂无覆盖率');
    expect(emptyCard).not.toContain('0%');
  });

  it('AC-16 软件岗位趋势板块：逐月新增有效职位与月环比、分类总量与同比、缺失发布时间显式标记；近 3/12 个月切换重新查询', async () => {
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="trend-section"]').text();
    expect(section).toContain('软件岗位趋势');
    expect(section).toContain('2026-10 新增有效职位：12');
    expect(section).toContain('环比：33.33%');
    // 分类总量及同比（三类：软件研发/数据与 AI/测试运维，spec.md 术语表）
    expect(section).toContain('软件研发 总量：20 同比：25.00%');
    expect(section).toContain('数据与 AI 总量：10');
    expect(section).toContain('测试运维 总量：6');
    // 缺失发布时间记录不进入趋势但显式标记缺失（AC-16）
    expect(section).toContain('缺失发布时间记录数：2');
    expect(wrapper.find('[data-test="trend-section"] [data-test="chart-host"]').exists()).toBe(true);

    await wrapper.get('[data-test="trend-months-3"]').trigger('click');
    await flushPromises();
    expect(getSoftwareTrendMock).toHaveBeenLastCalledWith(3, undefined);
    await wrapper.get('[data-test="trend-months-12"]').trigger('click');
    await flushPromises();
    expect(getSoftwareTrendMock).toHaveBeenLastCalledWith(12, undefined);
  });

  it('AC-16/AC-22 趋势月环比零基期“暂无对比”，历史趋势仍展示（spec.md#AC-22）', async () => {
    getSoftwareTrendMock.mockResolvedValue(
      trendFixture((view) => {
        view.monthly = [
          {
            month: '2026-10',
            softwareCount: 12,
            otherCount: 3,
            softwareRatio: '80.00%',
            monthOnMonth: { current: '12', baseline: '0', rate: null, comparisonAvailable: false },
          },
        ];
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="trend-section"]').text();
    expect(section).toContain('环比：暂无对比');
    expect(section).toContain('新增有效职位：12');
  });

  it('AC-17 技能热度排行榜：各因子得分与综合得分为后端格式化字符串透传；无薪资技能标记“评分口径不同、可比性较弱”', async () => {
    const weak: SkillHotnessItem = {
      tagId: '9002',
      tagName: 'MySQL',
      frequencyScore: '60.00',
      salaryPremiumScore: null,
      growthScore: '30.00',
      score: '48.57',
      salaryFactorAvailable: false,
      comparabilityWeak: true,
    };
    getSkillHotnessMock.mockResolvedValue(hotnessPageFixture([clone(hotnessSample), weak], 25));
    const wrapper = mountView();
    await flushPromises();

    const rows = wrapper.findAll('[data-test="hotness-row"]');
    expect(rows).toHaveLength(2);
    const strong = rows[0].text();
    expect(strong).toContain('大模型应用开发');
    expect(strong).toContain('综合得分：100.00');
    expect(strong).toContain('频次得分：100.00');
    expect(strong).toContain('薪资溢价得分：100.00');
    expect(strong).toContain('需求同比增速得分：100.00');

    const weakRow = rows[1].text();
    expect(weakRow).toContain('MySQL');
    expect(weakRow).toContain('综合得分：48.57');
    // 无可用薪资：不以默认值冒充真实薪资，标记评分口径不同、可比性较弱（AC-17）
    expect(weakRow).toContain('薪资溢价得分：无可用薪资');
    expect(weakRow).toContain('评分口径不同、可比性较弱');

    await wrapper.get('[data-test="hotness-next"]').trigger('click');
    await flushPromises();
    expect(getSkillHotnessMock).toHaveBeenLastCalledWith(undefined, 2, 10);
  });

  it('AC-18 区域对比板块：城市岗位数与本地标签、区域极差=最大值-最小值，不展示倍数（spec.md#REQ-13/AC-18）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="region-section"]').text();
    expect(section).toContain('区域对比');
    expect(section).toContain('上海 岗位数：4');
    expect(section).toContain('本地');
    expect(section).toContain('苏州 岗位数：3');
    // 区域极差为数值差（3=4-1），严禁展示倍数
    expect(section).toContain('区域极差：3');
    expect(section).not.toContain('倍');
  });

  it('AC-18/REQ-13 学校所在城市未配置：明确提示，不按个人账户猜测本地城市', async () => {
    getRegionComparisonMock.mockResolvedValue(
      regionFixture((view) => {
        view.schoolCityConfigured = false;
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="region-section"]').text();
    expect(section).toContain('学校所在城市未配置');
  });

  it('AC-19 软件岗位 AI 协同环形图：分母为三类并集全部软件相关岗位需求，与指标卡分母隔离', async () => {
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="ring-section"]').text();
    expect(section).toContain('软件岗位 AI 协同占比');
    expect(section).toContain('软件岗位 AI 协同占比：40.00%');
    expect(section).toContain('AI 协同软件岗位：20');
    expect(section).toContain('非协同软件岗位：30');
    // 分母仅为软件相关岗位需求，不与指标卡（全部岗位）口径混用（INV-14）
    expect(section).toContain('分母：全部软件相关岗位需求');
    expect(wrapper.find('[data-test="ring-section"] [data-test="chart-host"]').exists()).toBe(true);
  });

  it('AC-19/REQ-14 环形图无软件相关岗位：显示“无匹配数据”空态，不计算占比不伪 0%', async () => {
    getAiCollaborationRingMock.mockResolvedValue({ collaborativeCount: 0, nonCollaborativeCount: 0, ratio: null });
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="ring-section"]').text();
    expect(section).toContain('无匹配数据');
    expect(section).not.toContain('0%');
    expect(section).not.toContain('40.00%');
  });

  it('AC-20/AC-22 岗位需求明细：按岗位数量与同比展示，零基期“暂无对比”；不出现紧缺指数或紧缺状态', async () => {
    const zeroBaseline = jobDemandFixture((view) => {
      view.jobs = [
        { name: '测试工程师', count: 1, total: 1, latest: null, yearOnYear: { current: '1', baseline: '0', rate: null, comparisonAvailable: false } },
      ];
      view.totalCount = 25;
    });
    getJobDemandMock
      .mockResolvedValueOnce(jobDemandFixture((view) => { view.totalCount = 25; }))
      .mockResolvedValue(zeroBaseline);
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="jobs-section"]').text();
    expect(section).toContain('岗位需求明细');
    expect(section).toContain('Java开发');
    expect(section).toContain('需求数量：3');
    expect(section).toContain('同比：50.00%');
    // 不进行同义合并/别名归并之外的加工：不出现紧缺指数或紧缺状态（AC-20）
    expect(section).not.toContain('紧缺');

    await wrapper.get('[data-test="jobs-next"]').trigger('click');
    await flushPromises();
    expect(getJobDemandMock).toHaveBeenLastCalledWith(undefined, 2, 10);
    const page2 = wrapper.get('[data-test="jobs-section"]').text();
    expect(page2).toContain('同比：暂无对比');
  });

  it('六板块渲染 [REQ-11~15] [REQ-27]：趋势/热度/区域/环形图/明细/课程覆盖与缺口独立成板', async () => {
    const wrapper = mountView();
    await flushPromises();

    const text = wrapper.text();
    expect(text).toContain('软件岗位趋势');
    expect(text).toContain('技能热度排行榜');
    expect(text).toContain('区域对比');
    expect(text).toContain('软件岗位 AI 协同占比');
    expect(text).toContain('岗位需求明细');
    expect(text).toContain('课程覆盖与缺口');
  });

  it('REQ-27/AC-35 课程覆盖与缺口板块：按相同标准技能标签展示覆盖与缺口；数据不足明确提示无法形成完整匹配结论', async () => {
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="course-section"]').text();
    expect(section).toContain('课程覆盖与缺口');
    expect(section).toContain('课程已覆盖技能标签');
    expect(section).toContain('MySQL');
    expect(section).toContain('课程缺口技能标签');
    expect(section).toContain('Kubernetes');
    expect(section).toContain('数据充分性：充分');

    getCourseMatchingMock.mockResolvedValue(
      courseFixture((view) => {
        view.dataSufficient = false;
        view.dataSufficiencyNote = '有效岗位样本不足';
      }),
    );
    const weakWrapper = mountView();
    await flushPromises();

    const weakSection = weakWrapper.get('[data-test="course-section"]').text();
    // 数据不足时明确提示无法形成完整匹配结论，不得伪造覆盖/缺口结论（REQ-27 异常场景）
    expect(weakSection).toContain('数据不足，无法形成完整匹配结论');
    expect(weakSection).toContain('有效岗位样本不足');
    expect(weakSection).toContain('数据充分性：不足');
  });

  it('三态区分 [plan.md#3.5 附注]：不可计算（ratio=null）≠ 无数据（空清单）≠ 远程失败（503），禁伪 0%', async () => {
    getDashboardMetricsMock.mockResolvedValue(
      metricsFixture((view) => {
        view.aiCollaboration = { numerator: 0, denominator: 0, ratio: null, ppToLastYear: null, comparisonAvailable: false };
      }),
    );
    getSkillHotnessMock.mockResolvedValue({ items: [], page: 1, size: 10, total: 0 });
    getRegionComparisonMock.mockRejectedValue(serviceUnavailable('指标计算依赖暂不可用'));
    const wrapper = mountView();
    await flushPromises();

    // 不可计算：ratio=null 明确显示“不可计算”，不得伪 0%
    const aiCard = wrapper.get('[data-test="card-ai-collaboration"]').text();
    expect(aiCard).toContain('不可计算');
    expect(aiCard).not.toContain('0%');
    // 无数据：空清单显式空态
    const hotnessSection = wrapper.get('[data-test="hotness-section"]').text();
    expect(hotnessSection).toContain('无匹配数据');
    // 远程失败：503 显式错误，不并入空态、不伪装空结果
    const regionSection = wrapper.get('[data-test="region-section"]').text();
    expect(regionSection).toContain('指标计算依赖暂不可用');
    expect(regionSection).not.toContain('无匹配数据');
    // 三态文本互不混同
    expect(aiCard).not.toContain('无匹配数据');
    expect(aiCard).not.toContain('指标计算依赖暂不可用');
    expect(hotnessSection).not.toContain('不可计算');
  });

  it('独立 loading/error（plan.md#3.1）：单板块加载中/远程失败不影响其他板块展示，失败显式不吞错', async () => {
    let resolveTrend!: (value: SoftwareTrendView) => void;
    getSoftwareTrendMock.mockReturnValue(new Promise<SoftwareTrendView>((resolve) => { resolveTrend = resolve; }));
    getJobDemandMock.mockRejectedValue(serviceUnavailable('岗位明细服务暂不可用'));
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="trend-section"]').text()).toContain('加载中');
    // 其他板块不受影响
    expect(wrapper.get('[data-test="card-job-demand"]').text()).toContain('本期数量：128');

    resolveTrend(trendFixture());
    await flushPromises();
    expect(wrapper.get('[data-test="trend-section"]').text()).not.toContain('加载中');
    expect(wrapper.get('[data-test="trend-section"]').text()).toContain('新增有效职位：12');
    // 远程失败显式暴露（禁吞错）
    expect(wrapper.get('[data-test="jobs-section"]').text()).toContain('岗位明细服务暂不可用');
  });

  it('空态不伪造数据：趋势/区域/明细/覆盖缺口无数据显示“无匹配数据”空态，区域极差不伪 0', async () => {
    getSoftwareTrendMock.mockResolvedValue(trendFixture((view) => { view.monthly = []; view.categoryTotals = []; }));
    getRegionComparisonMock.mockResolvedValue(
      regionFixture((view) => {
        view.cities = [];
        view.regionExtremum = null;
      }),
    );
    getJobDemandMock.mockResolvedValue(jobDemandFixture((view) => { view.jobs = []; view.totalCount = 0; }));
    getCourseMatchingMock.mockResolvedValue(courseFixture((view) => { view.coveredTags = []; view.gapTags = []; }));
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="trend-section"]').text()).toContain('无匹配数据');
    expect(wrapper.get('[data-test="jobs-section"]').text()).toContain('无匹配数据');
    expect(wrapper.get('[data-test="course-section"]').text()).toContain('无匹配数据');
    // 空城市 regionExtremum=null：不展示伪 0 极差（REQ-13/plan.md#3.5 附注）
    const regionSection = wrapper.get('[data-test="region-section"]').text();
    expect(regionSection).toContain('无匹配数据');
    expect(regionSection).not.toContain('区域极差');
    expect(regionSection).not.toContain('0');
  });

  it('课程覆盖与缺口钻取入口 [REQ-27] [NAV-06]：提供「查看完整课程匹配分析」进入课程匹配分析（SCR-12）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const drill = wrapper.get('[data-test="course-drill"]').findComponent(RouterLinkStub);
    expect(drill.text()).toBe('查看完整课程匹配分析');
    expect(drill.props('to')).toBe('/analysis/course-matching');
  });

  it('AC-16/STATE-22 发布时间缺失标记：缺失发布时间记录显式标记，不进入趋势（spec.md#AC-16）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const marker = wrapper.get('[data-test="trend-missing-publish"]');
    expect(marker.text()).toContain('发布时间缺失');
    expect(marker.text()).toContain('2');
    expect(marker.text()).toContain('不计入趋势');

    getSoftwareTrendMock.mockResolvedValue(trendFixture((view) => { view.missingPublishTimeCount = 0; }));
    const cleanWrapper = mountView();
    await flushPromises();
    expect(cleanWrapper.find('[data-test="trend-missing-publish"]').exists()).toBe(false);
  });

  it('状态消息通告 [PD-04]：加载态 role="status"、错误 role="alert"（辅助技术可感知）', async () => {
    let resolveTrend!: (value: SoftwareTrendView) => void;
    getSoftwareTrendMock.mockReturnValue(new Promise<SoftwareTrendView>((resolve) => { resolveTrend = resolve; }));
    getJobDemandMock.mockRejectedValue(serviceUnavailable('岗位明细服务暂不可用'));
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="trend-section"] [role="status"]').text()).toBe('加载中');
    expect(wrapper.get('[data-test="jobs-error"]').attributes('role')).toBe('alert');

    resolveTrend(trendFixture());
    await flushPromises();
  });
});
