<!-- Implements: [REQ-04] [REQ-05] [REQ-08] [AC-05] [AC-06] [AC-40] [AC-45] [AC-47] [AC-48] [AC-49]
     SCR-04 数据导入与分析（prototype-plan.md §4.1 SCR-04、§4.3 FLOW-02/05、§5 STATE-04~08/16、§7 可访问性）
     视觉/交互：墨刀原型 import.html <main> 内容区复刻（Tailwind 工具类 + solar:* 图标）：页头区、统计卡、
     5 步步骤条（ImportWizardStepper）、步骤 1 上传面板、右侧导入规范/最近导入任务/字段识别说明；
     原型脚本函数映射：handleFileSelect→onFileChange、拖拽上传→onDrop、showStep(2)「下一步」→进入人工确认（/imports/:id）、
     下载导入模板/查看字段映射说明/查看全部→useToast 演示反馈；裁决⑤ 目标企业清单入口并入本页（router-link → /enterprises/targets）。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { useImportStore } from '../../stores/importStore';
import { createUploadSession, getUploadSession, putChunk, uploadFile, type UploadFileInput } from '../../services/uploadClient';
import { importTaskStatusLabel, listImportTasks, retryImportAnalysis } from '../../services/importClient';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import type { ImportTaskView, ImportUploadSessionView } from '../../types/import';
import ImportWizardStepper from './ImportWizardStepper.vue';

/** 打标状态词表（plan.md#3.5 TaggingTaskView.status + ImportTaskView.taggingStatus，与 ImportResultView 一致） */
const TAGGING_STATUS_LABELS: Record<ImportTaskView['taggingStatus'], string> = {
  NOT_STARTED: '未开始',
  PENDING: '待执行',
  RUNNING: '执行中',
  SUCCEEDED: '成功',
  FAILED: '失败',
};

const MB = 1024 * 1024;
const GB = 1024 * MB;
/** 大文件阈值（默认 500MB，AC-48：超阈值切割分批读取解析入库） */
const LARGE_FILE_THRESHOLD = 500 * MB;

const importStore = useImportStore();
const router = useRouter();
const toast = useToast();

// —— 文件上传区块（独立 loading/error/empty，plan.md#3.1）——
const uploadInput = ref<UploadFileInput | null>(null);
const uploading = ref(false);
const uploadError = ref('');
const uploadedChunks = ref(0);
const totalChunks = ref(0);
const createdTask = ref<ImportTaskView | null>(null);
const dropzone = ref<HTMLElement | null>(null);

// —— 断点续传区块（AC-47）：上传会话（uploadId/已接收分片）留存后，中断可仅补传缺失/失败分片 ——
const uploadSession = ref<ImportUploadSessionView | null>(null);
const interrupted = ref(false);

// —— 排队/解析状态区块（导入任务六态，独立 loading/error/empty）——
const tasksLoading = ref(true);
const tasksError = ref('');
const tasks = ref<ImportTaskView[]>([]);
const retryingId = ref<string | null>(null);
const retryError = ref('');
const reimportNotice = ref('');

/** DD-02/06 大文件分批口径可观察（STATE-16）：超 500MB 阈值的会话按 8MB 切割分批 */
const largeFileBatches = computed(() => {
  const session = uploadSession.value;
  return session !== null && session.fileSize > LARGE_FILE_THRESHOLD ? session.totalChunks : 0;
});

/** 选中文件展示（原型 selectedFile 芯片）：文件名 + 大小 + 就绪状态 */
const selectedFileMeta = computed(() => {
  const input = uploadInput.value;
  if (input === null) return '';
  return `${(input.file.size / MB).toFixed(1)} MB`;
});

/** 原型演示样例（模拟文件，PD-06：文件上传/解析为 Mock，不真实解析文件；刷新即重置） */
interface DemoSample {
  key: string;
  label: string;
  fileName: string;
  fileSize: number;
  contentType: string;
}

const DEMO_SAMPLES: DemoSample[] = [
  { key: 'normal', label: '正常样例（约 12MB）', fileName: '演示样例-正常导入.csv', fileSize: 12 * MB, contentType: 'text/csv' },
  {
    key: 'oversize',
    label: '超限样例 3.2GB（STATE-04 显式拒绝）',
    fileName: '演示样例-超限3.2GB.xlsx',
    fileSize: Math.round(3.2 * GB),
    contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  },
  { key: 'badformat', label: '坏格式样例 .txt（STATE-04 显式拒绝）', fileName: '演示样例-坏格式.txt', fileSize: MB, contentType: 'text/plain' },
  { key: 'large', label: '大文件样例 800MB（STATE-16 切割分批）', fileName: '演示样例-大文件800MB.csv', fileSize: 800 * MB, contentType: 'text/csv' },
  { key: 'interrupted', label: '中断续传会话（STATE-05 断点续传）', fileName: '演示样例-中断续传.csv', fileSize: 40 * MB, contentType: 'text/csv' },
];

