<!-- Implements: [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [REQ-15] [REQ-27] [AC-12] [AC-17] [AC-19] [AC-22] 产业数据看板页（tasks.md T308）
     来源：spec.md#REQ-10~15（四指标卡与六板块）、spec.md#AC-12~22、spec.md#REQ-17/INV-13/INV-14（零基期“暂无对比”、
     PP/百分数/评分/极差均为后端格式化结果透传，前端不重算仅格式呈现）、spec.md#REQ-27/AC-35（课程覆盖与缺口、数据不足明确提示）、
     plan.md#3.1（统一筛选、每个异步区块独立 loading/error/empty、图表仅消费后端指标）、
     plan.md#3.5 附注（无数据/不可计算/远程失败三态显式可区分，禁伪 0%）。
     视觉/交互：墨刀原型 dashboard.html <main> 内容区复刻（Tailwind 工具类 + solar:* 图标 + 静态 SVG 图表照抄，
     图表数据位以 Mock 返回值替换静态值）；原型脚本函数映射为 Vue 方法（applyDashboardFilters→applyFilter、
     setTrend→selectTrendMonths、exportBoard/生成简报/下载数据质量报告→useToast 演示反馈）。 -->
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import type { AnalysisFilter, ComparisonValue, Page } from '../../types/api';
import { ApiError } from '../../types/api';
import {
  aiCollaborationRatio,
  getAiCollaborationRing,
  getDashboardMetrics,
  getRegionComparison,
  getSkillHotness,
  getSoftwareTrend,
  targetCoverage,
  toComparisonDisplay,
  toRingDisplay,
  type DashboardMetrics,
  type RegionComparison,
  type RingDisplay,
  type SkillHotnessItem,
  type SoftwareTrendView,
} from '../../services/dashboardClient';
import {
  getCourseMatching,
  getJobDemand,
  toJobDemandDisplay,
  type CourseMatchingView,
  type JobDemandDisplay,
  type JobDemandView,
} from '../../services/analysisClient';
import { useToast } from '../../composables/useToast';

const PAGE_SIZE = 10;

const toast = useToast();

/** 岗位分类词表（spec.md 术语表：软件研发/数据与 AI/测试运维） */
const CATEGORY_LABELS: Record<string, string> = {
  SOFTWARE_DEV: '软件研发',
  DATA_AI: '数据与 AI',
  TEST_OPS: '测试运维',
};

/** 原型技能柱状图渐变色（dashboard.html KPI 技能卡） */
const SKILL_BAR_COLORS = ['#e7e9ff', '#d9ddff', '#cdd2ff', '#b9c1fa', '#a8b2f5', '#8e9be9', '#6d7bd9'];

/** 原型区域条形图色阶（dashboard.html 区域岗位需求对比） */
const REGION_BAR_COLORS = ['#155d94', '#2d73a8', '#4a88b7', '#2782bd', '#6d9bc0', '#89acc7'];

function toUserMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : `加载失败：${(error as Error).message}`;
}

/** 期间对比展示文本（REQ-17/AC-12/AC-22）：可比透传后端“XX.XX%”，零基期“暂无对比”不伪 0% */
function comparisonText(value: ComparisonValue): string {
  const display = toComparisonDisplay(value);
  return display.state === 'COMPARABLE' ? display.rate : '暂无对比';
}

/** PP 差值展示文本（AC-14）：透传后端“+X.XX个百分点”，零基期“暂无对比”；契约违背显式失败 */
function aiPpText(card: DashboardMetrics['aiCollaboration']): string {
  if (!card.comparisonAvailable) return '暂无对比';
  if (card.ppToLastYear == null) {
    throw ApiError.clientFailure(
      'INVALID_METRIC_CONTRACT',
      `指标契约违背：comparisonAvailable=true 但 ppToLastYear 缺失（numerator=${card.numerator}）`,
      0,
      'CLIENT_ERROR',
    );
  }
  return card.ppToLastYear;
}

function categoryLabel(category: string): string {
  return CATEGORY_LABELS[category] ?? category;
}

// —— 四指标卡展示模型（REQ-10）：转换在加载内完成，契约违背显式进入错误态，不静默渲染 ——
interface CardDisplay {
  demandCount: number;
  demandYoY: string;
  demandMoM: string;
  skillTags: DashboardMetrics['skillTags'];
  ai: { numerator: number; denominator: number; ratio: string | null; pp: string };
  enterprises: { distinctCount: number; quarterlyNewCount: number; cityCount: number; coverage: string };
}

interface TrendDisplay {
  monthly: Array<{ month: string; softwareCount: number; momText: string }>;
  categories: Array<{ label: string; count: number; yoyText: string }>;
  missingPublishTimeCount: number;
}

// —— 统一筛选（plan.md#3.1 统一筛选，全部板块响应同一筛选；spec.md#SCN-03 时间/企业/区域/岗位/技能条件）——
const filterForm = reactive({ from: '', to: '', enterpriseNames: '', cities: '', jobNames: '', standardTagIds: '' });
const appliedFilter = ref<AnalysisFilter | undefined>(undefined);

function listValue(raw: string): string[] | undefined {
  const items = raw
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '');
  return items.length > 0 ? items : undefined;
}

function buildFilter(): AnalysisFilter | undefined {
  const filter: AnalysisFilter = {
    from: filterForm.from || undefined,
    to: filterForm.to || undefined,
    enterpriseNames: listValue(filterForm.enterpriseNames),
    cities: listValue(filterForm.cities),
    jobNames: listValue(filterForm.jobNames),
    standardTagIds: listValue(filterForm.standardTagIds),
  };
  return Object.values(filter).some((value) => value !== undefined) ? filter : undefined;
}

/** applyDashboardFilters 等价的「当前视图」文案：按已应用筛选汇总（原型 currentScope） */
function filterSummary(filter: AnalysisFilter | undefined): string {
  if (filter === undefined) return '全部数据范围';
  const parts: string[] = [];
  if (filter.from !== undefined || filter.to !== undefined) {
    parts.push(`时间 ${filter.from ?? '不限'} 至 ${filter.to ?? '不限'}`);
  }
  if (filter.enterpriseNames !== undefined) parts.push(`企业 ${filter.enterpriseNames.join('/')}`);
  if (filter.cities !== undefined) parts.push(`区域 ${filter.cities.join('/')}`);
  if (filter.jobNames !== undefined) parts.push(`岗位 ${filter.jobNames.join('/')}`);
  if (filter.standardTagIds !== undefined) parts.push(`技能标签 ${filter.standardTagIds.join('/')}`);
  return parts.join(' · ');
}

const scopeText = computed(() => `当前视图：${filterSummary(appliedFilter.value)}`);

// —— 各区块独立 loading/error/empty（plan.md#3.1）；首屏即加载中，避免空态闪烁 ——
const metricsLoading = ref(true);
const metricsError = ref('');
const cards = ref<CardDisplay | null>(null);

const trendLoading = ref(true);
const trendError = ref('');
const trend = ref<TrendDisplay | null>(null);
const trendMonths = ref<3 | 12>(12);

const hotnessLoading = ref(true);
const hotnessError = ref('');
const hotness = ref<Page<SkillHotnessItem> | null>(null);
const hotnessPage = ref(1);

const regionLoading = ref(true);
const regionError = ref('');
const region = ref<RegionComparison | null>(null);

