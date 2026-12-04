// Implements: [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [AC-12] [AC-17] 看板 Client 测试（tasks.md T210）
// 来源：spec.md#REQ-10~14、spec.md#AC-12/AC-14/AC-15/AC-17/AC-19/AC-22、plan.md#3.3 /dashboard/**、plan.md#3.5 附注。
// INV-13/14：前端不重算指标，只消费数据服务已计算指标；PP“X.XX个百分点”、百分数“XX.XX%”为后端已格式化字符串透传。
// 契约唯一事实来源：contracts/dashboard-metrics.sample.json、software-trend-view.sample.json、skill-hotness-item.sample.json、
// region-comparison.sample.json、ai-collaboration-ring.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import metricsSample from '../../../contracts/dashboard-metrics.sample.json';
import trendSample from '../../../contracts/software-trend-view.sample.json';
import hotnessSample from '../../../contracts/skill-hotness-item.sample.json';
import regionSample from '../../../contracts/region-comparison.sample.json';
import ringSample from '../../../contracts/ai-collaboration-ring.sample.json';
import type { ComparisonValue, RatioValue } from '../types/api';
import { ApiError } from '../types/api';
import {
  aiCollaborationRatio,
  getAiCollaborationRing,
  getDashboardMetrics,
  getRegionComparison,
  getSkillHotness,
  getSoftwareTrend,
  targetCoverage,
  toComparisonDisplay,
  toRatioDisplay,
  toRingDisplay,
  type AiCollaborationRing,
  type DashboardMetrics,
  type RegionComparison,
  type SkillHotnessItem,
  type SoftwareTrendView,
} from './dashboardClient';

function fakeResponse(options: { status: number; jsonBody?: unknown }): Response {
  return {
    status: options.status,
    headers: { get: (): string | null => null },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      throw new SyntaxError('Unexpected end of JSON input');
    },
  } as unknown as Response;
}

async function captureError(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw new Error(`期望上抛 ApiError，实际为 ${String(error)}`);
  }
  throw new Error('期望上抛 ApiError，但调用成功返回');
}

const fetchMock = vi.fn();

describe('看板数据获取 [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14]（plan.md#3.3 /dashboard/**）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-12 四指标卡：GET /api/dashboard/metrics（AnalysisFilter → 查询参数），PP/百分数后端格式化字符串透传', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: metricsSample }));

    const metrics = await getDashboardMetrics({
      from: '2026-01-01',
      to: '2026-12-31',
      cities: ['上海', '苏州'],
      standardTagIds: ['9001'],
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/dashboard/metrics');
    expect(parsed.searchParams.get('from')).toBe('2026-01-01');
    expect(parsed.searchParams.get('to')).toBe('2026-12-31');
    expect(parsed.searchParams.get('cities')).toBe('上海,苏州');
    expect(parsed.searchParams.get('standardTagIds')).toBe('9001');
    // INV-13/14 前端不重算：PP“X.XX个百分点”、占比“XX.XX%”按后端已格式化字符串透传
    expect(metrics.aiCollaboration.ratio).toBe('20.31%');
    expect(metrics.aiCollaboration.ppToLastYear).toBe('+5.00个百分点');
    expect(metrics.enterprises.targetCoverageRate).toBe('80.00%');
    expect(metrics.jobDemandTotal.yearOnYear.rate).toBe('28.00%');
  });

  it('REQ-11 软件岗位趋势：GET /api/dashboard/software-trend（近 3/12 个月），环比/占比透传', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: trendSample }));

    const trend: SoftwareTrendView = await getSoftwareTrend(12, { from: '2026-01-01' });

    const [url] = fetchMock.mock.calls[0];
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/dashboard/software-trend');
    expect(parsed.searchParams.get('months')).toBe('12');
    expect(parsed.searchParams.get('from')).toBe('2026-01-01');
    expect(trend.monthly[0].softwareRatio).toBe('80.00%');
    expect(trend.monthly[1].monthOnMonth.rate).toBe('-25.00%');
    expect(trend.categoryTotals.map((item) => item.category)).toEqual(['SOFTWARE_DEV', 'DATA_AI', 'TEST_OPS']);
    // 缺少发布时间的记录不进入趋势（REQ-11），缺失数量显式透出
    expect(trend.missingPublishTimeCount).toBe(2);
  });

  it('AC-17 技能热度排行：GET /api/dashboard/skill-hotness（filter+分页），评分字符串透传', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { items: [hotnessSample], page: 1, size: 10, total: 1 } }),
    );

    const page = await getSkillHotness({ enterpriseNames: ['示例科技有限公司'] }, 1, 10);

    const [url] = fetchMock.mock.calls[0];
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/dashboard/skill-hotness');
    expect(parsed.searchParams.get('enterpriseNames')).toBe('示例科技有限公司');
    expect(parsed.searchParams.get('page')).toBe('1');
    expect(parsed.searchParams.get('size')).toBe('10');
    const item: SkillHotnessItem = page.items[0];
    // 热度评分为后端已计算字符串透传（INV-13/14 前端不重算）
    expect(item.score).toBe('100.00');
    expect(item.frequencyScore).toBe('100.00');
    // 无可用薪资数据时标记评分口径不同、可比性较弱（AC-17）
    expect(item.salaryFactorAvailable).toBe(true);
    expect(item.comparabilityWeak).toBe(false);
  });

  it('REQ-13 区域对比：GET /api/dashboard/regions（城市岗位数、本地标签、区域极差不展示倍数）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: regionSample }));

    const region: RegionComparison = await getRegionComparison({});

    expect(fetchMock.mock.calls[0][0]).toBe('/api/dashboard/regions');
    // 区域极差 = 最大值 - 最小值（REQ-13 术语表“区域极差”），数值透传不换算倍数
    expect(region.regionExtremum).toBe(3);
    expect(region.cities[0]).toEqual({ city: '上海', count: 4, local: true, yangtzeDelta: true });
    // 学校所在城市配置状态显式透出（REQ-13 未配置时明确提示）
    expect(region.schoolCityConfigured).toBe(true);
  });

  it('AC-19 AI 协同环形图：GET /api/dashboard/ai-collaboration-structure（分母仅为软件相关岗位），占比透传', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: ringSample }));

    const ring: AiCollaborationRing = await getAiCollaborationRing({ jobNames: ['Java开发工程师'] });

    const [url] = fetchMock.mock.calls[0];
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/dashboard/ai-collaboration-structure');
    expect(parsed.searchParams.get('jobNames')).toBe('Java开发工程师');
    expect(ring).toEqual({ collaborativeCount: 20, nonCollaborativeCount: 30, ratio: '40.00%' });
  });
});

