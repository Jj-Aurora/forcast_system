// DD-05 产业数据看板 Mock（prototype-plan.md §6.1 DD-05 / §6.2「统计口径计算：预计算的 Mock 结果」）。
// Mock 层模拟 data-service 预计算口径并输出后端已格式化字符串；INV-13/14 仅约束前端视图不得重算，本层不做前端重算。
// 边界样例（可直接观察，数据见 ../data/analysisDemoData.ts）：
// - STATE-17 默认数据充足、口径呈现（比率/PP/评分为后端格式化字符串透传）；
// - STATE-18 零基期（分类同比基期为 0 →「暂无对比」且历史趋势仍展示）；
// - STATE-19 无匹配由筛选自然触发（无匹配→空数组，不伪造）；
// - STATE-20 目标企业清单为空 → targetCoverageAvailable=false/targetCoverageRate=null（视图「暂无覆盖率」），
//   覆盖率随共享清单状态（../data/targetEnterprisesState）实时反映；
// - STATE-21 薪资缺失（salaryFactorAvailable=false + comparabilityWeak=true）；
// - STATE-22 缺发布时间（missingPublishTimeCount>0，不进入趋势、进入其他统计）。
import type { Page } from '../../types/api';
import type {
  AiCollaborationRing,
  DashboardMetrics,
  RegionComparison,
  SkillHotnessItem,
  SoftwareTrendView,
} from '../../services/dashboardClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { errorResult, jsonResult } from '../mockApi';
import { targetEnterprises } from '../data/targetEnterprisesState';
import {
  comparisonOf,
  coveredTagIdsOf,
  DEMO_CATEGORY_PRIOR_TOTALS,
  DEMO_JOB_BASELINES,
  DEMO_SKILL_TAGS,
  DEMO_TREND_MONTHS,
  formatPercent,
  matchingPostings,
  parseFilterQuery,
  parsePaging,
  SCHOOL_CITY,
  SOFTWARE_CATEGORIES,
  YANGTZE_DELTA_CITIES,
  type DemoPosting,
} from '../data/analysisDemoData';

function demandTotal(postings: DemoPosting[]): number {
  return postings.reduce((total, posting) => total + posting.demandCount, 0);
}

// —— 四指标卡（REQ-10；契约样例 contracts/dashboard-metrics.sample.json）——

function metricsHandler(req: MockRequest): MockResult {
  const matched = matchingPostings(parseFilterQuery(req.query));
  const count = demandTotal(matched);
  const jobNames = new Set(matched.map((posting) => posting.jobName));
  const priorYearTotal = [...jobNames].reduce(
    (total, name) => total + (DEMO_JOB_BASELINES[name]?.priorYearCount ?? 0),
    0,
  );
  const priorMonthTotal = [...jobNames].reduce(
    (total, name) => total + (DEMO_JOB_BASELINES[name]?.priorMonthCount ?? 0),
    0,
  );

  const tagIds = new Set(matched.flatMap((posting) => posting.standardTagIds));
  const defaultCovered = new Set(coveredTagIdsOf());

  const aiNumerator = demandTotal(matched.filter((posting) => posting.aiCollaborative));
  const enterprises = new Set(matched.map((posting) => posting.enterpriseName));
  const quarterlyEnterprises = new Set(
    matched.filter((posting) => posting.publishMonth >= '2026-10').map((posting) => posting.enterpriseName),
  );
  const cities = new Set(matched.map((posting) => posting.city));

  // STATE-20：目标企业清单为空 →「暂无覆盖率」（available=false + rate=null，禁伪 0%）
  const targetTotal = targetEnterprises.length;
  const targetCovered = targetEnterprises.filter((target) => enterprises.has(target.enterpriseName)).length;

  const metrics: DashboardMetrics = {
    jobDemandTotal: {
      count,
      // STATE-18 零基期：基期为 0 → rate=null/comparisonAvailable=false（视图「暂无对比」）
      yearOnYear: comparisonOf(count, priorYearTotal),
      monthOnMonth: comparisonOf(count, priorMonthTotal),
    },
    skillTags: {
      distinctCount: tagIds.size,
      newCount: DEMO_SKILL_TAGS.filter((tag) => tag.isNew && tagIds.has(tag.tagId)).length,
      courseUncoveredCount: [...tagIds].filter((tagId) => !defaultCovered.has(tagId)).length,
      monthly: DEMO_TREND_MONTHS.map((month) => ({
        month,
        count: new Set(
          matched.filter((posting) => posting.publishMonth === month).flatMap((posting) => posting.standardTagIds),
        ).size,
      })).filter((row) => row.count > 0),
    },
    aiCollaboration: {
      numerator: aiNumerator,
      denominator: count,
      ratio: count > 0 ? formatPercent(aiNumerator, count) : null,
      ppToLastYear: count > 0 ? '+5.00个百分点' : null,
      comparisonAvailable: count > 0,
    },
    enterprises: {
      distinctCount: enterprises.size,
      quarterlyNewCount: quarterlyEnterprises.size,
      cityCount: cities.size,
      targetCoverageRate: targetTotal > 0 ? formatPercent(targetCovered, targetTotal) : null,
      targetCoverageAvailable: targetTotal > 0,
    },
  };
  return jsonResult(metrics);
}

