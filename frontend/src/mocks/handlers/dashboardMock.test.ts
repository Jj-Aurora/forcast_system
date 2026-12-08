// Implements: [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [AC-15] [AC-16] [AC-17] [AC-19] [AC-22]
// 产业数据看板 Mock 端点契约测试（tasks.md T210/T211 配套）
// 来源：prototype-plan.md §6.1 DD-05（全虚构、刷新即重置）、§5 STATE-17~22 边界样例（零基期/薪资缺失/
// 缺发布时间/目标企业清单空/无匹配）、§6.2 统计口径计算为预计算 Mock 结果（INV-13/14 前端不重算，
// 比率/PP/评分为后端格式化字符串）。端点与 services/dashboardClient.ts 的 path 完全一致，经 Mock 传输往返验证。
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { enableMockApi, registerMockRoutes } from '../mockApi';
import { dashboardMockRoutes } from './dashboardMock';
import { targetEnterprises } from '../data/targetEnterprisesState';
import type { Page } from '../../types/api';
import type {
  AiCollaborationRing,
  DashboardMetrics,
  RegionComparison,
  SkillHotnessItem,
  SoftwareTrendView,
} from '../../services/dashboardClient';

// httpClient 的 API_BASE_URL 在模块加载时读取 import.meta.env；jsdom 测试环境无文档基址，
// 改用绝对基址后仍经 Mock 传输验证「Client path ↔ Mock 路由」往返契约
vi.stubEnv('VITE_API_BASE_URL', 'http://prototype.mock/api');

const { getAiCollaborationRing, getDashboardMetrics, getRegionComparison, getSkillHotness, getSoftwareTrend } =
  await import('../../services/dashboardClient');

beforeAll(() => {
  registerMockRoutes(...dashboardMockRoutes);
  enableMockApi();
});

afterAll(() => {
  vi.unstubAllEnvs();
});