describe('ComparisonValue/RatioValue 转换 [REQ-10] [REQ-17] [AC-12] [AC-22]（INV-13/14 仅格式呈现不重算）', () => {
  const comparable: ComparisonValue = { current: '128', baseline: '100', rate: '28.00%', comparisonAvailable: true };
  const zeroBaseline: ComparisonValue = { current: '5', baseline: '0', rate: null, comparisonAvailable: false };

  it('AC-12 ComparisonValue 可比：rate“XX.XX%”后端格式化字符串透传，不重算', () => {
    expect(toComparisonDisplay(comparable)).toEqual({
      state: 'COMPARABLE',
      current: '128',
      baseline: '100',
      rate: '28.00%',
    });
  });

  it('AC-22 零基期 comparisonAvailable=false → “暂无对比”展示本期值，不得伪 0%', () => {
    const display = toComparisonDisplay(zeroBaseline);
    expect(display).toEqual({ state: 'NO_COMPARISON', current: '5' });
    expect(JSON.stringify(display)).not.toContain('0.00%');
  });

  it('REQ-16 RatioValue 可算 value 透传；分母为零 available=false → “不可计算”不得伪 0%', () => {
    const calculated = toRatioDisplay({ numerator: 3, denominator: 5, value: '60.00%', available: true });
    expect(calculated).toEqual({ state: 'CALCULATED', numerator: 3, denominator: 5, value: '60.00%' });
    const notComputable = toRatioDisplay({ numerator: 0, denominator: 0, value: null, available: false });
    expect(notComputable).toEqual({ state: 'NOT_COMPUTABLE', numerator: 0, denominator: 0 });
    expect(JSON.stringify(notComputable)).not.toContain('0.00%');
  });

  it('AC-14 AI 协同占比卡：ratio“XX.XX%”透传；ratio=null → 不可计算', () => {
    expect(
      aiCollaborationRatio({
        numerator: 26,
        denominator: 128,
        ratio: '20.31%',
        ppToLastYear: '+5.00个百分点',
        comparisonAvailable: true,
      }),
    ).toEqual({ state: 'CALCULATED', numerator: 26, denominator: 128, value: '20.31%' });
    expect(
      aiCollaborationRatio({ numerator: 0, denominator: 0, ratio: null, ppToLastYear: null, comparisonAvailable: false }),
    ).toEqual({ state: 'NOT_COMPUTABLE', numerator: 0, denominator: 0 });
  });

  it('AC-15 目标企业覆盖率：清单为空 → 无数据“暂无覆盖率”，不混淆为不可计算', () => {
    expect(
      targetCoverage({ distinctCount: 37, quarterlyNewCount: 9, cityCount: 4, targetCoverageRate: '80.00%', targetCoverageAvailable: true }),
    ).toEqual({ state: 'CALCULATED', value: '80.00%' });
    const emptyList = targetCoverage({
      distinctCount: 0,
      quarterlyNewCount: 0,
      cityCount: 0,
      targetCoverageRate: null,
      targetCoverageAvailable: false,
    });
    expect(emptyList).toEqual({ state: 'NO_DATA' });
  });

  it('REQ-14 环形图无软件相关岗位 → 无数据“无匹配数据”，不计算占比', () => {
    expect(toRingDisplay({ collaborativeCount: 20, nonCollaborativeCount: 30, ratio: '40.00%' })).toEqual({
      state: 'VALUE',
      collaborativeCount: 20,
      nonCollaborativeCount: 30,
      ratio: '40.00%',
    });
    const emptyRing = toRingDisplay({ collaborativeCount: 0, nonCollaborativeCount: 0, ratio: null });
    expect(emptyRing).toEqual({ state: 'NO_DATA' });
    expect(JSON.stringify(emptyRing)).not.toContain('%');
  });
});