// —— 软件岗位趋势（REQ-11/AC-16；契约样例 contracts/software-trend-view.sample.json）——

function softwareTrendHandler(req: MockRequest): MockResult {
  const monthsParam = req.query.get('months');
  if (monthsParam !== '3' && monthsParam !== '12') {
    return errorResult(400, 'INVALID_ARGUMENT', 'months 仅支持 3 或 12');
  }
  const matched = matchingPostings(parseFilterQuery(req.query));
  const missingPublishTimeCount = matched.filter((posting) => posting.publishMonth === '').length;

  const softwareByMonth = new Map<string, number>();
  for (const month of DEMO_TREND_MONTHS) {
    softwareByMonth.set(
      month,
      demandTotal(matched.filter((post) => post.publishMonth === month && SOFTWARE_CATEGORIES.includes(post.category))),
    );
  }
  const windowMonths = DEMO_TREND_MONTHS.slice(-Number(monthsParam));
  const view: SoftwareTrendView = {
    // STATE-19：无匹配记录 → 空数组（视图「无匹配数据」），不伪造 0 值趋势
    monthly:
      matched.length === 0
        ? []
        : windowMonths.map((month) => {
            const monthRows = matched.filter((posting) => posting.publishMonth === month);
            const softwareCount = demandTotal(monthRows.filter((post) => SOFTWARE_CATEGORIES.includes(post.category)));
            const otherCount = demandTotal(monthRows.filter((post) => !SOFTWARE_CATEGORIES.includes(post.category)));
            const monthIndex = DEMO_TREND_MONTHS.indexOf(month);
            const previousSoftware = monthIndex > 0 ? (softwareByMonth.get(DEMO_TREND_MONTHS[monthIndex - 1]) ?? 0) : 0;
            return {
              month,
              softwareCount,
              otherCount,
              softwareRatio: softwareCount + otherCount > 0 ? formatPercent(softwareCount, softwareCount + otherCount) : '0.00%',
              // STATE-18 零基期：如 2026-01 环比基期为 0 →「暂无对比」，趋势仍展示
              monthOnMonth: comparisonOf(softwareCount, previousSoftware),
            };
          }),
    categoryTotals: SOFTWARE_CATEGORIES.map((category) => ({
      category,
      count: demandTotal(matched.filter((post) => post.category === category)),
      // STATE-18 零基期：DATA_AI 去年基期为 0 →「暂无对比」，分类总量照常展示
      yearOnYear: comparisonOf(demandTotal(matched.filter((post) => post.category === category)), DEMO_CATEGORY_PRIOR_TOTALS[category] ?? 0),
    })).filter((row) => row.count > 0),
    missingPublishTimeCount,
  };
  return jsonResult(view);
}

// —— 技能标签热度排行（REQ-12/AC-17；契约样例 contracts/skill-hotness-item.sample.json）——

