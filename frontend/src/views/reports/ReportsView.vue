<script setup lang="ts">
// Implements: [REQ-09] [AC-11] 报告与成果页（差异裁决⑥ 整页新增）
// 来源：差异裁决⑥（墨刀原型 reports.html <main> 内容区全量复刻）、spec.md#REQ-09/AC-11
// （固定分析报告模板导出 Word/PDF；导出失败不得报告成功，须显式提供成功/失败状态）。
// 下载报告走既有 report-export Mock（analysisClient.exportReport，含 DemoFailureToggle 失败开关演示路径）；
// 归档中心/外部评审访问码无 Mock 端点，按原型静态演示数据 + useToast 原型文案反馈呈现，不伪造网络请求。
import { ref } from 'vue';
import { ApiError } from '../../types/api';
import { exportReport } from '../../services/analysisClient';
import { useToast } from '../../composables/useToast';
import DemoFailureToggle from '../../components/DemoFailureToggle.vue';

const { showToast } = useToast();

/** 外部评审访问码（原型「评审与发布」区块，静态演示数据） */
const ACCESS_CODE = 'NJU-26-RV';

/** 年度报告库（原型静态演示数据） */
interface LibraryItem {
  title: string;
  meta: string;
  status: string;
  statusClass: string;
  icon: string;
  iconBoxClass: string;
  iconClass: string;
  downloadName: string;
}
const reportLibrary: LibraryItem[] = [
  {
    title: '2026 年度产业人才需求与专业建设分析报告',
    meta: 'PDF · 3.8 MB',
    status: '已发布',
    statusClass: 'bg-[#eaf7f1] text-[#1a7d5b]',
    icon: 'solar:document-text-bold-duotone',
    iconBoxClass: 'bg-[#eaf4fc]',
    iconClass: 'text-[#256e9f]',
    downloadName: '年度汇总报告',
  },
  {
    title: '2026 Q3 岗位与技能热度分析报告',
    meta: 'PDF · 1.2 MB',
    status: '已发布',
    statusClass: 'bg-[#eaf7f1] text-[#1a7d5b]',
    icon: 'solar:chart-square-bold-duotone',
    iconBoxClass: 'bg-[#eef5fb]',
    iconClass: 'text-[#4e6ea3]',
    downloadName: 'Q3 岗位与技能分析报告',
  },
  {
    title: '2027 级专业动态调整建议报告',
    meta: 'PDF · 2.4 MB',
    status: '评审中',
    statusClass: 'bg-[#fff5e6] text-[#94651e]',
    icon: 'solar:diagram-up-bold-duotone',
    iconBoxClass: 'bg-[#fff8ea]',
    iconClass: 'text-[#a8792f]',
    downloadName: '2027 级专业调整建议报告',
  },
  {
    title: '2026 年课程体系与知识技能点白皮书',
    meta: 'PDF · 1.7 MB',
    status: '已归档',
    statusClass: 'bg-[#f0f3f6] text-[#647b8c]',
    icon: 'solar:book-bookmark-bold-duotone',
    iconBoxClass: 'bg-[#f1f0fa]',
    iconClass: 'text-[#665e9d]',
    downloadName: '课程体系白皮书',
  },
];

/** 年度关键结论（原型静态演示数据） */
interface KeyFinding {
  no: string;
  noClass: string;
  title: string;
  metric: string;
  metricClass: string;
  desc: string;
  percent: string;
  barColor: string;
}
const keyFindings: KeyFinding[] = [
  {
    no: '01',
    noClass: 'bg-[#eaf4fc] text-[#1b6498]',
    title: '岗位需求稳中有升，软件研发仍是基本盘',
    metric: '128,640 · +12.8%',
    metricClass: 'bg-[#eaf7f1] text-[#1a7d5b]',
    desc: '长三角软件岗位需求同比增长 12.8%，软件研发岗位占比 50.0%，数据与 AI 岗位增速最高，达 21.5%。',
    percent: '72%',
    barColor: 'bg-[#2f7dab]',
  },
  {
    no: '02',
    noClass: 'bg-[#eaf7f4] text-[#1d7f70]',
    title: 'AI 协同开发由专项能力转变为通用工程能力',
    metric: '34.7% · +6.2pp',
    metricClass: 'bg-[#eaf7f1] text-[#1a7d5b]',
    desc: '44,642 个岗位明确要求 AI 工具使用或智能应用开发能力，覆盖研发、测试、运维与产品岗位。',
    percent: '34.7%',
    barColor: 'bg-[#258e7e]',
  },
  {
    no: '03',
    noClass: 'bg-[#fff8ea] text-[#96661e]',
    title: '新兴技能供给缺口集中在 Agent 与 RAG 工程',
    metric: '覆盖率 32% / 28%',
    metricClass: 'bg-[#fff5e6] text-[#96661e]',
    desc: '智能体开发与 RAG 工程需求分别增长 22.4% 和 25.1%，但现有课程覆盖不足，建议纳入 2027 级核心模块。',
    percent: '32%',
    barColor: 'bg-[#c08b42]',
  },
  {
    no: '04',
    noClass: 'bg-[#f1f0fa] text-[#5a5ca5]',
    title: '专业调整建议进入落地执行阶段',
    metric: '10 / 12 已确认',
    metricClass: 'bg-[#eaf7f1] text-[#1a7d5b]',
    desc: '智能应用开发方向、AI 协同软件工程实践课程、RAG 技能点及 3 个实践项目已完成院级确认，进入培养方案修订。',
    percent: '83.3%',
    barColor: 'bg-[#6b6db2]',
  },
];