describe('产业数据看板 Mock 端点 [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [AC-15] [AC-16] [AC-17] [AC-19] [AC-22]（DD-05）', () => {
  it('AC-12/AC-22/STATE-17 指标卡（GET /dashboard/metrics）：口径透传后端格式化字符串，无匹配→本期 0+暂无对比', async () => {
    const metrics: DashboardMetrics = await getDashboardMetrics();
    expect(metrics.jobDemandTotal.count).toBeGreaterThan(0);
    // INV-13/14：同比/环比 rate 为后端已格式化“XX.XX%”字符串透传
    expect(metrics.jobDemandTotal.yearOnYear.comparisonAvailable).toBe(true);
    expect(metrics.jobDemandTotal.yearOnYear.rate).toMatch(/^-?\d+\.\d{2}%$/);
    expect(metrics.aiCollaboration.ratio).toMatch(/^\d+\.\d{2}%$/);
    expect(metrics.aiCollaboration.ppToLastYear).toBe('+5.00个百分点');

    // STATE-19：筛选无匹配 → 本期 0、零基期“暂无对比”（不伪 0%）
    const empty = await getDashboardMetrics({ jobNames: ['不存在岗位'] });
    expect(empty.jobDemandTotal.count).toBe(0);
    expect(empty.jobDemandTotal.yearOnYear.comparisonAvailable).toBe(false);
    expect(empty.jobDemandTotal.yearOnYear.rate).toBeNull();
  });

  it('AC-16/AC-22 软件岗位趋势（GET /dashboard/software-trend）：months=3|12、零基期“暂无对比”且趋势仍展示、STATE-22 缺发布时间计数', async () => {
    const trend12: SoftwareTrendView = await getSoftwareTrend(12);
    expect(trend12.monthly).toHaveLength(12);
    expect(trend12.missingPublishTimeCount).toBe(2);
    // STATE-22：缺发布时间记录数>0（不进入趋势，进入其他统计并标记缺失）
    expect(trend12.missingPublishTimeCount).toBeGreaterThan(0);
    // STATE-18：2026-01 环比基期为 0 →「暂无对比」（rate null），历史趋势仍展示
    expect(trend12.monthly[0].month).toBe('2026-01');
    expect(trend12.monthly[0].monthOnMonth.comparisonAvailable).toBe(false);
    expect(trend12.monthly[0].monthOnMonth.rate).toBeNull();
    expect(trend12.monthly[0].softwareCount).toBeGreaterThan(0);
    // STATE-18：DATA_AI 分类同比基期为 0 →「暂无对比」，分类总量照常展示
    const dataAi = trend12.categoryTotals.find((row) => row.category === 'DATA_AI');
    expect(dataAi?.count).toBeGreaterThan(0);
    expect(dataAi?.yearOnYear.comparisonAvailable).toBe(false);

    const trend3 = await getSoftwareTrend(3);
    expect(trend3.monthly.map((row) => row.month)).toEqual(['2026-10', '2026-11', '2026-12']);
  });

  it('AC-17/STATE-21 技能热度（GET /dashboard/skill-hotness）：page/size 分页；无薪资技能标记可比性较弱', async () => {
    const page1: Page<SkillHotnessItem> = await getSkillHotness(undefined, 1, 5);
    expect(page1.items).toHaveLength(5);
    expect(page1.total).toBe(11);
    expect(page1.page).toBe(1);
    const page2 = await getSkillHotness(undefined, 2, 5);
    expect(page2.items).toHaveLength(5);
    expect(page2.items[0].tagId).not.toBe(page1.items[0].tagId);

    const all = await getSkillHotness(undefined, 1, 20);
    const weak = all.items.find((item) => item.tagId === '9011');
    // STATE-21：无可用薪资不以默认值冒充，评分口径不同、可比性较弱
    expect(weak?.salaryFactorAvailable).toBe(false);
    expect(weak?.comparabilityWeak).toBe(true);
    expect(weak?.salaryPremiumScore).toBeNull();
  });

  it('AC-15/STATE-20 目标企业覆盖率（GET /dashboard/metrics）：随共享清单状态联动，清单空→「暂无覆盖率」', async () => {
    const metrics = await getDashboardMetrics();
    expect(metrics.enterprises.targetCoverageAvailable).toBe(true);
    expect(metrics.enterprises.targetCoverageRate).toMatch(/^\d+\.\d{2}%$/);

    const saved = [...targetEnterprises];
    targetEnterprises.length = 0;
    try {
      const empty = await getDashboardMetrics();
      expect(empty.enterprises.targetCoverageAvailable).toBe(false);
      expect(empty.enterprises.targetCoverageRate).toBeNull();
    } finally {
      targetEnterprises.push(...saved);
    }
  });

  it('AC-18/AC-19 区域对比与环形图（GET /dashboard/regions、/dashboard/ai-collaboration-structure）：极差为差值；筛选无匹配→无数据不伪 0%', async () => {
    const regions: RegionComparison = await getRegionComparison();
    expect(regions.cities.length).toBeGreaterThan(0);
    // 区域极差=最大值-最小值（数值差，不展示倍数）
    const counts = regions.cities.map((city) => city.count);
    expect(regions.regionExtremum).toBe(Math.max(...counts) - Math.min(...counts));

    const ring: AiCollaborationRing = await getAiCollaborationRing();
    expect(ring.collaborativeCount + ring.nonCollaborativeCount).toBeGreaterThan(0);
    expect(ring.ratio).toMatch(/^\d+\.\d{2}%$/);

    // STATE-19：筛选无匹配 → 空/无数据，不伪造 0%
    const emptyRing = await getAiCollaborationRing({ jobNames: ['不存在岗位'] });
    expect(emptyRing.collaborativeCount).toBe(0);
    expect(emptyRing.nonCollaborativeCount).toBe(0);
    expect(emptyRing.ratio).toBeNull();

    const emptyRegions = await getRegionComparison({ jobNames: ['不存在岗位'] });
    expect(emptyRegions.cities).toEqual([]);
    expect(emptyRegions.regionExtremum).toBeNull();
  });
});
