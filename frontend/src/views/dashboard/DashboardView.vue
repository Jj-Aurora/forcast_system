<!-- Implements: [REQ-10] [REQ-12] [REQ-13] [REQ-14] [REQ-15] [REQ-27] [AC-12] [AC-17] [AC-19] [AC-22] 产业数据看板页（tasks.md T308）
     来源：spec.md#REQ-10/12~15（四指标卡与五板块）、spec.md#AC-12~15/17~20/22、spec.md#REQ-17/INV-13/INV-14（零基期“暂无对比”、
     PP/百分数/评分/极差均为后端格式化结果透传，前端不重算仅格式呈现）、spec.md#REQ-27/AC-35（课程覆盖与缺口、数据不足明确提示）、
     plan.md#3.1（统一筛选、每个异步区块独立 loading/error/empty、图表仅消费后端指标）、
     plan.md#3.5 附注（无数据/不可计算/远程失败三态显式可区分，禁伪 0%）。
     「软件岗位趋势」卡片（REQ-11/AC-16，setTrend→selectTrendMonths）按 2026-12-11 用户裁决删除，
     GET /dashboard/software-trend 与 dashboardClient.getSoftwareTrend 保留为预留接口（spec.md#REQ-11 已标注）。
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） dashboard.html <main> 内容区复刻（Tailwind 工具类 + solar:* 图标 + 静态 SVG 图表照抄，
     图表数据位以 Mock 返回值替换静态值）；原型脚本函数映射为 Vue 方法（applyDashboardFilters→applyFilter；
     原型导出看板/生成简报/下载数据质量报告为无后端接口的演示操作，
     按 2026-12-10 裁决删除；「新兴技能预警」「数据覆盖与质量」为演示静态数据，同样删除）。 -->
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
  targetCoverage,
  toComparisonDisplay,
  toRingDisplay,
  type DashboardMetrics,
  type RegionComparison,
  type RingDisplay,
  type SkillHotnessItem,
} from '../../services/dashboardClient';
import {
  getCourseMatching,
  getJobDemand,
  queryAnalysis,
  toJobDemandDisplay,
  type CourseMatchingView,
  type JobDemandDisplay,
  type JobDemandView,
} from '../../services/analysisClient';
import { listSkillTags, type SkillTagView } from '../../services/tagAdminClient';
import { useToast } from '../../composables/useToast';

const PAGE_SIZE = 10;

const toast = useToast();

/** 原型技能柱状图渐变色（dashboard.html KPI 技能卡） */
const SKILL_BAR_COLORS = ['#5961c0', '#5963c0', '#5963c0', '#5965c0', '#5966c0', '#5967c0', '#6773c5'];

/** 原型区域条形图色阶（dashboard.html 区域岗位需求对比） */
const REGION_BAR_COLORS = ['#a2c3dc', '#91b8d5', '#86acca', '#8bb7d3', '#79a0c0', '#7198b6'];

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

// —— 四指标卡展示模型（REQ-10）：转换在加载内完成，契约违背显式进入错误态，不静默渲染 ——
interface CardDisplay {
  demandCount: number;
  demandYoY: string;
  demandMoM: string;
  skillTags: DashboardMetrics['skillTags'];
  ai: { numerator: number; denominator: number; ratio: string | null; pp: string };
  enterprises: { distinctCount: number; quarterlyNewCount: number; cityCount: number; coverage: string };
}

// —— 统一筛选（plan.md#3.1 统一筛选，全部板块响应同一筛选；spec.md#SCN-03 时间/企业/区域/岗位/技能条件）——
// 2026-12-12 用户裁决：筛选框全部改为下拉（单选+「不限/全部」）；企业/城市/岗位选项=数据去重值（POST /analysis/query），
// 技能标签选项=标准词表（显示名称、值为 ID，standardTagIds 契约不变），时间按月选择（时间从=月首日、时间到=月末日）。
const filterForm = reactive({ from: '', to: '', enterpriseNames: '', cities: '', jobNames: '', standardTagIds: '' });
const appliedFilter = ref<AnalysisFilter | undefined>(undefined);