function skillHotnessHandler(req: MockRequest): MockResult {
  const paging = parsePaging(req.query);
  if (paging === null) return errorResult(400, 'INVALID_ARGUMENT', 'page/size 参数非法');
  const matched = matchingPostings(parseFilterQuery(req.query));
  const tagIds = new Set(matched.flatMap((posting) => posting.standardTagIds));
  // 各因子与综合得分为预计算后端格式化字符串（表序即综合得分降序）；STATE-21 薪资缺失项含可比性较弱标记
  const allItems: SkillHotnessItem[] = DEMO_SKILL_TAGS.filter((tag) => tagIds.has(tag.tagId)).map((tag) => ({
    tagId: tag.tagId,
    tagName: tag.tagName,
    frequencyScore: tag.frequencyScore,
    salaryPremiumScore: tag.salaryPremiumScore,
    growthScore: tag.growthScore,
    score: tag.score,
    salaryFactorAvailable: tag.salaryFactorAvailable,
    comparabilityWeak: tag.comparabilityWeak,
  }));
  const page: Page<SkillHotnessItem> = {
    items: allItems.slice((paging.page - 1) * paging.size, paging.page * paging.size),
    page: paging.page,
    size: paging.size,
    total: allItems.length,
  };
  return jsonResult(page);
}

// —— 区域岗位需求对比（REQ-13/AC-18；契约样例 contracts/region-comparison.sample.json）——

function regionsHandler(req: MockRequest): MockResult {
  const matched = matchingPostings(parseFilterQuery(req.query));
  const cityRows = [...new Set(matched.map((posting) => posting.city))]
    .map((city) => {
      const count = demandTotal(matched.filter((posting) => posting.city === city));
      return {
        city,
        count,
        local: city === SCHOOL_CITY,
        yangtzeDelta: YANGTZE_DELTA_CITIES.includes(city),
      };
    })
    .sort((a, b) => b.count - a.count);
  const counts = cityRows.map((row) => row.count);
  const view: RegionComparison = {
    schoolCityConfigured: true,
    regions: [
      { name: '本校', count: cityRows.filter((row) => row.local).reduce((sum, row) => sum + row.count, 0) },
      {
        name: '长三角',
        count: cityRows.filter((row) => !row.local && row.yangtzeDelta).reduce((sum, row) => sum + row.count, 0),
      },
      {
        name: '公开',
        count: cityRows.filter((row) => !row.local && !row.yangtzeDelta).reduce((sum, row) => sum + row.count, 0),
      },
    ].filter((region) => region.count > 0),
    cities: cityRows,
    // 区域极差 = 最大值 - 最小值（不展示倍数）；空城市空态为 null，不伪 0
    regionExtremum: counts.length > 0 ? Math.max(...counts) - Math.min(...counts) : null,
  };
  return jsonResult(view);
}

// —— 软件岗位 AI 协同环形图（REQ-14/AC-19；契约样例 contracts/ai-collaboration-ring.sample.json）——

function aiCollaborationRingHandler(req: MockRequest): MockResult {
  const softwareRows = matchingPostings(parseFilterQuery(req.query)).filter((posting) =>
    SOFTWARE_CATEGORIES.includes(posting.category),
  );
  const collaborativeCount = demandTotal(softwareRows.filter((posting) => posting.aiCollaborative));
  const nonCollaborativeCount = demandTotal(softwareRows.filter((posting) => !posting.aiCollaborative));
  const ring: AiCollaborationRing = {
    collaborativeCount,
    nonCollaborativeCount,
    // STATE-19：无软件相关岗位 → ratio=null（视图「无匹配数据」），不计算占比不伪 0%
    ratio: collaborativeCount + nonCollaborativeCount > 0 ? formatPercent(collaborativeCount, collaborativeCount + nonCollaborativeCount) : null,
  };
  return jsonResult(ring);
}

export const dashboardMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'dashboard/metrics', handler: metricsHandler },
  { method: 'GET', pattern: 'dashboard/software-trend', handler: softwareTrendHandler },
  { method: 'GET', pattern: 'dashboard/skill-hotness', handler: skillHotnessHandler },
  { method: 'GET', pattern: 'dashboard/regions', handler: regionsHandler },
  { method: 'GET', pattern: 'dashboard/ai-collaboration-structure', handler: aiCollaborationRingHandler },
];
