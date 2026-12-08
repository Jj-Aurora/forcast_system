<!-- Implements: [REQ-09] [REQ-15] [REQ-27] [AC-11] [AC-20] [AC-35] 岗位与技能分析页（墨刀原型 analysis.html 主体全量复刻）
     差异裁决③：「课程匹配」并入本页为第 4 个 Tab（REQ-27/AC-35，功能见 CourseMatchingPanel）；
     报告编制为独立 Tab（保留既有报告编制核心流程，见 ReportPanel）。
     Tab 初始激活按路由名推导（组件内读 route.name，不改 router）：/analysis/jobs（analysisJobs）→ 原型第 1 个 Tab、
     /analysis/reports（analysisReports）→ 报告编制 Tab、/analysis/course-matching（courseMatching）→ 课程匹配 Tab；
     用户手动切换 Tab 不改变路由。原型纯演示按钮（导出分析集/导出明细/导出技能清单）以 useToast 反馈原型提示文案。 -->
<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useToast } from '../../composables/useToast';
import CourseMatchingPanel from './CourseMatchingPanel.vue';
import ReportPanel from './ReportPanel.vue';

type TabKey = 'demand' | 'skill' | 'link' | 'course' | 'report';

/** Tab 词表：原型 3 个 Tab + 差异裁决③「课程匹配分析」第 4 Tab + 报告编制 Tab */
const TABS: Array<{ key: TabKey; label: string }> = [
  { key: 'demand', label: '岗位需求结构' },
  { key: 'skill', label: '技能热度趋势' },
  { key: 'link', label: '技能—岗位关联' },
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
const router = useRouter();
const toast = useToast();

const initialTab: TabKey = props.initialTab ?? ROUTE_TABS[String(route.name)] ?? 'demand';
const activeTab = ref<TabKey>(initialTab);
// 原型 switchAnalysis 以 hidden 类切换面板（保留在 DOM 不丢状态）；course/report 首次激活才挂载加载数据
const activated = reactive<Record<TabKey, boolean>>({
  demand: true,
  skill: true,
  link: true,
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
    ? 'relative h-10 border-b-2 border-[#0d5b96] px-4 text-[11px] font-semibold text-[#0d5b96]'
    : 'relative h-10 border-b-2 border-transparent px-4 text-[11px] text-[#6c7d8e] hover:text-[#234f70]';
}

// —— 分析范围筛选（原型 applyAnalysisFilters/resetAnalysisFilters：范围文案更新 + 演示反馈）——
const cityFilter = ref('长三角全域');
const jobFamilyFilter = ref('全部岗位');
const periodFilter = ref('2026 Q3');
const SCOPE_SAMPLE = '有效样本 1,246,800 条';
const scopeText = ref(`长三角全域 · 2026 Q3 · ${SCOPE_SAMPLE}`);

function applyAnalysisFilters(): void {
  scopeText.value = `${cityFilter.value} · ${periodFilter.value} · ${SCOPE_SAMPLE}`;
  toast.showToast(`分析范围已更新：${cityFilter.value} · ${periodFilter.value}`);
}

function resetAnalysisFilters(): void {
  cityFilter.value = '长三角全域';
  periodFilter.value = '2026 Q3';
  scopeText.value = `长三角全域 · 2026 Q3 · ${SCOPE_SAMPLE}`;
  toast.showToast('筛选条件已重置');
}

// —— 原型纯演示按钮反馈（showToast 提示文案照搬原型）——
function onExportDataset(): void {
  toast.showToast('分析数据集导出任务已创建');
}

function onExportJobs(): void {
  toast.showToast('已导出岗位需求明细 CSV');
}

function onExportSkills(): void {
  toast.showToast('技能热度明细已导出');
}

// —— 关联洞察转调整建议（原型 adjustments.html 链接 → 应用内路由）——
function gotoAdjustments(): void {
  void router.push('/adjustments');
}
</script>

<template>
  <section>
    <!-- 页头（原型标题区） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#687e92]">
          <span class="rounded-sm bg-[#eaf3fc] px-2 py-1 font-medium text-[#195d91]">分析工作区</span>
          <span>产业数据 → 岗位洞察 → 专业建设依据</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">岗位需求与技能热度分析</h1>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">
          面向软件和信息技术产业，按岗位结构、技能热度与能力关联逐层下钻，为专业方向与课程调整提供依据。
        </p>
      </div>
      <div class="flex items-center gap-2">
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          @click="onExportDataset"
        >
          <iconify-icon class="text-[14px]" icon="solar:export-linear"></iconify-icon>导出分析集
        </button>
      </div>
    </section>

    <!-- 分析范围筛选（原型 applyAnalysisFilters/resetAnalysisFilters） -->
    <section class="mt-4 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border border-[#dbe5ef] bg-white px-4 py-3 shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
      <div class="flex items-center gap-1.5 text-[11px] font-medium text-[#506477]">
        <iconify-icon class="text-[15px] text-[#1d659c]" icon="solar:filter-bold-duotone"></iconify-icon>分析范围
      </div>
      <span class="h-4 w-px bg-[#e3eaf1]"></span>
      <label class="text-[11px] text-[#7a8a9b]">城市</label>
      <select v-model="cityFilter" class="h-7 min-w-[100px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none">
        <option>长三角全域</option><option>上海市</option><option>江苏省</option><option>浙江省</option><option>安徽省</option>
      </select>
      <label class="ml-1 text-[11px] text-[#7a8a9b]">岗位族</label>
      <select v-model="jobFamilyFilter" class="h-7 min-w-[105px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none">
        <option>全部岗位</option><option>技术研发</option><option>数据与 AI</option><option>测试运维</option><option>产品设计</option>
      </select>
      <label class="ml-1 text-[11px] text-[#7a8a9b]">周期</label>
      <select v-model="periodFilter" class="h-7 min-w-[100px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none">
        <option>2026 Q3</option><option>2026 Q2</option><option>2025 Q4</option><option>近 4 个季度</option>
      </select>
      <button type="button" class="h-7 rounded bg-[#0f5b95] px-3 text-[11px] font-medium text-white hover:bg-[#0c4a7b]" @click="applyAnalysisFilters">应用</button>
      <button type="button" class="h-7 rounded border border-[#d8e2ec] bg-white px-3 text-[11px] text-[#64778a] hover:bg-[#f7fafc]" @click="resetAnalysisFilters">重置</button>
      <span class="ml-auto flex items-center gap-1.5 text-[10px] text-[#55728d]"><span class="h-1.5 w-1.5 rounded-full bg-[#2b7bb4]"></span>{{ scopeText }}</span>
    </section>

    <!-- 指标卡（原型静态演示数据） -->
    <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-4">
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">岗位需求总量</span><iconify-icon class="text-[18px] text-[#2d78aa]" icon="solar:case-minimalistic-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">128,640<span class="ml-1 text-[10px] font-normal text-[#8191a2]">个</span></div>
        <div class="mt-1 text-[10px]"><span class="text-[#16815b]">同比 +12.8%</span><span class="ml-2 text-[#8998a7]">较上季度 +3.6%</span></div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">重点岗位类别</span><iconify-icon class="text-[18px] text-[#5b6db7]" icon="solar:layers-minimalistic-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">86<span class="ml-1 text-[10px] font-normal text-[#8191a2]">类</span></div>
        <div class="mt-1 text-[10px]"><span class="text-[#16815b]">新增 7 类</span><span class="ml-2 text-[#8998a7]">AI 相关占 31.4%</span></div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">平均招聘周期</span><iconify-icon class="text-[18px] text-[#b14f3f]" icon="solar:clock-circle-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">23.6<span class="ml-1 text-[10px] font-normal text-[#8191a2]">天</span></div>
        <div class="mt-1 text-[10px]"><span class="text-[#b05b3c]">紧缺岗位 +4.2 天</span><span class="ml-2 text-[#8998a7]">整体持平</span></div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">人才供需比</span><iconify-icon class="text-[18px] text-[#218376]" icon="solar:users-group-rounded-bold-duotone"></iconify-icon></div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">1 : 2.4</div>
        <div class="mt-1 text-[10px]"><span class="text-[#b05b3c]">供给缺口扩大</span><span class="ml-2 text-[#8998a7]">AI 岗位达 1 : 3.1</span></div>
      </div>
    </section>

    <!-- Tab 条（原型 switchAnalysis；第 4 Tab 课程匹配分析、第 5 Tab 报告编制） -->
    <div class="mt-4 border-b border-[#d8e2ec]">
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
        <span class="ml-3 hidden items-center gap-1 text-[9px] text-[#99a7b5] sm:flex"><iconify-icon class="text-[12px]" icon="solar:refresh-line-duotone"></iconify-icon>自动分析于 02:31 完成</span>
      </div>
    </div>

    <!-- 岗位需求结构 -->
    <section v-show="activeTab === 'demand'" class="mt-4">
      <div class="grid grid-cols-12 gap-4">
        <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-8">
          <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[#edf2f7] px-4 py-3.5">
            <div><h3 class="text-[13px] font-semibold text-[#17344f]">岗位需求规模与薪酬走势</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">季度有效职位数（柱）与平均月薪（折线），2025 Q1 — 2026 Q3</p></div>
            <div class="flex items-center gap-3 text-[10px] text-[#6b7e91]"><span class="flex items-center gap-1"><span class="h-2 w-2 rounded-sm bg-[#bdd7e9]"></span>岗位需求</span><span class="flex items-center gap-1"><span class="h-0.5 w-3 bg-[#1d8574]"></span>平均月薪</span></div>
          </div>
          <div class="px-4 pb-2 pt-3">
            <svg aria-label="2025Q1至2026Q3岗位需求与平均月薪走势" class="h-[250px] w-full" role="img" viewBox="0 0 800 250">
              <g stroke="#e8eef4"><line x1="60" x2="774" y1="26" y2="26"></line><line x1="60" x2="774" y1="74" y2="74"></line><line x1="60" x2="774" y1="122" y2="122"></line><line x1="60" x2="774" y1="170" y2="170"></line><line x1="60" x2="774" y1="218" y2="218"></line></g>
              <g fill="#8999a9" font-size="9" text-anchor="end"><text x="50" y="29">160k</text><text x="50" y="77">120k</text><text x="50" y="125">80k</text><text x="50" y="173">40k</text><text x="50" y="221">0</text></g>
              <g fill="#8999a9" font-size="9" text-anchor="start"><text x="782" y="29">26k</text><text x="782" y="77">22k</text><text x="782" y="125">18k</text><text x="782" y="173">14k</text><text x="782" y="221">10k</text></g>
              <g fill="#7890a5" font-size="9" text-anchor="middle">
                <text x="110" y="239">25Q1</text><text x="212" y="239">25Q2</text><text x="314" y="239">25Q3</text><text x="416" y="239">25Q4</text><text x="518" y="239">26Q1</text><text x="620" y="239">26Q2</text><text x="722" y="239">26Q3</text>
              </g>
              <g fill="#c8dce9">
                <rect height="110" rx="2" width="48" x="86" y="108"></rect><rect height="118" rx="2" width="48" x="188" y="100"></rect><rect height="126" rx="2" width="48" x="290" y="92"></rect><rect height="136" rx="2" width="48" x="392" y="82"></rect><rect height="149" rx="2" width="48" x="494" y="69"></rect><rect height="161" rx="2" width="48" x="596" y="57"></rect>
              </g>
              <rect fill="#2f7dab" height="171" rx="2" width="48" x="698" y="47"></rect>
              <g fill="#58758c" font-size="8.5" text-anchor="middle"><text x="110" y="101">80.6k</text><text x="212" y="93">86.2k</text><text x="314" y="85">91.8k</text><text x="416" y="75">98.4k</text><text x="518" y="62">107.2k</text><text x="620" y="50">115.8k</text></g>
              <text fill="#1d6290" font-size="9" font-weight="600" text-anchor="middle" x="722" y="40">128.6k</text>
              <path d="M110 184 L212 178 L314 172 L416 162 L518 156 L620 147 L722 136" fill="none" stroke="#1d8574" stroke-linecap="round" stroke-linejoin="round" stroke-width="2"></path>
              <g fill="#ffffff" stroke="#1d8574" stroke-width="1.8"><circle cx="110" cy="184" r="3"></circle><circle cx="212" cy="178" r="3"></circle><circle cx="314" cy="172" r="3"></circle><circle cx="416" cy="162" r="3"></circle><circle cx="518" cy="156" r="3"></circle><circle cx="620" cy="147" r="3"></circle><circle cx="722" cy="136" r="3"></circle></g>
              <g fill="#1e7d6c" font-size="8.5" text-anchor="middle"><text x="110" y="197">15.2k</text><text x="212" y="191">15.8k</text><text x="314" y="185">16.1k</text><text x="416" y="175">16.9k</text><text x="518" y="169">17.4k</text><text x="620" y="160">18.2k</text><text x="722" y="149">19.4k</text></g>
            </svg>
          </div>
          <div class="mx-4 mb-3 grid grid-cols-3 divide-x divide-[#e7edf4] rounded bg-[#f8fafc] py-2.5">
            <div class="px-3"><div class="text-[9px] text-[#8493a3]">2026 Q3 需求</div><div class="num mt-1 text-[14px] font-semibold text-[#173650]">128,640</div></div>
            <div class="px-3"><div class="text-[9px] text-[#8493a3]">平均月薪</div><div class="num mt-1 text-[14px] font-semibold text-[#173650]">¥19,420</div></div>
            <div class="px-3"><div class="text-[9px] text-[#8493a3]">同比增速</div><div class="num mt-1 text-[14px] font-semibold text-[#17805b]">+12.8%</div></div>
          </div>
        </article>
        <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-4">
          <div class="flex items-center justify-between"><div><h3 class="text-[13px] font-semibold text-[#17344f]">城市需求分布</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">按有效职位数占比</p></div><span class="rounded-sm border border-[#dbe7f2] bg-[#f8fbfe] px-2 py-1 text-[9px] text-[#5f7b92]">TOP 6</span></div>
          <div class="mt-4 space-y-3">
            <div><div class="flex items-center justify-between text-[10px]"><span class="text-[#425b71]">上海</span><span class="num text-[#607588]">46,820 · 36.4%</span></div><div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#eef3f7]"><div class="h-full w-[100%] rounded-sm bg-[#155d94]"></div></div></div>
            <div><div class="flex items-center justify-between text-[10px]"><span class="text-[#425b71]">杭州</span><span class="num text-[#607588]">31,540 · 24.5%</span></div><div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#eef3f7]"><div class="h-full w-[67%] rounded-sm bg-[#2b75a9]"></div></div></div>
            <div><div class="flex items-center justify-between text-[10px]"><span class="text-[#425b71]">苏州</span><span class="num text-[#607588]">24,780 · 19.3%</span></div><div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#eef3f7]"><div class="h-full w-[53%] rounded-sm bg-[#4689b6]"></div></div></div>
            <div class="rounded-sm bg-[#f2f8fe] px-1 py-1"><div class="flex items-center justify-between text-[10px]"><span class="font-medium text-[#165783]">南京 <span class="rounded-sm bg-[#dceefc] px-1 text-[8px] font-normal">本地</span></span><span class="num font-semibold text-[#165783]">21,360 · 16.6%</span></div><div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#dceaf4]"><div class="h-full w-[46%] rounded-sm bg-[#2382bd]"></div></div></div>
            <div><div class="flex items-center justify-between text-[10px]"><span class="text-[#425b71]">宁波</span><span class="num text-[#607588]">12,460 · 9.7%</span></div><div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#eef3f7]"><div class="h-full w-[27%] rounded-sm bg-[#6e9ec2]"></div></div></div>
            <div><div class="flex items-center justify-between text-[10px]"><span class="text-[#425b71]">合肥</span><span class="num text-[#607588]">9,840 · 7.6%</span></div><div class="mt-1.5 h-2 overflow-hidden rounded-sm bg-[#eef3f7]"><div class="h-full w-[21%] rounded-sm bg-[#8aafc9]"></div></div></div>
          </div>
          <div class="mt-4 grid grid-cols-2 gap-2 border-t border-[#edf2f6] pt-3">
            <div><div class="text-[9px] text-[#8998a7]">最高薪酬城市</div><div class="mt-1 text-[11px] font-medium text-[#324d64]">上海 · ¥21,860</div></div>
            <div><div class="text-[9px] text-[#8998a7]">最高增速城市</div><div class="mt-1 text-[11px] font-medium text-[#324d64]">合肥 · +18.2%</div></div>
          </div>
        </article>
      </div>
      <article class="mt-4 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
        <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#edf2f7] px-4 py-3.5">
          <div><h3 class="text-[13px] font-semibold text-[#17344f]">岗位需求明细</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">按需求量排序 · 支持岗位与技能双向下钻</p></div>
          <div class="flex items-center gap-2"><span class="flex items-center gap-1 text-[9px] text-[#7d8e9e]"><span class="h-1.5 w-1.5 rounded-full bg-[#c35a3e]"></span>紧缺指数 ≥ 80</span><button type="button" class="rounded border border-[#d6e2ec] px-2 py-1 text-[10px] text-[#315c7f] hover:bg-[#f7fafc]" @click="onExportJobs">导出明细</button></div>
        </div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[920px] border-collapse text-left">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]"><tr><th class="px-4 py-2.5 font-medium">岗位名称</th><th class="px-3 py-2.5 text-right font-medium">需求量</th><th class="px-3 py-2.5 text-right font-medium">同比</th><th class="px-3 py-2.5 text-right font-medium">平均月薪</th><th class="px-3 py-2.5 font-medium">核心技能</th><th class="px-3 py-2.5 font-medium">紧缺指数</th><th class="px-4 py-2.5 font-medium">需求判断</th></tr></thead>
            <tbody class="divide-y divide-[#edf2f6] text-[10.5px] text-[#43586c]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">AI 应用开发工程师</div><div class="mt-0.5 text-[9px] text-[#97a4b1]">技术研发 · 数据与 AI</div></td><td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">18,420</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+24.6%</td><td class="num px-3 py-2.5 text-right">¥23,680</td><td class="px-3 py-2.5"><div class="flex flex-wrap gap-1"><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">Python</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">大模型</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">RAG</span></div></td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[60px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[92%] rounded-full bg-[#c45738]"></div></div><span class="num text-[9px]">92</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0c8bf] bg-[#fff4f1] px-2 py-0.5 text-[9px] text-[#ab4d35]">持续紧缺</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">云原生开发工程师</div><div class="mt-0.5 text-[9px] text-[#97a4b1]">技术研发 · 基础架构</div></td><td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">15,780</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+13.8%</td><td class="num px-3 py-2.5 text-right">¥21,460</td><td class="px-3 py-2.5"><div class="flex flex-wrap gap-1"><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">K8s</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">Go</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">微服务</span></div></td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[60px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[86%] rounded-full bg-[#c97a41]"></div></div><span class="num text-[9px]">86</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0c8bf] bg-[#fff4f1] px-2 py-0.5 text-[9px] text-[#ab4d35]">持续紧缺</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">数据治理工程师</div><div class="mt-0.5 text-[9px] text-[#97a4b1]">数据工程 · 数据管理</div></td><td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">11,260</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+11.4%</td><td class="num px-3 py-2.5 text-right">¥18,920</td><td class="px-3 py-2.5"><div class="flex flex-wrap gap-1"><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">SQL</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">数据标准</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">血缘</span></div></td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[60px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[81%] rounded-full bg-[#b98b48]"></div></div><span class="num text-[9px]">81</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0ddb8] bg-[#fff9ed] px-2 py-0.5 text-[9px] text-[#96661e]">重点关注</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">软件测试开发工程师</div><div class="mt-0.5 text-[9px] text-[#97a4b1]">测试运维 · 质量保障</div></td><td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">10,940</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+5.2%</td><td class="num px-3 py-2.5 text-right">¥16,340</td><td class="px-3 py-2.5"><div class="flex flex-wrap gap-1"><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">自动化</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">性能</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">安全</span></div></td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[60px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[68%] rounded-full bg-[#4c92b5]"></div></div><span class="num text-[9px]">68</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#d3e2ed] bg-[#f6fafc] px-2 py-0.5 text-[9px] text-[#4d7087]">总体平稳</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">前端体验工程师</div><div class="mt-0.5 text-[9px] text-[#97a4b1]">技术研发 · 终端开发</div></td><td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">9,860</td><td class="num px-3 py-2.5 text-right text-[#a5683f]">-1.8%</td><td class="num px-3 py-2.5 text-right">¥17,820</td><td class="px-3 py-2.5"><div class="flex flex-wrap gap-1"><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">TypeScript</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">跨端</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">可视化</span></div></td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[60px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[54%] rounded-full bg-[#5b93af]"></div></div><span class="num text-[9px]">54</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#d3e2ed] bg-[#f6fafc] px-2 py-0.5 text-[9px] text-[#4d7087]">结构优化</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">智能体应用工程师</div><div class="mt-0.5 text-[9px] text-[#97a4b1]">数据与 AI · 新兴岗位</div></td><td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">7,460</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+38.2%</td><td class="num px-3 py-2.5 text-right">¥25,140</td><td class="px-3 py-2.5"><div class="flex flex-wrap gap-1"><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">Agent</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">工具调用</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#34668a]">评测</span></div></td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[60px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[89%] rounded-full bg-[#bf5e3d]"></div></div><span class="num text-[9px]">89</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0c8bf] bg-[#fff4f1] px-2 py-0.5 text-[9px] text-[#ab4d35]">快速上升</span></td></tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <!-- 技能热度趋势 -->
    <section v-show="activeTab === 'skill'" class="mt-4">
      <div class="grid grid-cols-12 gap-4">
        <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-12">
          <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[#edf2f7] px-4 py-3.5">
            <div><h3 class="text-[13px] font-semibold text-[#17344f]">核心技能热度变化</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">技能热度指数 0—100，综合需求频次、薪资溢价与岗位覆盖度</p></div>
            <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-[9px] text-[#6b7e91]">
              <span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#165d94]"></span>大模型应用</span><span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#23897a]"></span>云原生</span><span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#b58438]"></span>数据治理</span><span class="flex items-center gap-1"><span class="h-1.5 w-1.5 rounded-full bg-[#657b92]"></span>Python 工程化</span>
            </div>
          </div>
          <div class="px-3 pb-2 pt-3">
            <svg aria-label="2025Q1至2026Q3核心技能热度变化折线图" class="h-[255px] w-full" role="img" viewBox="0 0 800 255">
              <g stroke="#e8eef4"><line x1="58" x2="770" y1="26" y2="26"></line><line x1="58" x2="770" y1="68" y2="68"></line><line x1="58" x2="770" y1="110" y2="110"></line><line x1="58" x2="770" y1="152" y2="152"></line><line x1="58" x2="770" y1="194" y2="194"></line><line x1="58" x2="770" y1="232" y2="232"></line></g>
              <g fill="#8999a9" font-size="9" text-anchor="end"><text x="48" y="29">100</text><text x="48" y="71">80</text><text x="48" y="113">60</text><text x="48" y="155">40</text><text x="48" y="197">20</text><text x="48" y="235">0</text></g>
              <g fill="#7890a5" font-size="9" text-anchor="middle"><text x="100" y="247">25Q1</text><text x="212" y="247">25Q2</text><text x="324" y="247">25Q3</text><text x="436" y="247">25Q4</text><text x="548" y="247">26Q1</text><text x="660" y="247">26Q2</text><text x="772" y="247">26Q3</text></g>
              <path d="M100 142 L212 130 L324 116 L436 92 L548 74 L660 58 L772 38" fill="none" stroke="#165d94" stroke-linecap="round" stroke-width="2.3"></path>
              <path d="M100 80 L212 76 L324 70 L436 66 L548 56 L660 46 L772 32" fill="none" stroke="#23897a" stroke-linecap="round" stroke-width="2"></path>
              <path d="M100 94 L212 88 L324 84 L436 78 L548 66 L660 52 L772 44" fill="none" stroke="#b58438" stroke-linecap="round" stroke-width="1.8"></path>
              <path d="M100 84 L212 80 L324 74 L436 68 L548 64 L660 54 L772 56" fill="none" stroke="#657b92" stroke-dasharray="5 4" stroke-linecap="round" stroke-width="1.8"></path>
              <g fill="#ffffff" stroke="#165d94" stroke-width="1.8"><circle cx="100" cy="142" r="3"></circle><circle cx="324" cy="116" r="3"></circle><circle cx="548" cy="74" r="3"></circle><circle cx="772" cy="38" r="3"></circle></g>
              <g fill="#165d94" font-size="8.5" text-anchor="middle"><text x="100" y="155">62.4</text><text x="548" y="87">83.1</text></g>
              <g fill="#165d94" font-size="9" font-weight="600"><text x="762" y="30">92.4</text></g>
              <g fill="#23897a" font-size="9" font-weight="600" text-anchor="end"><text x="762" y="24">88.7</text></g>
            </svg>
          </div>
          <div class="mx-4 mb-3 flex items-center gap-6 rounded bg-[#f8fafc] px-4 py-2.5 text-[9px] text-[#708297]"><span>整体热度均值 <strong class="num text-[#2b526f]">77.6</strong></span><span>季度上升技能 <strong class="num text-[#167f5b]">196 项</strong></span><span>下降技能 <strong class="num text-[#a3623d]">42 项</strong></span><span class="ml-auto">数据点：2025Q1—2026Q3</span></div>
        </article>
      </div>
      <article class="mt-4 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
        <div class="flex items-center justify-between border-b border-[#edf2f7] px-4 py-3.5"><div><h3 class="text-[13px] font-semibold text-[#17344f]">技能热度明细与课程覆盖</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">热度、变化、课程覆盖度三维对照，辅助识别教学供给缺口</p></div><button type="button" class="rounded border border-[#d6e2ec] px-2.5 py-1.5 text-[10px] text-[#315c7f] hover:bg-[#f7fafc]" @click="onExportSkills">导出技能清单</button></div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[920px] border-collapse text-left">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]"><tr><th class="px-4 py-2.5 font-medium">技能标签</th><th class="px-3 py-2.5 text-right font-medium">热度指数</th><th class="px-3 py-2.5 text-right font-medium">同比变化</th><th class="px-3 py-2.5 text-right font-medium">关联岗位</th><th class="px-3 py-2.5 font-medium">主要岗位</th><th class="px-3 py-2.5 font-medium">课程覆盖率</th><th class="px-4 py-2.5 font-medium">更新提示</th></tr></thead>
            <tbody class="divide-y divide-[#edf2f6] text-[10.5px] text-[#43586c]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#1d659b]"></span><span class="font-medium text-[#253f56]">大模型应用开发</span></div></td><td class="num px-3 py-2.5 text-right font-semibold">92.4</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+18.6%</td><td class="num px-3 py-2.5 text-right">42 类</td><td class="px-3 py-2.5 text-[#5b7083]">AI 应用开发、算法工程</td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[64px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[38%] rounded-full bg-[#c07e35]"></div></div><span class="num text-[9px]">38%</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0ddb8] bg-[#fff9ed] px-2 py-0.5 text-[9px] text-[#96661e]">建议增补</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#1d659b]"></span><span class="font-medium text-[#253f56]">云原生架构</span></div></td><td class="num px-3 py-2.5 text-right font-semibold">88.7</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+11.2%</td><td class="num px-3 py-2.5 text-right">31 类</td><td class="px-3 py-2.5 text-[#5b7083]">云原生开发、SRE</td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[64px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[72%] rounded-full bg-[#3486ad]"></div></div><span class="num text-[9px]">72%</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-2 py-0.5 text-[9px] text-[#177f59]">基本匹配</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#1d659b]"></span><span class="font-medium text-[#253f56]">数据治理</span></div></td><td class="num px-3 py-2.5 text-right font-semibold">84.3</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+9.8%</td><td class="num px-3 py-2.5 text-right">26 类</td><td class="px-3 py-2.5 text-[#5b7083]">数据治理、数据仓库</td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[64px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[61%] rounded-full bg-[#4e90af]"></div></div><span class="num text-[9px]">61%</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0ddb8] bg-[#fff9ed] px-2 py-0.5 text-[9px] text-[#96661e]">课程补强</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#1d659b]"></span><span class="font-medium text-[#253f56]">Python 工程化</span></div></td><td class="num px-3 py-2.5 text-right font-semibold">82.1</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+6.4%</td><td class="num px-3 py-2.5 text-right">54 类</td><td class="px-3 py-2.5 text-[#5b7083]">后端开发、数据开发</td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[64px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[89%] rounded-full bg-[#3f9b8e]"></div></div><span class="num text-[9px]">89%</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-2 py-0.5 text-[9px] text-[#177f59]">覆盖充分</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#1d659b]"></span><span class="font-medium text-[#253f56]">智能体（Agent）开发</span></div></td><td class="num px-3 py-2.5 text-right font-semibold">79.8</td><td class="num px-3 py-2.5 text-right text-[#16815b]">+22.4%</td><td class="num px-3 py-2.5 text-right">18 类</td><td class="px-3 py-2.5 text-[#5b7083]">智能体应用、AI 产品</td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[64px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[32%] rounded-full bg-[#c25f3f]"></div></div><span class="num text-[9px]">32%</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#f0c8bf] bg-[#fff4f1] px-2 py-0.5 text-[9px] text-[#ab4d35]">优先新增</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="flex items-center gap-2"><span class="h-1.5 w-1.5 rounded-sm bg-[#1d659b]"></span><span class="font-medium text-[#253f56]">低代码平台</span></div></td><td class="num px-3 py-2.5 text-right font-semibold">74.6</td><td class="num px-3 py-2.5 text-right text-[#a5623d]">-2.1%</td><td class="num px-3 py-2.5 text-right">21 类</td><td class="px-3 py-2.5 text-[#5b7083]">企业数字化、实施顾问</td><td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[64px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full w-[54%] rounded-full bg-[#7d95a8]"></div></div><span class="num text-[9px]">54%</span></div></td><td class="px-4 py-2.5"><span class="rounded-sm border border-[#d3e2ed] bg-[#f6fafc] px-2 py-0.5 text-[9px] text-[#4d7087]">维持现状</span></td></tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <!-- 技能—岗位关联 -->
    <section v-show="activeTab === 'link'" class="mt-4">
      <div class="grid grid-cols-12 gap-4">
        <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-8">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div><h3 class="text-[13px] font-semibold text-[#17344f]">技能—岗位关联矩阵</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">数值表示共现强度与岗位覆盖度综合系数，范围 0—1</p></div>
            <div class="flex items-center gap-1.5 text-[9px] text-[#7f8f9f]"><span>弱</span><span class="h-2 w-4 rounded-sm bg-[#edf4f8]"></span><span class="h-2 w-4 rounded-sm bg-[#c4dceb]"></span><span class="h-2 w-4 rounded-sm bg-[#7fb2d1]"></span><span class="h-2 w-4 rounded-sm bg-[#2f79a7]"></span><span class="h-2 w-4 rounded-sm bg-[#0e507f]"></span><span>强</span></div>
          </div>
          <div class="mt-4 overflow-x-auto">
            <div class="min-w-[680px]">
              <div class="grid grid-cols-[132px_repeat(6,1fr)] gap-1 text-center">
                <div></div>
                <div class="pb-2 text-[9px] font-medium text-[#577086]">AI应用开发</div><div class="pb-2 text-[9px] font-medium text-[#577086]">云原生开发</div><div class="pb-2 text-[9px] font-medium text-[#577086]">数据治理</div><div class="pb-2 text-[9px] font-medium text-[#577086]">测试开发</div><div class="pb-2 text-[9px] font-medium text-[#577086]">前端体验</div><div class="pb-2 text-[9px] font-medium text-[#577086]">智能体应用</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">Python 工程化</div><div class="grid h-9 place-items-center rounded-sm bg-[#1b6396] text-[10px] font-medium text-white">0.91</div><div class="grid h-9 place-items-center rounded-sm bg-[#81b3cf] text-[10px] text-[#174663]">0.62</div><div class="grid h-9 place-items-center rounded-sm bg-[#b5d5e5] text-[10px] text-[#2d546e]">0.43</div><div class="grid h-9 place-items-center rounded-sm bg-[#8cbcd6] text-[10px] text-[#1e4c69]">0.58</div><div class="grid h-9 place-items-center rounded-sm bg-[#d8e8f1] text-[10px] text-[#4c6c80]">0.27</div><div class="grid h-9 place-items-center rounded-sm bg-[#2a75a4] text-[10px] text-white">0.84</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">大模型应用</div><div class="grid h-9 place-items-center rounded-sm bg-[#0e507f] text-[10px] font-medium text-white">0.95</div><div class="grid h-9 place-items-center rounded-sm bg-[#dcebf3] text-[10px] text-[#4c6c80]">0.22</div><div class="grid h-9 place-items-center rounded-sm bg-[#c2dde9] text-[10px] text-[#3b6078]">0.36</div><div class="grid h-9 place-items-center rounded-sm bg-[#cce2ed] text-[10px] text-[#3b6078]">0.31</div><div class="grid h-9 place-items-center rounded-sm bg-[#e4eef4] text-[10px] text-[#5c7889]">0.18</div><div class="grid h-9 place-items-center rounded-sm bg-[#155d8e] text-[10px] font-medium text-white">0.93</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">RAG 工程</div><div class="grid h-9 place-items-center rounded-sm bg-[#1d6a9d] text-[10px] font-medium text-white">0.88</div><div class="grid h-9 place-items-center rounded-sm bg-[#e3edf4] text-[10px] text-[#5c7889]">0.17</div><div class="grid h-9 place-items-center rounded-sm bg-[#85b6d0] text-[10px] text-[#1e4c69]">0.61</div><div class="grid h-9 place-items-center rounded-sm bg-[#d9e9f2] text-[10px] text-[#4c6c80]">0.26</div><div class="grid h-9 place-items-center rounded-sm bg-[#e8f1f6] text-[10px] text-[#5c7889]">0.13</div><div class="grid h-9 place-items-center rounded-sm bg-[#236f9f] text-[10px] font-medium text-white">0.86</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">云原生 / K8s</div><div class="grid h-9 place-items-center rounded-sm bg-[#d7e8f1] text-[10px] text-[#4c6c80]">0.28</div><div class="grid h-9 place-items-center rounded-sm bg-[#0f5384] text-[10px] font-medium text-white">0.94</div><div class="grid h-9 place-items-center rounded-sm bg-[#90bfd7] text-[10px] text-[#1e4c69]">0.56</div><div class="grid h-9 place-items-center rounded-sm bg-[#b1d1e2] text-[10px] text-[#2d546e]">0.45</div><div class="grid h-9 place-items-center rounded-sm bg-[#e3eef4] text-[10px] text-[#5c7889]">0.18</div><div class="grid h-9 place-items-center rounded-sm bg-[#c8e0ec] text-[10px] text-[#3b6078]">0.33</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">数据治理 / SQL</div><div class="grid h-9 place-items-center rounded-sm bg-[#b4d4e4] text-[10px] text-[#2d546e]">0.44</div><div class="grid h-9 place-items-center rounded-sm bg-[#d9e9f2] text-[10px] text-[#4c6c80]">0.25</div><div class="grid h-9 place-items-center rounded-sm bg-[#0f5384] text-[10px] font-medium text-white">0.94</div><div class="grid h-9 place-items-center rounded-sm bg-[#8ebdd5] text-[10px] text-[#1e4c69]">0.57</div><div class="grid h-9 place-items-center rounded-sm bg-[#e2edf4] text-[10px] text-[#5c7889]">0.16</div><div class="grid h-9 place-items-center rounded-sm bg-[#a8ccdf] text-[10px] text-[#2d546e]">0.49</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">自动化 / 测试框架</div><div class="grid h-9 place-items-center rounded-sm bg-[#cbe1ec] text-[10px] text-[#3b6078]">0.32</div><div class="grid h-9 place-items-center rounded-sm bg-[#9bc5da] text-[10px] text-[#1e4c69]">0.53</div><div class="grid h-9 place-items-center rounded-sm bg-[#d7e8f1] text-[10px] text-[#4c6c80]">0.28</div><div class="grid h-9 place-items-center rounded-sm bg-[#0f5384] text-[10px] font-medium text-white">0.95</div><div class="grid h-9 place-items-center rounded-sm bg-[#b1d1e2] text-[10px] text-[#2d546e]">0.45</div><div class="grid h-9 place-items-center rounded-sm bg-[#c5dee9] text-[10px] text-[#3b6078]">0.35</div>
                <div class="flex items-center text-[9px] font-medium text-[#4f677d]">TypeScript / 跨端</div><div class="grid h-9 place-items-center rounded-sm bg-[#e5eff5] text-[10px] text-[#5c7889]">0.15</div><div class="grid h-9 place-items-center rounded-sm bg-[#e4eef4] text-[10px] text-[#5c7889]">0.19</div><div class="grid h-9 place-items-center rounded-sm bg-[#e9f2f7] text-[10px] text-[#5c7889]">0.11</div><div class="grid h-9 place-items-center rounded-sm bg-[#d3e5ef] text-[10px] text-[#4c6c80]">0.29</div><div class="grid h-9 place-items-center rounded-sm bg-[#0f5384] text-[10px] font-medium text-white">0.96</div><div class="grid h-9 place-items-center rounded-sm bg-[#d8e8f1] text-[10px] text-[#4c6c80]">0.24</div>
              </div>
            </div>
          </div>
          <div class="mt-3 border-t border-[#edf2f6] pt-2 text-[9px] text-[#93a1af]">系数算法：招聘文本共现频次 45% + 岗位覆盖率 35% + 技能要求权重 20%。</div>
        </article>
        <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-4">
          <div class="flex items-center gap-2"><div class="h-4 w-1 rounded-full bg-[#1b659f]"></div><h3 class="text-[13px] font-semibold text-[#17344f]">关联洞察</h3></div>
          <div class="mt-3 space-y-2.5">
            <div class="rounded-sm border border-[#dce9f3] bg-[#f7fbfe] p-3">
              <div class="flex items-center justify-between"><span class="text-[10px] font-medium text-[#24516f]">最强技能组合</span><span class="num text-[10px] font-semibold text-[#155d8e]">0.95</span></div>
              <div class="mt-1.5 text-[11px] font-semibold text-[#173a54]">大模型应用 + Python 工程化</div>
              <p class="mt-1 text-[9px] leading-4 text-[#718495]">覆盖 92% 的 AI 应用开发岗位，建议在《Python 程序设计》中前置模型调用与工程化规范。</p>
            </div>
            <div class="rounded-sm border border-[#dce9f3] bg-[#f7fbfe] p-3">
              <div class="flex items-center justify-between"><span class="text-[10px] font-medium text-[#24516f]">课程联动优先级</span><span class="text-[9px] text-[#a26a2b]">高</span></div>
              <div class="mt-1.5 text-[11px] font-semibold text-[#173a54]">RAG 工程 + 数据治理</div>
              <p class="mt-1 text-[9px] leading-4 text-[#718495]">关联系数 0.61，企业级知识库项目同时覆盖数据清洗、向量化与评测环节。</p>
            </div>
            <div class="rounded-sm border border-[#e6edf3] bg-[#fafcfd] p-3">
              <div class="flex items-center justify-between"><span class="text-[10px] font-medium text-[#24516f]">弱关联提示</span><span class="text-[9px] text-[#1e7c62]">可解耦</span></div>
              <div class="mt-1.5 text-[11px] font-semibold text-[#173a54]">TypeScript 与 AI 应用开发</div>
              <p class="mt-1 text-[9px] leading-4 text-[#718495]">当前关联度仅 0.15，不建议将前端技术栈作为 AI 方向的核心先修要求。</p>
            </div>
          </div>
          <button
            type="button"
            class="mt-3 flex h-8 w-full items-center justify-center gap-1.5 rounded bg-[#0f5b95] text-[10px] font-medium text-white hover:bg-[#0b4c7e]"
            @click="gotoAdjustments"
          >
            将关联洞察转为调整建议<iconify-icon class="text-[12px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
          </button>
        </article>
      </div>
      <article class="mt-4 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
        <div class="border-b border-[#edf2f7] px-4 py-3.5"><h3 class="text-[13px] font-semibold text-[#17344f]">高关联能力组合清单</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">优先用于课程模块重构与实践项目设计</p></div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[820px] border-collapse text-left">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]"><tr><th class="px-4 py-2.5 font-medium">能力组合</th><th class="px-3 py-2.5 font-medium">主要岗位</th><th class="px-3 py-2.5 text-right font-medium">关联度</th><th class="px-3 py-2.5 text-right font-medium">岗位覆盖</th><th class="px-3 py-2.5 font-medium">能力层级</th><th class="px-4 py-2.5 font-medium">建设建议</th></tr></thead>
            <tbody class="divide-y divide-[#edf2f6] text-[10.5px] text-[#43586c]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#253f56]">大模型应用 + Python 工程化</td><td class="px-3 py-2.5">AI 应用开发工程师</td><td class="num px-3 py-2.5 text-right font-semibold text-[#1c5f90]">0.91</td><td class="num px-3 py-2.5 text-right">92%</td><td class="px-3 py-2.5"><span class="rounded-sm bg-[#eef4fa] px-1.5 py-0.5 text-[9px] text-[#386b8c]">核心能力</span></td><td class="px-4 py-2.5 text-[#5d7285]">融入专业核心课与综合实践</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#253f56]">RAG 工程 + 数据治理</td><td class="px-3 py-2.5">智能体应用工程师</td><td class="num px-3 py-2.5 text-right font-semibold text-[#1c5f90]">0.86</td><td class="num px-3 py-2.5 text-right">84%</td><td class="px-3 py-2.5"><span class="rounded-sm bg-[#f8f1e6] px-1.5 py-0.5 text-[9px] text-[#8c6428]">进阶能力</span></td><td class="px-4 py-2.5 text-[#5d7285]">新增项目案例与模块化课程</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#253f56]">云原生 + 微服务架构</td><td class="px-3 py-2.5">云原生开发工程师</td><td class="num px-3 py-2.5 text-right font-semibold text-[#1c5f90]">0.94</td><td class="num px-3 py-2.5 text-right">88%</td><td class="px-3 py-2.5"><span class="rounded-sm bg-[#eef4fa] px-1.5 py-0.5 text-[9px] text-[#386b8c]">核心能力</span></td><td class="px-4 py-2.5 text-[#5d7285]">强化《软件体系结构》实验环节</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#253f56]">自动化测试 + 质量工程</td><td class="px-3 py-2.5">软件测试开发工程师</td><td class="num px-3 py-2.5 text-right font-semibold text-[#1c5f90]">0.95</td><td class="num px-3 py-2.5 text-right">91%</td><td class="px-3 py-2.5"><span class="rounded-sm bg-[#eef4fa] px-1.5 py-0.5 text-[9px] text-[#386b8c]">核心能力</span></td><td class="px-4 py-2.5 text-[#5d7285]">维持课程，更新自动化工具链</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#253f56]">TypeScript + 跨端体验</td><td class="px-3 py-2.5">前端体验工程师</td><td class="num px-3 py-2.5 text-right font-semibold text-[#1c5f90]">0.96</td><td class="num px-3 py-2.5 text-right">76%</td><td class="px-3 py-2.5"><span class="rounded-sm bg-[#f0f4f7] px-1.5 py-0.5 text-[9px] text-[#577287]">专业能力</span></td><td class="px-4 py-2.5 text-[#5d7285]">作为前端方向选修课保留</td></tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <!-- 课程匹配分析（差异裁决③：第 4 个 Tab，REQ-27/AC-35） -->
    <div v-if="activated.course" v-show="activeTab === 'course'">
      <CourseMatchingPanel />
    </div>

    <!-- 报告编制（保留既有报告编制核心流程：多维查询 + 岗位需求明细 + 报告导出） -->
    <div v-if="activated.report" v-show="activeTab === 'report'">
      <ReportPanel />
    </div>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#dde6ef] pt-3 text-[9px] text-[#8b99a7]">
      <span>产业数据库与人才需求预测系统 · 岗位与技能分析</span><span>分析结果仅供专业建设决策参考 · 数据周期 2026 Q3</span>
    </footer>
  </section>
</template>

<style scoped>
svg text {
  font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
</style>