/** 「模拟文件」：仅占位真实字节，以声明大小驱动 Mock 上传状态机（文件不被真实解析） */
function simulatedFile(sample: DemoSample): UploadFileInput {
  const blob = new Blob([new Uint8Array(8)]);
  Object.defineProperty(blob, 'size', { value: sample.fileSize });
  return { file: blob, fileName: sample.fileName, contentType: sample.contentType };
}

function toUserMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : `请求失败：${(error as Error).message}`;
}

function onFileChange(event: Event): void {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0] ?? null;
  uploadInput.value = file === null ? null : { file, fileName: file.name, contentType: file.type };
}

// Implements: [REQ-04] [AC-05] 原型「拖拽文件到此处」：拖放文件与选择文件同路径走既有分片上传
function onDrop(event: DragEvent): void {
  const file = event.dataTransfer?.files?.[0] ?? null;
  if (file === null) return;
  uploadInput.value = { file, fileName: file.name, contentType: file.type };
  void doUpload();
}

// Implements: [REQ-04] [AC-05] [AC-47] 分片上传：进度按分片可见；中断后凭上传会话断点续传，仅补传缺失/失败分片
async function doUpload(uploadId?: string): Promise<void> {
  const input = uploadInput.value;
  if (input === null) return;
  uploading.value = true;
  uploadError.value = '';
  try {
    if (uploadId !== undefined) {
      // AC-47 断点续传反馈：先查询已接收分片，明确仅补传缺失/失败分片
      const session = await getUploadSession(uploadId);
      uploadSession.value = session;
      uploadedChunks.value = session.uploadedChunkIndexes.length;
      totalChunks.value = session.totalChunks;
    }
    const task = await uploadFile(input, {
      uploadId,
      onSession: (session) => {
        uploadSession.value = session;
      },
      onProgress: (progress) => {
        uploadedChunks.value = progress.uploadedChunks;
        totalChunks.value = progress.totalChunks;
      },
    });
    createdTask.value = task;
    interrupted.value = false;
    importStore.setCurrentTaskId(task.id);
    await refreshTasks();
  } catch (error) {
    // 失败显式（禁吞错）：中断/超限/格式错误均显式暴露并给出恢复方式，保留上传会话供断点续传
    uploadError.value = `${toUserMessage(error)}（恢复方式：重新点击上传或重新选择文件）`;
    interrupted.value = true;
  } finally {
    uploading.value = false;
  }
}

// Implements: [REQ-04] [AC-47] 中断续传演示样例（STATE-05）：上传部分分片后模拟连接中断，保留会话
async function startInterruptedSample(): Promise<void> {
  const sample = DEMO_SAMPLES.find((item) => item.key === 'interrupted');
  if (sample === undefined) return;
  uploadInput.value = simulatedFile(sample);
  uploading.value = true;
  uploadError.value = '';
  try {
    const session = await createUploadSession({
      fileName: sample.fileName,
      fileSize: sample.fileSize,
      totalChunks: Math.ceil(sample.fileSize / (8 * MB)),
      contentType: sample.contentType,
    });
    for (let chunkIndex = 0; chunkIndex < 3; chunkIndex += 1) {
      await putChunk(session.uploadId, chunkIndex, new Uint8Array(8));
    }
    uploadSession.value = await getUploadSession(session.uploadId);
    uploadedChunks.value = uploadSession.value.uploadedChunkIndexes.length;
    totalChunks.value = uploadSession.value.totalChunks;
    interrupted.value = true;
    uploadError.value = '上传连接中断（原型模拟）：已保留上传会话，可断点续传，仅补传缺失/失败分片';
  } catch (error) {
    // 失败显式（禁吞错）：样例触发失败直接暴露，不用中断文案掩盖
    uploadError.value = `${toUserMessage(error)}（恢复方式：重新点击样例或重新选择文件）`;
  } finally {
    uploading.value = false;
  }
}

async function runDemoSample(sample: DemoSample): Promise<void> {
  if (sample.key === 'interrupted') {
    await startInterruptedSample();
    return;
  }
  uploadInput.value = simulatedFile(sample);
  await doUpload();
}

async function refreshTasks(): Promise<void> {
  tasksLoading.value = true;
  tasksError.value = '';
  try {
    const page = await listImportTasks({});
    tasks.value = page.items;
  } catch (error) {
    tasksError.value = `${toUserMessage(error)}（恢复方式：点击「刷新」重试）`;
  } finally {
    tasksLoading.value = false;
  }
}

/** STATE-08 / AC-40：待处理滞留超 2 小时已被超时清理（任务/临时文件/暂存记录已删除），列表保留提示行 */
function isTimedOut(task: ImportTaskView): boolean {
  return task.importStatus === 'PENDING' && task.exceptionReason !== null;
}

