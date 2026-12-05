<!-- Implements: [REQ-10] [REQ-11] [REQ-12] [REQ-13] [REQ-14] [REQ-15] [REQ-27] [AC-12] [AC-17] [AC-19] [AC-22] 产业数据看板页（tasks.md T308）
     来源：spec.md#REQ-10~15（四指标卡与六板块）、spec.md#AC-12~22、spec.md#REQ-17/INV-13/INV-14（零基期“暂无对比”、
     PP/百分数/评分/极差均为后端格式化结果透传，前端不重算仅格式呈现）、spec.md#REQ-27/AC-35（课程覆盖与缺口、数据不足明确提示）、
     plan.md#3.1（统一筛选、每个异步区块独立 loading/error/empty、ECharts 仅消费后端指标）、
     plan.md#3.5 附注（无数据/不可计算/远程失败三态显式可区分，禁伪 0%）。 -->
<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import type { EChartsOption } from 'echarts';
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
import DashboardChart from './DashboardChart.vue';

const PAGE_SIZE = 10;

/** 岗位分类词表（spec.md 术语表：软件研发/数据与 AI/测试运维） */
const CATEGORY_LABELS: Record<string, string> = {
  SOFTWARE_DEV: '软件研发',
  DATA_AI: '数据与 AI',
  TEST_OPS: '测试运维',
};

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

// Implements: [REQ-10] [AC-12] 统一筛选变化 → 四指标卡与六板块按同一 AnalysisFilter 重新查询
async function applyFilter(): Promise<void> {
  appliedFilter.value = buildFilter();
  hotnessPage.value = 1;
  jobsPage.value = 1;
  await loadAll();
}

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

onMounted(() => {
  void loadAll();
});

// —— 图表配置（ECharts 仅消费后端指标展示，INV-13/14 不重算；无数据返回 null → 图表空态而非 0%）——
const skillMonthlyOption = computed<EChartsOption | null>(() => {
  const monthly = cards.value?.skillTags.monthly ?? [];
  if (monthly.length === 0) return null;
  return {
    xAxis: { type: 'category', data: monthly.map((item) => item.month) },
    yAxis: { type: 'value' },
    series: [{ type: 'bar', data: monthly.map((item) => item.count) }],
  };
});

const trendOption = computed<EChartsOption | null>(() => {
  const monthly = trend.value?.monthly ?? [];
  if (monthly.length === 0) return null;
  return {
    xAxis: { type: 'category', data: monthly.map((item) => item.month) },
    yAxis: { type: 'value' },
    series: [{ type: 'line', data: monthly.map((item) => item.softwareCount) }],
  };
});

const hotnessOption = computed<EChartsOption | null>(() => {
  const items = hotness.value?.items ?? [];
  if (items.length === 0) return null;
  return {
    xAxis: { type: 'category', data: items.map((item) => item.tagName) },
    yAxis: { type: 'value' },
    series: [{ type: 'bar', data: items.map((item) => Number(item.score)) }],
  };
});

const regionOption = computed<EChartsOption | null>(() => {
  const cities = region.value?.cities ?? [];
  if (cities.length === 0) return null;
  return {
    xAxis: { type: 'category', data: cities.map((city) => city.city) },
    yAxis: { type: 'value' },
    series: [{ type: 'bar', data: cities.map((city) => city.count) }],
  };
});

const ringOption = computed<EChartsOption | null>(() => {
  const display = ring.value;
  if (display === null || display.state !== 'VALUE') return null;
  return {
    series: [
      {
        type: 'pie',
        radius: ['50%', '80%'],
        data: [
          { name: 'AI 协同软件岗位', value: display.collaborativeCount },
          { name: '非协同软件岗位', value: display.nonCollaborativeCount },
        ],
      },
    ],
  };
});

const jobRowYoyText = (row: JobDemandDisplay): string =>
  row.yearOnYear.state === 'COMPARABLE' ? row.yearOnYear.rate : '暂无对比';
</script>