const filterOptions = ref<{ enterprises: string[]; cities: string[]; jobs: string[]; tags: SkillTagView[] }>({
  enterprises: [],
  cities: [],
  jobs: [],
  tags: [],
});
const filterOptionsError = ref('');

/** 时间下拉月历（2024-01~2028-12 静态边界，对齐生成弹窗 GEN_PERIOD_YEARS 先例）：label=yyyy-MM，from 取月首日、to 取月末日 */
const MONTH_OPTIONS = Array.from({ length: 60 }, (_, index) => {
  const year = 2024 + Math.floor(index / 12);
  const month = (index % 12) + 1;
  const mm = String(month).padStart(2, '0');
  const lastDay = String(new Date(year, month, 0).getDate()).padStart(2, '0');
  return { label: `${year}-${mm}`, from: `${year}-${mm}-01`, to: `${year}-${mm}-${lastDay}` };
});

function singleValue(raw: string): string[] | undefined {
  return raw === '' ? undefined : [raw];
}

function buildFilter(): AnalysisFilter | undefined {
  const filter: AnalysisFilter = {
    from: filterForm.from || undefined,
    to: filterForm.to || undefined,
    enterpriseNames: singleValue(filterForm.enterpriseNames),
    cities: singleValue(filterForm.cities),
    jobNames: singleValue(filterForm.jobNames),
    standardTagIds: singleValue(filterForm.standardTagIds),
  };
  return Object.values(filter).some((value) => value !== undefined) ? filter : undefined;
}

/** 筛选项下拉选项加载（失败显式：错误文案进筛选条，不静默留空） */
async function loadFilterOptions(): Promise<void> {
  filterOptionsError.value = '';
  try {
    const [companies, cities, jobs, tags] = await Promise.all([
      queryAnalysis({ dimension: 'company' }),
      queryAnalysis({ dimension: 'city' }),
      queryAnalysis({ dimension: 'jobName' }),
      listSkillTags(),
    ]);
    filterOptions.value = {
      enterprises: companies.items.map((item) => item.key),
      cities: cities.items.map((item) => item.key),
      jobs: jobs.items.map((item) => item.key),
      tags,
    };
  } catch (error) {
    filterOptionsError.value = toUserMessage(error);
  }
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
  return Promise.all([loadMetrics(), loadHotness(), loadRegion(), loadRing(), loadJobs(), loadCourse()]);
}

// Implements: [REQ-10] [AC-12] 统一筛选变化 → 四指标卡与五板块按同一 AnalysisFilter 重新查询（原型 applyDashboardFilters 等价）
async function applyFilter(): Promise<void> {
  appliedFilter.value = buildFilter();
  hotnessPage.value = 1;
  jobsPage.value = 1;
  await loadAll();
  toast.showToast(`筛选已应用：${filterSummary(appliedFilter.value)}`);
}

async function goHotnessPage(page: number): Promise<void> {
  hotnessPage.value = page;
  await loadHotness();
}

async function goJobsPage(page: number): Promise<void> {
  jobsPage.value = page;
  await loadJobs();
}