function canOpenResult(task: ImportTaskView): boolean {
  return task.importStatus === 'PROCESSED' || task.importStatus === 'ANALYZING' || task.importStatus === 'COMPLETED' || task.importStatus === 'FAILED';
}

const hasQueued = computed(() => tasks.value.some((task) => task.importStatus === 'QUEUED'));

// NAV-03/NAV-05：待处理进入人工确认（SCR-05）；已完成等进入状态与结果（SCR-06）
function openTask(task: ImportTaskView): void {
  importStore.setCurrentTaskId(task.id);
  void router.push(`/imports/${task.id}`);
}

// Implements: [REQ-08] [AC-10] [AC-45] 失败重试入口（FLOW-05）：仅重试失败/未完成环节，幂等
async function onRetry(task: ImportTaskView): Promise<void> {
  retryingId.value = task.id;
  retryError.value = '';
  try {
    await retryImportAnalysis(task.id, task.version);
    await refreshTasks();
  } catch (error) {
    // 失败显式（禁吞错）：重试失败不伪装成功
    retryError.value = `${toUserMessage(error)}（恢复方式：稍后再次点击「重试失败环节」）`;
  } finally {
    retryingId.value = null;
  }
}

// Implements: [REQ-05] [AC-40] 超时清理后重新发起导入入口（STATE-08）
function onReimport(): void {
  importStore.clearCurrentTaskId();
  reimportNotice.value = '超时清理的任务无法恢复，请在上方「新建导入」重新选择文件发起导入';
}

/** 原型「下一步：字段映射」（showStep(2)）：上传完成后进入人工确认（字段映射）步骤 */
function goMapping(): void {
  if (createdTask.value !== null) openTask(createdTask.value);
}

/** 原型「新建导入」（showStep(1)）：回到上传面板 */
function focusUploader(): void {
  dropzone.value?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' });
}

/** 原型演示操作：下载导入模板（toast 原型文案反馈） */
function onDownloadTemplate(): void {
  toast.showToast('标准导入模板已开始下载');
}

onMounted(() => {
  void refreshTasks();
});
</script>

