<!-- Implements: [REQ-09] [REQ-15] [REQ-27] [AC-11] [AC-20] [AC-35] 岗位与技能分析页（布局沿用墨刀原型 analysis.html 主体，视觉为暗色玻璃拟态（用户裁决 2026-12-12））
     差异裁决③：「课程匹配」并入本页为 Tab（REQ-27/AC-35，功能见 CourseMatchingPanel）；
     报告编制为独立 Tab（保留既有报告编制核心流程，见 ReportPanel）。
     Tab 初始激活按路由名推导（组件内读 route.name，不改 router）：/analysis/jobs（analysisJobs）→ 原型第 1 个 Tab、
     /analysis/reports（analysisReports）→ 报告编制 Tab、/analysis/course-matching（courseMatching）→ 课程匹配 Tab；
     用户手动切换 Tab 不改变路由。原型纯演示按钮（导出分析集/导出明细/导出技能清单）无后端接口，按 2026-12-10 裁决删除。 -->
<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { useRoute } from 'vue-router';
import { useToast } from '../../composables/useToast';
import CourseMatchingPanel from './CourseMatchingPanel.vue';
import ReportPanel from './ReportPanel.vue';
import { getJobDemand, queryAnalysis, type JobDemandItem } from '../../services/analysisClient';
import { getSkillHotness, type SkillHotnessItem } from '../../services/dashboardClient';
import type { AnalysisFilter } from '../../types/api';

type TabKey = 'demand' | 'skill' | 'course' | 'report';

/** Tab 词表：需求/技能 2 Tab + 差异裁决③「课程匹配分析」Tab + 报告编制 Tab（原型「技能—岗位关联」为空壳 Tab 无后端接口，按 2026-12-10 裁决删除） */
const TABS: Array<{ key: TabKey; label: string }> = [
  { key: 'demand', label: '岗位需求结构' },
  { key: 'skill', label: '技能热度趋势' },
  { key: 'course', label: '课程匹配分析' },
  { key: 'report', label: '报告编制' },
];

/** Tab 初始激活按路由名推导（组件内读 route.name，不改 router） */
const ROUTE_TABS: Record<string, TabKey> = {
  analysisJobs: 'demand',
  analysisReports: 'report',
  courseMatching: 'course',
};

const props = defineProps<{ initialTab?: TabKey }>();

const route = useRoute();
const toast = useToast();

const initialTab: TabKey = props.initialTab ?? ROUTE_TABS[String(route.name)] ?? 'demand';
const activeTab = ref<TabKey>(initialTab);
// 原型 switchAnalysis 以 hidden 类切换面板（保留在 DOM 不丢状态）；course/report 首次激活才挂载加载数据
const activated = reactive<Record<TabKey, boolean>>({
  demand: true,
  skill: true,
  course: initialTab === 'course',
  report: initialTab === 'report',
});

function switchTab(tab: TabKey): void {
  activeTab.value = tab;
  activated[tab] = true;
}

/** 原型 switchAnalysis 的按钮类切换（选中/未选中两态） */
function tabClass(tab: TabKey): string {
  return activeTab.value === tab
    ? 'relative h-10 border-b-2 border-[#243949] px-4 text-[11px] font-semibold text-[#a4c4dc]'
    : 'relative h-10 border-b-2 border-transparent px-4 text-[11px] text-[#9faab4] hover:text-[#aac8df]';
}

// —— 真实数据状态 ——
const loading = ref(true);
const jobDemandTotal = ref(0);
const jobCategoryCount = ref(0);
const jobDemandYoY = ref<{ rate?: string | null; available: boolean }>({ available: false });
const cityDistribution = ref<Array<{ city: string; count: number; percent: string }>>([]);
const jobNameDistribution = ref<Array<{ key: string; count: number }>>([]);
const jobDetails = ref<JobDemandItem[]>([]);
const skillHotnessItems = ref<SkillHotnessItem[]>([]);