onMounted(() => {
  void loadAll();
  void loadFilterOptions();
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
          <span class="rounded-sm bg-[#4277ae] px-2 py-1 text-[10px] font-medium tracking-wide text-white">重点看板</span>
          <span class="text-[10px] text-[#96a0ac]">分析周期：2026 年第三季度</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#c1d3e7]">长三角软件产业人才需求总览</h1>
        <p class="mt-1.5 text-[12px] text-[#9eaab5]">{{ pageSubtitle }}</p>
      </div>
      <div class="flex items-center gap-2">
        <select class="h-8 rounded-md border border-[#243749] bg-[#101c30e6] px-2.5 text-[11px] text-[#b4c4d4] outline-none" aria-label="分析周期">
          <option>2026 Q3</option>
          <option>2026 Q2</option>
          <option>2025 年度</option>
        </select>
      </div>
    </section>

    <!-- Implements: [REQ-10] 统一筛选（spec.md#SCN-03：时间、企业、区域、岗位、技能条件），全部板块响应同一筛选 -->
    <section
      class="mt-4 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border border-[#243749] bg-[#101c30e6] px-4 py-3 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
      data-test="filter-section"
    >
      <div class="flex items-center gap-1.5 text-[11px] font-medium text-[#aab7c4]">
        <iconify-icon class="text-[15px] text-[#9cbfd9]" icon="solar:filter-bold-duotone"></iconify-icon>筛选条件
      </div>
      <span class="h-4 w-px bg-[#1d2a37]"></span>
      <label class="text-[11px] text-[#97a2ae]">时间从
        <select
          v-model="filterForm.from"
          class="h-7 min-w-[112px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
          data-test="filter-from"
        >
          <option value="">不限</option>
          <option v-for="month in MONTH_OPTIONS" :key="month.from" :value="month.from">{{ month.label }}</option>
        </select>
      </label>
      <label class="text-[11px] text-[#97a2ae]">时间到
        <select
          v-model="filterForm.to"
          class="h-7 min-w-[112px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
          data-test="filter-to"
        >
          <option value="">不限</option>
          <option v-for="month in MONTH_OPTIONS" :key="month.to" :value="month.to">{{ month.label }}</option>
        </select>
      </label>
      <label class="text-[11px] text-[#97a2ae]">企业名称
        <select
          v-model="filterForm.enterpriseNames"
          class="h-7 min-w-[138px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
          data-test="filter-enterprises"
        >
          <option value="">全部</option>
          <option v-for="name in filterOptions.enterprises" :key="name" :value="name">{{ name }}</option>
        </select>
      </label>
      <label class="text-[11px] text-[#97a2ae]">城市
        <select
          v-model="filterForm.cities"
          class="h-7 min-w-[112px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
          data-test="filter-cities"
        >
          <option value="">全部</option>
          <option v-for="city in filterOptions.cities" :key="city" :value="city">{{ city }}</option>
        </select>
      </label>
      <label class="text-[11px] text-[#97a2ae]">岗位名称
        <select
          v-model="filterForm.jobNames"
          class="h-7 min-w-[100px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
          data-test="filter-jobs"
        >
          <option value="">全部</option>
          <option v-for="job in filterOptions.jobs" :key="job" :value="job">{{ job }}</option>
        </select>
      </label>
      <label class="text-[11px] text-[#97a2ae]">技能标签
        <select
          v-model="filterForm.standardTagIds"
          class="h-7 min-w-[100px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
          data-test="filter-tags"
        >
          <option value="">全部</option>
          <option v-for="tag in filterOptions.tags" :key="tag.id" :value="tag.id">{{ tag.tagName }}</option>
        </select>
      </label>
      <button
        class="h-7 rounded bg-[#172b3d] px-3 text-[11px] font-medium text-[#a1c1db] hover:bg-[#11293a]"
        type="button"
        data-test="filter-apply"
        @click="applyFilter"
      >
        应用筛选
      </button>
      <span v-if="filterOptionsError !== ''" class="text-[10px] text-[#d29089]" role="alert" data-test="filter-options-error">
        筛选项加载失败：{{ filterOptionsError }}
      </span>
      <span class="text-[10px] text-[#8e9aa8]">数据口径：去重职位数</span>
      <span class="ml-auto flex items-center gap-1.5 text-[10px] text-[#9eb0c1]" data-test="current-scope">
        <iconify-icon class="text-[13px] text-[#8ab4d3]" icon="solar:database-bold-duotone"></iconify-icon>{{ scopeText }}
      </span>
    </section>

    <!-- Implements: [REQ-10] [AC-12] [AC-13] [AC-14] [AC-15] [AC-22] 四指标卡（spec.md#REQ-10） -->
    <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-4" data-test="metrics-section">
      <!-- AC-12 岗位需求总量：本期数量、同比和环比（REQ-17；零基期“暂无对比”不伪 0%） -->
      <article
        class="relative overflow-hidden rounded-md border border-[#243649] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
        data-test="card-job-demand"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#9eabb7]">岗位需求总量</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><span class="text-[11px] text-[#95a2af]">本期数量：</span><span class="text-[28px] font-semibold tracking-tight text-[#bfd3e7]">{{ cards?.demandCount }}</span><span class="text-[11px] text-[#95a2af]">个</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#172a3d]">
            <iconify-icon class="text-[18px] text-[#98bdd8]" icon="solar:case-minimalistic-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#173d2d] px-1.5 py-0.5 text-[10px] font-medium text-[#a8decb]">
            <iconify-icon class="text-[11px]" icon="solar:arrow-right-up-linear"></iconify-icon>同比：{{ cards?.demandYoY }}
          </span>
          <span class="text-[10px] text-[#83909f]">·</span>
          <span class="text-[10px] text-[#9eaab5]">环比：{{ cards?.demandMoM }}</span>
        </div>
        <div class="mt-3 h-7 w-full">
          <svg class="h-full w-full" viewBox="0 0 210 28" preserveAspectRatio="none" aria-label="岗位需求近七月上升趋势">
            <path d="M0 24 L30 21 L60 22 L90 16 L120 17 L150 12 L180 9 L210 4" fill="none" stroke="#8ab4d3" stroke-width="1.6"></path>
            <path d="M0 24 L30 21 L60 22 L90 16 L120 17 L150 12 L180 9 L210 4 L210 28 L0 28 Z" fill="#8ab4d3" opacity="0.07"></path>
          </svg>
        </div>
      </article>

      <!-- AC-13 技能标签热度：去重标签数、新增数、课程未覆盖标签数和按月数量柱状图 -->
      <article
        class="relative overflow-hidden rounded-md border border-[#243649] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
        data-test="card-skill-tags"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#9eabb7]">技能标签热度</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><span class="text-[11px] text-[#95a2af]">去重标签数：</span><span class="text-[28px] font-semibold tracking-tight text-[#bfd3e7]">{{ cards?.skillTags.distinctCount }}</span><span class="text-[11px] text-[#95a2af]">项</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#19173d]">
            <iconify-icon class="text-[18px] text-[#8288c5]" icon="solar:medal-ribbons-star-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#173d2d] px-1.5 py-0.5 text-[10px] font-medium text-[#a8decb]">
            <iconify-icon class="text-[11px]" icon="solar:arrow-right-up-linear"></iconify-icon>新增标签数：{{ cards?.skillTags.newCount }}
          </span>
          <span class="text-[10px] text-[#83909f]">·</span>
          <span class="text-[10px] text-[#9eaab5]">课程未覆盖标签数：{{ cards?.skillTags.courseUncoveredCount }}</span>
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
          <p v-else class="w-full text-center text-[10px] text-[#8d9ba8]" data-test="chart-empty">无匹配数据</p>
        </div>
      </article>

      <!-- AC-14 AI 协同岗位占比：分母=全部岗位需求，展示进度与 PP 差值（+X.XX个百分点透传）；
           ratio=null → “不可计算”空态而非 0%（plan.md#3.5 附注） -->
      <article
        class="relative overflow-hidden rounded-md border border-[#243649] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
        data-test="card-ai-collaboration"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#9eabb7]">AI 协同岗位占比</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><template v-if="cards?.ai.ratio != null"><span class="text-[11px] text-[#95a2af]">AI 协同岗位占比：</span><span class="text-[28px] font-semibold tracking-tight text-[#bfd3e7]">{{ cards.ai.ratio }}</span></template><span v-else class="text-[11px] text-[#95a2af]">AI 协同岗位占比：不可计算</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#173d33]">
            <iconify-icon class="text-[18px] text-[#a4dcd3]" icon="solar:cpu-bolt-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#173d2d] px-1.5 py-0.5 text-[10px] font-medium text-[#a8decb]">
            <iconify-icon class="text-[11px]" icon="solar:arrow-right-up-linear"></iconify-icon>PP 差值：{{ cards?.ai.pp }}
          </span>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <div class="h-1.5 flex-1 overflow-hidden rounded-full bg-[#1d2b37]">
            <div
              v-if="cards?.ai.ratio != null"
              class="h-full rounded-full bg-[#183f38]"
              data-test="ai-progress"
              :style="{ width: cards.ai.ratio }"
            ></div>
          </div>
          <span class="num text-[10px] font-medium text-[#abcdc3]">AI 协同岗位：{{ cards?.ai.numerator }} / {{ cards?.ai.denominator }}</span>
        </div>
      </article>

      <!-- AC-15 数据覆盖企业：去重企业数、季度新增数、覆盖城市数和目标企业覆盖率；清单为空“暂无覆盖率” -->
      <article
        class="relative overflow-hidden rounded-md border border-[#243649] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
        data-test="card-enterprises"
      >
        <div class="flex items-start justify-between">
          <div>
            <div class="text-[11px] font-medium text-[#9eabb7]">数据覆盖企业</div>
            <div class="num mt-2 flex items-baseline gap-1.5"><span class="text-[11px] text-[#95a2af]">去重企业数：</span><span class="text-[28px] font-semibold tracking-tight text-[#bfd3e7]">{{ cards?.enterprises.distinctCount }}</span><span class="text-[11px] text-[#95a2af]">家</span></div>
          </div>
          <div class="grid h-8 w-8 place-items-center rounded bg-[#3d3117]">
            <iconify-icon class="text-[18px] text-[#d8c399]" icon="solar:buildings-2-bold-duotone"></iconify-icon>
          </div>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <span class="flex items-center gap-0.5 rounded-sm bg-[#173d2d] px-1.5 py-0.5 text-[10px] font-medium text-[#a8decb]">
            <iconify-icon class="text-[11px]" icon="solar:add-circle-linear"></iconify-icon>季度新增数：{{ cards?.enterprises.quarterlyNewCount }}
          </span>
        </div>
        <div class="mt-3 flex items-center gap-2">
          <div class="flex -space-x-1.5">
            <span class="grid h-5 w-5 place-items-center rounded-full border border-[#242e49] bg-[#17273d] text-[8px] text-[#a0c0db]">软</span>
            <span class="grid h-5 w-5 place-items-center rounded-full border border-[#242e49] bg-[#173d24] text-[8px] text-[#a8dec7]">数</span>
            <span class="grid h-5 w-5 place-items-center rounded-full border border-[#242e49] bg-[#3d3517] text-[8px] text-[#dcc6a3]">智</span>
            <span class="grid h-5 w-5 place-items-center rounded-full border border-[#242e49] bg-[#1e173d] text-[8px] text-[#9d93c6]">云</span>
          </div>
          <span class="text-[10px] text-[#9ca7b3]">覆盖城市数：{{ cards?.enterprises.cityCount }} · 目标企业覆盖率：{{ cards?.enterprises.coverage }}</span>
        </div>
      </article>

      <p v-if="metricsLoading" class="state-info" role="status">加载中</p>
      <p v-if="metricsError !== ''" class="state-error" role="alert" data-test="metrics-error">{{ metricsError }}</p>
    </section>

    <!-- 技能热度（原「趋势与技能热度」8+4 栅格；软件岗位趋势卡片按 2026-12-11 用户裁决删除，技能热度扩为整行） -->
    <section class="mt-4">

      <!-- Implements: [REQ-12] [AC-17] 技能热度排行榜：各因子得分/综合得分后端格式化字符串透传，
           无可用薪资标记“评分口径不同、可比性较弱”，不以默认值冒充真实薪资 -->
      <article
        class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
        data-test="hotness-section"
      >
        <div class="flex items-center justify-between border-b border-[#243749] px-4 py-3.5">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#bbd1e5]">技能热度排行榜</h3>
              <p class="mt-0.5 text-[10px] text-[#8d9ba8]">综合需求频次、薪资溢价与增长率</p>
            </div>
          </div>
          <router-link class="flex items-center gap-1 text-[10px] text-[#98bdd8] hover:text-[#b0cce1]" to="/analysis/jobs">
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
                  <span class="truncate text-[11px] text-[#b0c3d4]"><span class="num mr-1.5 text-[9px] text-[#8694a2]">{{ String(index + 1).padStart(2, '0') }}</span>{{ item.tagName }}</span>
                  <span class="num shrink-0 text-[10px] font-medium text-[#a8decb]">{{ item.score }}</span>
                </div>
                <div class="mt-1.5 flex items-center gap-2">
                  <div class="h-1.5 flex-1 overflow-hidden rounded-full bg-[#1d2b37]">
                    <div class="h-full rounded-full bg-[#182e3f]" :style="{ width: hotnessBarWidth(item.score) }"></div>
                  </div>
                </div>
                <div class="mt-1 text-[9px] text-[#8c99a7]">综合得分：{{ item.score }} · 频次得分：{{ item.frequencyScore }} · 薪资溢价得分：{{ item.salaryFactorAvailable ? (item.salaryPremiumScore ?? '无可用薪资') : '无可用薪资' }} · 需求同比增速得分：{{ item.growthScore }}<span v-if="item.comparabilityWeak"> · 评分口径不同、可比性较弱</span></div>
              </div>
            </div>
            <p class="pager-info">第 {{ hotness.page }} 页 / 共 {{ hotnessTotalPages }} 页（共 {{ hotness.total }} 条）</p>
            <div class="pager">
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#243949] px-2.5 text-[10px] text-[#a2c0d7] hover:bg-[#112234]"
                data-test="hotness-prev"
                :disabled="hotness.page <= 1"
                @click="goHotnessPage(hotness.page - 1)"
              >
                上一页
              </button>
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#243949] px-2.5 text-[10px] text-[#a2c0d7] hover:bg-[#112234]"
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

    <!-- 区域对比、AI 岗位结构（原型 grid-cols-12：5+4+3；「新兴技能预警」为无后端接口演示数据，按 2026-12-10 裁决删除） -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- Implements: [REQ-13] [AC-18] 区域对比：城市岗位数、本地标签、区域极差=最大值-最小值（不展示倍数）；
           学校所在城市未配置时明确提示，不得按个人账户猜测本地城市 -->
      <article
        class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)] lg:col-span-7"
        data-test="region-section"
      >
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#bbd1e5]">区域对比</h3>
              <p class="mt-0.5 text-[10px] text-[#8d9ba8]">重点城市 · 有效职位数</p>
            </div>
          </div>
          <span class="rounded-sm border border-[#243749] bg-[#0f2235] px-2 py-1 text-[9px] text-[#9cadbc]">单位：个</span>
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
              :class="bar.local ? 'rounded-sm bg-[#172a3d] px-1 py-1' : ''"
              data-test="region-city-row"
            >
              <div class="flex items-center justify-between text-[10px]">
                <span class="flex items-center gap-1.5" :class="bar.local ? 'font-medium text-[#a8c8de]' : 'text-[#aebfce]'">
                  <span class="num text-[9px]" :class="bar.local ? 'text-[#829cb0]' : 'text-[#83919f]'">{{ bar.rank }}</span>{{ bar.city }} 岗位数：{{ bar.count }}<span
                    v-if="bar.local"
                    class="rounded-sm bg-[#172c3d] px-1 text-[8px] font-normal text-[#9fc3db]"
                  >本地</span>
                </span>
              </div>
              <div class="mt-1.5 h-2 overflow-hidden rounded-sm" :class="bar.local ? 'bg-[#172d3d]' : 'bg-[#172530]'">
                <div class="h-full rounded-sm" :style="{ width: bar.width, background: bar.color }"></div>
              </div>
            </div>
          </div>
          <div class="mt-3 flex items-center justify-between border-t border-[#243749] pt-2.5 text-[9px] text-[#8e9aa8]">
            <span v-if="region.regionExtremum !== null">区域极差：{{ region.regionExtremum }}</span>
            <router-link class="text-[#99bed8] hover:underline" to="/analysis/jobs">城市下钻</router-link>
          </div>
        </template>
      </article>

      <!-- Implements: [REQ-14] [AC-19] 软件岗位 AI 协同占比（环形图）：分母仅为三类并集全部软件相关岗位需求，
           不与指标卡分母混用（INV-14）；无软件相关岗位显示“无匹配数据”不计算占比（禁伪 0%） -->
      <article
        class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)] lg:col-span-5"
        data-test="ring-section"
      >
        <div class="flex items-center gap-2.5">
          <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
          <div>
            <h3 class="text-[13px] font-semibold text-[#bbd1e5]">AI 协同岗位结构</h3>
            <p class="mt-0.5 text-[10px] text-[#8d9ba8]">占全部软件岗位比例</p>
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
                    <circle cx="70" cy="70" fill="none" r="52" stroke="#6a90af" stroke-width="13"></circle>
                    <circle cx="70" cy="70" fill="none" r="52" stroke="#9ac0d9" :stroke-dasharray="ringArc.collaborativeDash" stroke-linecap="butt" stroke-width="13"></circle>
                    <circle cx="70" cy="70" fill="none" r="52" stroke="#91ccc3" :stroke-dasharray="ringArc.nonCollaborativeDash" :stroke-dashoffset="ringArc.nonCollaborativeOffset" stroke-linecap="butt" stroke-width="13"></circle>
                  </svg>
                  <div class="absolute inset-0 grid place-items-center text-center">
                    <div>
                      <div class="num text-[24px] font-semibold leading-none text-[#bbd2e5]">{{ ring.ratio }}</div>
                      <div class="mt-1 text-[9px] text-[#929fac]">AI 协同岗位</div>
                    </div>
                  </div>
                </div>
              </div>
            </template>
            <p v-else class="py-10 text-center text-[11px] text-[#8d9ba8]" data-test="chart-empty">无匹配数据</p>
          </div>
          <div v-if="ring.state === 'VALUE'" class="mt-2 space-y-2 text-[10px]">
            <div class="flex items-center justify-between"><span class="flex items-center gap-1.5 text-[#a3b0bc]"><span class="h-1.5 w-1.5 rounded-sm bg-[#182f3f]"></span>软件岗位 AI 协同占比：{{ ring.ratio }}</span></div>
            <div class="flex items-center justify-between"><span class="flex items-center gap-1.5 text-[#a3b0bc]"><span class="h-1.5 w-1.5 rounded-sm bg-[#1b3b36]"></span>AI 协同软件岗位：{{ ring.collaborativeCount }}</span></div>
            <div class="flex items-center justify-between"><span class="flex items-center gap-1.5 text-[#a3b0bc]"><span class="h-1.5 w-1.5 rounded-sm bg-[#222c35]"></span>非协同软件岗位：{{ ring.nonCollaborativeCount }}</span></div>
            <div class="border-t border-[#243949] pt-2 text-[#96a2ad]">分母：全部软件相关岗位需求（软件研发、数据与 AI、测试运维三类并集）</div>
          </div>
        </template>
      </article>
    </section>

    <!-- 岗位明细与数据源（原型 grid-cols-12：8+4） -->
    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- Implements: [REQ-15] [AC-20] [AC-22] 岗位需求明细：按基础清洗精确分组的数量与同比（零基期“暂无对比”），后端降序透传 -->
      <article
        class="col-span-12 overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)] xl:col-span-8"
        data-test="jobs-section"
      >
        <div class="flex items-center justify-between border-b border-[#243749] px-4 py-3.5">
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#bbd1e5]">重点岗位需求明细</h3>
              <p class="mt-0.5 text-[10px] text-[#8d9ba8]">按岗位需求量与同比综合排序</p>
            </div>
          </div>
          <router-link
            class="flex items-center gap-1 rounded border border-[#243949] px-2.5 py-1.5 text-[10px] text-[#a2c0d7] hover:bg-[#112234]"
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
                <tr class="bg-[#1d2a37] text-[10px] text-[#9aa6b2]">
                  <th class="px-4 py-2.5 font-medium">岗位名称</th>
                  <th class="px-3 py-2.5 text-right font-medium">需求量</th>
                  <th class="px-3 py-2.5 text-right font-medium">同比</th>
                </tr>
              </thead>
              <tbody class="divide-y divide-[#243949] text-[10.5px] text-[#afbdcb]">
                <tr v-for="row in jobs.rows" :key="row.name" class="hover:bg-[#203953]" data-test="job-row">
                  <td class="px-4 py-2.5"><div class="font-medium text-[#b8ccdd]">{{ row.name }}</div></td>
                  <td class="num px-3 py-2.5 text-right font-semibold text-[#b7cfe3]">需求数量：{{ row.count }}</td>
                  <td class="num px-3 py-2.5 text-right" :class="jobRowYoyText(row) === '暂无对比' ? 'text-[#8f9ba8]' : 'text-[#a8decb]'">同比：{{ jobRowYoyText(row) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="flex items-center justify-between border-t border-[#243749] px-4 py-2 text-[9px] text-[#8997a5]">
            <span>展示 {{ jobs.rows.length }} / {{ jobs.totalCount }} 个重点岗位</span>
            <span>更新于 2026-11-12</span>
          </div>
          <div class="px-4 py-2">
            <p class="pager-info">第 {{ jobsPage }} 页 / 共 {{ jobsTotalPages }} 页（共 {{ jobs.totalCount }} 条）</p>
            <div class="pager">
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#243949] px-2.5 text-[10px] text-[#a2c0d7] hover:bg-[#112234]"
                data-test="jobs-prev"
                :disabled="jobsPage <= 1"
                @click="goJobsPage(jobsPage - 1)"
              >
                上一页
              </button>
              <button
                type="button"
                class="flex h-7 items-center rounded border border-[#243949] px-2.5 text-[10px] text-[#a2c0d7] hover:bg-[#112234]"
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
        <!-- Implements: [REQ-27] [AC-35] 课程覆盖与缺口：按相同标准技能标签展示覆盖与缺口；
             数据不足明确提示无法形成完整匹配结论，不伪造覆盖/缺口结论 -->
        <article
          class="rounded-md border border-[#243749] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
          data-test="course-section"
        >
          <div class="flex items-center gap-2.5">
            <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
            <div>
              <h3 class="text-[13px] font-semibold text-[#bbd1e5]">课程覆盖与缺口</h3>
              <p class="mt-0.5 text-[10px] text-[#8d9ba8]">按相同标准技能标签比对课程与岗位需求</p>
            </div>
          </div>
          <!-- NAV-06（FLOW-07 图表钻取）：进入完整课程匹配分析（SCR-12） -->
          <p class="mt-2 text-[10px] font-medium" data-test="course-drill">
            <router-link class="text-[#98bdd8] hover:text-[#b0cce1]" to="/analysis/course-matching">查看完整课程匹配分析</router-link>
          </p>
          <p v-if="courseLoading" class="state-info" role="status">加载中</p>
          <p v-if="courseError !== ''" class="state-error" role="alert" data-test="course-error">{{ courseError }}</p>
          <template v-if="course !== null">
            <p v-if="course.coveredTags.length === 0 && course.gapTags.length === 0" class="state-info" data-test="course-empty">无匹配数据</p>
            <template v-else>
              <h4 class="mt-2 text-[11px] font-semibold text-[#b0c3d4]">课程已覆盖技能标签</h4>
              <ul class="mt-1.5 space-y-1.5">
                <li
                  v-for="tag in course.coveredTags"
                  :key="tag.standardTagId"
                  class="rounded-sm bg-[#172b3d] px-1.5 py-1 text-[9px] text-[#9dbed6]"
                  data-test="course-covered-row"
                >
                  {{ tag.tagName }}（需求数量：{{ tag.demandCount }}）
                </li>
              </ul>
              <h4 class="mt-2.5 text-[11px] font-semibold text-[#b0c3d4]">课程缺口技能标签</h4>
              <ul class="mt-1.5 space-y-1.5">
                <li
                  v-for="tag in course.gapTags"
                  :key="tag.standardTagId"
                  class="rounded-sm bg-[#3d1f17] px-1.5 py-1 text-[9px] text-[#d49b8d]"
                  data-test="course-gap-row"
                >
                  {{ tag.tagName }}（需求数量：{{ tag.demandCount }}）
                </li>
              </ul>
            </template>
            <p class="mt-2 text-[10px] text-[#9eaab5]">数据充分性：{{ course.dataSufficient ? '充分' : '不足' }}</p>
            <p v-if="!course.dataSufficient" class="state-warning" data-test="course-insufficient">
              数据不足，无法形成完整匹配结论{{ course.dataSufficiencyNote === '' ? '' : `：${course.dataSufficiencyNote}` }}
            </p>
          </template>
        </article>
      </div>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#243749] pt-3 text-[9px] text-[#8f9ba7]">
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
  color: #8e9aa8;
}
.pager {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}
</style>