describe('无数据/不可计算/远程失败三态区分 [REQ-10] [REQ-17]（plan.md#3.5 附注，禁混淆、禁伪 0%）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('不可计算（ratio=null/available=false）≠ 无数据（空清单）：状态显式可区分', () => {
    const notComputable = toRatioDisplay({ numerator: 0, denominator: 0, value: null, available: false });
    const noData = targetCoverage({
      distinctCount: 0,
      quarterlyNewCount: 0,
      cityCount: 0,
      targetCoverageRate: null,
      targetCoverageAvailable: false,
    });

    expect(notComputable.state).toBe('NOT_COMPUTABLE');
    expect(noData.state).toBe('NO_DATA');
    expect(notComputable.state).not.toBe(noData.state);
  });

  it('无数据（空清单）≠ 远程失败：技能热度空页显式返回空清单，不伪造数据', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { items: [], page: 1, size: 10, total: 0 } }));

    const page = await getSkillHotness();

    expect(page.items).toEqual([]);
    expect(page.total).toBe(0);
  });

  it('远程失败 503：显式上抛 ApiError，不并入空态、不伪 0%（plan.md#3.3 软件趋势 503）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 503,
        jsonBody: {
          code: 'SERVICE_UNAVAILABLE',
          message: '指标计算依赖暂不可用',
          requestId: 'req-503',
          service: 'data-service',
        },
      }),
    );

    const error = await captureError(getDashboardMetrics());

    expect(error).toMatchObject({ code: 'SERVICE_UNAVAILABLE', status: 503, category: 'SERVICE_UNAVAILABLE' });
  });

  it('契约违背（available=true 但对比/比率值缺失）显式失败，不静默按无数据处理（plan.md#3.5 附注）', () => {
    const badComparison: ComparisonValue = { current: '10', baseline: null, rate: null, comparisonAvailable: true };
    const badRatio: RatioValue = { numerator: 1, denominator: 2, value: null, available: true };

    expect(() => toComparisonDisplay(badComparison)).toThrow(/契约违背/);
    expect(() => toRatioDisplay(badRatio)).toThrow(/契约违背/);
  });
});

describe('类型契约 [plan.md#3.7]（contracts/*.sample.json 字段形态断言，编译期）', () => {
  it('DashboardMetrics 与 contracts/dashboard-metrics.sample.json 字段形态一致', () => {
    const contractSample: DashboardMetrics = metricsSample;
    expect(typeof contractSample.jobDemandTotal.count).toBe('number');
    expect(typeof contractSample.skillTags.distinctCount).toBe('number');
  });

  it('SoftwareTrendView 与 contracts/software-trend-view.sample.json 字段形态一致', () => {
    const contractSample: SoftwareTrendView = trendSample;
    expect(typeof contractSample.missingPublishTimeCount).toBe('number');
  });

  it('SkillHotnessItem 与 contracts/skill-hotness-item.sample.json 字段形态一致（ID String 序列化）', () => {
    const contractSample: SkillHotnessItem = hotnessSample;
    expect(typeof contractSample.tagId).toBe('string');
    expect(typeof contractSample.score).toBe('string');
  });

  it('RegionComparison 与 contracts/region-comparison.sample.json 字段形态一致', () => {
    const contractSample: RegionComparison = regionSample;
    expect(typeof contractSample.regionExtremum).toBe('number');
  });

  it('AiCollaborationRing 与 contracts/ai-collaboration-ring.sample.json 字段形态一致', () => {
    const contractSample: AiCollaborationRing = ringSample;
    expect(typeof contractSample.collaborativeCount).toBe('number');
  });
});
