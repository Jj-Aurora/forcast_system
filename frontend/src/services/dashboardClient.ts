// Implements: [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [AC-12] [AC-17] 看板 Client（tasks.md T210/T211）
// 后端路由：data-service DashboardController/SoftwareTrendController/SkillHotnessController/RegionController/
// AiCollaborationController 实际 @RequestMapping + plan.md#3.3（/dashboard/**，经网关 /api）。
// INV-13/14：前端不重算指标，只消费数据服务已计算指标；转换仅做格式呈现——PP“X.XX个百分点”、百分数“XX.XX%”、
// 评分为后端已格式化字符串透传。契约唯一事实来源：contracts/dashboard-metrics.sample.json、software-trend-view.sample.json、
// skill-hotness-item.sample.json、region-comparison.sample.json、ai-collaboration-ring.sample.json。
import type { AnalysisFilter, ComparisonValue, Page, RatioValue } from '../types/api';
import { ApiError } from '../types/api';
import { request } from './httpClient';

// —— 看板 DTO（plan.md#3.5；字段与 contracts/*.sample.json 一致）——

/** 四指标卡（REQ-10；plan.md#3.5 DashboardMetrics） */
export interface DashboardMetrics {
  jobDemandTotal: { count: number; yearOnYear: ComparisonValue; monthOnMonth: ComparisonValue };
  skillTags: { distinctCount: number; newCount: number; courseUncoveredCount: number; monthly: Array<{ month: string; count: number }> };
  aiCollaboration: { numerator: number; denominator: number; ratio?: string | null; ppToLastYear?: string | null; comparisonAvailable: boolean };
  enterprises: { distinctCount: number; quarterlyNewCount: number; cityCount: number; targetCoverageRate?: string | null; targetCoverageAvailable: boolean };
}

/** 软件岗位趋势（REQ-11；契约样例 contracts/software-trend-view.sample.json） */
export interface SoftwareTrendView {
  monthly: Array<{ month: string; softwareCount: number; otherCount: number; softwareRatio: string; monthOnMonth: ComparisonValue }>;
  categoryTotals: Array<{ category: string; count: number; yearOnYear: ComparisonValue }>;
  missingPublishTimeCount: number;
}

/** 技能标签热度排行项（REQ-12/AC-17；plan.md#3.5 SkillHotnessItem） */
export interface SkillHotnessItem {
  tagId: string;
  tagName: string;
  frequencyScore: string;
  salaryPremiumScore?: string | null;
  growthScore: string;
  score: string;
  salaryFactorAvailable: boolean;
  comparabilityWeak: boolean;
}

/** 区域岗位需求对比（REQ-13：区域极差 = 最大值 - 最小值，不展示倍数；契约样例 contracts/region-comparison.sample.json；
 *  regionExtremum 空城市空态为 null，与 data-service RegionComparisonView(Long) 一致） */
export interface RegionComparison {
  schoolCityConfigured: boolean;
  regions: Array<{ name: string; count: number }>;
  cities: Array<{ city: string; count: number; local: boolean; yangtzeDelta: boolean }>;
  regionExtremum: number | null;
}

/** 软件岗位 AI 协同环形图（REQ-14/AC-19：分母仅为全部软件相关岗位需求；契约样例 contracts/ai-collaboration-ring.sample.json） */
export interface AiCollaborationRing {
  collaborativeCount: number;
  nonCollaborativeCount: number;
  ratio?: string | null;
}

/** 筛选条件 → 查询参数（plan.md#3.3 AnalysisFilter；数组按逗号拼接供 @RequestParam List<String> 解析） */
function toQuery(params: Record<string, unknown>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined) continue;
    query[key] = Array.isArray(value) ? value.join(',') : String(value);
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

/** 四指标卡（REQ-10；plan.md#3.3 GET /dashboard/metrics） */
export function getDashboardMetrics(filter?: AnalysisFilter): Promise<DashboardMetrics> {
  return request<DashboardMetrics>({ path: 'dashboard/metrics', query: toQuery({ ...filter }) });
}

/** 软件岗位趋势（REQ-11 近 3/12 个月；plan.md#3.3 GET /dashboard/software-trend） */
export function getSoftwareTrend(months: 3 | 12, filter?: AnalysisFilter): Promise<SoftwareTrendView> {
  return request<SoftwareTrendView>({ path: 'dashboard/software-trend', query: toQuery({ months, ...filter }) });
}

/** 技能热度排行（REQ-12；plan.md#3.3 GET /dashboard/skill-hotness，分页） */
export function getSkillHotness(filter?: AnalysisFilter, page?: number, size?: number): Promise<Page<SkillHotnessItem>> {
  return request<Page<SkillHotnessItem>>({ path: 'dashboard/skill-hotness', query: toQuery({ ...filter, page, size }) });
}