/** 年度建设成果台账（原型静态演示数据） */
interface LedgerRow {
  category: string;
  categoryClass: string;
  name: string;
  done: string;
  total: string;
  owner: string;
  percent: string;
  barColor: string;
  status: string;
  statusClass: string;
}
const ledgerRows: LedgerRow[] = [
  {
    category: '专业方向',
    categoryClass: 'bg-[#eef5fb] text-[#34668a]',
    name: '智能应用开发方向获批',
    done: '1 个',
    total: '4 个',
    owner: '软件工程系',
    percent: '100%',
    barColor: 'bg-[#2b8d6e]',
    status: '已完成',
    statusClass: 'border-[#cfe3d9] bg-[#f2fbf7] text-[#177f59]',
  },
  {
    category: '课程内容',
    categoryClass: 'bg-[#f1f0fa] text-[#5a5ca5]',
    name: '《AI 协同软件工程实践》上线',
    done: '4 门',
    total: '18 门',
    owner: '人工智能技术系',
    percent: '86%',
    barColor: 'bg-[#3d86ad]',
    status: '进行中',
    statusClass: 'border-[#f0ddb8] bg-[#fff9ed] text-[#96661e]',
  },
  {
    category: '知识技能点',
    categoryClass: 'bg-[#f4fbf7] text-[#28755b]',
    name: 'RAG 工程与智能体技能点更新',
    done: '38 个',
    total: '326 个',
    owner: '软件工程课程组',
    percent: '100%',
    barColor: 'bg-[#2b8d6e]',
    status: '已完成',
    statusClass: 'border-[#cfe3d9] bg-[#f2fbf7] text-[#177f59]',
  },
  {
    category: '实践项目',
    categoryClass: 'bg-[#fff7e8] text-[#926a2b]',
    name: '企业级 RAG 知识库系统等 6 个项目',
    done: '6 个',
    total: '24 个',
    owner: '软件工程实训中心',
    percent: '72%',
    barColor: 'bg-[#b68842]',
    status: '进行中',
    statusClass: 'border-[#f0ddb8] bg-[#fff9ed] text-[#96661e]',
  },
  {
    category: '教学资源',
    categoryClass: 'bg-[#f7f2e9] text-[#8a682f]',
    name: '教学指导书、实验手册与评分标准',
    done: '9 项',
    total: '42 项',
    owner: '课程与教研中心',
    percent: '94%',
    barColor: 'bg-[#258e7e]',
    status: '已完成',
    statusClass: 'border-[#cfe3d9] bg-[#f2fbf7] text-[#177f59]',
  },
];

/** 在线阅读弹窗报告目录（原型静态演示数据） */
const reportToc: Array<{ label: string; page: string }> = [
  { label: '01 产业数据与方法说明', page: 'P.06' },
  { label: '02 长三角软件岗位需求分析', page: 'P.14' },
  { label: '03 技能热度与人才供给缺口', page: 'P.28' },
  { label: '04 专业与课程动态调整建议', page: 'P.42' },
  { label: '05 年度建设成果与执行情况', page: 'P.63' },
  { label: '06 下一年度工作建议', page: 'P.78' },
];

/** 下载报告（REQ-09 核心：走既有 report-export Mock） */
const downloadLoading = ref(false);
const downloadError = ref('');

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

// 原型 downloadReport：REQ-09 下载走 report-export Mock；成功反馈沿用原型文案，失败显式报错且不报成功（AC-11）
async function downloadReport(name: string): Promise<void> {
  downloadLoading.value = true;
  downloadError.value = '';
  try {
    await exportReport('pdf');
    showToast(`「${name}」下载任务已创建`);
  } catch (error) {
    // 失败显式不报成功（AC-11 导出失败不得报告成功）；含原因与恢复方式（plan.md#3.7 PD-04）
    downloadError.value = `${toUserMessage(error)}；恢复方式：请重新点击「下载」重试，或稍后下载`;
  } finally {
    downloadLoading.value = false;
  }
}