const ringLoading = ref(true);
const ringError = ref('');
const ring = ref<RingDisplay | null>(null);

const jobsLoading = ref(true);
const jobsError = ref('');
const jobs = ref<{ rows: JobDemandDisplay[]; totalCount: number } | null>(null);
const jobsPage = ref(1);

const courseLoading = ref(true);
const courseError = ref('');
const course = ref<CourseMatchingView | null>(null);

const hotnessTotalPages = computed(() =>
  hotness.value === null ? 0 : Math.ceil(hotness.value.total / hotness.value.size),
);
const jobsTotalPages = computed(() =>
  jobs.value === null ? 0 : Math.ceil(jobs.value.totalCount / PAGE_SIZE),
);

async function loadMetrics(): Promise<void> {
  metricsLoading.value = true;
  metricsError.value = '';
  try {
    const metrics = await getDashboardMetrics(appliedFilter.value);
    const ai = aiCollaborationRatio(metrics.aiCollaboration);
    const coverage = targetCoverage(metrics.enterprises);
    cards.value = {
      demandCount: metrics.jobDemandTotal.count,
      demandYoY: comparisonText(metrics.jobDemandTotal.yearOnYear),
      demandMoM: comparisonText(metrics.jobDemandTotal.monthOnMonth),
      skillTags: metrics.skillTags,
      ai: {
        numerator: ai.numerator,
        denominator: ai.denominator,
        ratio: ai.state === 'CALCULATED' ? ai.value : null,
        pp: aiPpText(metrics.aiCollaboration),
      },
      enterprises: {
        distinctCount: metrics.enterprises.distinctCount,
        quarterlyNewCount: metrics.enterprises.quarterlyNewCount,
        cityCount: metrics.enterprises.cityCount,
        coverage: coverage.state === 'CALCULATED' ? coverage.value : '暂无覆盖率',
      },
    };
  } catch (error) {
    metricsError.value = toUserMessage(error);
  } finally {
    metricsLoading.value = false;
  }
}

async function loadTrend(): Promise<void> {
  trendLoading.value = true;
  trendError.value = '';
  try {
    const view: SoftwareTrendView = await getSoftwareTrend(trendMonths.value, appliedFilter.value);
    trend.value = {
      monthly: view.monthly.map((row) => ({
        month: row.month,
        softwareCount: row.softwareCount,
        momText: comparisonText(row.monthOnMonth),
      })),
      categories: view.categoryTotals.map((row) => ({
        label: categoryLabel(row.category),
        count: row.count,
        yoyText: comparisonText(row.yearOnYear),
      })),
      missingPublishTimeCount: view.missingPublishTimeCount,
    };
  } catch (error) {
    trendError.value = toUserMessage(error);
  } finally {
    trendLoading.value = false;
  }
}

async function loadHotness(): Promise<void> {
  hotnessLoading.value = true;
  hotnessError.value = '';
  try {
    hotness.value = await getSkillHotness(appliedFilter.value, hotnessPage.value, PAGE_SIZE);
  } catch (error) {
    hotnessError.value = toUserMessage(error);
  } finally {
    hotnessLoading.value = false;
  }
}

async function loadRegion(): Promise<void> {
  regionLoading.value = true;
  regionError.value = '';
  try {
    region.value = await getRegionComparison(appliedFilter.value);
  } catch (error) {
    regionError.value = toUserMessage(error);
  } finally {
    regionLoading.value = false;
  }
}

async function loadRing(): Promise<void> {
  ringLoading.value = true;
  ringError.value = '';
  try {
    ring.value = toRingDisplay(await getAiCollaborationRing(appliedFilter.value));
  } catch (error) {
    ringError.value = toUserMessage(error);
  } finally {
    ringLoading.value = false;
  }
}

async function loadJobs(): Promise<void> {
  jobsLoading.value = true;
  jobsError.value = '';
  try {
    const view: JobDemandView = await getJobDemand(appliedFilter.value, jobsPage.value, PAGE_SIZE);
    jobs.value = { rows: view.jobs.map(toJobDemandDisplay), totalCount: view.totalCount };
  } catch (error) {
    jobsError.value = toUserMessage(error);
  } finally {
    jobsLoading.value = false;
  }
}

async function loadCourse(): Promise<void> {
  courseLoading.value = true;
  courseError.value = '';
  try {
    course.value = await getCourseMatching(appliedFilter.value);
  } catch (error) {
    courseError.value = toUserMessage(error);
  } finally {
    courseLoading.value = false;
  }
}

function loadAll(): Promise<unknown> {
  return Promise.all([loadMetrics(), loadTrend(), loadHotness(), loadRegion(), loadRing(), loadJobs(), loadCourse()]);
}

// Implements: [REQ-10] [AC-12] 统一筛选变化 → 四指标卡与六板块按同一 AnalysisFilter 重新查询（原型 applyDashboardFilters 等价）
async function applyFilter(): Promise<void> {
  appliedFilter.value = buildFilter();
  hotnessPage.value = 1;
  jobsPage.value = 1;
  await loadAll();
  toast.showToast(`筛选已应用：${filterSummary(appliedFilter.value)}`);
}

// 原型 setTrend 等价：切换趋势时段 → 按同一筛选重新查询趋势并更新图表展示
async function selectTrendMonths(months: 3 | 12): Promise<void> {
  trendMonths.value = months;
  await loadTrend();
}

async function goHotnessPage(page: number): Promise<void> {
  hotnessPage.value = page;
  await loadHotness();
}

async function goJobsPage(page: number): Promise<void> {
  jobsPage.value = page;
  await loadJobs();
}

// —— 原型演示性操作（dashboard.html exportBoard / showToast）：无对应导出接口，按裁决以 toast 反馈，不伪造下载 ——
function exportBoard(): void {
  toast.showToast('看板导出任务已创建，包含当前筛选范围的图表与指标');
}

function generateBrief(): void {
  toast.showToast('简报生成任务已创建，预计 1 分钟完成');
}

function downloadQualityReport(): void {
  toast.showToast('数据质量报告已加入下载队列');
}

onMounted(() => {
  void loadAll();
});

// —— 原型 SVG/CSS 图表数据位（Mock 返回值替换原型静态值；INV-13/14 不重算指标）——

/** 页头描述文案（原型静态数字以 Mock 返回值填充） */
const pageSubtitle = computed(() => {
  const data = cards.value;
  if (data === null) return '聚焦软件和信息技术产业，数据加载中…';
  return `聚焦软件和信息技术产业，覆盖 ${data.enterprises.cityCount} 个城市、${data.enterprises.distinctCount} 家企业与 ${data.demandCount} 条有效招聘记录。`;
});

/** AC-13 技能标签按月数量柱状图：柱高按当期最大值缩放（原型 CSS 柱） */
const skillMonthlyBars = computed(() => {
  const monthly = cards.value?.skillTags.monthly ?? [];
  const max = Math.max(...monthly.map((item) => item.count), 1);
  return monthly.map((item, index) => ({
    month: item.month,
    height: `${Math.round(8 + (item.count / max) * 20)}px`,
    color: SKILL_BAR_COLORS[index % SKILL_BAR_COLORS.length],
  }));
});

