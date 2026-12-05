<!-- Implements: [REQ-04] [REQ-05] [AC-05] [AC-47] 分片上传/断点续传与排队状态（tasks.md T304，来源 spec.md#REQ-04/REQ-05、spec.md#AC-05/AC-47、plan.md#3.1） -->
<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useImportStore } from '../../stores/importStore';
import { getUploadSession, uploadFile } from '../../services/uploadClient';
import { importTaskStatusLabel, listImportTasks } from '../../services/importClient';
import { ApiError } from '../../types/api';
import type { ImportTaskView, ImportUploadSessionView } from '../../types/import';

const importStore = useImportStore();

// —— 文件上传区块（独立 loading/error/empty，plan.md#3.1）——
const selectedFile = ref<File | null>(null);
const uploading = ref(false);
const uploadError = ref('');
const uploadedChunks = ref(0);
const totalChunks = ref(0);
const createdTask = ref<ImportTaskView | null>(null);

// —— 断点续传区块（AC-47）：上传会话（uploadId/已接收分片）留存后，中断可仅补传缺失/失败分片 ——
const uploadSession = ref<ImportUploadSessionView | null>(null);
const interrupted = ref(false);

// —— 排队/解析状态区块（导入任务六态，独立 loading/error/empty）——
const tasksLoading = ref(true);
const tasksError = ref('');
const tasks = ref<ImportTaskView[]>([]);

function toUserMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : `上传失败：${(error as Error).message}`;
}

function onFileChange(event: Event): void {
  const input = event.target as HTMLInputElement;
  selectedFile.value = input.files?.[0] ?? null;
}

// Implements: [REQ-04] [AC-05] [AC-47] 分片上传：进度按分片可见；中断后凭上传会话断点续传，仅补传缺失/失败分片
async function doUpload(uploadId?: string): Promise<void> {
  const file = selectedFile.value;
  if (file === null) return;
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
    const task = await uploadFile(
      { file, fileName: file.name, contentType: file.type },
      {
        uploadId,
        onSession: (session) => {
          uploadSession.value = session;
        },
        onProgress: (progress) => {
          uploadedChunks.value = progress.uploadedChunks;
          totalChunks.value = progress.totalChunks;
        },
      },
    );
    createdTask.value = task;
    interrupted.value = false;
    importStore.setCurrentTaskId(task.id);
  } catch (error) {
    // 失败显式（禁吞错）：中断/超限/解析失败均显式暴露，保留上传会话供断点续传
    uploadError.value = toUserMessage(error);
    interrupted.value = true;
  } finally {
    uploading.value = false;
  }
}

async function refreshTasks(): Promise<void> {
  tasksLoading.value = true;
  tasksError.value = '';
  try {
    const page = await listImportTasks({});
    tasks.value = page.items;
  } catch (error) {
    tasksError.value = toUserMessage(error);
  } finally {
    tasksLoading.value = false;
  }
}

onMounted(() => {
  void refreshTasks();
});
</script>

<template>
  <section>
    <h1>数据导入：上传与排队状态</h1>

    <!-- Implements: [REQ-04] [AC-05] [AC-47] 分片上传交互：文件选择、分片进度、显式错误（spec.md#AC-05/AC-47） -->
    <section data-test="upload-section">
      <h2>新建导入</h2>
      <input type="file" data-test="file-input" accept=".xlsx,.csv" @change="onFileChange" />
      <button type="button" data-test="upload-button" :disabled="uploading || selectedFile === null" @click="doUpload()">
        分片上传并创建导入任务
      </button>
      <p v-if="totalChunks > 0" data-test="upload-progress">分片上传进度：{{ uploadedChunks }}/{{ totalChunks }}</p>
      <p v-if="uploadError !== ''" role="alert" data-test="upload-error">{{ uploadError }}</p>
      <!-- Implements: [REQ-04] [AC-05] 上传成功：生成具有任务编码和可见状态的导入任务 -->
      <p v-if="createdTask !== null" data-test="upload-task">
        导入任务已创建：任务编码 {{ createdTask.taskCode }}，状态 {{ importTaskStatusLabel(createdTask.importStatus) }}
      </p>
    </section>

    <!-- Implements: [REQ-04] [AC-47] 断点续传交互：中断后仅补传缺失/失败分片的反馈（spec.md#AC-47） -->
    <section v-if="uploadSession !== null && interrupted" data-test="resume-section">
      <h2>断点续传</h2>
      <p data-test="resume-progress">
        已上传分片：{{ uploadSession.uploadedChunkIndexes.length }}/{{ uploadSession.totalChunks }}
      </p>
      <p data-test="resume-notice">断点续传：仅补传缺失/失败分片，不重传完整文件与已成功分片</p>
      <button type="button" data-test="resume-button" :disabled="uploading" @click="doUpload(uploadSession.uploadId)">
        断点续传
      </button>
    </section>

    <!-- Implements: [REQ-04] [AC-05] 排队/解析状态：导入任务六态全程可见（spec.md#REQ-04） -->
    <section data-test="tasks-section">
      <h2>导入任务状态</h2>
      <button type="button" data-test="refresh-tasks" @click="refreshTasks">刷新</button>
      <p v-if="tasksLoading">加载中</p>
      <p v-if="tasksError !== ''" role="alert" data-test="tasks-error">{{ tasksError }}</p>
      <p v-if="!tasksLoading && tasksError === '' && tasks.length === 0" data-test="tasks-empty">暂无导入任务</p>
      <table v-if="tasks.length > 0">
        <tbody>
          <tr v-for="task in tasks" :key="task.id" data-test="task-row">
            <td>{{ task.taskCode }}</td>
            <td>{{ task.fileName }}</td>
            <td>{{ importTaskStatusLabel(task.importStatus) }}</td>
            <td v-if="task.exceptionReason">异常原因：{{ task.exceptionReason }}</td>
          </tr>
        </tbody>
      </table>
    </section>
  </section>
</template>