/** 在线阅读弹窗（原型 openReportModal/closeReportModal） */
const reportModalOpen = ref(false);
function openReportModal(): void {
  reportModalOpen.value = true;
}
function closeReportModal(): void {
  reportModalOpen.value = false;
}

/** 复制访问码（原型「复制访问码」） */
async function copyAccessCode(): Promise<void> {
  try {
    await navigator.clipboard.writeText(ACCESS_CODE);
    showToast('评审访问码已复制');
  } catch (error) {
    // 复制失败显式反馈，不静默（constitution.md 失败显式原则）
    showToast(`复制访问码失败：${(error as Error).message}`);
  }
}

/** 原型演示性操作（无对应 Mock 端点）：useToast 原型文案反馈 */
function exportSummaryReport(): void {
  showToast('年度汇总报告导出任务已创建');
}
function exportLedger(): void {
  showToast('成果台账已导出 Excel');
}
function openArchiveCenter(): void {
  showToast('报告归档中心已打开');
}
</script>

<template>
  <section>
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#687e92]"><span class="rounded-sm bg-[#eaf3fc] px-2 py-1 font-medium text-[#195d91]">成果输出</span><span>汇总报告 · 年度建议 · 建设成效 · 评审留痕</span></div>
        <h2 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">报告与成果</h2>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">面向校领导与外部评审，汇总产业人才需求分析、专业动态调整建议及年度建设成果。</p>
      </div>
      <div class="flex items-center gap-2">
        <button class="flex h-8 items-center gap-1.5 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" type="button" data-test="export-summary-button" @click="exportSummaryReport"><iconify-icon class="text-[14px]" icon="solar:export-linear"></iconify-icon>导出汇总报告</button>
      </div>
    </section>

    <section class="mt-4 grid grid-cols-12 overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-[0_1px_3px_rgba(15,40,70,0.05)]">
      <div class="relative col-span-12 min-h-[240px] overflow-hidden bg-[#0c3d66] p-5 text-white md:col-span-3">
        <div class="absolute -right-14 -top-14 h-52 w-52 rounded-full border border-white/10"></div>
        <div class="absolute -bottom-20 -left-10 h-52 w-52 rounded-full border border-white/10"></div>
        <div class="absolute bottom-8 right-4 opacity-10"><iconify-icon class="text-[92px] text-[#8ed2ff]" icon="solar:document-text-bold-duotone"></iconify-icon></div>
        <div class="relative flex h-full flex-col justify-between">
          <div>
            <div class="flex items-center justify-between"><span class="text-[9px] tracking-[0.18em] text-[#8bb7d8]">ANNUAL REPORT</span><span class="text-[10px] font-semibold text-[#cbe7ff]">2026</span></div>
            <div class="mt-8 text-[9px] tracking-[0.1em] text-[#8db4d1]">长三角软件和信息技术产业</div>
            <h3 class="mt-2 text-[20px] font-semibold leading-7">产业人才需求与<br>专业建设分析报告</h3>
            <div class="mt-4 h-px w-12 bg-[#6ba7cd]"></div>
            <p class="mt-3 text-[9px] leading-4 text-[#9fc1d8]">数据周期 2025 Q4 — 2026 Q3</p>
          </div>
          <div class="mt-5 flex items-center justify-between text-[8px] text-[#89aec8]"><span>南京工业职业技术大学</span><span>内部资料</span></div>
        </div>
      </div>
      <div class="col-span-12 p-5 md:col-span-9">
        <div class="flex flex-wrap items-start justify-between gap-3">
          <div>
            <div class="flex flex-wrap items-center gap-2"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[9px] font-medium text-[#177f59]">已发布</span><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[9px] text-[#3e6c8c]">汇总版 V1.0</span><span class="text-[9px] text-[#8c9aa8]">发布编号 RPT-2026-001</span></div>
            <h3 class="mt-2 text-[20px] font-semibold text-[#173650]">2026 年度长三角软件产业人才需求与专业建设分析报告</h3>
            <p class="mt-1.5 max-w-[780px] text-[10px] leading-5 text-[#667c8e]">基于 1,246,800 条有效招聘记录与 28,416 家企业样本，系统梳理区域岗位需求、技能热度与人才供给缺口，汇总专业方向、课程内容、知识技能点和实践项目的年度调整建议及执行进展。</p>
          </div>
          <div class="flex gap-1.5">
            <button class="flex h-8 items-center gap-1.5 rounded border border-[#cfdce7] bg-white px-3 text-[10px] text-[#3d617b] hover:bg-[#f7fafc]" type="button" data-test="open-reader-button" @click="openReportModal"><iconify-icon class="text-[13px]" icon="solar:book-open-linear"></iconify-icon>在线阅读</button>
            <button class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-3 text-[10px] font-medium text-white hover:bg-[#0b4a7a]" type="button" data-test="download-report-button" @click="downloadReport('2026 年度汇总报告')"><iconify-icon class="text-[13px]" icon="solar:download-minimalistic-linear"></iconify-icon>下载 PDF</button>
          </div>
        </div>
        <!-- 下载状态：REQ-09/AC-11 成功/失败显式反馈（失败不报成功） -->
        <div class="mt-2">
          <p v-if="downloadLoading" class="text-[10px] text-[#54677b]" role="status" data-test="download-loading">正在下载…</p>
          <p v-if="downloadError !== ''" class="text-[10px] text-[#c0392b]" role="alert" data-test="download-error">{{ downloadError }}</p>
        </div>
        <div class="mt-2">
          <!-- 原型演示控制（模拟）：report-export 失败开关演示路径（plan.md#3.7 服务不可用失败演示） -->
          <DemoFailureToggle feature="report-export" label="模拟报告下载失败" data-test="demo-failure-toggle" />
        </div>
        <div class="mt-4 grid grid-cols-4 gap-2.5">
          <div class="rounded-sm border border-[#e5edf4] bg-[#f9fbfd] px-3 py-2.5"><div class="text-[8.5px] text-[#8797a6]">报告页数</div><div class="num mt-1 text-[14px] font-semibold text-[#26455d]">86 页</div></div>
          <div class="rounded-sm border border-[#e5edf4] bg-[#f9fbfd] px-3 py-2.5"><div class="text-[8.5px] text-[#8797a6]">覆盖周期</div><div class="text-[12px] font-semibold text-[#26455d]">2025 Q4 — 2026 Q3</div></div>
          <div class="rounded-sm border border-[#e5edf4] bg-[#f9fbfd] px-3 py-2.5"><div class="text-[8.5px] text-[#8797a6]">生成时间</div><div class="text-[12px] font-semibold text-[#26455d]">2026-11-10</div></div>
          <div class="rounded-sm border border-[#e5edf4] bg-[#f9fbfd] px-3 py-2.5"><div class="text-[8.5px] text-[#8797a6]">评审状态</div><div class="text-[12px] font-semibold text-[#9a6a28]">外部评审中</div></div>
        </div>
        <div class="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-[#edf2f6] pt-3">
          <div class="flex items-center gap-2"><div class="flex -space-x-1.5"><span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#dbeafe] text-[7px] text-[#205b8e]">王</span><span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#dcfce7] text-[7px] text-[#237451]">李</span><span class="grid h-5 w-5 place-items-center rounded-full border border-white bg-[#fef3c7] text-[7px] text-[#946312]">周</span></div><span class="text-[9px] text-[#718596]">3 位评审人已查看 </span></div>
          <span class="flex items-center gap-1 text-[9px] text-[#718596]"><iconify-icon class="text-[12px] text-[#2c7e68]" icon="solar:shield-check-linear"></iconify-icon>数据已脱敏 · 支持外部只读访问</span>
        </div>
      </div>
    </section>
    <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-4">
      <div class="rounded-md border border-[#dce5ef] bg-white p-4"><div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">年度汇总报告</span><iconify-icon class="text-[18px] text-[#2d78aa]" icon="solar:document-text-bold-duotone"></iconify-icon></div><div class="num mt-2 text-[26px] font-semibold text-[#122d49]">4<span class="ml-1 text-[10px] font-normal text-[#8191a2]">份</span></div><div class="mt-1 text-[10px] text-[#8c9ba9]">已发布 3 · 评审中 1</div></div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4"><div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">调整建议执行率</span><iconify-icon class="text-[18px] text-[#218376]" icon="solar:diagram-up-bold-duotone"></iconify-icon></div><div class="num mt-2 text-[26px] font-semibold text-[#122d49]">83.3<span class="ml-1 text-[10px] font-normal text-[#8191a2]">%</span></div><div class="mt-1 text-[10px] text-[#16815b]">10 / 12 已确认 · 较去年 +8.6pp</div></div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4"><div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">课程更新完成率</span><iconify-icon class="text-[18px] text-[#5b6db7]" icon="solar:book-2-bold-duotone"></iconify-icon></div><div class="num mt-2 text-[26px] font-semibold text-[#122d49]">86.4<span class="ml-1 text-[10px] font-normal text-[#8191a2]">%</span></div><div class="mt-1 text-[10px] text-[#8c9ba9]">18 门课程完成更新目标 22 门</div></div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4"><div class="flex items-center justify-between"><span class="text-[11px] text-[#677b8f]">实践项目成果</span><iconify-icon class="text-[18px] text-[#b17b2b]" icon="solar:folder-with-files-bold-duotone"></iconify-icon></div><div class="num mt-2 text-[26px] font-semibold text-[#122d49]">24<span class="ml-1 text-[10px] font-normal text-[#8191a2]">个</span></div><div class="mt-1 text-[10px] text-[#8c9ba9]">新增 6 个 · 资源完整度 94.2%</div></div>
    </section>

    <section class="mt-4 grid grid-cols-12 gap-4">
      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-8">
        <div class="flex items-center justify-between"><div class="flex items-center gap-2.5"><div class="h-4 w-1 rounded-full bg-[#1b659f]"></div><div><h3 class="text-[13px] font-semibold text-[#17344f]">年度关键结论</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">产业需求、技能结构与专业建设的核心判断</p></div></div><router-link class="flex items-center gap-1 text-[9px] text-[#236a9b] hover:underline" to="/analysis/jobs">查看分析依据<iconify-icon class="text-[11px]" icon="solar:alt-arrow-right-linear"></iconify-icon></router-link></div>
        <div class="mt-3 divide-y divide-[#edf2f6]">
          <div v-for="finding in keyFindings" :key="finding.no" class="flex items-start gap-3 py-3">
            <div class="num grid h-8 w-8 shrink-0 place-items-center rounded text-[9px] font-semibold" :class="finding.noClass">{{ finding.no }}</div>
            <div class="min-w-0 flex-1">
              <div class="flex flex-wrap items-center justify-between gap-2"><h4 class="text-[11px] font-semibold text-[#2b4a61]">{{ finding.title }}</h4><span class="num rounded-sm px-2 py-0.5 text-[9px] font-medium" :class="finding.metricClass">{{ finding.metric }}</span></div>
              <p class="mt-1 text-[9px] leading-4 text-[#718596]">{{ finding.desc }}</p>
              <div class="mt-2 h-1 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full rounded-full" :class="finding.barColor" :style="{ width: finding.percent }"></div></div>
            </div>
          </div>
        </div>
      </article>
      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-4">
        <div class="flex items-center justify-between"><div class="flex items-center gap-2"><div class="h-4 w-1 rounded-full bg-[#1b659f]"></div><h3 class="text-[13px] font-semibold text-[#17344f]">年度报告库</h3></div><span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[8px] text-[#3e6c8c]">4 份</span></div>
        <div class="mt-2.5 divide-y divide-[#edf2f6]" data-test="report-library">
          <div v-for="item in reportLibrary" :key="item.title" class="flex items-start gap-2.5 py-2.5">
            <div class="grid h-8 w-7 shrink-0 place-items-center rounded-sm" :class="item.iconBoxClass"><iconify-icon class="text-[16px]" :class="item.iconClass" :icon="item.icon"></iconify-icon></div>
            <div class="min-w-0 flex-1"><div class="truncate text-[9.5px] font-medium text-[#36536a]">{{ item.title }}</div><div class="mt-0.5 flex items-center gap-2 text-[8px] text-[#93a1ae]"><span>{{ item.meta }}</span><span class="rounded-sm px-1" :class="item.statusClass">{{ item.status }}</span></div></div>
            <button class="text-[#6e8598] hover:text-[#215f87]" type="button" data-test="download-library-button" @click="downloadReport(item.downloadName)"><iconify-icon class="text-[14px]" icon="solar:download-minimalistic-linear"></iconify-icon></button>
          </div>
        </div>
        <button class="mt-2 flex h-7 w-full items-center justify-center gap-1 rounded border border-[#d1dfea] bg-[#f9fbfd] text-[9px] text-[#346684] hover:bg-[#f2f8fc]" type="button" data-test="archive-center-button" @click="openArchiveCenter">进入报告归档中心</button>
      </article>
    </section>
    <section class="mt-4 grid grid-cols-12 gap-4">
      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-7">
        <div class="flex flex-wrap items-center justify-between gap-2"><div class="flex items-center gap-2.5"><div class="h-4 w-1 rounded-full bg-[#1b659f]"></div><div><h3 class="text-[13px] font-semibold text-[#17344f]">近三年专业建设成效</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">课程更新、新增实践项目与知识技能点覆盖率</p></div></div><span class="rounded-sm border border-[#dbe7f2] bg-[#f8fbfe] px-2 py-1 text-[9px] text-[#5f7b92]">2024—2026</span></div>
        <div class="mt-3 flex items-center gap-4 text-[9px] text-[#6b7e91]"><span class="flex items-center gap-1"><span class="h-2 w-2 rounded-sm bg-[#1e6b9e]"></span>更新课程</span><span class="flex items-center gap-1"><span class="h-2 w-2 rounded-sm bg-[#3d9989]"></span>新增实践项目</span><span class="flex items-center gap-1"><span class="h-2 w-2 rounded-sm bg-[#b48b4e]"></span>技能点覆盖率</span></div>
        <svg aria-label="2024至2026年课程更新、新增实践项目与技能点覆盖率统计" class="mt-1 h-[238px] w-full" role="img" viewBox="0 0 640 250">
          <g stroke="#e8eef4"><line x1="52" x2="620" y1="24" y2="24"></line><line x1="52" x2="620" y1="64" y2="64"></line><line x1="52" x2="620" y1="104" y2="104"></line><line x1="52" x2="620" y1="144" y2="144"></line><line x1="52" x2="620" y1="184" y2="184"></line><line x1="52" x2="620" y1="220" y2="220"></line></g>
          <g fill="#8999a9" font-size="9" text-anchor="end"><text x="42" y="27">20</text><text x="42" y="67">16</text><text x="42" y="107">12</text><text x="42" y="147">8</text><text x="42" y="187">4</text><text x="42" y="223">0</text></g>
          <g fill="#7b8fa2" font-size="9" text-anchor="middle"><text x="145" y="239">2024 年</text><text x="335" y="239">2025 年</text><text x="525" y="239">2026 年</text></g>
          <g>
            <rect fill="#b8d1e2" height="96" rx="2" width="24" x="91" y="124"></rect><rect fill="#8fbdaF" height="76" rx="2" width="24" x="121" y="144"></rect><rect fill="#d8c49e" height="53" rx="2" width="24" x="151" y="167"></rect>
            <rect fill="#7caac7" height="116" rx="2" width="24" x="281" y="104"></rect><rect fill="#67a99d" height="86" rx="2" width="24" x="311" y="134"></rect><rect fill="#cbb487" height="68" rx="2" width="24" x="341" y="152"></rect>
            <rect fill="#1e6b9e" height="136" rx="2" width="24" x="471" y="84"></rect><rect fill="#3d9989" height="96" rx="2" width="24" x="501" y="124"></rect><rect fill="#b48b4e" height="93" rx="2" width="24" x="531" y="127"></rect>
          </g>
          <g fill="#536f85" font-size="8.5" text-anchor="middle"><text x="115" y="118">12</text><text x="145" y="138">8</text><text x="175" y="161">5</text><text x="305" y="98">15</text><text x="335" y="128">9</text><text x="365" y="146">6</text><text x="495" y="78">18</text><text x="525" y="118">12</text><text x="555" y="121">8</text></g>
          <path d="M175 167 L365 146 L555 121" fill="none" stroke="#b48b4e" stroke-dasharray="4 3" stroke-width="1.5"></path>
          <g><text fill="#4a6a80" font-size="8.5" x="235" y="86">2026 年成果</text><rect fill="#eef6fc" height="15" rx="2" width="52" x="258" y="77"></rect><text fill="#1f5e88" font-size="8.5" font-weight="600" text-anchor="middle" x="284" y="88">+20.0%</text></g>
        </svg>
        <div class="grid grid-cols-3 gap-2 border-t border-[#edf2f6] pt-2.5"><div class="text-center"><div class="text-[8px] text-[#8998a7]">更新课程累计</div><div class="num mt-0.5 text-[13px] font-semibold text-[#24465e]">45 门</div></div><div class="text-center"><div class="text-[8px] text-[#8998a7]">实践项目累计</div><div class="num mt-0.5 text-[13px] font-semibold text-[#24465e]">26 个</div></div><div class="text-center"><div class="text-[8px] text-[#8998a7]">技能点覆盖率</div><div class="num mt-0.5 text-[13px] font-semibold text-[#16815b]">86.4%</div></div></div>
      </article>
      <article class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-5">
        <div class="flex items-center justify-between"><div class="flex items-center gap-2"><div class="h-4 w-1 rounded-full bg-[#1b659f]"></div><h3 class="text-[13px] font-semibold text-[#17344f]">评审与发布</h3></div><span class="rounded-sm bg-[#fff8e8] px-2 py-1 text-[8px] text-[#96661e]">评审中</span></div>
        <div class="mt-3 space-y-3">
          <div class="flex items-start gap-2.5"><span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full bg-[#eaf7f1] text-[#218467]"><iconify-icon class="text-[10px]" icon="solar:check-bold"></iconify-icon></span><div class="flex-1"><div class="flex items-center justify-between"><span class="text-[9.5px] font-medium text-[#3b566b]">院内汇总与初审</span><span class="text-[8px] text-[#1a7d5b]">已完成</span></div><div class="mt-0.5 text-[8px] text-[#93a1ae]">2026-11-10 · 林晓</div></div></div>
          <div class="flex items-start gap-2.5"><span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full bg-[#eaf7f1] text-[#218467]"><iconify-icon class="text-[10px]" icon="solar:check-bold"></iconify-icon></span><div class="flex-1"><div class="flex items-center justify-between"><span class="text-[9.5px] font-medium text-[#3b566b]">校领导审阅</span><span class="text-[8px] text-[#1a7d5b]">已完成</span></div><div class="mt-0.5 text-[8px] text-[#93a1ae]">2026-11-11 · 分管校领导</div></div></div>
          <div class="flex items-start gap-2.5"><span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full border-2 border-[#d1a24a] bg-[#fffaf1] text-[9px] font-semibold text-[#98681f]">3</span><div class="flex-1"><div class="flex items-center justify-between"><span class="text-[9.5px] font-medium text-[#3b566b]">外部专家评审</span><span class="text-[8px] text-[#98681f]">进行中</span></div><div class="mt-0.5 text-[8px] text-[#93a1ae]">3 位专家 · 截止 2026-11-18</div><div class="mt-1.5 h-1 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full w-[66%] rounded-full bg-[#c6933c]"></div></div></div></div>
          <div class="flex items-start gap-2.5"><span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full border border-[#d2dee8] bg-[#f8fafb] text-[9px] text-[#8a99a7]">4</span><div><div class="flex items-center justify-between"><span class="text-[9.5px] text-[#61788b]">成果发布与归档</span><span class="text-[8px] text-[#9aa7b4]">未开始</span></div><div class="mt-0.5 text-[8px] text-[#9aa7b4]">计划 2026-11-20</div></div></div>
        </div>
        <div class="mt-3 rounded-sm border border-[#dce8f2] bg-[#f7fbfe] p-3" data-test="access-code-section">
          <div class="text-[8.5px] font-medium text-[#3f6078]">外部评审访问码</div>
          <div class="mt-1.5 flex items-center justify-between"><span class="num rounded-sm border border-[#cfdfeb] bg-white px-2 py-1 text-[10px] font-semibold tracking-wider text-[#1d5b86]">NJU-26-RV</span><button class="text-[8px] text-[#236a9b] hover:underline" type="button" data-test="copy-access-code" @click="copyAccessCode">复制访问码</button></div>
          <div class="mt-1.5 text-[8px] text-[#8b9aa8]">只读访问 · 有效期至 2026-12-31 · 支持下载汇报版 PDF</div>
        </div>
      </article>
    </section>
    <section class="mt-4 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
      <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#edf2f7] px-4 py-3.5"><div><h3 class="text-[13px] font-semibold text-[#17344f]">年度建设成果台账</h3><p class="mt-0.5 text-[10px] text-[#8b9aa9]">面向专业建设、课程更新、技能点与实践项目汇总</p></div><div class="flex items-center gap-2"><button class="rounded border border-[#d6e2ec] px-2.5 py-1.5 text-[9px] text-[#315c7f] hover:bg-[#f7fafc]" type="button" data-test="export-ledger-button" @click="exportLedger">导出成果台账</button><router-link class="flex items-center gap-1 rounded bg-[#eef6fc] px-2.5 py-1.5 text-[9px] text-[#22638e] hover:bg-[#e2f0fa]" to="/adjustments">查看年度建议<iconify-icon class="text-[11px]" icon="solar:alt-arrow-right-linear"></iconify-icon></router-link></div></div>
      <div class="overflow-x-auto">
        <table class="w-full min-w-[920px] border-collapse text-left">
          <thead class="bg-[#f7f9fb] text-[9px] text-[#718396]"><tr><th class="px-4 py-2.5 font-medium">成果类别</th><th class="px-3 py-2.5 font-medium">成果名称</th><th class="px-3 py-2.5 text-right font-medium">本年完成</th><th class="px-3 py-2.5 text-right font-medium">累计成果</th><th class="px-3 py-2.5 font-medium">责任单位</th><th class="px-3 py-2.5 font-medium">完成进度</th><th class="px-4 py-2.5 font-medium">状态</th></tr></thead>
          <tbody class="divide-y divide-[#edf2f6] text-[9.5px] text-[#455b6f]">
            <tr v-for="row in ledgerRows" :key="row.name" class="hover:bg-[#fafcfe]">
              <td class="px-4 py-2.5"><span class="rounded-sm px-1.5 py-0.5 text-[8px]" :class="row.categoryClass">{{ row.category }}</span></td>
              <td class="px-3 py-2.5 font-medium text-[#27465d]">{{ row.name }}</td>
              <td class="num px-3 py-2.5 text-right">{{ row.done }}</td>
              <td class="num px-3 py-2.5 text-right">{{ row.total }}</td>
              <td class="px-3 py-2.5">{{ row.owner }}</td>
              <td class="px-3 py-2.5"><div class="flex items-center gap-2"><div class="h-1.5 w-[70px] overflow-hidden rounded-full bg-[#edf1f5]"><div class="h-full rounded-full" :class="row.barColor" :style="{ width: row.percent }"></div></div><span class="num text-[8px]">{{ row.percent }}</span></div></td>
              <td class="px-4 py-2.5"><span class="rounded-sm border px-1.5 py-0.5 text-[8px]" :class="row.statusClass">{{ row.status }}</span></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="flex flex-wrap items-center justify-between gap-2 border-t border-[#edf2f7] px-4 py-2 text-[8.5px] text-[#93a1af]"><span>成果数据截止 2026-11-10 · 由系统自动汇总并人工复核</span><span>本年成果完成率 83.3% · 较上一年度提升 8.6 个百分点</span></div>
    </section>
    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#dde6ef] pt-3 text-[9px] text-[#8b99a7]"><span>产业数据库与人才需求预测系统 · 报告与成果</span><span>南京工业职业技术大学计算机与软件学院（人工智能学院） · 2026 年度</span></footer>

    <!-- 在线阅读弹窗（原型 reportModal，openReportModal/closeReportModal） -->
    <div v-if="reportModalOpen" class="fixed inset-0 z-50 flex items-center justify-center bg-[#0b2238]/45 p-6" role="dialog" aria-modal="true" data-test="reader-modal">
      <div class="flex max-h-[86vh] w-full max-w-[760px] flex-col overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-center justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div><h3 class="text-[14px] font-semibold text-[#17344f]">2026 年度汇总报告 · 在线阅读</h3><p class="mt-0.5 text-[9px] text-[#8a99a7]">RPT-2026-001 · 86 页 · 脱敏公开版</p></div>
          <div class="flex items-center gap-2"><button class="flex h-7 items-center gap-1 rounded border border-[#d0dee9] px-2.5 text-[9px] text-[#3f6480] hover:bg-[#f7fafc]" type="button" data-test="modal-download-button" @click="downloadReport('2026 年度汇总报告')"><iconify-icon class="text-[12px]" icon="solar:download-minimalistic-linear"></iconify-icon>下载</button><button class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" type="button" data-test="close-reader-button" @click="closeReportModal"><iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon></button></div>
        </div>
        <div class="content-scroll overflow-y-auto p-5">
          <div v-if="downloadError !== ''" class="mb-3 text-[9px] text-[#c0392b]" role="alert" data-test="modal-download-error">{{ downloadError }}</div>
          <div class="grid grid-cols-[190px_1fr] gap-4">
            <div class="rounded-sm bg-[#0c3d66] p-4 text-white">
              <div class="text-[8px] tracking-[0.16em] text-[#8bb7d8]">ANNUAL REPORT · 2026</div>
              <div class="mt-8 text-[9px] text-[#9fc1d8]">长三角软件和信息技术产业</div>
              <h4 class="mt-2 text-[16px] font-semibold leading-6">产业人才需求与专业建设分析报告</h4>
              <div class="mt-4 h-px w-10 bg-[#6ba7cd]"></div>
              <div class="mt-8 text-[8px] leading-4 text-[#8db4d1]">南京工业职业技术大学<br>计算机与软件学院</div>
            </div>
            <div>
              <div class="text-[10px] font-semibold text-[#2f4e65]">报告目录</div>
              <div class="mt-2 divide-y divide-[#edf2f6] rounded-sm border border-[#e1eaf2]">
                <div v-for="entry in reportToc" :key="entry.label" class="flex items-center justify-between px-3 py-2 text-[9px]"><span class="text-[#3d5b72]">{{ entry.label }}</span><span class="text-[#93a1ae]">{{ entry.page }}</span></div>
              </div>
              <div class="mt-3 rounded-sm bg-[#f7fafc] p-3 text-[8.5px] leading-5 text-[#6f8394]">
                <div class="font-medium text-[#39576e]">摘要</div>
                本报告基于 2026 Q3 及近四个季度累计数据，围绕岗位需求、技能热度、AI 协同岗位结构与课程供给能力展开分析。报告显示，长三角软件岗位需求保持增长，AI 协同开发能力已成为软件研发岗位的通用要求；智能体与 RAG 工程存在显著课程供给缺口，建议在 2027 级培养方案中优先补强。
              </div>
            </div>
          </div>
          <div class="mt-4 grid grid-cols-3 gap-2.5">
            <div class="rounded-sm border border-[#e1eaf2] bg-[#f9fbfd] p-3"><div class="text-[8px] text-[#8797a6]">岗位需求总量</div><div class="num mt-1 text-[15px] font-semibold text-[#26455d]">128,640</div></div>
            <div class="rounded-sm border border-[#e1eaf2] bg-[#f9fbfd] p-3"><div class="text-[8px] text-[#8797a6]">AI 协同岗位占比</div><div class="num mt-1 text-[15px] font-semibold text-[#26455d]">34.7%</div></div>
            <div class="rounded-sm border border-[#e1eaf2] bg-[#f9fbfd] p-3"><div class="text-[8px] text-[#8797a6]">建议执行率</div><div class="num mt-1 text-[15px] font-semibold text-[#16815b]">83.3%</div></div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
/* 原型 reports.html <style> 自定义类（仅内容区使用部分） */
.num {
  font-variant-numeric: tabular-nums;
}
.content-scroll {
  scrollbar-width: none;
}
.content-scroll::-webkit-scrollbar {
  display: none;
}
svg text {
  font-family: 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
</style>
