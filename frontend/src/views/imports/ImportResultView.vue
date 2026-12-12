<!-- Implements: [REQ-07] [REQ-08] [AC-42] [AC-43] [AC-50] 打标状态与结果面板（tasks.md T306，来源 spec.md#REQ-07/REQ-08、spec.md#AC-42/43/50、spec.md#非功能需求-易用性、plan.md#3.1）
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） import.html 步骤 4「自动分析」/步骤 5「完成」面板复刻：分析结果预览、打标环节节点条、
     统计卡与质量指标、岗位明细表、完成面板（任务编号/有效记录/数据质量 + 查看产业看板/进入岗位分析/继续导入）；
     原型脚本函数映射：finishImport 的完成跳转→router-link（原型 exportBoard 导出为无后端接口演示操作，已按 2026-12-10 裁决删除）。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useImportStore } from '../../stores/importStore';
import { retryImportAnalysis } from '../../services/importClient';
import { ApiError } from '../../types/api';
import type { RatioValue } from '../../types/api';
import type {
  ImportResultView,
  ImportTaskStatus,
  ImportTaskView,
  TaggingTaskView,
} from '../../types/import';

type TaskTaggingStatus = ImportTaskView['taggingStatus'];

/** 导入任务对外状态词表（spec.md 术语表“导入任务”：排队中/待处理/已处理/分析中/已完成/失败） */
const IMPORT_STATUS_LABELS: Record<ImportTaskStatus, string> = {
  QUEUED: '排队中',
  PENDING: '待处理',
  PROCESSED: '已处理',
  ANALYZING: '分析中',
  COMPLETED: '已完成',
  FAILED: '失败',
};

/** 打标状态词表（plan.md#3.5 TaggingTaskView.status + ImportTaskView.taggingStatus） */
const TAGGING_STATUS_LABELS: Record<TaskTaggingStatus, string> = {
  NOT_STARTED: '未开始',
  PENDING: '待执行',
  RUNNING: '执行中',
  SUCCEEDED: '成功',
  FAILED: '失败',
};

/** 异步 AI 打标环节词表（spec.md 术语表“异步 AI 打标”，plan.md#3.5 TaggingTaskView.type） */
const TAGGING_TYPE_LABELS: Record<TaggingTaskView['type'], string> = {
  SKILL_EXTRACTION: '技能抽取',
  TAG_MAPPING: '标准标签映射',
  JOB_CLASSIFICATION: '岗位族归类',
  AI_COLLABORATION: 'AI 协同岗位打标',
  ENTERPRISE_MARKING: '软数智云企业打标',
};

/** 岗位条目状态词表（REQ-07 结果面板：有效/重复/废弃） */
const JOB_STATUS_LABELS: Record<string, string> = {
  VALID: '有效',
  DUPLICATE: '重复',
  DISCARDED: '废弃',
};

const COUNT_ROWS: Array<{ key: keyof ImportResultView['counts']; label: string }> = [
  { key: 'raw', label: '原始记录数' },
  { key: 'valid', label: '有效记录数' },
  { key: 'duplicate', label: '重复记录数' },
  { key: 'discarded', label: '废弃记录数' },
  { key: 'softwareRelated', label: '软件相关记录数' },
];

const RATE_ROWS: Array<{ key: keyof ImportResultView['rates']; label: string }> = [
  { key: 'valid', label: '有效率' },
  { key: 'duplicate', label: '重复率' },
  { key: 'discarded', label: '废弃率' },
  { key: 'softwareImport', label: '软件岗位导入占比' },
  { key: 'aiTaggingSuccess', label: 'AI 打标成功率' },
];

const importStore = useImportStore();

// —— 打标子任务区块（独立 loading/error/empty，plan.md#3.1）；首屏即加载中，避免空态闪烁 ——
const taggingLoading = ref(true);
const taggingError = ref('');
const taggingTasks = ref<TaggingTaskView[]>([]);

// —— 结果面板区块（独立 loading/error/empty，plan.md#3.1）；首屏即加载中，避免空态闪烁 ——
const resultLoading = ref(true);
const resultError = ref('');
const result = ref<ImportResultView | null>(null);
const currentPage = ref(1);