/** 加载分析页真实数据（岗位需求 + 城市分布 + 技能热度）；filter=分析范围筛选（AC-11 查询结果符合筛选条件） */
async function loadAnalysisData(filter?: AnalysisFilter): Promise<void> {
  loading.value = true;
  try {
    const [jobView, cityView, jobNameView, skillView] = await Promise.all([
      getJobDemand(filter, 1, 20),
      queryAnalysis({ dimension: 'city', filter }),
      queryAnalysis({ dimension: 'jobName', filter }),
      getSkillHotness(filter, 1, 10),
    ]);
    jobDemandTotal.value = jobView.totalCount;
    jobCategoryCount.value = jobNameView.items.length;
    jobDemandYoY.value = jobView.jobs.length > 0
      ? { rate: jobView.jobs[0].yearOnYear.rate, available: jobView.jobs[0].yearOnYear.comparisonAvailable }
      : { available: false };
    const totalCityCount = cityView.totalCount || 1;
    cityDistribution.value = cityView.items.slice(0, 6).map((item) => ({
      city: item.key,
      count: item.count,
      percent: ((item.count / totalCityCount) * 100).toFixed(1) + '%',
    }));
    jobNameDistribution.value = jobNameView.items.slice(0, 8);
    jobDetails.value = jobView.jobs.slice(0, 6);
    skillHotnessItems.value = skillView.items ?? [];
  } catch (error) {
    // Fail-Fast：保留错误上下文（如数据范围越权 403），不以通用文案掩盖原因（AGENTS.md#4）
    const reason = error instanceof Error && error.message ? error.message : '请稍后重试';
    toast.showToast(`分析数据加载失败：${reason}`);
  } finally {
    loading.value = false;
  }
}

onMounted(() => {
  void loadAnalysisData(buildScopeFilter());
});

// —— 分析范围筛选（AC-11 组合条件收窄；2026-12-11 用户裁决：仅城市/周期生效，岗位族暂不参与）——
const cityFilter = ref('长三角全域');
const jobFamilyFilter = ref('全部岗位');
const periodFilter = ref('2026 Q3');
const scopeText = ref('长三角全域 · 2026 Q3');

/**
 * 省级选项 → 城市名展开（自裁口径：库内 city 精确匹配，对齐 sys_region_city 长三角城市清单；
 * 「长三角全域」=不限城市）。无后端城市清单接口，映射随下拉词表固定。
 */
const CITY_OPTIONS: Record<string, string[] | undefined> = {
  长三角全域: undefined,
  上海市: ['上海'],
  江苏省: ['南京', '苏州', '无锡', '常州', '南通', '扬州', '镇江', '泰州', '徐州'],
  浙江省: ['杭州', '宁波', '温州', '嘉兴', '绍兴', '金华', '台州'],
  安徽省: ['合肥', '芜湖', '蚌埠'],
};

/**
 * 周期选项 → 发布时间区间（自裁口径：from 含 to 不含由服务层归一化，[起始日, 结束日+1)）；
 * 「近 4 个季度」=2025 Q4~2026 Q3（2025-10-01~2026-09-30）。
 */
const PERIOD_OPTIONS: Record<string, { from: string; to: string }> = {
  '2026 Q3': { from: '2026-07-01', to: '2026-09-30' },
  '2026 Q2': { from: '2026-04-01', to: '2026-06-30' },
  '2025 Q4': { from: '2025-10-01', to: '2025-12-31' },
  '近 4 个季度': { from: '2025-10-01', to: '2026-09-30' },
};

/** 组装分析范围筛选（plan.md#3.5 AnalysisFilter：from/to/cities；岗位族无契约维度不下发） */
function buildScopeFilter(): AnalysisFilter {
  const period = PERIOD_OPTIONS[periodFilter.value];
  return {
    from: period.from,
    to: period.to,
    cities: CITY_OPTIONS[cityFilter.value],
  };
}

function applyAnalysisFilters(): void {
  scopeText.value = `${cityFilter.value} · ${periodFilter.value}`;
  void loadAnalysisData(buildScopeFilter());
  toast.showToast(`分析范围已更新：${cityFilter.value} · ${periodFilter.value}`);
}

function resetAnalysisFilters(): void {
  cityFilter.value = '长三角全域';
  jobFamilyFilter.value = '全部岗位';
  periodFilter.value = '2026 Q3';
  scopeText.value = '长三角全域 · 2026 Q3';
  void loadAnalysisData(buildScopeFilter());
  toast.showToast('筛选条件已重置');
}
</script>

