<!-- Implements: [REQ-05] [REQ-07] [AC-40] 导入任务详情容器（prototype-plan.md §4.1 NAV-03/NAV-05：按任务状态路由到确认或结果视图）
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） import.html <main> 内容区复刻——页头、任务头、5 步步骤条（ImportWizardStepper）；
     原型脚本函数映射：updateStepper→步骤条高亮（随任务状态与确认子步骤联动）、showStep 上一步/下一步→确认向导切换面板。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useImportStore } from '../stores/importStore';
import { ApiError } from '../types/api';
import type { ImportTaskStatus } from '../types/import';
import ImportConfirmView from './imports/ImportConfirmView.vue';
import ImportResultView from './imports/ImportResultView.vue';
import ImportWizardStepper from './imports/ImportWizardStepper.vue';

/** 原型 updateStepper 阶段文案（import.html taskStatus captions） */
const STEP_CAPTIONS: Record<number, string> = {
  1: '当前阶段：上传文件 · 等待选择数据文件',
  2: '当前阶段：字段映射 · 确认来源字段与系统字段的对应关系',
  3: '当前阶段：数据校验 · 质量检查已完成',
  4: '当前阶段：自动分析 · 分析结果已生成',
  5: '当前阶段：已完成 · 数据已写入产业数据库',
};

const importStore = useImportStore();
const route = useRoute();
const router = useRouter();

const loading = ref(true);
const loadError = ref('');
const timedOut = ref(false);
const needsConfirmation = ref(false);
const taskBrief = ref<{ taskCode: string; fileName: string; importStatus: ImportTaskStatus } | null>(null);
/** 确认向导子步骤联动（原型步骤切换：上一步/下一步联动步骤条高亮） */
const confirmWizardStep = ref(0);

/** 原型步骤条当前步：确认向导子步骤优先，否则按任务状态映射（待处理→字段映射，完成→完成步） */
const stepperStep = computed(() => {
  if (confirmWizardStep.value !== 0) return confirmWizardStep.value;
  if (needsConfirmation.value) return 2;
  return taskBrief.value?.importStatus === 'COMPLETED' ? 5 : 4;
});

/** 按任务状态路由：待处理 → 人工确认（SCR-05）；已处理/分析中/已完成/失败 → 状态与结果（SCR-06） */
async function resolveView(): Promise<void> {
  loading.value = true;
  loadError.value = '';
  timedOut.value = false;
  try {
    const task = await importStore.loadTask();
    // PENDING=待确认映射，QUEUED=已上传待分析（也需先完成字段映射）
    needsConfirmation.value = task.importStatus === 'PENDING' || task.importStatus === 'QUEUED';
    taskBrief.value = { taskCode: task.taskCode, fileName: task.fileName, importStatus: task.importStatus };
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) {
      // STATE-08 / AC-40：任务已被超时清理（任务/临时文件/暂存记录已删除）
      timedOut.value = true;
    } else {
      loadError.value = `${error instanceof ApiError ? error.message : `加载失败：${(error as Error).message}`}（恢复方式：返回导入任务列表后重试）`;
    }
  } finally {
    loading.value = false;
  }
}

function onReimport(): void {
  importStore.clearCurrentTaskId();
  void router.push('/imports');
}

/** 确认向导切换面板时联动步骤条高亮（原型 showStep/updateStepper） */
function onWizardStep(step: number): void {
  confirmWizardStep.value = step;
}

onMounted(() => {
  // 直接访问 /imports/:id 时以路由参数补全导入任务上下文（与列表进入路径一致，INV-10 以真实接口数据为准）
  if (importStore.currentTaskId === null) {
    const id = route.params.id;
    if (typeof id === 'string' && id !== '') importStore.setCurrentTaskId(id);
  }
  void resolveView();
});
</script>

<template>
  <section class="detail-view" data-test="import-detail-view">
    <!-- 页头区（原型 import.html 页头） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#9daab7]">
          <span class="rounded-sm bg-[#172a3d] px-2 py-1 font-medium text-[#a1c2db]">数据运营</span>
          <span>文件接入 → 字段映射 → 自动分析 → 进入看板</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#c1d3e7]">数据导入与分析</h1>
        <p class="mt-1.5 text-[12px] text-[#9eaab5]">
          上传招聘或产业数据文件，系统自动识别字段并完成岗位标准化、技能抽取、热度计算与趋势分析。
        </p>
      </div>
    </section>

    <!-- 向导主卡（任务头 + 5 步步骤条 + 步骤面板） -->
    <article class="mt-4 overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)]">
      <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#243749] px-4 py-3">
        <div class="flex items-center gap-2.5">
          <div class="grid h-8 w-8 place-items-center rounded bg-[#172c3d]">
            <iconify-icon class="text-[18px] text-[#9dc0da]" icon="solar:cloud-upload-bold-duotone"></iconify-icon>
          </div>
          <div>
            <div class="flex items-center gap-2">
              <h2 class="text-[13px] font-semibold text-[#bbd1e5]">招聘数据导入任务</h2>
              <span class="rounded-sm bg-[#172b3d] px-1.5 py-0.5 text-[8px] text-[#9dbbcf]">
                {{ taskBrief !== null ? taskBrief.taskCode : '加载中' }}
              </span>
            </div>
            <p class="mt-0.5 text-[9px] text-[#8f9ca8]">{{ STEP_CAPTIONS[stepperStep] }}</p>
          </div>
        </div>
      </div>

      <!-- 步骤条（原型 5 步，随任务状态与确认子步骤联动高亮） -->
      <ImportWizardStepper :current="stepperStep" />

      <div class="p-5">
        <p v-if="loading" data-test="detail-loading" class="text-[10px] text-[#94a2ae]">加载中</p>
        <!-- 失败显式（禁吞错）：加载失败说明原因与恢复方式，不掩盖、不降级渲染 -->
        <p
          v-else-if="loadError !== ''"
          role="alert"
          data-test="detail-error"
          class="flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
        >
          <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
          <span>{{ loadError }}</span>
        </p>
        <!-- Implements: [REQ-05] [AC-40] 待处理超时删除提示重新发起导入（STATE-08） -->
        <template v-else-if="timedOut">
          <p
            role="alert"
            data-test="detail-timeout-notice"
            class="flex items-start gap-2 rounded-sm border border-[#493d24] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:danger-triangle-linear"></iconify-icon>
            <span>
              待处理超时：任务进入待处理后 2 小时仍未人工确认，任务、对应临时文件及未发布暂存记录已被删除。请重新发起导入。
            </span>
          </p>
          <button
            class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
            type="button"
            data-test="detail-reimport-button"
            @click="onReimport"
          >
            重新发起导入
          </button>
        </template>
        <ImportConfirmView v-else-if="needsConfirmation" @wizard-step="onWizardStep" />
        <ImportResultView v-else />
      </div>
    </article>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#243749] pt-3 text-[9px] text-[#8f9ba7]">
      <span>产业数据库与人才需求预测系统 · 数据导入与分析</span>
      <span>数据导入后自动触发产业分析引擎 · 最近更新 2026-11-12</span>
    </footer>
  </section>
</template>