const hasFailedTagging = computed(() => taggingTasks.value.some((task) => task.status === 'FAILED'));
const hasUnfinishedTagging = computed(() =>
  taggingTasks.value.some((task) => task.status === 'PENDING' || task.status === 'RUNNING'),
);
// STATE-26 / AC-23/24：AI 标记（AI 协同/软数智云）自动生成并生效，无修改入口，仅查看
const hasAiMarkRows = computed(() =>
  taggingTasks.value.some((task) => task.type === 'AI_COLLABORATION' || task.type === 'ENTERPRISE_MARKING'),
);
const totalPages = computed(() => {
  const jobs = result.value?.jobs;
  return jobs === undefined ? 0 : Math.ceil(jobs.total / jobs.size);
});

function toUserMessage(error: unknown, recovery: string): string {
  return `${error instanceof ApiError ? error.message : `加载失败：${(error as Error).message}`}（恢复方式：${recovery}）`;
}

/** 岗位条目诊断标注（STATE-11/12）：按标记类别区分缺失标记/判重说明/废弃原因 */
function jobDiagnosticLabel(status: string): string {
  if (status === 'DUPLICATE') return '判重说明';
  if (status === 'DISCARDED') return '废弃原因';
  return '缺失标记';
}

function importStatusLabel(status: ImportTaskStatus): string {
  return IMPORT_STATUS_LABELS[status];
}

function taggingStatusLabel(status: TaskTaggingStatus): string {
  return TAGGING_STATUS_LABELS[status];
}

function taggingTypeLabel(type: TaggingTaskView['type']): string {
  return TAGGING_TYPE_LABELS[type];
}

function jobStatusLabel(status: string): string {
  return JOB_STATUS_LABELS[status] ?? status;
}

// Implements: [REQ-07] [REQ-16] 比率后端格式化字符串透传（INV-13/14）；分母为零明确显示无法计算，不伪造 0%
function ratioText(ratio: RatioValue): string {
  if (!ratio.available) return '无法计算';
  return ratio.value ?? '暂无数据';
}

async function loadTagging(): Promise<void> {
  taggingLoading.value = true;
  taggingError.value = '';
  try {
    taggingTasks.value = await importStore.loadTaggingTasks();
  } catch (error) {
    taggingError.value = toUserMessage(error, '点击「刷新状态」重试');
  } finally {
    taggingLoading.value = false;
  }
}

async function loadResult(page: number): Promise<void> {
  resultLoading.value = true;
  resultError.value = '';
  try {
    const view = await importStore.loadResult(page, result.value?.jobs.size);
    result.value = view;
    currentPage.value = view.jobs.page;
  } catch (error) {
    resultError.value = toUserMessage(error, '点击「刷新状态」重试');
  } finally {
    resultLoading.value = false;
  }
}

async function refresh(): Promise<void> {
  await Promise.all([loadTagging(), loadResult(currentPage.value)]);
}

async function goToPage(page: number): Promise<void> {
  await loadResult(page);
}

// Implements: [REQ-08] [AC-10] 失败重试入口：仅重试失败/未完成 AI 环节（plan.md#3.3 POST /imports/{id}/analysis）
async function onRetry(): Promise<void> {
  const view = result.value;
  if (view === null) return;
  try {
    await retryImportAnalysis(view.task.id, view.task.version);
  } catch (error) {
    // 失败显式（禁吞错）：重试失败不伪装成功，诊断直接暴露并给出恢复方式
    taggingError.value = toUserMessage(error, '稍后再次点击「重试失败环节」');
    return;
  }
  await refresh();
}

onMounted(() => {
  void refresh();
});
</script>