<template>
  <section>
    <!-- 页头（原型标题区） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#9daab7]">
          <span class="rounded-sm bg-[#172a3d] px-2 py-1 font-medium text-[#a1c2db]">分析工作区</span>
          <span>产业数据 → 岗位洞察 → 专业建设依据</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#c1d3e7]">岗位需求与技能热度分析</h1>
        <p class="mt-1.5 text-[12px] text-[#9eaab5]">
          面向软件和信息技术产业，按岗位结构、技能热度与能力关联逐层下钻，为专业方向与课程调整提供依据。
        </p>
      </div>
    </section>

    <!-- 分析范围筛选（原型 applyAnalysisFilters/resetAnalysisFilters） -->
    <section class="mt-4 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border border-[#243749] bg-[#101c30e6] px-4 py-3 shadow-[0_12px_28px_rgba(2,8,23,0.45)]">
      <div class="flex items-center gap-1.5 text-[11px] font-medium text-[#aab7c4]">
        <iconify-icon class="text-[15px] text-[#9cbfd9]" icon="solar:filter-bold-duotone"></iconify-icon>分析范围
      </div>
      <span class="h-4 w-px bg-[#1d2a37]"></span>
      <label class="text-[11px] text-[#97a2ae]">城市</label>
      <select v-model="cityFilter" data-test="scope-city" class="h-7 min-w-[100px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none">
        <option>长三角全域</option><option>上海市</option><option>江苏省</option><option>浙江省</option><option>安徽省</option>
      </select>
      <label class="ml-1 text-[11px] text-[#97a2ae]">岗位族</label>
      <select v-model="jobFamilyFilter" data-test="scope-job-family" disabled title="暂不参与过滤（2026-12-11 用户裁决）" class="h-7 min-w-[105px] cursor-not-allowed rounded border border-[#243849] bg-[#19232e] px-2 text-[11px] text-[#8493a3] outline-none">
        <option>全部岗位</option><option>技术研发</option><option>数据与 AI</option><option>测试运维</option><option>产品设计</option>
      </select>
      <span class="text-[9px] text-[#8493a3]">暂不参与过滤</span>
      <label class="ml-1 text-[11px] text-[#97a2ae]">周期</label>
      <select v-model="periodFilter" data-test="scope-period" class="h-7 min-w-[100px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none">
        <option>2026 Q3</option><option>2026 Q2</option><option>2025 Q4</option><option>近 4 个季度</option>
      </select>
      <button type="button" data-test="scope-apply" class="h-7 rounded bg-[#427fad] px-3 text-[11px] font-medium text-white hover:bg-[#528dbc]" @click="applyAnalysisFilters">应用</button>
      <button type="button" data-test="scope-reset" class="h-7 rounded border border-[#243749] bg-[#101c30e6] px-3 text-[11px] text-[#a1adb9] hover:bg-[#132532]" @click="resetAnalysisFilters">重置</button>
      <span class="ml-auto flex items-center gap-1.5 text-[10px] text-[#9eb0c1]"><span class="h-1.5 w-1.5 rounded-full bg-[#182f3f]"></span>{{ scopeText }}</span>
    </section>

    <!-- 指标卡（真实数据：getJobDemand + queryAnalysis） -->
    <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-4">
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#9eabb7]">岗位需求总量</span><iconify-icon class="text-[18px] text-[#90bad5]" icon="solar:case-minimalistic-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ loading ? '…' : jobDemandTotal.toLocaleString() }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">个</span></div>
        <div class="mt-1 text-[10px]"><span v-if="jobDemandYoY.available && jobDemandYoY.rate" class="text-[#a8decb]">同比 {{ jobDemandYoY.rate }}</span><span v-else class="text-[#8f9ca9]">暂无同比</span></div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#9eabb7]">重点岗位类别</span><iconify-icon class="text-[18px] text-[#8390c4]" icon="solar:layers-minimalistic-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ loading ? '…' : jobCategoryCount }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">类</span></div>
        <div class="mt-1 text-[10px]"><span class="text-[#8f9ca9]">按岗位名称分组统计</span></div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#9eabb7]">城市覆盖</span><iconify-icon class="text-[18px] text-[#d09389]" icon="solar:map-point-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ loading ? '…' : cityDistribution.length }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">城</span></div>
        <div class="mt-1 text-[10px]"><span class="text-[#8f9ca9]">TOP {{ cityDistribution.length }} 需求城市</span></div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#9eabb7]">技能标签热度</span><iconify-icon class="text-[18px] text-[#a4dcd5]" icon="solar:users-group-rounded-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ loading ? '…' : skillHotnessItems.length }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">项</span></div>
        <div class="mt-1 text-[10px]"><span class="text-[#8f9ca9]">技能热度排行 TOP {{ skillHotnessItems.length }}</span></div>
      </div>
    </section>

    <!-- Tab 条（原型 switchAnalysis；课程匹配分析、报告编制 Tab） -->
    <div class="mt-4 border-b border-[#243749]">
      <div class="flex items-center gap-0" role="tablist" aria-label="岗位与技能分析视图">
        <button
          v-for="tab in TABS"
          :key="tab.key"
          type="button"
          role="tab"
          :aria-selected="activeTab === tab.key"
          :data-test="`tab-${tab.key}`"
          :class="tabClass(tab.key)"
          @click="switchTab(tab.key)"
        >
          {{ tab.label }}
        </button>
      </div>
    </div>

    <!-- 岗位需求结构 -->
    <section v-show="activeTab === 'demand'" class="mt-4">
      <div class="grid grid-cols-12 gap-4">
        <article class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)] xl:col-span-8">
          <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[#243749] px-4 py-3.5">
            <div><h3 class="text-[13px] font-semibold text-[#bbd1e5]">岗位需求分布</h3><p class="mt-0.5 text-[10px] text-[#8d9ba8]">按岗位名称分组的需求数量，来自数据库真实统计</p></div>
          </div>
          <div class="px-4 pb-3 pt-4">
            <template v-if="jobNameDistribution.length > 0">
              <div class="space-y-2.5">
                <div v-for="(item, idx) in jobNameDistribution" :key="item.key" class="flex items-center gap-3">
                  <div class="w-[140px] shrink-0 truncate text-right text-[10px] text-[#acbdcc]">{{ item.key }}</div>
                  <div class="flex-1">
                    <div class="h-5 overflow-hidden rounded-sm bg-[#1d2c38]">
                      <div
                        class="flex h-full items-center rounded-sm px-2 text-[9px] font-medium text-white transition-all"
                        :class="idx === 0 ? 'bg-[#417fae]' : idx === 1 ? 'bg-[#2a86c6]' : idx === 2 ? 'bg-[#3c83b4]' : idx === 3 ? 'bg-[#2a8ac6]' : idx === 4 ? 'bg-[#427fae]' : 'bg-[#4780a9]'"
                        :style="{ width: jobNameDistribution[0] ? Math.max(8, item.count / jobNameDistribution[0].count * 100) + '%' : '8%' }"
                      >{{ item.count }}</div>
                    </div>
                  </div>
                </div>
              </div>
            </template>
            <p v-else-if="loading" class="py-8 text-center text-[11px] text-[#8f9ca9]">加载中…</p>
            <p v-else class="py-8 text-center text-[11px] text-[#8f9ca9]">暂无岗位需求数据</p>
          </div>
          <div class="mx-4 mb-3 grid grid-cols-3 divide-x divide-[#243549] rounded bg-[#142230] py-2.5">
            <div class="px-3"><div class="text-[9px] text-[#919dab]">当前需求总量</div><div class="num mt-1 text-[14px] font-semibold text-[#bbd2e5]">{{ loading ? '…' : jobDemandTotal.toLocaleString() }}</div></div>
            <div class="px-3"><div class="text-[9px] text-[#919dab]">岗位类别数</div><div class="num mt-1 text-[14px] font-semibold text-[#bbd2e5]">{{ loading ? '…' : jobCategoryCount }}</div></div>
            <div class="px-3"><div class="text-[9px] text-[#919dab]">同比</div><div class="num mt-1 text-[14px] font-semibold text-[#a8decb]">{{ loading ? '…' : (jobDemandYoY.rate ?? '暂无') }}</div></div>
          </div>
        </article>
        <article class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] p-4 shadow-[0_12px_28px_rgba(2,8,23,0.45)] xl:col-span-4">
          <div class="flex items-center justify-between"><div><h3 class="text-[13px] font-semibold text-[#bbd1e5]">城市需求分布</h3><p class="mt-0.5 text-[10px] text-[#8d9ba8]">按有效职位数占比</p></div><span class="rounded-sm border border-[#243749] bg-[#0f2235] px-2 py-1 text-[9px] text-[#9cadbc]">TOP 6</span></div>
          <div class="mt-4 space-y-3">
            <template v-if="cityDistribution.length > 0">
              <div v-for="(item, idx) in cityDistribution" :key="item.city">
                <div class="flex items-center justify-between text-[10px]"><span class="text-[#acbdcc]">{{ item.city }}</span><span class="num text-[#a2afbb]">{{ item.count.toLocaleString() }} · {{ item.percent }}</span></div>
                <div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#1d2c38]"><div class="h-full rounded-sm" :class="idx === 0 ? 'bg-[#182e3f]' : idx === 1 ? 'bg-[#132e41]' : idx === 2 ? 'bg-[#152e3f]' : idx === 3 ? 'bg-[#132f41]' : idx === 4 ? 'bg-[#172d3d]' : 'bg-[#192e3d]'" :style="{ width: cityDistribution[0] ? (item.count / cityDistribution[0].count * 100) + '%' : '0%' }"></div></div>
              </div>
            </template>
            <p v-else-if="loading" class="text-[10px] text-[#8f9ca9]">加载中…</p>
            <p v-else class="text-[10px] text-[#8f9ca9]">暂无城市数据</p>
          </div>
        </article>
      </div>
      <article class="mt-4 overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)]">
        <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#243749] px-4 py-3.5">
          <div><h3 class="text-[13px] font-semibold text-[#bbd1e5]">岗位需求明细</h3><p class="mt-0.5 text-[10px] text-[#8d9ba8]">按需求量排序 · 支持岗位与技能双向下钻</p></div>
        </div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[720px] border-collapse text-left">
            <thead class="bg-[#1d2a37] text-[10px] text-[#9aa6b2]"><tr><th class="px-4 py-2.5 font-medium">岗位名称</th><th class="px-3 py-2.5 text-right font-medium">需求量</th><th class="px-3 py-2.5 text-right font-medium">同比</th><th class="px-3 py-2.5 text-right font-medium">累计需求</th><th class="px-3 py-2.5 font-medium">最近数据</th></tr></thead>
            <tbody class="divide-y divide-[#243949] text-[10.5px] text-[#afbdcb]">
              <template v-if="jobDetails.length > 0">
                <tr v-for="job in jobDetails" :key="job.name" class="hover:bg-[#203953]">
                  <td class="px-4 py-2.5"><div class="font-medium text-[#b8ccdd]">{{ job.name }}</div></td>
                  <td class="num px-3 py-2.5 text-right font-semibold text-[#b7cfe3]">{{ job.count.toLocaleString() }}</td>
                  <td class="num px-3 py-2.5 text-right" :class="job.yearOnYear.comparisonAvailable && job.yearOnYear.rate?.startsWith('-') ? 'text-[#cfa98f]' : 'text-[#a8decb]'">{{ job.yearOnYear.comparisonAvailable ? (job.yearOnYear.rate ?? '—') : '暂无对比' }}</td>
                  <td class="num px-3 py-2.5 text-right">{{ job.total.toLocaleString() }}</td>
                  <td class="px-3 py-2.5 text-[9px] text-[#8f9ca9]">{{ job.latest ?? '—' }}</td>
                </tr>
              </template>
              <tr v-else-if="loading"><td colspan="5" class="px-4 py-6 text-center text-[10px] text-[#8f9ca9]">加载中…</td></tr>
              <tr v-else><td colspan="5" class="px-4 py-6 text-center text-[10px] text-[#8f9ca9]">暂无岗位需求数据</td></tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <!-- 技能热度趋势 -->
    <section v-show="activeTab === 'skill'" class="mt-4">
      <div class="grid grid-cols-12 gap-4">
        <article class="col-span-12 rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)] xl:col-span-12">
          <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[#243749] px-4 py-3.5">
            <div><h3 class="text-[13px] font-semibold text-[#bbd1e5]">技能热度排行</h3><p class="mt-0.5 text-[10px] text-[#8d9ba8]">综合评分来自数据库真实统计（频次+增长+薪资溢价）</p></div>
          </div>
          <div class="px-4 pb-3 pt-4">
            <template v-if="skillHotnessItems.length > 0">
              <div class="space-y-2.5">
                <div v-for="(item, idx) in skillHotnessItems" :key="item.tagId" class="flex items-center gap-3">
                  <div class="w-[140px] shrink-0 truncate text-right text-[10px] text-[#acbdcc]">{{ item.tagName }}</div>
                  <div class="flex-1">
                    <div class="h-5 overflow-hidden rounded-sm bg-[#1d2c38]">
                      <div
                        class="flex h-full items-center rounded-sm px-2 text-[9px] font-medium text-white transition-all"
                        :class="idx === 0 ? 'bg-[#417fae]' : idx === 1 ? 'bg-[#2a86c6]' : idx === 2 ? 'bg-[#3c83b4]' : idx === 3 ? 'bg-[#2a8ac6]' : 'bg-[#427fae]'"
                        :style="{ width: Math.max(8, (parseFloat(item.score) || 0)) + '%' }"
                      >{{ item.score }}</div>
                    </div>
                  </div>
                </div>
              </div>
            </template>
            <p v-else-if="loading" class="py-8 text-center text-[11px] text-[#8f9ca9]">加载中…</p>
            <p v-else class="py-8 text-center text-[11px] text-[#8f9ca9]">暂无技能热度数据</p>
          </div>
        </article>
      </div>
      <article class="mt-4 overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)]">
        <div class="flex items-center justify-between border-b border-[#243749] px-4 py-3.5"><div><h3 class="text-[13px] font-semibold text-[#bbd1e5]">技能热度明细</h3><p class="mt-0.5 text-[10px] text-[#8d9ba8]">技能热度指数来自数据库真实统计</p></div></div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[720px] border-collapse text-left">
            <thead class="bg-[#1d2a37] text-[10px] text-[#9aa6b2]"><tr><th class="px-4 py-2.5 font-medium">技能标签</th><th class="px-3 py-2.5 text-right font-medium">综合评分</th><th class="px-3 py-2.5 text-right font-medium">频次得分</th><th class="px-3 py-2.5 text-right font-medium">增长得分</th><th class="px-3 py-2.5 text-right font-medium">薪资溢价</th><th class="px-4 py-2.5 font-medium">备注</th></tr></thead>
            <tbody class="divide-y divide-[#243949] text-[10.5px] text-[#afbdcb]">
              <template v-if="skillHotnessItems.length > 0">
                <tr v-for="item in skillHotnessItems" :key="item.tagId" class="hover:bg-[#203953]">
                  <td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#182e3f]"></span><span class="font-medium text-[#b8ccdd]">{{ item.tagName }}</span></div></td>
                  <td class="num px-3 py-2.5 text-right font-semibold">{{ item.score }}</td>
                  <td class="num px-3 py-2.5 text-right">{{ item.frequencyScore }}</td>
                  <td class="num px-3 py-2.5 text-right">{{ item.growthScore }}</td>
                  <td class="num px-3 py-2.5 text-right">{{ item.salaryPremiumScore ?? '—' }}</td>
                  <td class="px-4 py-2.5">
                    <span v-if="item.comparabilityWeak" class="rounded-sm border border-[#493d24] bg-[#362910] px-2 py-0.5 text-[9px] text-[#dac29e]">可比性弱</span>
                    <span v-else-if="!item.salaryFactorAvailable" class="rounded-sm border border-[#243a49] bg-[#112834] px-2 py-0.5 text-[9px] text-[#a1b7c6]">薪资因子不可用</span>
                    <span v-else class="rounded-sm border border-[#244937] bg-[#103525] px-2 py-0.5 text-[9px] text-[#a9decb]">正常</span>
                  </td>
                </tr>
              </template>
              <tr v-else-if="loading"><td colspan="6" class="px-4 py-6 text-center text-[10px] text-[#8f9ca9]">加载中…</td></tr>
              <tr v-else><td colspan="6" class="px-4 py-6 text-center text-[10px] text-[#8f9ca9]">暂无技能热度数据</td></tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <!-- 课程匹配分析（差异裁决③：REQ-27/AC-35） -->
    <div v-if="activated.course" v-show="activeTab === 'course'">
      <CourseMatchingPanel />
    </div>

    <!-- 报告编制（保留既有报告编制核心流程：多维查询 + 岗位需求明细 + 报告导出） -->
    <div v-if="activated.report" v-show="activeTab === 'report'">
      <ReportPanel />
    </div>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#243749] pt-3 text-[9px] text-[#8f9ba7]">
      <span>产业数据库与人才需求预测系统 · 岗位与技能分析</span><span>分析结果仅供专业建设决策参考 · 数据周期 2026 Q3</span>
    </footer>
  </section>
</template>

<style scoped>
svg text {
  font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
</style>
