// DD-05 分析域演示数据（prototype-plan.md §6.1 DD-05：SCR-03/07/12、FLOW-06/07、STATE-17~22，全部虚构，刷新即重置）。
// 岗位需求记录是看板/查询/报告 Mock（dashboardMock/analysisMock）的统一虚构事实源；Mock 层模拟 data-service
// 预计算口径并输出后端已格式化字符串（INV-13/14 仅约束前端视图不得重算，视图只透传本层格式化结果）。
// 可直接观察的边界样例：
// - STATE-18 零基期：「大模型应用开发工程师」去年基期为 0、DATA_AI 分类去年基期为 0、2026-01 环比基期为 0，
//   均 comparisonAvailable=false/rate=null，历史趋势仍展示；
// - STATE-21 薪资缺失：9011「信息安全」salaryFactorAvailable=false、comparabilityWeak=true（50:20 放大权重口径）；
// - STATE-22 缺发布时间：2 条记录 publishMonth 为空，不进入趋势、进入其他统计并标记缺失。
import type { ComparisonValue } from '../../types/api';

/** 岗位分类（spec.md 术语表：软件研发/数据与 AI/测试运维为软件相关三类并集；OTHER 为非软件岗位） */
export type DemoCategory = 'SOFTWARE_DEV' | 'DATA_AI' | 'TEST_OPS' | 'OTHER';

/** 软件相关岗位三类并集（REQ-14/INV-14 环形图分母口径：仅为软件相关岗位需求） */
export const SOFTWARE_CATEGORIES: readonly DemoCategory[] = ['SOFTWARE_DEV', 'DATA_AI', 'TEST_OPS'];

/** 岗位需求记录（虚构） */
export interface DemoPosting {
  jobName: string;
  enterpriseName: string;
  city: string;
  category: DemoCategory;
  aiCollaborative: boolean;
  standardTagIds: string[];
  /** 发布月份（YYYY-MM）；'' = 发布时间缺失（STATE-22，不进入趋势） */
  publishMonth: string;
  /** 最近发布时间（由 publishMonth 推导；发布时间缺失为 null） */
  publishTime: string | null;
  /** 需求数量 */
  demandCount: number;
}

type PostingSeed = Omit<DemoPosting, 'publishTime'>;