<template>
  <section>
    <!-- 面板头（原型「自动分析结果预览」） -->
    <div class="flex flex-wrap items-start justify-between gap-2">
      <div>
        <h2 class="text-[13px] font-semibold text-[#b3ccde]">自动分析结果预览</h2>
        <p class="mt-0.5 text-[9px] text-[#919eaa]">系统已执行岗位标准化、技能抽取、热度计算与趋势预测</p>
      </div>
      <div class="flex items-center gap-2">
        <span
          v-if="result !== null && result.task.importStatus === 'COMPLETED'"
          class="flex items-center gap-1 rounded-sm border border-[#24493a] bg-[#103525] px-2 py-1 text-[9px] font-medium text-[#a9decb]"
        >
          <iconify-icon class="text-[11px]" icon="solar:check-circle-bold"></iconify-icon>分析完成
        </span>
        <button
          class="h-7 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[9px] text-[#a6becf] hover:bg-[#132532]"
          type="button"
          data-test="refresh-button"
          @click="refresh"
        >
          刷新状态
        </button>
      </div>
    </div>

    <!-- Implements: [REQ-07] [AC-43] 导入任务状态与任务字段（spec.md#AC-43） -->
    <section class="mt-3 rounded border border-[#243749] p-4" data-test="task-section">
      <h3 class="text-[13px] font-semibold text-[#bbd1e5]">导入任务状态</h3>
      <p v-if="resultLoading" class="mt-2 text-[10px] text-[#94a2ae]">加载中</p>
      <template v-else-if="result !== null">
        <div class="mt-2 grid grid-cols-2 gap-x-5 gap-y-1.5 xl:grid-cols-4">
          <p class="text-[9.5px] text-[#aebcca]">任务编码：{{ result.task.taskCode }}</p>
          <p class="text-[9.5px] text-[#aebcca]">文件名：{{ result.task.fileName }}</p>
          <p class="text-[9.5px] text-[#aebcca]">导入人：{{ result.task.importerName }}</p>
          <p class="num text-[9.5px] text-[#aebcca]">创建时间：{{ result.task.createdAt }}</p>
          <p class="num text-[9.5px] text-[#aebcca]">完成时间：{{ result.task.completedAt ?? '暂无' }}</p>
          <p class="text-[9.5px] text-[#aebcca]">导入状态：{{ importStatusLabel(result.task.importStatus) }}</p>
          <p class="text-[9.5px] text-[#aebcca]">打标状态：{{ taggingStatusLabel(result.task.taggingStatus) }}</p>
          <p class="text-[9.5px] text-[#aebcca]">异常原因：{{ result.task.exceptionReason ?? '无' }}</p>
        </div>
        <!-- Implements: [REQ-07] [AC-43] 待确认状态明确可见（spec.md#非功能需求-易用性）：待处理=等待人工确认（spec.md#SCN-02 步骤 3） -->
        <p
          v-if="result.task.importStatus === 'PENDING'"
          data-test="pending-notice"
          class="mt-3 flex items-start gap-2 rounded-sm border border-[#243a49] bg-[#102535] px-3 py-2 text-[9px] leading-4 text-[#9ebbcf]"
        >
          <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#92bcd6]" icon="solar:clock-circle-bold-duotone"></iconify-icon>
          <span>待确认：任务处于待处理状态，等待数据分析员完成人工确认后进入分析</span>
        </p>
      </template>
    </section>

    <!-- Implements: [REQ-07] [REQ-08] [AC-42] 打标子任务状态独立展示：与导入任务分开跟踪（spec.md#AC-42） -->
    <section class="mt-4 rounded border border-[#243749] p-4" data-test="tagging-section">
      <h3 class="text-[13px] font-semibold text-[#bbd1e5]">打标子任务状态</h3>
      <!-- STATE-26 / AC-23/24：AI 标记（AI 协同/软数智云）自动生成并生效，无修改入口，仅查看 -->
      <p
        v-if="hasAiMarkRows"
        data-test="ai-mark-note"
        class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#243a49] bg-[#102535] px-3 py-2 text-[9px] leading-4 text-[#9ebbcf]"
      >
        <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#92bcd6]" icon="solar:shield-check-linear"></iconify-icon>
        <span>AI 标记（AI 协同岗位打标、软数智云企业打标）由系统自动生成并生效，无修改入口，仅查看</span>
      </p>
      <p v-if="taggingLoading" class="mt-2 text-[10px] text-[#94a2ae]">加载中</p>
      <p
        v-if="taggingError !== ''"
        role="alert"
        data-test="tagging-error"
        class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
      >
        <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
        <span>{{ taggingError }}</span>
      </p>
      <p v-if="!taggingLoading && taggingError === '' && taggingTasks.length === 0" data-test="tagging-empty" class="mt-2 text-[10px] text-[#8f9ba7]">
        暂无打标子任务
      </p>
      <!-- 原型「分析环节节点条」：打标环节逐项状态/进度/诊断 -->
      <div v-if="taggingTasks.length > 0" class="mt-3 flex flex-wrap items-start gap-2">
        <div
          v-for="task in taggingTasks"
          :key="`${task.id}-${task.type}`"
          data-test="tagging-task-row"
          class="flex min-w-[150px] flex-1 items-start gap-2 rounded-sm border border-[#243949] bg-[#0f2235] px-2.5 py-2"
        >
          <span
            class="grid h-5 w-5 shrink-0 place-items-center rounded-full text-[9px]"
            :class="task.status === 'SUCCEEDED'
              ? 'bg-[#42ae8e] text-white'
              : task.status === 'FAILED'
                ? 'bg-[#ae4242] text-[#d28888]'
                : 'border border-[#243849] bg-[#101c30e6] text-[#93a0ac]'"
          >{{ task.status === 'SUCCEEDED' ? '✓' : task.status === 'FAILED' ? '!' : '·' }}</span>
          <div class="min-w-0">
            <div class="text-[9px] font-medium text-[#aec6d6]">{{ taggingTypeLabel(task.type) }}</div>
            <div class="mt-1 flex flex-wrap items-center gap-1.5 text-[8px] text-[#8e9ba8]">
              <span
                class="rounded-sm px-1.5 py-0.5"
                :class="{
                  'bg-[#193b2b] text-[#a8decc]': task.status === 'SUCCEEDED',
                  'bg-[#17293d] text-[#9ac0d9]': task.status === 'RUNNING',
                  'bg-[#3d3117] text-[#dac29e]': task.status === 'PENDING',
                  'bg-[#3d1717] text-[#d28888]': task.status === 'FAILED',
                }"
              >{{ taggingStatusLabel(task.status) }}</span>
              <span class="num">进度：{{ task.succeeded }}/{{ task.total }}</span>
              <span v-if="task.failed > 0" class="num text-[#d28888]">失败数：{{ task.failed }}</span>
            </div>
            <div v-if="task.diagnostic" class="mt-1 text-[8px] leading-4 text-[#d2bb94]">诊断：{{ task.diagnostic }}</div>
          </div>
        </div>
      </div>
      <!-- Implements: [REQ-07] [AC-50] 待更新状态明确可见：打标未结束结果待更新，最终按实际执行结果更新状态 -->
      <p
        v-if="hasUnfinishedTagging"
        data-test="updating-notice"
        class="mt-3 flex items-start gap-2 rounded-sm border border-[#493d24] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
      >
        <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:clock-circle-linear"></iconify-icon>
        <span>待更新：打标仍在后台执行，结果待更新，最终按实际执行结果更新状态</span>
      </p>
      <!-- Implements: [REQ-08] [AC-10] 失败重试入口：失败子任务可重试，全部成功无重试入口 -->
      <button
        v-if="result !== null && hasFailedTagging"
        class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
        type="button"
        data-test="retry-button"
        @click="onRetry"
      >
        <iconify-icon class="text-[13px]" icon="solar:refresh-circle-linear"></iconify-icon>重试失败环节
      </button>
    </section>

    <!-- Implements: [REQ-07] [AC-43] 质量面板：统计标签/质量指标/原始记录明细（spec.md#REQ-07、REQ-16） -->
    <section class="mt-4 rounded border border-[#243749] p-4" data-test="result-section">
      <h3 class="text-[13px] font-semibold text-[#bbd1e5]">质量面板</h3>
      <p v-if="resultLoading" class="mt-2 text-[10px] text-[#94a2ae]">加载中</p>
      <p
        v-if="resultError !== ''"
        role="alert"
        data-test="result-error"
        class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
      >
        <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
        <span>{{ resultError }}</span>
      </p>
      <template v-if="result !== null">
        <h4 class="mt-3 text-[9.5px] font-semibold text-[#adc3d3]">统计标签</h4>
        <div class="mt-2 grid grid-cols-2 gap-2.5 xl:grid-cols-5">
          <div v-for="row in COUNT_ROWS" :key="row.key" class="rounded-sm border border-[#243949] bg-[#112233] p-3">
            <div class="num text-[10px] text-[#b4cbde]">{{ row.label }}：{{ result.counts[row.key] }}</div>
          </div>
        </div>
        <!-- 质量指标（含软件岗位导入占比）：分母为零不可计算，不伪造 0%（REQ-16） -->
        <h4 class="mt-3 text-[9.5px] font-semibold text-[#adc3d3]">质量指标</h4>
        <div class="mt-2 grid grid-cols-2 gap-2.5 xl:grid-cols-5">
          <div v-for="row in RATE_ROWS" :key="row.key" class="rounded-sm border border-[#243949] bg-[#112233] p-2.5">
            <div class="num text-[8.5px] text-[#abc1d0]">{{ row.label }}：{{ ratioText(result.rates[row.key]) }}</div>
          </div>
        </div>
        <h4 class="mt-3 text-[9.5px] font-semibold text-[#adc3d3]">岗位分页列表（原始/重复/废弃明细）</h4>
        <!-- STATE-12 / AC-08：重复标记，后出现者标重复、原始保留、不入统计与分析 -->
        <p data-test="duplicate-note" class="mt-1.5 text-[8.5px] leading-4 text-[#8e9ba8]">
          重复标记：后出现者标记重复，原始记录均保留，重复项不进入统计和 AI 分析
        </p>
        <!-- STATE-11 / AC-41：废弃标记，废弃保留 90 天后清理 -->
        <p data-test="discarded-note" class="mt-1 text-[8.5px] leading-4 text-[#8e9ba8]">
          废弃标记：公司或岗位缺失、已填字段格式错误、薪资为负或下限高于上限的数据被标记废弃，保留 90 天后清理
        </p>
        <!-- STATE-11：缺失标记（薪资/发布时间缺失）等待异步分析 -->
        <p data-test="missing-note" class="mt-1 text-[8.5px] leading-4 text-[#8e9ba8]">
          缺失标记：薪资或发布时间缺失但其他校验通过的数据被标记缺失，等待异步分析
        </p>
        <p v-if="result.jobs.items.length === 0" data-test="jobs-empty" class="mt-2 text-[10px] text-[#8f9ba7]">暂无岗位数据</p>
        <div v-else class="mt-2 overflow-x-auto rounded border border-[#243749]">
          <table class="w-full min-w-[540px] border-collapse text-left">
            <thead class="bg-[#1c2d39] text-[8.5px] text-[#9aa6b2]">
              <tr>
                <th scope="col" class="px-2.5 py-2 font-medium">企业名称</th>
                <th scope="col" class="px-2.5 py-2 font-medium">岗位名称</th>
                <th scope="col" class="px-2.5 py-2 font-medium">校验</th>
                <th scope="col" class="px-2.5 py-2 font-medium">标记说明</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-[#243949] text-[8.5px] text-[#acbcc8]">
              <tr v-for="job in result.jobs.items" :key="job.rawRecordId" data-test="job-row">
                <td class="px-2.5 py-2">{{ job.enterpriseName }}</td>
                <td class="px-2.5 py-2">{{ job.jobName }}</td>
                <td class="px-2.5 py-2">
                  <span
                    class="rounded-sm px-1.5 py-0.5 text-[8px]"
                    :class="{
                      'bg-[#193b2b] text-[#a8decc]': job.status === 'VALID',
                      'bg-[#3d2f17] text-[#dac29e]': job.status === 'DUPLICATE',
                      'bg-[#3d1717] text-[#d28888]': job.status === 'DISCARDED',
                    }"
                  >{{ jobStatusLabel(job.status) }}</span>
                </td>
                <td v-if="job.diagnostic" class="px-2.5 py-2 text-[#d2bb94]">{{ jobDiagnosticLabel(job.status) }}：{{ job.diagnostic }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="mt-3 flex flex-wrap items-center gap-2">
          <p class="mr-auto text-[9px] text-[#8f9ba7]">
            第 {{ result.jobs.page }} 页 / 共 {{ totalPages }} 页（共 {{ result.jobs.total }} 条）
          </p>
          <button
            class="h-7 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[8.5px] text-[#a6becf] hover:bg-[#132532]"
            type="button"
            data-test="prev-page"
            :disabled="result.jobs.page <= 1"
            @click="goToPage(result.jobs.page - 1)"
          >
            上一页
          </button>
          <button
            class="h-7 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[8.5px] text-[#a6becf] hover:bg-[#132532]"
            type="button"
            data-test="next-page"
            :disabled="result.jobs.page >= totalPages"
            @click="goToPage(result.jobs.page + 1)"
          >
            下一页
          </button>
        </div>
      </template>
    </section>

    <!-- 原型步骤 5「完成」面板：仅已完成任务展示完成态（spec.md#AC-42 未完成不得展示正式导入完成态） -->
    <section v-if="result !== null && result.task.importStatus === 'COMPLETED'" class="mt-4 p-6 text-center" data-test="complete-panel">
      <div class="mx-auto max-w-[620px]">
        <div class="mx-auto grid h-16 w-16 place-items-center rounded-full bg-[#193b2b]">
          <iconify-icon class="text-[38px] text-[#a3dccb]" icon="solar:check-circle-bold-duotone"></iconify-icon>
        </div>
        <h3 class="mt-3 text-[18px] font-semibold text-[#b5d0e3]">数据导入与分析已完成</h3>
        <p class="mt-1 text-[10px] text-[#93a1ad]">招聘数据已写入产业数据库，相关看板与分析结果已同步更新。</p>
        <div class="mt-4 grid grid-cols-3 gap-2.5 text-left">
          <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
            <div class="text-[8.5px] text-[#939fab]">任务编号</div>
            <div class="num mt-1 text-[11px] font-semibold text-[#afc6d8]">{{ result.task.taskCode }}</div>
          </div>
          <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
            <div class="text-[8.5px] text-[#939fab]">有效记录</div>
            <div class="num mt-1 text-[11px] font-semibold text-[#afc6d8]">{{ result.counts.valid }} 条</div>
          </div>
          <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
            <div class="text-[8.5px] text-[#939fab]">数据质量</div>
            <div class="num mt-1 text-[11px] font-semibold text-[#a8decb]">{{ ratioText(result.rates.valid) }}</div>
          </div>
        </div>
        <div class="mt-4 flex flex-wrap items-center justify-center gap-2">
          <router-link
            class="flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
            to="/dashboard"
            data-test="complete-dashboard-link"
          >
            <iconify-icon class="text-[13px]" icon="solar:widget-5-linear"></iconify-icon>查看产业看板
          </router-link>
          <router-link
            class="flex h-8 items-center gap-1.5 rounded border border-[#243849] bg-[#101c30e6] px-4 text-[10px] text-[#a6becf] hover:bg-[#132532]"
            to="/analysis/jobs"
            data-test="complete-analysis-link"
          >
            <iconify-icon class="text-[13px]" icon="solar:chart-2-linear"></iconify-icon>进入岗位分析
          </router-link>
          <router-link
            class="flex h-8 items-center gap-1.5 rounded border border-[#243849] bg-[#101c30e6] px-4 text-[10px] text-[#a6becf] hover:bg-[#132532]"
            to="/imports"
            data-test="complete-restart-link"
          >
            继续导入
          </router-link>
        </div>
        <p class="mt-3 text-[8px] text-[#8694a2]">
          完成时间 {{ result.task.completedAt ?? '暂无' }} · 数据来源已记录至审计日志
        </p>
      </div>
    </section>
  </section>
</template>