/** 软件岗位趋势折线（REQ-11）：月度软件岗位数绑定原型折线图坐标系（viewBox 0 0 820 252） */
interface TrendPoint {
  month: string;
  label: string;
  x: number;
  y: number;
}

interface TrendChartModel {
  points: TrendPoint[];
  line: string;
  area: string;
  yTicks: Array<{ y: number; label: number }>;
  latest: { month: string; softwareCount: number; momText: string };
}

const trendChart = computed<TrendChartModel | null>(() => {
  const rows = trend.value?.monthly ?? [];
  if (rows.length === 0) return null;
  const maxCount = Math.max(...rows.map((row) => row.softwareCount), 1);
  const yMax = Math.ceil(maxCount * 1.2);
  const yOf = (value: number): number => 202 - (value / yMax) * (202 - 26);
  const count = rows.length;
  const points: TrendPoint[] = rows.map((row, index) => ({
    month: row.month,
    label: row.month.slice(2).replace('-', '/'),
    x: count === 1 ? 427 : 58 + (index * (795 - 58)) / (count - 1),
    y: yOf(row.softwareCount),
  }));
  const line = points.map((point, index) => `${index === 0 ? 'M' : 'L'}${point.x} ${point.y}`).join(' ');
  return {
    points,
    line,
    area: `${line} L${points[count - 1].x} 202 L${points[0].x} 202 Z`,
    yTicks: [0, 0.25, 0.5, 0.75, 1].map((ratio) => ({ y: yOf(yMax * ratio), label: Math.round(yMax * ratio) })),
    latest: rows[count - 1],
  };
});

/** AC-18 区域条形图（原型 CSS 条）：宽度按当期最大值缩放，排名色阶沿用原型 */
interface RegionBar {
  city: string;
  count: number;
  local: boolean;
  rank: string;
  width: string;
  color: string;
}

const regionBars = computed<RegionBar[]>(() => {
  const cities = region.value?.cities ?? [];
  const max = Math.max(...cities.map((city) => city.count), 1);
  return cities.map((city, index) => ({
    city: city.city,
    count: city.count,
    local: city.local,
    rank: String(index + 1).padStart(2, '0'),
    width: `${Math.round((city.count / max) * 100)}%`,
    color: REGION_BAR_COLORS[index % REGION_BAR_COLORS.length],
  }));
});

/** AC-19 环形图弧长：仅消费后端 ratio 字符串做视觉几何，不重算指标 */
const ringArc = computed(() => {
  const display = ring.value;
  if (display === null || display.state !== 'VALUE') return null;
  const percent = Number(display.ratio.replace('%', ''));
  const circumference = 326.7;
  const collaborativeLength = (percent / 100) * circumference;
  return {
    collaborativeDash: `${collaborativeLength} ${circumference}`,
    nonCollaborativeDash: `${circumference - collaborativeLength} ${circumference}`,
    nonCollaborativeOffset: -collaborativeLength,
  };
});

/** 热度综合得分进度条宽度（后端格式化分数字符串直接用于视觉宽度） */
function hotnessBarWidth(score: string): string {
  return `${Number(score)}%`;
}

const jobRowYoyText = (row: JobDemandDisplay): string =>
  row.yearOnYear.state === 'COMPARABLE' ? row.yearOnYear.rate : '暂无对比';
</script>