<template>
  <section>
    <!-- 页头区（原型 import.html 页头） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#687e92]">
          <span class="rounded-sm bg-[#eaf3fc] px-2 py-1 font-medium text-[#195d91]">数据运营</span>
          <span>文件接入 → 字段映射 → 自动分析 → 进入看板</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">数据导入与分析</h1>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">
          上传招聘或产业数据文件，系统自动识别字段并完成岗位标准化、技能抽取、热度计算与趋势分析。
        </p>
      </div>
      <div class="flex items-center gap-2">
        <button
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          type="button"
          data-test="download-template"
          @click="onDownloadTemplate"
        >
          <iconify-icon class="text-[14px]" icon="solar:download-minimalistic-linear"></iconify-icon>下载导入模板
        </button>
        <button
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]"
          type="button"
          data-test="new-import-button"
          @click="focusUploader"
        >
          <iconify-icon class="text-[14px]" icon="solar:cloud-upload-linear"></iconify-icon>新建导入
        </button>
      </div>
    </section>

    <!-- 统计卡（原型 3 卡） -->
    <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-3">
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between">
          <span class="text-[11px] text-[#677b8f]">本周导入任务</span>
          <iconify-icon class="text-[18px] text-[#2d78aa]" icon="solar:upload-square-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">6<span class="ml-1 text-[10px] font-normal text-[#8191a2]">个</span></div>
        <div class="mt-1 text-[10px] text-[#8c9ba9]">成功 4 · 处理中 1 · 待校验 1</div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between">
          <span class="text-[11px] text-[#677b8f]">今日处理记录</span>
          <iconify-icon class="text-[18px] text-[#5b6db7]" icon="solar:database-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">328,640<span class="ml-1 text-[10px] font-normal text-[#8191a2]">条</span></div>
        <div class="mt-1 text-[10px] text-[#8c9ba9]">去重后有效记录 321,376 条</div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-4">
        <div class="flex items-center justify-between">
          <span class="text-[11px] text-[#677b8f]">自动分析耗时</span>
          <iconify-icon class="text-[18px] text-[#b17b2b]" icon="solar:clock-circle-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">2<span class="ml-1 text-[10px] font-normal text-[#8191a2]">分 18 秒</span></div>
        <div class="mt-1 text-[10px] text-[#8c9ba9]">模型 v3.6.2 · 队列优先级 高</div>
      </div>
    </section>

    <section class="mt-4 grid grid-cols-12 gap-4">
      <div class="col-span-12 xl:col-span-8">
        <!-- 向导主卡（任务头 + 5 步步骤条 + 步骤 1 上传面板） -->
        <article class="overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#edf2f7] px-4 py-3">
            <div class="flex items-center gap-2.5">
              <div class="grid h-8 w-8 place-items-center rounded bg-[#eaf4fc]">
                <iconify-icon class="text-[18px] text-[#1d6498]" icon="solar:cloud-upload-bold-duotone"></iconify-icon>
              </div>
              <div>
                <div class="flex items-center gap-2">
                  <h2 class="text-[13px] font-semibold text-[#17344f]">招聘数据导入任务</h2>
                  <span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[8px] text-[#3e6c8c]">
                    {{ createdTask !== null ? createdTask.taskCode : '待创建任务' }}
                  </span>
                </div>
                <p class="mt-0.5 text-[9px] text-[#8a99a7]">当前阶段：上传文件 · 等待选择数据文件</p>
              </div>
            </div>
          </div>

          <!-- 步骤条（原型 5 步） -->
          <ImportWizardStepper :current="1" />

          <!-- Implements: [REQ-04] [AC-05] [AC-06] [AC-47] 分片上传交互：文件选择/拖拽、分片进度、显式错误（spec.md#AC-05/AC-47） -->
          <section class="p-5" data-test="upload-section">
            <div
              ref="dropzone"
              class="rounded-md border-2 border-dashed border-[#bcd3e4] bg-[#f8fbfe] px-6 py-10 text-center"
              data-test="dropzone"
              @dragover.prevent
              @drop.prevent="onDrop"
            >
              <div class="mx-auto grid h-14 w-14 place-items-center rounded-full bg-[#e6f2fc]">
                <iconify-icon class="text-[30px] text-[#1d6b9f]" icon="solar:cloud-upload-bold-duotone"></iconify-icon>
              </div>
              <h3 class="mt-3 text-[14px] font-semibold text-[#25475f]">拖拽文件到此处，或选择本地文件</h3>
              <p class="mt-1.5 text-[10px] text-[#7d8f9f]">
                支持 .xlsx（Excel 2007+）与 .csv（UTF-8），单文件上限 3GB；上传采用分片上传，可中断后续传。
              </p>
              <div class="mt-4 flex items-center justify-center gap-2">
                <label
                  class="flex h-8 cursor-pointer items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
                >
                  <iconify-icon class="text-[14px]" icon="solar:folder-open-linear"></iconify-icon>选择文件
                  <input
                    class="hidden"
                    type="file"
                    data-test="file-input"
                    accept=".xlsx,.csv"
                    aria-label="选择本地文件"
                    @change="onFileChange"
                  />
                </label>
                <button
                  class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
                  type="button"
                  data-test="upload-button"
                  :disabled="uploading || uploadInput === null"
                  @click="doUpload()"
                >
                  分片上传并创建导入任务
                </button>
              </div>

              <!-- 原型演示样例（模拟文件）：快捷触发 STATE-04/05/16 演示路径，明确标注模拟 -->
              <fieldset class="mx-auto mt-4 max-w-[560px] rounded border border-[#cfe2ef] bg-white px-3 py-2" data-test="demo-samples">
                <legend class="px-1 text-[9px] text-[#8d9ba9]">原型演示样例（模拟文件，数据为演示模拟，刷新即重置）</legend>
                <div class="flex flex-wrap items-center justify-center gap-2">
                  <button
                    v-for="sample in DEMO_SAMPLES"
                    :key="sample.key"
                    type="button"
                    class="h-7 rounded border border-[#cfdce7] bg-white px-2.5 text-[8.5px] text-[#3d617b] hover:bg-[#f7fafc]"
                    :data-test="`demo-${sample.key}`"
                    :disabled="uploading"
                    @click="runDemoSample(sample)"
                  >
                    {{ sample.label }}
                  </button>
                </div>
              </fieldset>

              <!-- 选中文件芯片（原型 selectedFile） -->
              <div
                v-if="uploadInput !== null"
                class="mx-auto mt-4 flex max-w-[460px] items-center justify-between rounded border border-[#cfe2ef] bg-white px-3 py-2"
              >
                <div class="flex items-center gap-2">
                  <iconify-icon class="text-[18px] text-[#218467]" icon="solar:file-check-bold-duotone"></iconify-icon>
                  <div class="text-left">
                    <div class="text-[10px] font-medium text-[#36566e]">{{ uploadInput.fileName }}</div>
                    <div class="text-[8px] text-[#8d9ba9]">{{ selectedFileMeta }}</div>
                  </div>
                </div>
                <span
                  class="rounded-sm px-2 py-0.5 text-[8px]"
                  :class="createdTask !== null ? 'bg-[#eaf7f1] text-[#177f59]' : 'bg-[#fff8e8] text-[#96661e]'"
                >{{ createdTask !== null ? '已就绪' : '待上传' }}</span>
              </div>
            </div>

            <p v-if="totalChunks > 0" role="status" aria-live="polite" data-test="upload-progress" class="mt-3 text-[10px] font-semibold text-[#1d6697]">
              分片上传进度：{{ uploadedChunks }}/{{ totalChunks }}
            </p>
            <!-- Implements: [REQ-04] [AC-48] 大文件切割分批解析入库，状态可见（STATE-16） -->
            <p
              v-if="largeFileBatches > 0"
              role="status"
              data-test="large-file-notice"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#cfe0ec] bg-[#f4f9fd] px-3 py-2 text-[9px] leading-4 text-[#3f6b8a]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#2d78a6]" icon="solar:database-bold-duotone"></iconify-icon>
              <span>大文件（超过 500MB 阈值）：已切割为 {{ largeFileBatches }} 批分批读取、解析、处理、入库，全程状态可见</span>
            </p>
            <!-- 失败显式（禁吞错）：中断/超限/格式错误显式暴露并给出恢复方式 -->
            <p
              v-if="uploadError !== ''"
              role="alert"
              data-test="upload-error"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
              <span>{{ uploadError }}</span>
            </p>
            <!-- Implements: [REQ-04] [AC-05] 上传成功：生成具有任务编码和可见状态的导入任务 -->
            <p
              v-if="createdTask !== null"
              role="status"
              data-test="upload-task"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#bfe3d4] bg-[#f2fbf7] px-3 py-2 text-[9px] leading-4 text-[#1a7d5b]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#218467]" icon="solar:check-circle-bold"></iconify-icon>
              <span>导入任务已创建：任务编码 {{ createdTask.taskCode }}，状态 {{ importTaskStatusLabel(createdTask.importStatus) }}</span>
            </p>

            <!-- 提示卡（原型 3 卡） -->
            <div class="mt-3 grid grid-cols-3 gap-2.5">
              <div class="rounded-sm border border-[#e3ecf3] bg-white p-3">
                <div class="flex items-center gap-1.5 text-[9px] font-medium text-[#415c72]">
                  <iconify-icon class="text-[13px] text-[#2d78a6]" icon="solar:file-text-linear"></iconify-icon>推荐格式
                </div>
                <p class="mt-1 text-[8.5px] leading-4 text-[#8192a1]">优先使用系统标准模板，字段识别准确率可达 98%。</p>
              </div>
              <div class="rounded-sm border border-[#e3ecf3] bg-white p-3">
                <div class="flex items-center gap-1.5 text-[9px] font-medium text-[#415c72]">
                  <iconify-icon class="text-[13px] text-[#2d78a6]" icon="solar:shield-check-linear"></iconify-icon>隐私处理
                </div>
                <p class="mt-1 text-[8.5px] leading-4 text-[#8192a1]">上传数据自动脱敏，仅保留岗位与技能分析所需字段。</p>
              </div>
              <div class="rounded-sm border border-[#e3ecf3] bg-white p-3">
                <div class="flex items-center gap-1.5 text-[9px] font-medium text-[#415c72]">
                  <iconify-icon class="text-[13px] text-[#2d78a6]" icon="solar:refresh-circle-linear"></iconify-icon>增量更新
                </div>
                <p class="mt-1 text-[8.5px] leading-4 text-[#8192a1]">系统按职位指纹去重，可重复导入同一数据源。</p>
              </div>
            </div>

            <div class="mt-4 flex justify-end">
              <button
                class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
                type="button"
                data-test="next-step"
                :disabled="createdTask === null"
                @click="goMapping"
              >
                下一步：字段映射<iconify-icon class="text-[13px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
              </button>
            </div>
          </section>

          <!-- Implements: [REQ-04] [AC-47] 断点续传交互：中断后仅补传缺失/失败分片的反馈（spec.md#AC-47） -->
          <section
            v-if="uploadSession !== null && interrupted"
            class="border-t border-[#edf2f7] p-5"
            data-test="resume-section"
          >
            <h3 class="text-[13px] font-semibold text-[#17344f]">断点续传</h3>
            <p data-test="resume-progress" class="mt-2 text-[10px] font-semibold text-[#1d6697]">
              已上传分片：{{ uploadSession.uploadedChunkIndexes.length }}/{{ uploadSession.totalChunks }}
            </p>
            <p
              data-test="resume-notice"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#cfe0ec] bg-[#f4f9fd] px-3 py-2 text-[9px] leading-4 text-[#3f6b8a]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#2d78a6]" icon="solar:refresh-circle-linear"></iconify-icon>
              <span>断点续传：仅补传缺失/失败分片，不重传完整文件与已成功分片</span>
            </p>
            <button
              class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
              type="button"
              data-test="resume-button"
              :disabled="uploading"
              @click="doUpload(uploadSession.uploadId)"
            >
              断点续传
            </button>
          </section>
        </article>

        <!-- Implements: [REQ-04] [AC-05] [AC-49] 排队/解析状态：导入任务六态全程可见（spec.md#REQ-04） -->
        <article class="mt-4 rounded-md border border-[#dbe5ef] bg-white p-4" data-test="tasks-section">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#edf2f7] pb-3">
            <div class="flex items-center gap-2">
              <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
              <h2 class="text-[13px] font-semibold text-[#17344f]">导入任务状态</h2>
            </div>
            <button
              class="h-7 rounded border border-[#cfdce7] bg-white px-2.5 text-[9px] text-[#3d617b] hover:bg-[#f7fafc]"
              type="button"
              data-test="refresh-tasks"
              @click="refreshTasks"
            >
              刷新
            </button>
          </div>
          <p v-if="tasksLoading" class="mt-3 text-[10px] text-[#7d8f9f]">加载中</p>
          <p
            v-if="tasksError !== ''"
            role="alert"
            data-test="tasks-error"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
            <span>{{ tasksError }}</span>
          </p>
          <!-- Implements: [REQ-04] [AC-49] 单任务串行：同一时刻仅处理 1 个，其余排队中（STATE-06） -->
          <p
            v-if="hasQueued"
            data-test="queue-notice"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#f0ddb8] bg-[#fffaf1] px-3 py-2 text-[9px] leading-4 text-[#846538]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#b88534]" icon="solar:clock-circle-linear"></iconify-icon>
            <span>排队中：同一时刻仅处理 1 个导入任务，其余任务排队中，前一任务释放执行权后再按队列处理</span>
          </p>
          <p v-if="!tasksLoading && tasksError === '' && tasks.length === 0" data-test="tasks-empty" class="mt-3 text-[10px] text-[#8b99a7]">
            暂无导入任务
          </p>
          <div class="mt-3 overflow-x-auto rounded border border-[#e3ebf3]">
            <table v-if="tasks.length > 0" class="w-full min-w-[720px] border-collapse text-left">
              <thead class="bg-[#f6f9fb] text-[9px] text-[#718396]">
                <tr>
                  <th scope="col" class="px-3 py-2 font-medium">任务编码</th>
                  <th scope="col" class="px-3 py-2 font-medium">文件名</th>
                  <th scope="col" class="px-3 py-2 font-medium">创建时间</th>
                  <th scope="col" class="px-3 py-2 font-medium">导入状态</th>
                  <th scope="col" class="px-3 py-2 font-medium">打标状态</th>
                  <th scope="col" class="px-3 py-2 font-medium">提示与异常</th>
                  <th scope="col" class="px-3 py-2 font-medium">操作</th>
                </tr>
              </thead>
              <tbody class="divide-y divide-[#edf2f6] text-[9.5px] text-[#455b6f]">
                <tr v-for="task in tasks" :key="task.id" data-test="task-row">
                  <td class="px-3 py-2 font-medium text-[#2e4b61]">{{ task.taskCode }}</td>
                  <td class="px-3 py-2 text-[#718596]">{{ task.fileName }}</td>
                  <td class="num px-3 py-2 text-[#718596]">{{ task.createdAt }}</td>
                  <td data-test="task-status" class="px-3 py-2">
                    <span
                      class="rounded-sm px-1.5 py-0.5 text-[8px]"
                      :class="{
                        'bg-[#eaf7f1] text-[#1a7d5b]': task.importStatus === 'COMPLETED',
                        'bg-[#eef6ff] text-[#2b6992]': task.importStatus === 'ANALYZING' || task.importStatus === 'PROCESSED',
                        'bg-[#fff8e8] text-[#96661e]': task.importStatus === 'PENDING' || task.importStatus === 'QUEUED',
                        'bg-[#fdecec] text-[#b23b3b]': task.importStatus === 'FAILED',
                      }"
                    >{{ importTaskStatusLabel(task.importStatus) }}</span>
                  </td>
                  <td class="px-3 py-2">
                    <span
                      class="rounded-sm px-1.5 py-0.5 text-[8px]"
                      :class="{
                        'bg-[#eaf7f1] text-[#1a7d5b]': task.taggingStatus === 'SUCCEEDED',
                        'bg-[#eef6ff] text-[#2b6992]': task.taggingStatus === 'RUNNING',
                        'bg-[#fff8e8] text-[#96661e]': task.taggingStatus === 'PENDING',
                        'bg-[#fdecec] text-[#b23b3b]': task.taggingStatus === 'FAILED',
                        'bg-[#f1f5f9] text-[#64748b]': task.taggingStatus === 'NOT_STARTED',
                      }"
                    >{{ TAGGING_STATUS_LABELS[task.taggingStatus] }}</span>
                  </td>
                  <td class="px-3 py-2">
                    <!-- Implements: [REQ-05] [AC-40] 超时清理提示 + 重新发起导入入口（STATE-08） -->
                    <template v-if="isTimedOut(task)">
                      <p
                        role="alert"
                        data-test="timeout-row-notice"
                        class="flex items-start gap-1.5 rounded-sm border border-[#f0ddb8] bg-[#fffaf1] px-2 py-1.5 text-[8.5px] leading-4 text-[#846538]"
                      >
                        <iconify-icon class="mt-0.5 shrink-0 text-[11px] text-[#b88534]" icon="solar:danger-triangle-linear"></iconify-icon>
                        <span>超时清理：{{ task.exceptionReason }}</span>
                      </p>
                      <button
                        class="mt-1.5 h-7 rounded border border-[#cfdce7] bg-white px-2.5 text-[8.5px] text-[#3d617b] hover:bg-[#f7fafc]"
                        type="button"
                        data-test="reimport-row-button"
                        @click="onReimport"
                      >
                        重新发起导入
                      </button>
                    </template>
                    <!-- Implements: [REQ-08] [AC-10] 失败显式 + 诊断（STATE-14） -->
                    <template v-else-if="task.exceptionReason !== null">
                      异常原因：{{ task.exceptionReason }}
                    </template>
                  </td>
                  <td class="px-3 py-2">
                    <div class="flex flex-wrap items-center gap-1.5">
                      <button
                        v-if="task.importStatus === 'PENDING' && !isTimedOut(task)"
                        type="button"
                        class="h-7 rounded bg-[#0f5b96] px-2.5 text-[8.5px] font-medium text-white hover:bg-[#0b4a7a]"
                        data-test="open-confirm"
                        @click="openTask(task)"
                      >
                        进入人工确认
                      </button>
                      <button
                        v-if="canOpenResult(task)"
                        type="button"
                        class="h-7 rounded border border-[#cfdce7] bg-white px-2.5 text-[8.5px] text-[#3d617b] hover:bg-[#f7fafc]"
                        data-test="open-result"
                        @click="openTask(task)"
                      >
                        查看状态与结果
                      </button>
                      <!-- Implements: [REQ-08] [AC-45] 失败重试入口：仅重试失败/未完成环节（FLOW-05 幂等重试） -->
                      <button
                        v-if="task.importStatus === 'FAILED'"
                        type="button"
                        class="h-7 rounded border border-[#cfdce7] bg-white px-2.5 text-[8.5px] text-[#3d617b] hover:bg-[#f7fafc]"
                        data-test="retry-row-button"
                        :disabled="retryingId === task.id"
                        @click="onRetry(task)"
                      >
                        重试失败环节
                      </button>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p
            v-if="retryError !== ''"
            role="alert"
            data-test="retry-error"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
            <span>{{ retryError }}</span>
          </p>
          <p
            v-if="reimportNotice !== ''"
            role="status"
            data-test="reimport-notice"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#cfe0ec] bg-[#f4f9fd] px-3 py-2 text-[9px] leading-4 text-[#3f6b8a]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#2d78a6]" icon="solar:refresh-circle-linear"></iconify-icon>
            <span>{{ reimportNotice }}</span>
          </p>
        </article>
      </div>

      <!-- 右侧栏（原型：导入规范 / 最近导入任务 / 字段识别说明；裁决⑤ 目标企业清单入口） -->
      <aside class="col-span-12 space-y-4 xl:col-span-4">
        <article class="rounded-md border border-[#dbe5ef] bg-white p-4">
          <div class="flex items-center gap-2">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <h2 class="text-[13px] font-semibold text-[#17344f]">导入规范</h2>
          </div>
          <div class="mt-3 space-y-2.5">
            <div class="flex items-start gap-2">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded bg-[#eef5fb] text-[8px] font-semibold text-[#316b92]">01</span>
              <div>
                <div class="text-[9.5px] font-medium text-[#37536a]">文件格式与编码</div>
                <p class="mt-0.5 text-[8.5px] leading-4 text-[#7c8e9e]">支持 .xlsx（Excel 2007+）与 .csv（UTF-8 编码）。</p>
              </div>
            </div>
            <div class="flex items-start gap-2">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded bg-[#eef5fb] text-[8px] font-semibold text-[#316b92]">02</span>
              <div>
                <div class="text-[9.5px] font-medium text-[#37536a]">必填字段</div>
                <p class="mt-0.5 text-[8.5px] leading-4 text-[#7c8e9e]">岗位名称、工作城市、行业分类、技能要求、发布日期。</p>
              </div>
            </div>
            <div class="flex items-start gap-2">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded bg-[#eef5fb] text-[8px] font-semibold text-[#316b92]">03</span>
              <div>
                <div class="text-[9.5px] font-medium text-[#37536a]">技能字段建议</div>
                <p class="mt-0.5 text-[8.5px] leading-4 text-[#7c8e9e]">使用逗号或分号分隔技能词，避免长段职位描述。</p>
              </div>
            </div>
            <div class="flex items-start gap-2">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded bg-[#eef5fb] text-[8px] font-semibold text-[#316b92]">04</span>
              <div>
                <div class="text-[9.5px] font-medium text-[#37536a]">数据合规</div>
                <p class="mt-0.5 text-[8.5px] leading-4 text-[#7c8e9e]">请勿上传个人联系方式、简历原文等敏感信息。</p>
              </div>
            </div>
          </div>
          <button
            class="mt-3 flex h-7 w-full items-center justify-center gap-1.5 rounded border border-[#cfdeea] bg-[#f9fbfd] text-[9px] text-[#346684] hover:bg-[#f2f8fc]"
            type="button"
            @click="toast.showToast('字段映射说明文档已打开')"
          >
            <iconify-icon class="text-[12px]" icon="solar:document-text-linear"></iconify-icon>查看字段映射说明
          </button>
        </article>

        <!-- 裁决⑤：目标企业清单入口并入本页（不改目标企业页面本身） -->
        <article class="rounded-md border border-[#dbe5ef] bg-white p-4">
          <div class="flex items-center gap-2">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <h2 class="text-[13px] font-semibold text-[#17344f]">目标企业清单</h2>
          </div>
          <p class="mt-2 text-[9px] leading-4 text-[#7c8e9e]">维护打标目标企业清单，导入数据将按清单口径进行软数智云企业打标。</p>
          <router-link
            class="mt-3 flex h-7 w-full items-center justify-center gap-1.5 rounded bg-[#0f5b96] text-[9px] font-medium text-white hover:bg-[#0b4a7a]"
            to="/enterprises/targets"
            data-test="targets-link"
          >
            <iconify-icon class="text-[12px]" icon="solar:buildings-3-bold-duotone"></iconify-icon>进入目标企业清单
          </router-link>
        </article>

        <article class="rounded-md border border-[#dbe5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <div class="flex items-center gap-2">
              <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
              <h2 class="text-[13px] font-semibold text-[#17344f]">最近导入任务</h2>
            </div>
            <button class="text-[9px] text-[#236a9b] hover:underline" type="button" @click="toast.showToast('导入任务历史已加载')">查看全部</button>
          </div>
          <div class="mt-3 divide-y divide-[#edf2f6]">
            <div v-if="tasks.length === 0" class="py-2.5 text-[9px] text-[#93a1ae]">暂无导入任务</div>
            <div v-for="task in tasks.slice(0, 4)" :key="`recent-${task.id}`" class="flex items-center justify-between gap-2 py-2.5">
              <div class="min-w-0">
                <div class="truncate text-[9.5px] font-medium text-[#37536a]">{{ task.fileName }}</div>
                <div class="mt-0.5 text-[8px] text-[#93a1ae]">{{ task.createdAt }} · {{ task.taskCode }}</div>
              </div>
              <span
                class="shrink-0 rounded-sm px-1.5 py-0.5 text-[8px]"
                :class="{
                  'bg-[#eaf7f1] text-[#1a7d5b]': task.importStatus === 'COMPLETED',
                  'bg-[#eef6ff] text-[#2b6992]': task.importStatus === 'ANALYZING' || task.importStatus === 'PROCESSED',
                  'bg-[#fff8e8] text-[#96661e]': task.importStatus === 'PENDING' || task.importStatus === 'QUEUED',
                  'bg-[#fdecec] text-[#b23b3b]': task.importStatus === 'FAILED',
                }"
              >{{ importTaskStatusLabel(task.importStatus) }}</span>
            </div>
          </div>
        </article>

        <article class="rounded-md border border-[#dbe5ef] bg-white p-4">
          <div class="flex items-center gap-2">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <h2 class="text-[13px] font-semibold text-[#17344f]">字段识别说明</h2>
          </div>
          <div class="mt-3 rounded-sm bg-[#f7fafc] p-3">
            <div class="flex items-center justify-between text-[9px]">
              <span class="text-[#647a8c]">岗位名称识别</span><span class="num font-medium text-[#1c7d5c]">98.4%</span>
            </div>
            <div class="mt-1 h-1 overflow-hidden rounded-full bg-[#e5edf3]"><div class="h-full w-[98%] rounded-full bg-[#2b8d6e]"></div></div>
            <div class="mt-2.5 flex items-center justify-between text-[9px]">
              <span class="text-[#647a8c]">技能实体抽取</span><span class="num font-medium text-[#1c6b97]">93.8%</span>
            </div>
            <div class="mt-1 h-1 overflow-hidden rounded-full bg-[#e5edf3]"><div class="h-full w-[94%] rounded-full bg-[#2d7eab]"></div></div>
            <div class="mt-2.5 flex items-center justify-between text-[9px]">
              <span class="text-[#647a8c]">城市标准化</span><span class="num font-medium text-[#1c6b97]">99.2%</span>
            </div>
            <div class="mt-1 h-1 overflow-hidden rounded-full bg-[#e5edf3]"><div class="h-full w-[99%] rounded-full bg-[#2d7eab]"></div></div>
          </div>
          <p class="mt-2 text-[8px] leading-4 text-[#8b99a7]">识别结果基于行业词典与语义模型，高风险字段会提示人工确认。</p>
        </article>
      </aside>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#dde6ef] pt-3 text-[9px] text-[#8b99a7]">
      <span>产业数据库与人才需求预测系统 · 数据导入与分析</span>
      <span>数据导入后自动触发产业分析引擎 · 最近更新 2026-11-12</span>
    </footer>
  </section>
</template>