const POSTING_SEEDS: PostingSeed[] = [
  { jobName: 'Java开发', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9004', '9002'], publishMonth: '2026-01', demandCount: 3 },
  { jobName: '产品经理', enterpriseName: '星辰教育科技有限公司', city: '苏州', category: 'OTHER', aiCollaborative: false, standardTagIds: ['9009'], publishMonth: '2026-01', demandCount: 2 },
  { jobName: '前端开发', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9005'], publishMonth: '2026-02', demandCount: 2 },
  { jobName: '软件测试工程师', enterpriseName: '云图智造信息技术有限公司', city: '苏州', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9007'], publishMonth: '2026-02', demandCount: 1 },
  { jobName: '数据分析师', enterpriseName: '星辰教育科技有限公司', city: '苏州', category: 'DATA_AI', aiCollaborative: false, standardTagIds: ['9009', '9006'], publishMonth: '2026-03', demandCount: 2 },
  { jobName: '运维工程师', enterpriseName: '北方信息技术有限公司', city: '北京', category: 'TEST_OPS', aiCollaborative: true, standardTagIds: ['9008', '9003'], publishMonth: '2026-03', demandCount: 1 },
  { jobName: 'Java开发', enterpriseName: '长风数据服务有限公司', city: '苏州', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9004', '9002'], publishMonth: '2026-04', demandCount: 2 },
  { jobName: '产品经理', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'OTHER', aiCollaborative: false, standardTagIds: ['9009'], publishMonth: '2026-04', demandCount: 1 },
  { jobName: '算法工程师', enterpriseName: '长风数据服务有限公司', city: '北京', category: 'DATA_AI', aiCollaborative: true, standardTagIds: ['9001', '9006'], publishMonth: '2026-05', demandCount: 2 },
  { jobName: '信息安全工程师', enterpriseName: '北方信息技术有限公司', city: '北京', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9011'], publishMonth: '2026-05', demandCount: 1 },
  { jobName: '大模型应用开发工程师', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'DATA_AI', aiCollaborative: true, standardTagIds: ['9001', '9006'], publishMonth: '2026-06', demandCount: 2 },
  { jobName: '软件测试工程师', enterpriseName: '云图智造信息技术有限公司', city: '长春', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9007'], publishMonth: '2026-06', demandCount: 1 },
  { jobName: '数据工程师', enterpriseName: '星辰教育科技有限公司', city: '上海', category: 'DATA_AI', aiCollaborative: true, standardTagIds: ['9010', '9006'], publishMonth: '2026-07', demandCount: 2 },
  { jobName: '前端开发', enterpriseName: '长风数据服务有限公司', city: '上海', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9005'], publishMonth: '2026-07', demandCount: 1 },
  { jobName: 'Java开发', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9004', '9002'], publishMonth: '2026-08', demandCount: 3 },
  { jobName: '测试开发工程师', enterpriseName: '云图智造信息技术有限公司', city: '苏州', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9007', '9003'], publishMonth: '2026-08', demandCount: 1 },
  { jobName: '运维工程师', enterpriseName: '北方信息技术有限公司', city: '北京', category: 'TEST_OPS', aiCollaborative: true, standardTagIds: ['9008', '9003'], publishMonth: '2026-09', demandCount: 2 },
  { jobName: '产品经理', enterpriseName: '星辰教育科技有限公司', city: '苏州', category: 'OTHER', aiCollaborative: false, standardTagIds: ['9009'], publishMonth: '2026-09', demandCount: 1 },
  { jobName: 'Java开发', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9004', '9002'], publishMonth: '2026-10', demandCount: 3 },
  { jobName: '数据分析师', enterpriseName: '星辰教育科技有限公司', city: '苏州', category: 'DATA_AI', aiCollaborative: false, standardTagIds: ['9009', '9006'], publishMonth: '2026-10', demandCount: 1 },
  { jobName: '大模型应用开发工程师', enterpriseName: '长风数据服务有限公司', city: '北京', category: 'DATA_AI', aiCollaborative: true, standardTagIds: ['9001', '9006'], publishMonth: '2026-11', demandCount: 2 },
  { jobName: '测试开发工程师', enterpriseName: '星河智联科技有限公司', city: '苏州', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9007'], publishMonth: '2026-11', demandCount: 1 },
  { jobName: '算法工程师', enterpriseName: '长风数据服务有限公司', city: '北京', category: 'DATA_AI', aiCollaborative: true, standardTagIds: ['9001', '9006'], publishMonth: '2026-12', demandCount: 2 },
  { jobName: '信息安全工程师', enterpriseName: '北方信息技术有限公司', city: '北京', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9011'], publishMonth: '2026-12', demandCount: 1 },
  { jobName: '前端开发', enterpriseName: '云图智造信息技术有限公司', city: '上海', category: 'SOFTWARE_DEV', aiCollaborative: true, standardTagIds: ['9005', '9002'], publishMonth: '2026-12', demandCount: 2 },
  // STATE-22 缺发布时间（2 条）：不进入趋势，进入其他统计并标记缺失
  { jobName: '数据工程师', enterpriseName: '星河智联科技有限公司', city: '上海', category: 'DATA_AI', aiCollaborative: true, standardTagIds: ['9010'], publishMonth: '', demandCount: 1 },
  { jobName: '软件测试工程师', enterpriseName: '云图智造信息技术有限公司', city: '长春', category: 'TEST_OPS', aiCollaborative: false, standardTagIds: ['9007'], publishMonth: '', demandCount: 1 },
];

export const DEMO_POSTINGS: DemoPosting[] = POSTING_SEEDS.map((seed) => ({
  ...seed,
  publishTime: seed.publishMonth === '' ? null : `${seed.publishMonth}-15 10:00:00`,
}));

/** 趋势月份轴（演示数据覆盖 2026-01~2026-12，当前演示月份 2026-12） */
export const DEMO_TREND_MONTHS: readonly string[] = [
  '2026-01', '2026-02', '2026-03', '2026-04', '2026-05', '2026-06',
  '2026-07', '2026-08', '2026-09', '2026-10', '2026-11', '2026-12',
];

/** 技能标签热度（REQ-12/AC-17：各因子与综合得分为预计算后端格式化字符串；按综合得分降序排列） */
export interface DemoSkillTag {
  tagId: string;
  tagName: string;
  frequencyScore: string;
  /** 无可用薪资为 null（STATE-21，不以默认值冒充真实薪资） */
  salaryPremiumScore: string | null;
  growthScore: string;
  score: string;
  salaryFactorAvailable: boolean;
  comparabilityWeak: boolean;
  /** 期间新增标签（REQ-10 技能标签卡「新增标签数」口径） */
  isNew: boolean;
}

export const DEMO_SKILL_TAGS: DemoSkillTag[] = [
  { tagId: '9001', tagName: '大模型应用开发', frequencyScore: '100.00', salaryPremiumScore: '100.00', growthScore: '100.00', score: '100.00', salaryFactorAvailable: true, comparabilityWeak: false, isNew: true },
  { tagId: '9003', tagName: 'Kubernetes', frequencyScore: '88.00', salaryPremiumScore: '95.00', growthScore: '82.00', score: '88.90', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9002', tagName: 'MySQL', frequencyScore: '92.00', salaryPremiumScore: '88.00', growthScore: '76.00', score: '87.60', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9006', tagName: 'Python', frequencyScore: '90.00', salaryPremiumScore: '80.00', growthScore: '74.00', score: '83.80', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9004', tagName: 'Java', frequencyScore: '96.00', salaryPremiumScore: '72.00', growthScore: '58.00', score: '81.20', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9009', tagName: '数据分析', frequencyScore: '80.00', salaryPremiumScore: '70.00', growthScore: '68.00', score: '74.60', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9005', tagName: '前端框架', frequencyScore: '84.00', salaryPremiumScore: '68.00', growthScore: '52.00', score: '72.80', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9008', tagName: '自动化运维', frequencyScore: '72.00', salaryPremiumScore: '75.00', growthScore: '66.00', score: '71.70', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  { tagId: '9010', tagName: '大数据处理', frequencyScore: '74.00', salaryPremiumScore: '72.00', growthScore: '62.00', score: '71.00', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
  // STATE-21 薪资缺失：无可用薪资按频次与增速 50:20 放大权重（(64×50+70.5×20)/70=65.86）并标记口径不同、可比性较弱
  { tagId: '9011', tagName: '信息安全', frequencyScore: '64.00', salaryPremiumScore: null, growthScore: '70.50', score: '65.86', salaryFactorAvailable: false, comparabilityWeak: true, isNew: false },
  { tagId: '9007', tagName: '软件测试', frequencyScore: '76.00', salaryPremiumScore: '60.00', growthScore: '48.00', score: '65.60', salaryFactorAvailable: true, comparabilityWeak: false, isNew: false },
];

/** 岗位同比/环比基期（去年同口径数量、上期数量）与累计数量（虚构） */
export interface DemoJobBaseline {
  priorTotal: number;
  priorYearCount: number;
  priorMonthCount: number;
}

export const DEMO_JOB_BASELINES: Record<string, DemoJobBaseline> = {
  Java开发: { priorTotal: 12, priorYearCount: 10, priorMonthCount: 8 },
  前端开发: { priorTotal: 6, priorYearCount: 5, priorMonthCount: 4 },
  软件测试工程师: { priorTotal: 5, priorYearCount: 4, priorMonthCount: 3 },
  运维工程师: { priorTotal: 4, priorYearCount: 3, priorMonthCount: 3 },
  数据分析师: { priorTotal: 5, priorYearCount: 4, priorMonthCount: 2 },
  算法工程师: { priorTotal: 3, priorYearCount: 2, priorMonthCount: 2 },
  // STATE-18 零基期：新岗位去年基期为 0 → 同比「暂无对比」，本期值照常展示
  大模型应用开发工程师: { priorTotal: 0, priorYearCount: 0, priorMonthCount: 1 },
  测试开发工程师: { priorTotal: 3, priorYearCount: 2, priorMonthCount: 1 },
  数据工程师: { priorTotal: 4, priorYearCount: 3, priorMonthCount: 2 },
  产品经理: { priorTotal: 6, priorYearCount: 5, priorMonthCount: 3 },
  信息安全工程师: { priorTotal: 2, priorYearCount: 1, priorMonthCount: 1 },
};

/** 分类同比基期（去年同口径总量）；DATA_AI 基期为 0（STATE-18 零基期，趋势仍展示） */
export const DEMO_CATEGORY_PRIOR_TOTALS: Record<string, number> = {
  SOFTWARE_DEV: 16,
  DATA_AI: 0,
  TEST_OPS: 8,
};

/** 学校所在城市配置（演示值；未配置时不得按个人账户猜测本地城市，REQ-13/AC-18） */
export const SCHOOL_CITY = '上海';
export const YANGTZE_DELTA_CITIES: readonly string[] = ['上海', '苏州', '杭州'];

/** 课程覆盖（REQ-27：按相同标准技能标签匹配岗位需求与课程技能知识点关联） */
const DEFAULT_COVERED_TAG_IDS: readonly string[] = ['9002', '9006'];
const CURRICULUM_COVERED_TAG_IDS: Record<string, readonly string[]> = {
  'cur-001': ['9002'],
  'cur-002': ['9002', '9006'],
};

/** 目标课程体系的已覆盖标签 ID（未收录课程体系按单一课程体系样例口径，仅覆盖 MySQL） */
export function coveredTagIdsOf(curriculumId?: string): readonly string[] {
  if (curriculumId === undefined || curriculumId === '') return DEFAULT_COVERED_TAG_IDS;
  return CURRICULUM_COVERED_TAG_IDS[curriculumId] ?? ['9002'];
}

// —— 统一分析筛选（plan.md#3.5 AnalysisFilter；GET 逗号拼接字符串、POST 请求体数组）——

export interface DemoFilter {
  from?: string;
  to?: string;
  enterpriseNames: string[];
  cities: string[];
  jobNames: string[];
  standardTagIds: string[];
}

function parseList(raw: string | null): string[] {
  return (raw ?? '')
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '');
}

/** GET 查询参数（逗号拼接字符串）→ DemoFilter */
export function parseFilterQuery(query: URLSearchParams): DemoFilter {
  return {
    from: query.get('from')?.trim() || undefined,
    to: query.get('to')?.trim() || undefined,
    enterpriseNames: parseList(query.get('enterpriseNames')),
    cities: parseList(query.get('cities')),
    jobNames: parseList(query.get('jobNames')),
    standardTagIds: parseList(query.get('standardTagIds')),
  };
}

/** POST /analysis/query 请求体 filter（AnalysisFilter 数组字段）→ DemoFilter */
export function parseFilterBody(raw: unknown): DemoFilter {
  const source = (typeof raw === 'object' && raw !== null ? raw : {}) as Record<string, unknown>;
  const list = (value: unknown): string[] =>
    Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string' && item.trim() !== '') : [];
  return {
    from: typeof source.from === 'string' && source.from.trim() !== '' ? source.from.trim() : undefined,
    to: typeof source.to === 'string' && source.to.trim() !== '' ? source.to.trim() : undefined,
    enterpriseNames: list(source.enterpriseNames),
    cities: list(source.cities),
    jobNames: list(source.jobNames),
    standardTagIds: list(source.standardTagIds),
  };
}

function monthInRange(publishMonth: string, filter: DemoFilter): boolean {
  // 发布时间缺失记录无法落入时间范围（仍计入无时间条件的其他统计，STATE-22）
  if (filter.from === undefined && filter.to === undefined) return true;
  if (publishMonth === '') return false;
  if (filter.from !== undefined && publishMonth < filter.from.slice(0, 7)) return false;
  if (filter.to !== undefined && publishMonth > filter.to.slice(0, 7)) return false;
  return true;
}

export function matchesFilter(posting: DemoPosting, filter: DemoFilter): boolean {
  if (!monthInRange(posting.publishMonth, filter)) return false;
  if (filter.enterpriseNames.length > 0 && !filter.enterpriseNames.includes(posting.enterpriseName)) return false;
  if (filter.cities.length > 0 && !filter.cities.includes(posting.city)) return false;
  if (filter.jobNames.length > 0 && !filter.jobNames.includes(posting.jobName)) return false;
  if (filter.standardTagIds.length > 0 && !posting.standardTagIds.some((tagId) => filter.standardTagIds.includes(tagId))) {
    return false;
  }
  return true;
}

export function matchingPostings(filter: DemoFilter): DemoPosting[] {
  return DEMO_POSTINGS.filter((posting) => matchesFilter(posting, filter));
}

// —— 后端口径格式化（Mock 层模拟 data-service 预计算输出；前端视图只透传不重算，INV-13/14）——

/** 百分比（后端已格式化字符串，如“28.00%”） */
export function formatPercent(numerator: number, denominator: number): string {
  return `${((numerator / denominator) * 100).toFixed(2)}%`;
}

/** 期间对比（REQ-17/AC-22 零基期）：基期为 0 不计算百分比，rate=null、comparisonAvailable=false → 视图展示“暂无对比” */
export function comparisonOf(current: number, baseline: number): ComparisonValue {
  const currentText = String(current);
  if (baseline === 0) return { current: currentText, baseline: '0', rate: null, comparisonAvailable: false };
  return {
    current: currentText,
    baseline: String(baseline),
    rate: formatPercent(current - baseline, baseline),
    comparisonAvailable: true,
  };
}

/** 分页参数（page/size）；非法值显式失败由调用方返回 400，不静默取默认值 */
export function parsePaging(query: URLSearchParams): { page: number; size: number } | null {
  const pageText = query.get('page');
  const sizeText = query.get('size');
  const page = pageText === null || pageText === '' ? 1 : Number(pageText);
  const size = sizeText === null || sizeText === '' ? 10 : Number(sizeText);
  if (!Number.isInteger(page) || page < 1 || !Number.isInteger(size) || size < 1 || size > 100) return null;
  return { page, size };
}