<template>
  <section>
    <h1>产业数据看板</h1>

    <!-- Implements: [REQ-10] 统一筛选（spec.md#SCN-03：时间、企业、区域、岗位、技能条件），全部板块响应同一筛选 -->
    <section data-test="filter-section">
      <h2>筛选条件</h2>
      <label>时间从 <input v-model="filterForm.from" type="text" data-test="filter-from" /></label>
      <label>时间到 <input v-model="filterForm.to" type="text" data-test="filter-to" /></label>
      <label>企业名称 <input v-model="filterForm.enterpriseNames" type="text" data-test="filter-enterprises" /></label>
      <label>城市 <input v-model="filterForm.cities" type="text" data-test="filter-cities" /></label>
      <label>岗位名称 <input v-model="filterForm.jobNames" type="text" data-test="filter-jobs" /></label>
      <label>技能标签 ID <input v-model="filterForm.standardTagIds" type="text" data-test="filter-tags" /></label>
      <button type="button" data-test="filter-apply" @click="applyFilter">查询</button>
    </section>

    <!-- Implements: [REQ-10] [AC-12] [AC-13] [AC-14] [AC-15] [AC-22] 四指标卡（spec.md#REQ-10） -->
    <section data-test="metrics-section">
      <h2>四个指标卡</h2>
      <p v-if="metricsLoading">加载中</p>
      <p v-if="metricsError !== ''" role="alert" data-test="metrics-error">{{ metricsError }}</p>
      <template v-if="cards !== null">
        <!-- AC-12 岗位需求总量：本期数量、同比和环比（REQ-17；零基期“暂无对比”不伪 0%） -->
        <article data-test="card-job-demand">
          <h3>岗位需求总量</h3>
          <p>本期数量：{{ cards.demandCount }}</p>
          <p>同比：{{ cards.demandYoY }}</p>
          <p>环比：{{ cards.demandMoM }}</p>
        </article>

        <!-- AC-15 数据覆盖企业：去重企业数、季度新增数、覆盖城市数和目标企业覆盖率；清单为空“暂无覆盖率” -->
        <article data-test="card-enterprises">
          <h3>数据覆盖企业</h3>
          <p>去重企业数：{{ cards.enterprises.distinctCount }}</p>
          <p>季度新增数：{{ cards.enterprises.quarterlyNewCount }}</p>
          <p>覆盖城市数：{{ cards.enterprises.cityCount }}</p>
          <p>目标企业覆盖率：{{ cards.enterprises.coverage }}</p>
        </article>

        <!-- AC-13 技能标签热度：去重标签数、新增数、课程未覆盖标签数和按月数量柱状图 -->
        <article data-test="card-skill-tags">
          <h3>技能标签热度</h3>
          <p>去重标签数：{{ cards.skillTags.distinctCount }}</p>
          <p>新增标签数：{{ cards.skillTags.newCount }}</p>
          <p>课程未覆盖标签数：{{ cards.skillTags.courseUncoveredCount }}</p>
          <DashboardChart :option="skillMonthlyOption" empty-text="无匹配数据" />
        </article>

        <!-- AC-14 AI 协同岗位占比：分母=全部岗位需求，展示进度与 PP 差值（+X.XX个百分点透传）；
             ratio=null → “不可计算”空态而非 0%（plan.md#3.5 附注） -->
        <article data-test="card-ai-collaboration">
          <h3>AI 协同岗位占比</h3>
          <p>AI 协同岗位：{{ cards.ai.numerator }} / {{ cards.ai.denominator }}</p>
          <template v-if="cards.ai.ratio !== null">
            <p>AI 协同岗位占比：{{ cards.ai.ratio }}</p>
            <div data-test="ai-progress" :style="{ width: cards.ai.ratio }"></div>
          </template>
          <p v-else>AI 协同岗位占比：不可计算</p>
          <p>PP 差值：{{ cards.ai.pp }}</p>
        </article>
      </template>
    </section>

    <!-- Implements: [REQ-11] [AC-16] [AC-22] 软件岗位趋势：近 3/12 个月、按发布时间逐月新增、月环比、分类总量与同比、缺失发布时间显式标记 -->
    <section data-test="trend-section">
      <h2>软件岗位趋势</h2>
      <button type="button" data-test="trend-months-3" @click="selectTrendMonths(3)">近 3 个月</button>
      <button type="button" data-test="trend-months-12" @click="selectTrendMonths(12)">近 12 个月</button>
      <p v-if="trendLoading">加载中</p>
      <p v-if="trendError !== ''" role="alert" data-test="trend-error">{{ trendError }}</p>
      <template v-if="trend !== null">
        <DashboardChart :option="trendOption" empty-text="无匹配数据" />
        <p v-for="row in trend.monthly" :key="row.month" data-test="trend-month-row">
          {{ row.month }} 新增有效职位：{{ row.softwareCount }} 环比：{{ row.momText }}
        </p>
        <p v-for="row in trend.categories" :key="row.label" data-test="trend-category-row">
          {{ row.label }} 总量：{{ row.count }} 同比：{{ row.yoyText }}
        </p>
        <p>缺失发布时间记录数：{{ trend.missingPublishTimeCount }}</p>
      </template>
    </section>

    <!-- Implements: [REQ-12] [AC-17] 技能热度排行榜：各因子得分/综合得分后端格式化字符串透传，
         无可用薪资标记“评分口径不同、可比性较弱”，不以默认值冒充真实薪资 -->
    <section data-test="hotness-section">
      <h2>技能热度排行榜</h2>
      <p v-if="hotnessLoading">加载中</p>
      <p v-if="hotnessError !== ''" role="alert" data-test="hotness-error">{{ hotnessError }}</p>
      <template v-if="hotness !== null">
        <DashboardChart :option="hotnessOption" empty-text="无匹配数据" />
        <p v-if="hotness.items.length === 0" data-test="hotness-empty">无匹配数据</p>
        <table v-else>
          <tbody>
            <tr v-for="item in hotness.items" :key="item.tagId" data-test="hotness-row">
              <td>{{ item.tagName }}</td>
              <td>综合得分：{{ item.score }}</td>
              <td>频次得分：{{ item.frequencyScore }}</td>
              <td>薪资溢价得分：{{ item.salaryFactorAvailable ? (item.salaryPremiumScore ?? '无可用薪资') : '无可用薪资' }}</td>
              <td>需求同比增速得分：{{ item.growthScore }}</td>
              <td v-if="item.comparabilityWeak">评分口径不同、可比性较弱</td>
            </tr>
          </tbody>
        </table>
        <p>第 {{ hotness.page }} 页 / 共 {{ hotnessTotalPages }} 页（共 {{ hotness.total }} 条）</p>
        <button type="button" data-test="hotness-prev" :disabled="hotness.page <= 1" @click="goHotnessPage(hotness.page - 1)">
          上一页
        </button>
        <button
          type="button"
          data-test="hotness-next"
          :disabled="hotness.page >= hotnessTotalPages"
          @click="goHotnessPage(hotness.page + 1)"
        >
          下一页
        </button>
      </template>
    </section>

    <!-- Implements: [REQ-13] [AC-18] 区域对比：城市岗位数、本地标签、区域极差=最大值-最小值（不展示倍数）；
         学校所在城市未配置时明确提示，不得按个人账户猜测本地城市 -->
    <section data-test="region-section">
      <h2>区域对比</h2>
      <p v-if="regionLoading">加载中</p>
      <p v-if="regionError !== ''" role="alert" data-test="region-error">{{ regionError }}</p>
      <template v-if="region !== null">
        <DashboardChart :option="regionOption" empty-text="无匹配数据" />
        <p v-if="!region.schoolCityConfigured" data-test="region-city-unconfigured">
          学校所在城市未配置，无法标记本地城市（不得按个人账户猜测本地城市）
        </p>
        <p v-for="city in region.cities" :key="city.city" data-test="region-city-row">
          {{ city.city }} 岗位数：{{ city.count }}<span v-if="city.local">（本地）</span>
        </p>
        <p v-if="region.cities.length > 0 && region.regionExtremum !== null">
          区域极差：{{ region.regionExtremum }}
        </p>
      </template>
    </section>

    <!-- Implements: [REQ-14] [AC-19] 软件岗位 AI 协同占比（环形图）：分母仅为三类并集全部软件相关岗位需求，
         不与指标卡分母混用（INV-14）；无软件相关岗位显示“无匹配数据”不计算占比（禁伪 0%） -->
    <section data-test="ring-section">
      <h2>软件岗位 AI 协同占比</h2>
      <p v-if="ringLoading">加载中</p>
      <p v-if="ringError !== ''" role="alert" data-test="ring-error">{{ ringError }}</p>
      <template v-if="ring !== null">
        <DashboardChart :option="ringOption" empty-text="无匹配数据" />
        <template v-if="ring.state === 'VALUE'">
          <p>软件岗位 AI 协同占比：{{ ring.ratio }}</p>
          <p>AI 协同软件岗位：{{ ring.collaborativeCount }}</p>
          <p>非协同软件岗位：{{ ring.nonCollaborativeCount }}</p>
          <p>分母：全部软件相关岗位需求（软件研发、数据与 AI、测试运维三类并集）</p>
        </template>
      </template>
    </section>

    <!-- Implements: [REQ-15] [AC-20] [AC-22] 岗位需求明细：按基础清洗精确分组的数量与同比（零基期“暂无对比”），后端降序透传 -->
    <section data-test="jobs-section">
      <h2>岗位需求明细</h2>
      <p v-if="jobsLoading">加载中</p>
      <p v-if="jobsError !== ''" role="alert" data-test="jobs-error">{{ jobsError }}</p>
      <template v-if="jobs !== null">
        <p v-if="jobs.rows.length === 0" data-test="jobs-empty">无匹配数据</p>
        <table v-else>
          <tbody>
            <tr v-for="row in jobs.rows" :key="row.name" data-test="job-row">
              <td>{{ row.name }}</td>
              <td>需求数量：{{ row.count }}</td>
              <td>同比：{{ jobRowYoyText(row) }}</td>
            </tr>
          </tbody>
        </table>
        <p>第 {{ jobsPage }} 页 / 共 {{ jobsTotalPages }} 页（共 {{ jobs.totalCount }} 条）</p>
        <button type="button" data-test="jobs-prev" :disabled="jobsPage <= 1" @click="goJobsPage(jobsPage - 1)">
          上一页
        </button>
        <button type="button" data-test="jobs-next" :disabled="jobsPage >= jobsTotalPages" @click="goJobsPage(jobsPage + 1)">
          下一页
        </button>
      </template>
    </section>

    <!-- Implements: [REQ-27] [AC-35] 课程覆盖与缺口：按相同标准技能标签展示覆盖与缺口；
         数据不足明确提示无法形成完整匹配结论，不伪造覆盖/缺口结论 -->
    <section data-test="course-section">
      <h2>课程覆盖与缺口</h2>
      <p v-if="courseLoading">加载中</p>
      <p v-if="courseError !== ''" role="alert" data-test="course-error">{{ courseError }}</p>
      <template v-if="course !== null">
        <p v-if="course.coveredTags.length === 0 && course.gapTags.length === 0" data-test="course-empty">无匹配数据</p>
        <template v-else>
          <h3>课程已覆盖技能标签</h3>
          <ul>
            <li v-for="tag in course.coveredTags" :key="tag.standardTagId" data-test="course-covered-row">
              {{ tag.tagName }}（需求数量：{{ tag.demandCount }}）
            </li>
          </ul>
          <h3>课程缺口技能标签</h3>
          <ul>
            <li v-for="tag in course.gapTags" :key="tag.standardTagId" data-test="course-gap-row">
              {{ tag.tagName }}（需求数量：{{ tag.demandCount }}）
            </li>
          </ul>
        </template>
        <p>数据充分性：{{ course.dataSufficient ? '充分' : '不足' }}</p>
        <p v-if="!course.dataSufficient" data-test="course-insufficient">
          数据不足，无法形成完整匹配结论{{ course.dataSufficiencyNote === '' ? '' : `：${course.dataSufficiencyNote}` }}
        </p>
      </template>
    </section>
  </section>
</template>
