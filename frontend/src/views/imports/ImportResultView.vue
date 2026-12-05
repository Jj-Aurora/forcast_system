<!-- Implements: [REQ-07] [REQ-08] [AC-42] [AC-43] [AC-50] 打标状态与结果面板（tasks.md T306，来源 spec.md#REQ-07/REQ-08、spec.md#AC-42/43/50、spec.md#非功能需求-易用性、plan.md#3.1） -->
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
const totalPages = computed(() => {
  const jobs = result.value?.jobs;
  return jobs === undefined ? 0 : Math.ceil(jobs.total / jobs.size);
});

function toUserMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : `加载失败：${(error as Error).message}`;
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
    taggingError.value = toUserMessage(error);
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
    resultError.value = toUserMessage(error);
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
    // 失败显式（禁吞错）：重试失败不伪装成功，诊断直接暴露
    taggingError.value = toUserMessage(error);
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
    <h1>打标状态与结果面板</h1>
    <button type="button" data-test="refresh-button" @click="refresh">刷新状态</button>

    <!-- Implements: [REQ-07] [AC-43] 导入任务状态与任务字段（spec.md#AC-43） -->
    <section data-test="task-section">
      <h2>导入任务状态</h2>
      <p v-if="resultLoading">加载中</p>
      <template v-else-if="result !== null">
        <p>任务编码：{{ result.task.taskCode }}</p>
        <p>文件名：{{ result.task.fileName }}</p>
        <p>导入人：{{ result.task.importerName }}</p>
        <p>创建时间：{{ result.task.createdAt }}</p>
        <p>完成时间：{{ result.task.completedAt ?? '暂无' }}</p>
        <p>导入状态：{{ importStatusLabel(result.task.importStatus) }}</p>
        <p>打标状态：{{ taggingStatusLabel(result.task.taggingStatus) }}</p>
        <p>异常原因：{{ result.task.exceptionReason ?? '无' }}</p>
        <!-- Implements: [REQ-07] [AC-43] 待确认状态明确可见（spec.md#非功能需求-易用性）：待处理=等待人工确认（spec.md#SCN-02 步骤 3） -->
        <p v-if="result.task.importStatus === 'PENDING'" data-test="pending-notice">
          待确认：任务处于待处理状态，等待数据分析员完成人工确认后进入分析
        </p>
      </template>
    </section>

    <!-- Implements: [REQ-07] [REQ-08] [AC-42] 打标子任务状态独立展示：与导入任务分开跟踪（spec.md#AC-42） -->
    <section data-test="tagging-section">
      <h2>打标子任务状态</h2>
      <p v-if="taggingLoading">加载中</p>
      <p v-if="taggingError !== ''" role="alert" data-test="tagging-error">{{ taggingError }}</p>
      <p v-if="!taggingLoading && taggingError === '' && taggingTasks.length === 0" data-test="tagging-empty">
        暂无打标子任务
      </p>
      <table v-if="taggingTasks.length > 0">
        <tbody>
          <tr v-for="task in taggingTasks" :key="`${task.id}-${task.type}`" data-test="tagging-task-row">
            <td>{{ taggingTypeLabel(task.type) }}</td>
            <td>{{ taggingStatusLabel(task.status) }}</td>
            <td>进度：{{ task.succeeded }}/{{ task.total }}</td>
            <td v-if="task.failed > 0">失败数：{{ task.failed }}</td>
            <td v-if="task.diagnostic">诊断：{{ task.diagnostic }}</td>
          </tr>
        </tbody>
      </table>
      <!-- Implements: [REQ-07] [AC-50] 待更新状态明确可见：打标未结束结果待更新，最终按实际执行结果更新状态 -->
      <p v-if="hasUnfinishedTagging" data-test="updating-notice">
        待更新：打标仍在后台执行，结果待更新，最终按实际执行结果更新状态
      </p>
      <!-- Implements: [REQ-08] [AC-10] 失败重试入口：失败子任务可重试，全部成功无重试入口 -->
      <button v-if="result !== null && hasFailedTagging" type="button" data-test="retry-button" @click="onRetry">
        重试失败环节
      </button>
    </section>

    <!-- Implements: [REQ-07] [AC-43] 质量面板：计数/比率/岗位分页（spec.md#REQ-07、REQ-16） -->
    <section data-test="result-section">
      <h2>质量面板</h2>
      <p v-if="resultLoading">加载中</p>
      <p v-if="resultError !== ''" role="alert" data-test="result-error">{{ resultError }}</p>
      <template v-if="result !== null">
        <ul>
          <li v-for="row in COUNT_ROWS" :key="row.key">{{ row.label }}：{{ result.counts[row.key] }}</li>
        </ul>
        <ul>
          <li v-for="row in RATE_ROWS" :key="row.key">{{ row.label }}：{{ ratioText(result.rates[row.key]) }}</li>
        </ul>
        <h3>岗位分页列表</h3>
        <p v-if="result.jobs.items.length === 0" data-test="jobs-empty">暂无岗位数据</p>
        <table v-else>
          <tbody>
            <tr v-for="job in result.jobs.items" :key="job.rawRecordId" data-test="job-row">
              <td>{{ job.enterpriseName }}</td>
              <td>{{ job.jobName }}</td>
              <td>{{ jobStatusLabel(job.status) }}</td>
              <td v-if="job.diagnostic">缺失标记：{{ job.diagnostic }}</td>
            </tr>
          </tbody>
        </table>
        <p>第 {{ result.jobs.page }} 页 / 共 {{ totalPages }} 页（共 {{ result.jobs.total }} 条）</p>
        <button type="button" data-test="prev-page" :disabled="result.jobs.page <= 1" @click="goToPage(result.jobs.page - 1)">
          上一页
        </button>
        <button
          type="button"
          data-test="next-page"
          :disabled="result.jobs.page >= totalPages"
          @click="goToPage(result.jobs.page + 1)"
        >
          下一页
        </button>
      </template>
    </section>
  </section>
</template>