<template>
  <section>
    <!-- 页面标题（原型 page-title 区） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2">
          <span class="rounded-sm bg-[#0d4e8c] px-2 py-1 text-[10px] font-medium tracking-wide text-white">重点看板</span>
          <span class="text-[10px] text-[#7f8d9d]">分析周期：2026 年第三季度</span>
          <span class="flex items-center gap-1 rounded-sm border border-[#bfe3d4] bg-[#f1faf6] px-2 py-1 text-[10px] text-[#16805a]">
            <iconify-icon class="text-[11px]" icon="solar:check-circle-bold"></iconify-icon>AI 自动分析完成
          </span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">长三角软件产业人才需求总览</h1>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">{{ pageSubtitle }}</p>
      </div>
      <div class="flex items-center gap-2">
        <select class="h-8 rounded-md border border-[#d5e0eb] bg-white px-2.5 text-[11px] text-[#344b61] outline-none" aria-label="分析周期">
          <option>2026 Q3</option>
          <option>2026 Q2</option>
          <option>2025 年度</option>
        </select>
        <button
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          type="button"
          data-test="export-board"
          @click="exportBoard"
        >
          <iconify-icon class="text-[14px]" icon="solar:export-linear"></iconify-icon>导出看板
        </button>
        <button
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]"
          type="button"
          data-test="generate-brief"
          @click="generateBrief"
        >
          <iconify-icon class="text-[14px]" icon="solar:document-add-linear"></iconify-icon>生成简报
        </button>
      </div>
    </section>

    <!-- Implements: [REQ-10] 统一筛选（spec.md#SCN-03：时间、企业、区域、岗位、技能条件），全部板块响应同一筛选 -->
    <section
      class="mt-4 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border border-[#dbe5ef] bg-white px-4 py-3 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
      data-test="filter-section"
    >
      <div class="flex items-center gap-1.5 text-[11px] font-medium text-[#506477]">
        <iconify-icon class="text-[15px] text-[#1d659c]" icon="solar:filter-bold-duotone"></iconify-icon>筛选条件
      </div>
      <span class="h-4 w-px bg-[#e3eaf1]"></span>
      <label class="text-[11px] text-[#7a8a9b]">时间从
        <input
          v-model="filterForm.from"
          class="h-7 min-w-[112px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          type="text"
          data-test="filter-from"
        >
      </label>
      <label class="text-[11px] text-[#7a8a9b]">时间到
        <input
          v-model="filterForm.to"
          class="h-7 min-w-[112px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          type="text"
          data-test="filter-to"
        >
      </label>
      <label class="text-[11px] text-[#7a8a9b]">企业名称
        <input
          v-model="filterForm.enterpriseNames"
          class="h-7 min-w-[138px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          type="text"
          data-test="filter-enterprises"
        >
      </label>
      <label class="text-[11px] text-[#7a8a9b]">城市
        <input
          v-model="filterForm.cities"
          class="h-7 min-w-[112px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          type="text"
          data-test="filter-cities"
        >
      </label>
      <label class="text-[11px] text-[#7a8a9b]">岗位名称
        <input
          v-model="filterForm.jobNames"
          class="h-7 min-w-[100px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          type="text"
          data-test="filter-jobs"
        >
      </label>
      <label class="text-[11px] text-[#7a8a9b]">技能标签 ID
        <input
          v-model="filterForm.standardTagIds"
          class="h-7 min-w-[100px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          type="text"
          data-test="filter-tags"
        >
      </label>
      <button
        class="h-7 rounded bg-[#e9f3fc] px-3 text-[11px] font-medium text-[#135d99] hover:bg-[#dceefa]"
        type="button"
        data-test="filter-apply"
        @click="applyFilter"
      >
        应用筛选
      </button>
      <span class="text-[10px] text-[#8b99a8]">数据口径：去重职位数</span>
      <span class="ml-auto flex items-center gap-1.5 text-[10px] text-[#55728d]" data-test="current-scope">
        <iconify-icon class="text-[13px] text-[#2f7eb9]" icon="solar:database-bold-duotone"></iconify-icon>{{ scopeText }}
      </span>
    </section>

    <!-- Implements: [REQ-10] [AC-12] [AC-13] [AC-14] [AC-15] [AC-22] 四指标卡（spec.md#REQ-10） -->
    <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-4" data-test="metrics-section">
      <!-- AC-12 岗位需求总量：本期数量、同比和环比（REQ-17；零基期“暂无对比”不伪 0%） -->
      <article
        class="relative overflow-hidden rounded-md border border-[#dce5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
        data-test="card-job-demand"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#677b8f]">岗位需求总量</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><span class="text-[11px] text-[#7a8b9d]">本期数量：</span><span class="text-[28px] font-semibold tracking-tight text-[#122d49]">{{ cards?.demandCount }}</span><span class="text-[11px] text-[#7a8b9d]">个</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#edf6ff]">
            <iconify-icon class="text-[18px] text-[#1b6da8]" icon="solar:case-minimalistic-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#edf9f4] px-1.5 py-0.5 text-[10px] font-medium text-[#14835c]">
            <iconify-icon class="text-[11px]" icon="solar:arrow-right-up-linear"></iconify-icon>同比：{{ cards?.demandYoY }}
          </span>
          <span class="text-[10px] text-[#a1acb8]">·</span>
          <span class="text-[10px] text-[#6a7c8f]">环比：{{ cards?.demandMoM }}</span>
        </div>
        <div class="mt-3 h-7 w-full">
          <svg class="h-full w-full" viewBox="0 0 210 28" preserveAspectRatio="none" aria-label="岗位需求近七月上升趋势">
            <path d="M0 24 L30 21 L60 22 L90 16 L120 17 L150 12 L180 9 L210 4" fill="none" stroke="#2d7fba" stroke-width="1.6"></path>
            <path d="M0 24 L30 21 L60 22 L90 16 L120 17 L150 12 L180 9 L210 4 L210 28 L0 28 Z" fill="#2d7fba" opacity="0.07"></path>
          </svg>
        </div>
      </article>

      <!-- AC-13 技能标签热度：去重标签数、新增数、课程未覆盖标签数和按月数量柱状图 -->
      <article
        class="relative overflow-hidden rounded-md border border-[#dce5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
        data-test="card-skill-tags"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#677b8f]">技能标签热度</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><span class="text-[11px] text-[#7a8b9d]">去重标签数：</span><span class="text-[28px] font-semibold tracking-tight text-[#122d49]">{{ cards?.skillTags.distinctCount }}</span><span class="text-[11px] text-[#7a8b9d]">项</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#f1f0ff]">
            <iconify-icon class="text-[18px] text-[#5a63b9]" icon="solar:medal-ribbons-star-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#edf9f4] px-1.5 py-0.5 text-[10px] font-medium text-[#14835c]">
            <iconify-icon class="text-[11px]" icon="solar:arrow-right-up-linear"></iconify-icon>新增标签数：{{ cards?.skillTags.newCount }}
          </span>
          <span class="text-[10px] text-[#a1acb8]">·</span>
          <span class="text-[10px] text-[#6a7c8f]">课程未覆盖标签数：{{ cards?.skillTags.courseUncoveredCount }}</span>
        </div>
        <!-- 按月数量柱状图（AC-13）：原型 CSS 柱，柱高绑定 skillTags.monthly -->
        <div class="mt-3 flex items-end gap-1" data-test="chart-host">
          <template v-if="skillMonthlyBars.length > 0">
            <span
              v-for="bar in skillMonthlyBars"
              :key="bar.month"
              class="flex-1 rounded-sm"
              :style="{ height: bar.height, background: bar.color }"
            ></span>
          </template>
          <p v-else class="w-full text-center text-[10px] text-[#8b9aa9]" data-test="chart-empty">无匹配数据</p>
        </div>
      </article>

      <!-- AC-14 AI 协同岗位占比：分母=全部岗位需求，展示进度与 PP 差值（+X.XX个百分点透传）；
           ratio=null → “不可计算”空态而非 0%（plan.md#3.5 附注） -->
      <article
        class="relative overflow-hidden rounded-md border border-[#dce5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
        data-test="card-ai-collaboration"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#677b8f]">AI 协同岗位占比</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><template v-if="cards?.ai.ratio != null"><span class="text-[11px] text-[#7a8b9d]">AI 协同岗位占比：</span><span class="text-[28px] font-semibold tracking-tight text-[#122d49]">{{ cards.ai.ratio }}</span></template><span v-else class="text-[11px] text-[#7a8b9d]">AI 协同岗位占比：不可计算</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#edf9f6]">
            <iconify-icon class="text-[18px] text-[#1a8a77]" icon="solar:cpu-bolt-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#edf9f4] px-1.5 py-0.5 text-[10px] font-medium text-[#14835c]">
            <iconify-icon class="text-[11px]" icon="solar:arrow-right-up-linear"></iconify-icon>PP 差值：{{ cards?.ai.pp }}
          </span>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <div class="h-1.5 flex-1 overflow-hidden rounded-full bg-[#edf2f6]">
            <div
              v-if="cards?.ai.ratio != null"
              class="h-full rounded-full bg-[#1f8d7a]"
              data-test="ai-progress"
              :style="{ width: cards.ai.ratio }"
            ></div>
          </div>
          <span class="num text-[10px] font-medium text-[#417364]">AI 协同岗位：{{ cards?.ai.numerator }} / {{ cards?.ai.denominator }}</span>
        </div>
      </article>

      <!-- AC-15 数据覆盖企业：去重企业数、季度新增数、覆盖城市数和目标企业覆盖率；清单为空“暂无覆盖率” -->
      <article
        class="relative overflow-hidden rounded-md border border-[#dce5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
        data-test="card-enterprises"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#677b8f]">数据覆盖企业</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><span class="text-[11px] text-[#7a8b9d]">去重企业数：</span><span class="text-[28px] font-semibold tracking-tight text-[#122d49]">{{ cards?.enterprises.distinctCount }}</span><span class="text-[11px] text-[#7a8b9d]">家</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#fff8e9]">
            <iconify-icon class="text-[18px] text-[#ad7a13]" icon="solar:buildings-2-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#edf9f4] px-1.5 py-0.5 text-[10px] font-medium text-[#14835c]">
            <iconify-icon class="text-[11px]" icon="solar:add-circle-linear"></iconify-icon>季度新增数：{{ cards?.enterprises.quarterlyNewCount }}
          </span>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <div class="flex -space-x-1.5">
            <span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#dbeafe] text-[8px] text-[#205b8e]">软</span>
            <span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#dcfce7] text-[8px] text-[#237451]">数</span>
            <span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#fef3c7] text-[8px] text-[#946312]">智</span>
            <span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#ede9fe] text-[8px] text-[#5d4ea0]">云</span>
          </div>
          <span class="text-[10px] text-[#6e8093]">覆盖城市数：{{ cards?.enterprises.cityCount }} · 目标企业覆盖率：{{ cards?.enterprises.coverage }}</span>
        </div>
      </article>

      <p v-if="metricsLoading" class="state-info" role="status">加载中</p>
      <p v-if="metricsError !== ''" class="state-error" role="alert" data-test="metrics-error">{{ metricsError }}</p>
    </section>

    <!-- 趋势与技能热度（原型 grid-cols-12：8+4） -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- Implements: [REQ-11] [AC-16] [AC-22] 软件岗位趋势：近 3/12 个月、按发布时间逐月新增、月环比、分类总量与同比、缺失发布时间显式标记 -->
      <article
        class="col-span-12 rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-8"
        data-test="trend-section"
      >
        <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[#edf2f7] px-4 py-3.5">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">软件岗位趋势</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">软件和信息技术产业 · 月度有效职位数</p>
            </div>
          </div>
          <div class="flex items-center gap-3">
            <div class="flex items-center gap-3 text-[10px] text-[#6b7e91]">
              <span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#1e67a3]"></span>软件研发</span>
              <span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#24a08b]"></span>数据与 AI</span>
              <span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#8a9bb0]"></span>测试运维</span>
            </div>
            <div class="flex rounded border border-[#dce5ee] bg-[#f7f9fb] p-0.5">
              <button
                type="button"
                class="rounded px-2 py-1 text-[10px]"
                :class="trendMonths === 12 ? 'bg-white font-medium text-[#1d5c8f] shadow-sm' : 'text-[#7b8b9b]'"
                data-test="trend-months-12"
                @click="selectTrendMonths(12)"
              >
                近 12 个月
              </button>
              <button
                type="button"
                class="rounded px-2 py-1 text-[10px]"
                :class="trendMonths === 3 ? 'bg-white font-medium text-[#1d5c8f] shadow-sm' : 'text-[#7b8b9b]'"
                data-test="trend-months-3"
                @click="selectTrendMonths(3)"
              >
                近 3 个月
              </button>
            </div>
          </div>
        </div>
        <div class="px-3 pb-2 pt-3">
          <p v-if="trendLoading" class="state-info" role="status">加载中</p>
          <p v-if="trendError !== ''" class="state-error" role="alert" data-test="trend-error">{{ trendError }}</p>
          <template v-if="trend !== null">
            <div data-test="chart-host">
              <svg
                v-if="trendChart !== null"
                class="h-[252px] w-full"
                viewBox="0 0 820 252"
                role="img"
                :aria-label="`近 ${trendMonths} 个月长三角软件岗位需求趋势折线图`"
              >
                <defs>
                  <linearGradient id="areaBlue" x1="0" x2="0" y1="0" y2="1">
                    <stop offset="0%" stop-color="#1f68a5" stop-opacity="0.16"></stop>
                    <stop offset="100%" stop-color="#1f68a5" stop-opacity="0"></stop>
                  </linearGradient>
                </defs>
                <g stroke="#e8eef4" stroke-width="1">
                  <line x1="58" x2="796" y1="26" y2="26"></line>
                  <line x1="58" x2="796" y1="70" y2="70"></line>
                  <line x1="58" x2="796" y1="114" y2="114"></line>
                  <line x1="58" x2="796" y1="158" y2="158"></line>
                  <line x1="58" x2="796" y1="202" y2="202"></line>
                </g>
                <g fill="#8999a9" font-size="9.5" text-anchor="end">
                  <text v-for="tick in trendChart.yTicks" :key="tick.y" x="47" :y="tick.y + 3">{{ tick.label }}</text>
                </g>
                <g fill="#8494a5" font-size="9">
                  <text v-for="point in trendChart.points" :key="point.month" text-anchor="middle" :x="point.x" y="229">{{ point.label }}</text>
                </g>
                <path :d="trendChart.area" fill="url(#areaBlue)"></path>
                <path
                  class="draw-line"
                  :d="trendChart.line"
                  fill="none"
                  stroke="#1e67a3"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  stroke-width="2.2"
                ></path>
                <g fill="#ffffff" stroke="#1e67a3" stroke-width="1.8">
                  <circle v-for="point in trendChart.points.slice(-4)" :key="point.month" :cx="point.x" :cy="point.y" r="3.3"></circle>
                </g>
                <g>
                  <rect fill="#0e3f69" height="26" rx="3" width="126" x="622" y="38"></rect>
                  <text fill="#cde5f8" font-size="8.5" text-anchor="middle" x="685" y="49">{{ trendChart.latest.month }} 新增岗位</text>
                  <text fill="#ffffff" font-size="10" font-weight="600" text-anchor="middle" x="685" y="59">+{{ trendChart.latest.softwareCount }} · 环比 {{ trendChart.latest.momText }}</text>
                </g>
              </svg>
              <p v-else class="py-16 text-center text-[11px] text-[#8b9aa9]" data-test="chart-empty">无匹配数据</p>
            </div>
            <!-- 分类总量与同比（原型三栏 stat 条） -->
            <div v-if="trend.categories.length > 0" class="mx-1 mt-1 grid grid-cols-3 divide-x divide-[#e7edf4] rounded bg-[#f8fafc] py-2.5">
              <div v-for="row in trend.categories" :key="row.label" class="px-3">
                <div class="text-[10px] text-[#8493a3]">{{ row.label }} 岗位</div>
                <div class="mt-1 text-[11px] font-medium text-[#173650]" data-test="trend-category-row">{{ row.label }} 总量：{{ row.count }} 同比：{{ row.yoyText }}</div>
              </div>
            </div>
            <!-- 逐月新增有效职位与月环比（AC-16） -->
            <div class="mx-1 mt-2">
              <p
                v-for="row in trend.monthly"
                :key="row.month"
                class="border-b border-dashed border-[#e7edf4] py-1.5 text-[10px] text-[#43586c] last:border-b-0"
                data-test="trend-month-row"
              >
                {{ row.month }} 新增有效职位：{{ row.softwareCount }} 环比：{{ row.momText }}
              </p>
              <p class="py-1.5 text-[10px] text-[#43586c]">缺失发布时间记录数：{{ trend.missingPublishTimeCount }}</p>
            </div>
            <!-- STATE-22/AC-16 发布时间缺失标记：缺失记录不进入趋势，进入其他统计并标记缺失 -->
            <p v-if="trend.missingPublishTimeCount > 0" class="state-warning" data-test="trend-missing-publish">
              发布时间缺失：{{ trend.missingPublishTimeCount }} 条记录不计入趋势分析，已计入其他统计并标记缺失
            </p>
          </template>
        </div>
      </article>

      <!-- Implements: [REQ-12] [AC-17] 技能热度排行榜：各因子得分/综合得分后端格式化字符串透传，
           无可用薪资标记“评分口径不同、可比性较弱”，不以默认值冒充真实薪资 -->
      <article
        class="col-span-12 rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-4"
        data-test="hotness-section"
      >
        <div class="flex items-center justify-between border-b border-[#edf2f7] px-4 py-3.5">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">技能热度排行榜</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">综合需求频次、薪资溢价与增长率</p>
            </div>
          </div>
          <router-link class="flex items-center gap-1 text-[10px] text-[#236b9f] hover:text-[#0e4774]" to="/analysis/jobs">
            查看全部<iconify-icon class="text-[12px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
          </router-link>
        </div>
        <div class="px-4 py-3.5">
          <p v-if="hotnessLoading" class="state-info" role="status">加载中</p>
          <p v-if="hotnessError !== ''" class="state-error" role="alert" data-test="hotness-error">{{ hotnessError }}</p>
          <template v-if="hotness !== null">
            <p v-if="hotness.items.length === 0" class="state-info" data-test="hotness-empty">无匹配数据</p>
            <div v-else class="space-y-2.5">
              <div v-for="(item, index) in hotness.items" :key="item.tagId" data-test="hotness-row">
                <div class="flex items-center justify-between gap-2">
                  <span class="truncate text-[11px] text-[#354f67]"><span class="num mr-1.5 text-[9px] text-[#9aa7b4]">{{ String(index + 1).padStart(2, '0') }}</span>{{ item.tagName }}</span>
                  <span class="num shrink-0 text-[10px] font-medium text-[#16825b]">{{ item.score }}</span>
                </div>
                <div class="mt-1.5 flex items-center gap-2">
                  <div class="h-1.5 flex-1 overflow-hidden rounded-full bg-[#edf2f6]">
                    <div class="h-full rounded-full bg-[#175f97]" :style="{ width: hotnessBarWidth(item.score) }"></div>
                  </div>
                </div>
                <div class="mt-1 text-[9px] text-[#8d9baa]">综合得分：{{ item.score }} · 频次得分：{{ item.frequencyScore }} · 薪资溢价得分：{{ item.salaryFactorAvailable ? (item.salaryPremiumScore ?? '无可用薪资') : '无可用薪资' }} · 需求同比增速得分：{{ item.growthScore }}<span v-if="item.comparabilityWeak"> · 评分口径不同、可比性较弱</span></div>
              </div>
            </div>
            <p class="pager-info">第 {{ hotness.page }} 页 / 共 {{ hotnessTotalPages }} 页（共 {{ hotness.total }} 条）</p>
            <div class="pager">
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#d6e2ec] px-2.5 text-[10px] text-[#315c7f] hover:bg-[#f6f9fc]"
                data-test="hotness-prev"
                :disabled="hotness.page <= 1"
                @click="goHotnessPage(hotness.page - 1)"
              >
                上一页
              </button>
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#d6e2ec] px-2.5 text-[10px] text-[#315c7f] hover:bg-[#f6f9fc]"
                data-test="hotness-next"
                :disabled="hotness.page >= hotnessTotalPages"
                @click="goHotnessPage(hotness.page + 1)"
              >
                下一页
              </button>
            </div>
          </template>
        </div>
      </article>
    </section>

    <!-- 区域、预警、AI（原型 grid-cols-12：5+4+3） -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- Implements: [REQ-13] [AC-18] 区域对比：城市岗位数、本地标签、区域极差=最大值-最小值（不展示倍数）；
           学校所在城市未配置时明确提示，不得按个人账户猜测本地城市 -->
      <article
        class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] lg:col-span-5"
        data-test="region-section"
      >
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">区域对比</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">重点城市 · 有效职位数</p>
            </div>
          </div>
          <span class="rounded-sm border border-[#dbe7f2] bg-[#f8fbfe] px-2 py-1 text-[9px] text-[#5f7b92]">单位：个</span>
        </div>
        <p v-if="regionLoading" class="state-info" role="status">加载中</p>
        <p v-if="regionError !== ''" class="state-error" role="alert" data-test="region-error">{{ regionError }}</p>
        <template v-if="region !== null">
          <p v-if="!region.schoolCityConfigured" class="state-warning" data-test="region-city-unconfigured">
            学校所在城市未配置，无法标记本地城市（不得按个人账户猜测本地城市）
          </p>
          <p v-if="regionBars.length === 0" class="state-info">无匹配数据</p>
          <div v-else class="mt-4 space-y-3">
            <div
              v-for="bar in regionBars"
              :key="bar.city"
              :class="bar.local ? 'rounded-sm bg-[#f2f8fe] px-1 py-1' : ''"
              data-test="region-city-row"
            >
              <div class="flex items-center justify-between text-[10px]">
                <span class="flex items-center gap-1.5" :class="bar.local ? 'font-medium text-[#165783]' : 'text-[#3f576d]'">
                  <span class="num text-[9px]" :class="bar.local ? 'text-[#84a0b5]' : 'text-[#a0acb8]'">{{ bar.rank }}</span>{{ bar.city }} 岗位数：{{ bar.count }}<span
                    v-if="bar.local"
                    class="rounded-sm bg-[#dceefc] px-1 text-[8px] font-normal text-[#196496]"
                  >本地</span>
                </span>
              </div>
              <div class="mt-1.5 h-2 overflow-hidden rounded-sm" :class="bar.local ? 'bg-[#dceaf4]' : 'bg-[#eef3f7]'">
                <div class="h-full rounded-sm" :style="{ width: bar.width, background: bar.color }"></div>
              </div>
            </div>
          </div>
          <div class="mt-3 flex items-center justify-between border-t border-[#eef2f6] pt-2.5 text-[9px] text-[#8b99a8]">
            <span v-if="region.regionExtremum !== null">区域极差：{{ region.regionExtremum }}</span>
            <router-link class="text-[#236c9e] hover:underline" to="/analysis/jobs">城市下钻</router-link>
          </div>
        </template>
      </article>

      <!-- 原型「新兴技能预警」（演示静态数据） -->
      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] lg:col-span-4">
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#b56728]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">新兴技能预警</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">需求增速超过课程供给能力</p>
            </div>
          </div>
          <span class="flex items-center gap-1 rounded-sm bg-[#fff7ec] px-2 py-1 text-[9px] text-[#a2641d]"><span class="h-1.5 w-1.5 rounded-full bg-[#e3a13b]"></span>4 项需关注</span>
        </div>
        <div class="mt-3 divide-y divide-[#eef2f6]">
          <div class="py-2.5">
            <div class="flex items-start justify-between gap-2"><div><div class="text-[11px] font-medium text-[#324c62]">AI Agent 开发</div><div class="mt-1 flex items-center gap-1.5 text-[9px] text-[#8d9baa]"><span class="rounded-sm bg-[#fdeeea] px-1 text-[#ad4f3c]">高预警</span>课程覆盖率 32%</div></div><span class="num text-[11px] font-semibold text-[#bb5437]">+28.4%</span></div>
          </div>
          <div class="py-2.5">
            <div class="flex items-start justify-between gap-2"><div><div class="text-[11px] font-medium text-[#324c62]">RAG 工程与知识库</div><div class="mt-1 flex items-center gap-1.5 text-[9px] text-[#8d9baa]"><span class="rounded-sm bg-[#fdeeea] px-1 text-[#ad4f3c]">高预警</span>课程覆盖率 28%</div></div><span class="num text-[11px] font-semibold text-[#bb5437]">+25.1%</span></div>
          </div>
          <div class="py-2.5">
            <div class="flex items-start justify-between gap-2"><div><div class="text-[11px] font-medium text-[#324c62]">数据安全与合规</div><div class="mt-1 flex items-center gap-1.5 text-[9px] text-[#8d9baa]"><span class="rounded-sm bg-[#fff6e6] px-1 text-[#976518]">中预警</span>课程覆盖率 45%</div></div><span class="num text-[11px] font-semibold text-[#aa7422]">+18.7%</span></div>
          </div>
          <div class="py-2.5">
            <div class="flex items-start justify-between gap-2"><div><div class="text-[11px] font-medium text-[#324c62]">云成本优化（FinOps）</div><div class="mt-1 flex items-center gap-1.5 text-[9px] text-[#8d9baa]"><span class="rounded-sm bg-[#fff6e6] px-1 text-[#976518]">中预警</span>课程覆盖率 38%</div></div><span class="num text-[11px] font-semibold text-[#aa7422]">+16.9%</span></div>
          </div>
        </div>
        <div class="mt-1 flex items-start gap-1.5 rounded-sm bg-[#fbf8f2] px-2.5 py-2 text-[9px] leading-4 text-[#7d6f5b]">
          <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#b38743]" icon="solar:info-circle-linear"></iconify-icon>
          建议在 2027 级培养方案中优先补充 Agent 工程与 RAG 实践模块。
        </div>
      </article>

      <!-- Implements: [REQ-14] [AC-19] 软件岗位 AI 协同占比（环形图）：分母仅为三类并集全部软件相关岗位需求，
           不与指标卡分母混用（INV-14）；无软件相关岗位显示“无匹配数据”不计算占比（禁伪 0%） -->
      <article
        class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] lg:col-span-3"
        data-test="ring-section"
      >
        <div class="flex items-center gap-2.5">
          <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
          <div>
            <h3 class="text-[13px] font-semibold text-[#17344f]">AI 协同岗位结构</h3>
            <p class="mt-0.5 text-[10px] text-[#8b9aa9]">占全部软件岗位比例</p>
          </div>
        </div>
        <p v-if="ringLoading" class="state-info" role="status">加载中</p>
        <p v-if="ringError !== ''" class="state-error" role="alert" data-test="ring-error">{{ ringError }}</p>
        <template v-if="ring !== null">
          <div data-test="chart-host">
            <template v-if="ring.state === 'VALUE' && ringArc !== null">
              <div class="mt-3 grid place-items-center">
                <div class="relative h-[132px] w-[132px]">
                  <svg class="h-full w-full -rotate-90" viewBox="0 0 140 140" role="img" :aria-label="`AI协同岗位占比${ring.ratio}`">
                    <circle cx="70" cy="70" fill="none" r="52" stroke="#edf2f6" stroke-width="13"></circle>
                    <circle cx="70" cy="70" fill="none" r="52" stroke="#1e6c9f" :stroke-dasharray="ringArc.collaborativeDash" stroke-linecap="butt" stroke-width="13"></circle>
                    <circle cx="70" cy="70" fill="none" r="52" stroke="#45a294" :stroke-dasharray="ringArc.nonCollaborativeDash" :stroke-dashoffset="ringArc.nonCollaborativeOffset" stroke-linecap="butt" stroke-width="13"></circle>
                  </svg>
                  <div class="absolute inset-0 grid place-items-center text-center">
                    <div>
                      <div class="num text-[24px] font-semibold leading-none text-[#173650]">{{ ring.ratio }}</div>
                      <div class="mt-1 text-[9px] text-[#8192a2]">AI 协同岗位</div>
                    </div>
                  </div>
                </div>
              </div>
            </template>
            <p v-else class="py-10 text-center text-[11px] text-[#8b9aa9]" data-test="chart-empty">无匹配数据</p>
          </div>
          <div v-if="ring.state === 'VALUE'" class="mt-2 space-y-2 text-[10px]">
            <div class="flex items-center justify-between"><span class="flex items-center gap-1.5 text-[#5e7285]"><span class="h-1.5 w-1.5 rounded-sm bg-[#1e6c9f]"></span>软件岗位 AI 协同占比：{{ ring.ratio }}</span></div>
            <div class="flex items-center justify-between"><span class="flex items-center gap-1.5 text-[#5e7285]"><span class="h-1.5 w-1.5 rounded-sm bg-[#45a294]"></span>AI 协同软件岗位：{{ ring.collaborativeCount }}</span></div>
            <div class="flex items-center justify-between"><span class="flex items-center gap-1.5 text-[#5e7285]"><span class="h-1.5 w-1.5 rounded-sm bg-[#8099ae]"></span>非协同软件岗位：{{ ring.nonCollaborativeCount }}</span></div>
            <div class="border-t border-[#edf2f6] pt-2 text-[#7c8c9c]">分母：全部软件相关岗位需求（软件研发、数据与 AI、测试运维三类并集）</div>
          </div>
        </template>
      </article>
    </section>

    <!-- 岗位明细与数据源（原型 grid-cols-12：8+4） -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- Implements: [REQ-15] [AC-20] [AC-22] 岗位需求明细：按基础清洗精确分组的数量与同比（零基期“暂无对比”），后端降序透传 -->
      <article
        class="col-span-12 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-8"
        data-test="jobs-section"
      >
        <div class="flex items-center justify-between border-b border-[#edf2f7] px-4 py-3.5">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">重点岗位需求明细</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">按岗位需求量与同比综合排序</p>
            </div>
          </div>
          <router-link
            class="flex items-center gap-1 rounded border border-[#d6e2ec] px-2.5 py-1.5 text-[10px] text-[#315c7f] hover:bg-[#f6f9fc]"
            to="/analysis/jobs"
          >
            进入岗位分析<iconify-icon class="text-[11px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
          </router-link>
        </div>
        <p v-if="jobsLoading" class="state-info" role="status">加载中</p>
        <p v-if="jobsError !== ''" class="state-error" role="alert" data-test="jobs-error">{{ jobsError }}</p>
        <template v-if="jobs !== null">
          <p v-if="jobs.rows.length === 0" class="state-info" data-test="jobs-empty">无匹配数据</p>
          <div v-else class="overflow-x-auto">
            <table class="w-full min-w-[720px] border-collapse text-left">
              <thead>
                <tr class="bg-[#f7f9fb] text-[10px] text-[#718396]">
                  <th class="px-4 py-2.5 font-medium">岗位名称</th>
                  <th class="px-3 py-2.5 text-right font-medium">需求量</th>
                  <th class="px-3 py-2.5 text-right font-medium">同比</th>
                </tr>
              </thead>
              <tbody class="divide-y divide-[#edf2f6] text-[10.5px] text-[#43586c]">
                <tr v-for="row in jobs.rows" :key="row.name" class="hover:bg-[#fafcfe]" data-test="job-row">
                  <td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">{{ row.name }}</div></td>
                  <td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">需求数量：{{ row.count }}</td>
                  <td class="num px-3 py-2.5 text-right" :class="jobRowYoyText(row) === '暂无对比' ? 'text-[#8a98a7]' : 'text-[#16815b]'">同比：{{ jobRowYoyText(row) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="flex items-center justify-between border-t border-[#edf2f7] px-4 py-2 text-[9px] text-[#93a1af]">
            <span>展示 {{ jobs.rows.length }} / {{ jobs.totalCount }} 个重点岗位</span>
            <span>更新于 2026-11-12</span>
          </div>
          <div class="px-4 py-2">
            <p class="pager-info">第 {{ jobsPage }} 页 / 共 {{ jobsTotalPages }} 页（共 {{ jobs.totalCount }} 条）</p>
            <div class="pager">
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#d6e2ec] px-2.5 text-[10px] text-[#315c7f] hover:bg-[#f6f9fc]"
                data-test="jobs-prev"
                :disabled="jobsPage <= 1"
                @click="goJobsPage(jobsPage - 1)"
              >
                上一页
              </button>
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#d6e2ec] px-2.5 text-[10px] text-[#315c7f] hover:bg-[#f6f9fc]"
                data-test="jobs-next"
                :disabled="jobsPage >= jobsTotalPages"
                @click="goJobsPage(jobsPage + 1)"
              >
                下一页
              </button>
            </div>
          </div>
        </template>
      </article>

      <div class="col-span-12 space-y-4 xl:col-span-4">
        <!-- 原型「数据覆盖与质量」（演示静态数据） -->
        <article class="rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
          <div class="flex items-center justify-between">
            <div class="flex items-center gap-2.5">
              <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
              <div>
                <h3 class="text-[13px] font-semibold text-[#17344f]">数据覆盖与质量</h3>
                <p class="mt-0.5 text-[10px] text-[#8b9aa9]">12 个数据源 · 最近同步 02:30</p>
              </div>
            </div>
            <span class="rounded-sm border border-[#bfe3d4] bg-[#f2fbf7] px-2 py-1 text-[9px] font-medium text-[#177f59]">质量 96.4</span>
          </div>
          <div class="mt-3 space-y-2.5">
            <div>
              <div class="flex items-center justify-between text-[10px]"><span class="text-[#4e667b]">主流招聘平台</span><span class="num text-[#738699]">8 个 · 92.1%</span></div>
              <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#eff3f6]"><div class="h-full w-[92%] rounded-full bg-[#1e67a3]"></div></div>
            </div>
            <div>
              <div class="flex items-center justify-between text-[10px]"><span class="text-[#4e667b]">重点产业园区</span><span class="num text-[#738699]">42 个 · 88.7%</span></div>
              <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#eff3f6]"><div class="h-full w-[89%] rounded-full bg-[#2d7fb4]"></div></div>
            </div>
            <div>
              <div class="flex items-center justify-between text-[10px]"><span class="text-[#4e667b]">企业招聘官网</span><span class="num text-[#738699]">286 家 · 84.3%</span></div>
              <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#eff3f6]"><div class="h-full w-[84%] rounded-full bg-[#4193bd]"></div></div>
            </div>
            <div>
              <div class="flex items-center justify-between text-[10px]"><span class="text-[#4e667b]">行业协会与统计公报</span><span class="num text-[#738699]">18 项 · 97.6%</span></div>
              <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#eff3f6]"><div class="h-full w-[98%] rounded-full bg-[#4ca394]"></div></div>
            </div>
          </div>
          <div class="mt-3 rounded-sm border border-[#e5edf4] bg-[#f8fbfd] p-2.5">
            <div class="flex items-center justify-between">
              <span class="text-[10px] font-medium text-[#4b657b]">最近导入任务</span>
              <router-link class="text-[9px] text-[#236a9b] hover:underline" to="/imports">查看全部</router-link>
            </div>
            <div class="mt-2 flex items-center justify-between text-[9px]">
              <span class="truncate pr-2 text-[#7c8d9d]">2026Q3_招聘数据补充批次.xlsx</span>
              <span class="shrink-0 rounded-sm bg-[#eaf7f1] px-1.5 py-0.5 text-[#19805c]">已完成</span>
            </div>
            <div class="mt-1.5 flex items-center justify-between text-[9px]">
              <span class="truncate pr-2 text-[#7c8d9d]">苏州市软件园企业名录.csv</span>
              <span class="shrink-0 rounded-sm bg-[#eef4fa] px-1.5 py-0.5 text-[#316c96]">分析中</span>
            </div>
          </div>
          <button
            class="mt-3 flex h-8 w-full items-center justify-center gap-1.5 rounded border border-[#d2e0eb] bg-white text-[10px] font-medium text-[#2f6083] hover:bg-[#f7fafc]"
            type="button"
            data-test="download-quality-report"
            @click="downloadQualityReport"
          >
            <iconify-icon class="text-[13px]" icon="solar:document-text-linear"></iconify-icon>下载数据质量报告
          </button>
        </article>

        <!-- Implements: [REQ-27] [AC-35] 课程覆盖与缺口：按相同标准技能标签展示覆盖与缺口；
             数据不足明确提示无法形成完整匹配结论，不伪造覆盖/缺口结论 -->
        <article
          class="rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
          data-test="course-section"
        >
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">课程覆盖与缺口</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">按相同标准技能标签比对课程与岗位需求</p>
            </div>
          </div>
          <!-- NAV-06（FLOW-07 图表钻取）：进入完整课程匹配分析（SCR-12） -->
          <p class="mt-2 text-[10px] font-medium" data-test="course-drill">
            <router-link class="text-[#236b9f] hover:text-[#0e4774]" to="/analysis/course-matching">查看完整课程匹配分析</router-link>
          </p>
          <p v-if="courseLoading" class="state-info" role="status">加载中</p>
          <p v-if="courseError !== ''" class="state-error" role="alert" data-test="course-error">{{ courseError }}</p>
          <template v-if="course !== null">
            <p v-if="course.coveredTags.length === 0 && course.gapTags.length === 0" class="state-info" data-test="course-empty">无匹配数据</p>
            <template v-else>
              <h4 class="mt-2 text-[11px] font-semibold text-[#354f67]">课程已覆盖技能标签</h4>
              <ul class="mt-1.5 space-y-1.5">
                <li
                  v-for="tag in course.coveredTags"
                  :key="tag.standardTagId"
                  class="rounded-sm bg-[#eef5fb] px-1.5 py-1 text-[9px] text-[#34668a]"
                  data-test="course-covered-row"
                >
                  {{ tag.tagName }}（需求数量：{{ tag.demandCount }}）
                </li>
              </ul>
              <h4 class="mt-2.5 text-[11px] font-semibold text-[#354f67]">课程缺口技能标签</h4>
              <ul class="mt-1.5 space-y-1.5">
                <li
                  v-for="tag in course.gapTags"
                  :key="tag.standardTagId"
                  class="rounded-sm bg-[#fff4f1] px-1.5 py-1 text-[9px] text-[#ab4d35]"
                  data-test="course-gap-row"
                >
                  {{ tag.tagName }}（需求数量：{{ tag.demandCount }}）
                </li>
              </ul>
            </template>
            <p class="mt-2 text-[10px] text-[#6a7c8f]">数据充分性：{{ course.dataSufficient ? '充分' : '不足' }}</p>
            <p v-if="!course.dataSufficient" class="state-warning" data-test="course-insufficient">
              数据不足，无法形成完整匹配结论{{ course.dataSufficiencyNote === '' ? '' : `：${course.dataSufficiencyNote}` }}
            </p>
          </template>
        </article>
      </div>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#dde6ef] pt-3 text-[9px] text-[#8b99a7]">
      <span>产业数据库与人才需求预测系统 · 南京工业职业技术大学计算机与软件学院（人工智能学院）</span>
      <span>数据周期 2026 Q3 · 统计口径：长三角 27 城 · 仅供专业建设决策参考</span>
    </footer>
  </section>
</template>

<style scoped>
/* 墨刀原型 dashboard.html <style> 内容区自定义类（SVG 字体与 draw-line 动画） */
svg text {
  font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
.draw-line {
  stroke-dasharray: 1200;
  animation: draw 1.15s ease-out both;
}
@keyframes draw {
  from {
    stroke-dashoffset: 1200;
  }
  to {
    stroke-dashoffset: 0;
  }
}
.pager-info {
  margin: 0;
  font-size: 10px;
  color: #8b99a8;
}
.pager {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}
</style>