/** 区域岗位需求对比（REQ-13；plan.md#3.3 GET /dashboard/regions） */
export function getRegionComparison(filter?: AnalysisFilter): Promise<RegionComparison> {
  return request<RegionComparison>({ path: 'dashboard/regions', query: toQuery({ ...filter }) });
}

/** AI 协同岗位结构环形图（REQ-14/AC-19；plan.md#3.3 GET /dashboard/ai-collaboration-structure） */
export function getAiCollaborationRing(filter?: AnalysisFilter): Promise<AiCollaborationRing> {
  return request<AiCollaborationRing>({ path: 'dashboard/ai-collaboration-structure', query: toQuery({ ...filter }) });
}

// —— 指标呈现转换（INV-13/14 仅格式呈现不重算；plan.md#3.5 附注：不可计算必须配 Available=false，不得用 null
// 同时表达无数据和计算失败；三态无数据/不可计算/远程失败显式可区分，远程失败走 ApiError 不并入三态）——

/** 指标契约违背（Available=true 但值缺失）显式失败，不静默按无数据处理 */
function invalidMetricContract(detail: string): ApiError {
  return ApiError.clientFailure('INVALID_METRIC_CONTRACT', `指标契约违背：${detail}`, 0, 'CLIENT_ERROR');
}

/** 期间对比呈现（REQ-17/AC-22 零基期）：可比时透传后端“XX.XX%”；零基期 → “暂无对比”，不得伪 0% */
export type ComparisonDisplay =
  | { state: 'COMPARABLE'; current: string; baseline: string; rate: string }
  | { state: 'NO_COMPARISON'; current: string };

export function toComparisonDisplay(value: ComparisonValue): ComparisonDisplay {
  if (!value.comparisonAvailable) return { state: 'NO_COMPARISON', current: value.current };
  if (value.baseline == null || value.rate == null) {
    throw invalidMetricContract(`comparisonAvailable=true 但 baseline/rate 缺失（current=${value.current}）`);
  }
  return { state: 'COMPARABLE', current: value.current, baseline: value.baseline, rate: value.rate };
}

/** 比率呈现（REQ-16 分母为零）：可算时透传后端“XX.XX%”；不可计算 → 不得伪 0% */
export type RatioDisplay =
  | { state: 'CALCULATED'; numerator: number; denominator: number; value: string }
  | { state: 'NOT_COMPUTABLE'; numerator: number; denominator: number };

export function toRatioDisplay(value: RatioValue): RatioDisplay {
  if (!value.available) return { state: 'NOT_COMPUTABLE', numerator: value.numerator, denominator: value.denominator };
  if (value.value == null) {
    throw invalidMetricContract(`available=true 但 value 缺失（${value.numerator}/${value.denominator}）`);
  }
  return { state: 'CALCULATED', numerator: value.numerator, denominator: value.denominator, value: value.value };
}

/** AI 协同岗位占比卡（REQ-10/AC-14）：ratio=null → 不可计算；否则透传后端“XX.XX%” */
export function aiCollaborationRatio(card: DashboardMetrics['aiCollaboration']): RatioDisplay {
  return card.ratio == null
    ? { state: 'NOT_COMPUTABLE', numerator: card.numerator, denominator: card.denominator }
    : { state: 'CALCULATED', numerator: card.numerator, denominator: card.denominator, value: card.ratio };
}

/** 有值/无数据呈现（无数据 ≠ 不可计算，plan.md#3.5 附注） */
export type OptionalDisplay = { state: 'CALCULATED'; value: string } | { state: 'NO_DATA' };

/** 目标企业覆盖率（REQ-10/AC-15）：清单为空 → 无数据“暂无覆盖率”；否则透传后端“XX.XX%” */
export function targetCoverage(enterprises: DashboardMetrics['enterprises']): OptionalDisplay {
  if (!enterprises.targetCoverageAvailable) return { state: 'NO_DATA' };
  if (enterprises.targetCoverageRate == null) {
    throw invalidMetricContract('targetCoverageAvailable=true 但 targetCoverageRate 缺失');
  }
  return { state: 'CALCULATED', value: enterprises.targetCoverageRate };
}

/** 环形图呈现（REQ-14/AC-19）：无软件相关岗位 → 无数据“无匹配数据”，不计算占比 */
export type RingDisplay =
  | { state: 'VALUE'; collaborativeCount: number; nonCollaborativeCount: number; ratio: string }
  | { state: 'NO_DATA' };

export function toRingDisplay(ring: AiCollaborationRing): RingDisplay {
  if (ring.collaborativeCount + ring.nonCollaborativeCount === 0) return { state: 'NO_DATA' };
  if (ring.ratio == null) {
    throw invalidMetricContract('存在软件相关岗位但 ratio 缺失');
  }
  return {
    state: 'VALUE',
    collaborativeCount: ring.collaborativeCount,
    nonCollaborativeCount: ring.nonCollaborativeCount,
    ratio: ring.ratio,
  };
}
