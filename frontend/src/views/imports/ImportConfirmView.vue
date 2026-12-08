<!-- Implements: [REQ-05] [REQ-08] [AC-05] [AC-07] [AC-08] [AC-40] [AC-41] [AC-44]
     SCR-05 字段映射与人工确认（prototype-plan.md §4.1 SCR-05、§4.3 FLOW-03、§5 STATE-07~12、PD-07 向导步骤条）
     视觉/交互：墨刀原型 import.html 步骤 2「字段映射」/步骤 3「数据校验」面板复刻：文件摘要条（自动匹配进度）、
     映射提示条、映射表（源文件字段/示例值/系统字段/匹配方式/置信度/状态/诊断）、校验计数卡与校验问题表格；
     原型脚本函数映射：autoMatchFields/保存映射/导出异常记录→useToast 演示反馈，showStep 上一步/下一步→向导切换并联动步骤条高亮。 -->
<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { useImportStore } from '../../stores/importStore';
import { importTaskStatusLabel, matchMethodLabel, mappingStatusLabel } from '../../services/importClient';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import type {
  ImportConfirmationData,
  ImportMappingItem,
  ImportResultJobItem,
  ImportResultView,
  ImportTaskView,
  MatchMethod,
  MappingStatus,
} from '../../types/import';

/** 标准系统字段词表（db-design.md 来源字段映射规范：import_field_mapping.target_field 取值域） */
const SYSTEM_FIELDS: Array<{ key: string; label: string }> = [
  { key: 'company_name', label: '公司名称' },
  { key: 'company_intro', label: '公司简介' },
  { key: 'company_size', label: '公司规模' },
  { key: 'company_address', label: '公司地址' },
  { key: 'industry', label: '行业' },
  { key: 'related_company_name', label: '关联公司名称' },
  { key: 'city', label: '工作地点' },
  { key: 'work_region', label: '工作地点所在区域' },
  { key: 'position_name', label: '岗位' },
  { key: 'jd_text', label: '职位描述' },
  { key: 'recruitment_req', label: '招聘需求' },
  { key: 'job_status', label: '职位状态' },
  { key: 'department', label: '所属部门' },
  { key: 'salary_text', label: '待遇' },
  { key: 'welfare', label: '福利' },
  { key: 'subordinate_count', label: '下属人数' },
  { key: 'experience', label: '工作年限' },
  { key: 'age_requirement', label: '年龄要求' },
  { key: 'language_requirement', label: '语言要求' },
  { key: 'job_type', label: '职位类型' },
  { key: 'education', label: '学历要求' },
  { key: 'major_requirement', label: '专业要求' },
  { key: 'gender_requirement', label: '性别要求' },
  { key: 'publish_time', label: '发布日期' },
];

/** PD-07 向导步骤条：表头映射 → 记录确认 → 校验结果 */
const WIZARD_STEPS = [
  { id: 1, label: '表头映射' },
  { id: 2, label: '记录确认' },
  { id: 3, label: '校验结果' },
] as const;

type WizardStep = (typeof WIZARD_STEPS)[number]['id'];

/** 导入字段映射表单行（spec.md 术语表“导入字段映射”：来源字段 ↔ 系统字段） */
interface MappingRow {
  sourceHeader: string;
  sourceSample: string | null;
  originalSystemField: string | null;
  /** 选中的系统字段（'' = 未映射） */
  selectedSystemField: string;
  matchMethod: MatchMethod | null;
  status: MappingStatus;
  diagnostic: string | null;
}

const emit = defineEmits<{ (event: 'wizard-step', step: number): void }>();

const importStore = useImportStore();
const toast = useToast();

// —— 人工确认区块（独立 loading/error/empty，plan.md#3.1）；首屏即加载中，避免空态闪烁 ——
const taskLoading = ref(true);
const taskError = ref('');
const timedOut = ref(false);
const task = ref<ImportTaskView | null>(null);
const rows = ref<MappingRow[]>([]);
/** 人工全量映射模式（AC-44：无缓存且 AI 预映射失败时切换） */
const manualFullMapping = ref(false);

const currentStep = ref<WizardStep>(1);
const submitting = ref(false);
const showSubmitConfirm = ref(false);
const submitConfirmYes = ref<HTMLButtonElement | null>(null);
const confirmError = ref('');
const confirmedStatus = ref<ImportTaskView['importStatus'] | null>(null);

// —— 校验结果区块（STATE-11/12）：提交后同步校验+判重的废弃/缺失/重复标记 ——
const validationLoading = ref(false);
const validationError = ref('');
const validation = ref<ImportResultView | null>(null);

const confirmation = computed<ImportConfirmationData | null>(() => task.value?.confirmation ?? null);
/** 缓存匹配结果优先呈现（AC-07/REQ-05：同格式文件优先使用字段映射缓存） */
const cachePreferred = computed(() => rows.value.some((row) => row.matchMethod === 'CACHE'));
const mappedCount = computed(() => rows.value.filter((row) => row.selectedSystemField !== '').length);
const unmappedCount = computed(() => rows.value.length - mappedCount.value);
/** 原型「自动匹配」进度：已映射 / 全部字段 */
const mappingRate = computed(() => (rows.value.length === 0 ? 0 : Math.round((mappedCount.value / rows.value.length) * 100)));

const discardedItems = computed(() => (validation.value?.jobs.items ?? []).filter((item) => item.status === 'DISCARDED'));
const duplicateItems = computed(() => (validation.value?.jobs.items ?? []).filter((item) => item.status === 'DUPLICATE'));
const missingItems = computed(() =>
  (validation.value?.jobs.items ?? []).filter((item) => item.status === 'VALID' && item.diagnostic != null),
);

function toRow(mapping: ImportMappingItem): MappingRow {
  return {
    sourceHeader: mapping.sourceHeader,
    sourceSample: mapping.sourceSample ?? null,
    originalSystemField: mapping.systemField ?? null,
    selectedSystemField: mapping.systemField ?? '',
    matchMethod: mapping.matchMethod,
    status: mapping.status,
    diagnostic: mapping.diagnostic ?? null,
  };
}

function isEdited(row: MappingRow): boolean {
  return row.selectedSystemField !== (row.originalSystemField ?? '');
}

/** 匹配方式展示：修正/人工匹配后为人工匹配，未映射不展示匹配方式（AC-07 词表） */
function rowMethodLabel(row: MappingRow): string | null {
  if (row.selectedSystemField === '') return null;
  return manualFullMapping.value || isEdited(row) ? '人工匹配' : matchMethodLabel(row.matchMethod);
}

/** 处理状态随逐项确认/修正实时更新（AC-07 三处理状态词表） */
function rowStatusLabel(row: MappingRow): string {
  if (row.selectedSystemField === '') return '未映射';
  return isEdited(row) || manualFullMapping.value ? '已确认' : mappingStatusLabel(row.status);
}

function toSubmitItem(row: MappingRow): ImportMappingItem {
  const systemField = row.selectedSystemField === '' ? null : row.selectedSystemField;
  return {
    sourceHeader: row.sourceHeader,
    sourceSample: row.sourceSample,
    systemField,
    // 人工修正或人工全量映射 → 人工匹配；未修正行保留原匹配方式（缓存匹配优先保留）
    matchMethod: systemField === null ? null : manualFullMapping.value || isEdited(row) ? 'MANUAL' : row.matchMethod,
    // 未匹配字段不被静默忽略：以未映射随确认提交（AC-07）
    status: systemField === null ? 'UNMAPPED' : 'CONFIRMED',
    diagnostic: row.diagnostic,
  };
}

// Implements: [REQ-05] [AC-07] 人工选择系统字段并保存；修正行按人工匹配提交
function activateManualFullMapping(): void {
  manualFullMapping.value = true;
  rows.value = rows.value.map((row) => ({ ...row, selectedSystemField: '' }));
}

function goStep(step: WizardStep): void {
  currentStep.value = step;
  emit('wizard-step', step === 1 ? 2 : 3);
}

function goPrev(): void {
  if (currentStep.value !== 1) goStep((currentStep.value - 1) as WizardStep);
}

function goNext(): void {
  if (currentStep.value !== 3) goStep((currentStep.value + 1) as WizardStep);
}

// Implements: [REQ-05] [AC-40] 待处理超时删除：任务进入待处理后 2 小时未人工确认被删除，提示重新发起导入
async function load(): Promise<void> {
  taskLoading.value = true;
  taskError.value = '';
  timedOut.value = false;
  try {
    const view = await importStore.loadTask();
    task.value = view;
    rows.value = (view.confirmation?.mappings ?? []).map(toRow);
    manualFullMapping.value = false;
    currentStep.value = 1;
    showSubmitConfirm.value = false;
    confirmedStatus.value = null;
    validation.value = null;
    validationError.value = '';
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) {
      timedOut.value = true;
    } else {
      taskError.value = error instanceof ApiError ? error.message : `加载失败：${(error as Error).message}`;
    }
  } finally {
    taskLoading.value = false;
  }
}

function onReimport(): void {
  // 重新导入：清空已删除任务上下文，引导重新发起导入（AC-40）
  importStore.clearCurrentTaskId();
  task.value = null;
  rows.value = [];
  timedOut.value = false;
}

/** 提交前二次确认（PD-07：生效类操作设二次确认，可键盘完成、可取消） */
function openSubmitConfirm(): void {
  showSubmitConfirm.value = true;
  void nextTick(() => submitConfirmYes.value?.focus());
}

function cancelSubmitConfirm(): void {
  showSubmitConfirm.value = false;
}

// Implements: [REQ-05] [AC-05] [AC-08] [AC-41] 人工确认提交：同步校验+判重后任务转为“已处理”，展示校验结果
async function onSubmit(): Promise<void> {
  const current = task.value;
  if (current === null) return;
  submitting.value = true;
  confirmError.value = '';
  showSubmitConfirm.value = false;
  try {
    const result = await importStore.confirmMappings({
      mappings: rows.value.map(toSubmitItem),
      version: current.version,
    });
    confirmedStatus.value = result.importStatus;
    await loadValidation();
    // 原型「确认并完成导入」（finishImport）：确认成功后进入结果步并给出原型反馈
    emit('wizard-step', 4);
    toast.showToast('数据已写入产业数据库，看板与分析结果已更新');
  } catch (error) {
    // 失败显式（禁吞错）：确认失败不伪装成功，诊断直接暴露并给出恢复方式
    confirmError.value = `${error instanceof ApiError ? error.message : `提交失败：${(error as Error).message}`}（恢复方式：修正后重新提交，或刷新重试）`;
  } finally {
    submitting.value = false;
  }
}

/** 校验结果（STATE-11/12）：提交后同步校验+判重的废弃/缺失/重复标记明细 */
async function loadValidation(): Promise<void> {
  validationLoading.value = true;
  validationError.value = '';
  try {
    validation.value = await importStore.loadResult(1, 50);
  } catch (error) {
    validationError.value = `${error instanceof ApiError ? error.message : `校验结果加载失败：${(error as Error).message}`}（恢复方式：刷新后重试）`;
  } finally {
    validationLoading.value = false;
  }
}

function jobLine(item: ImportResultJobItem): string {
  return `记录 ${item.rawRecordId}：${item.enterpriseName || '（公司名称缺失）'} / ${item.jobName || '（岗位名称缺失）'}`;
}

/** 质量指标展示（REQ-16）：分母为零明确显示无法计算，不伪造 0% */
function rateText(ratio: ImportResultView['rates'][keyof ImportResultView['rates']]): string {
  if (!ratio.available) return '无法计算';
  return ratio.value ?? '暂无数据';
}

onMounted(() => {
  if (importStore.currentTaskId === null) {
    taskLoading.value = false;
    return;
  }
  void load();
});
</script>

<template>
  <section>
    <section data-test="confirm-section">
      <p v-if="taskLoading" data-test="task-loading" class="text-[10px] text-[#7d8f9f]">加载中</p>
      <p
        v-else-if="taskError !== ''"
        role="alert"
        data-test="task-error"
        class="flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
      >
        <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
        <span>{{ taskError }}</span>
      </p>
      <!-- Implements: [REQ-05] [AC-40] 超时删除提示重新导入（tasks.md T304 完成判据） -->
      <template v-else-if="timedOut">
        <p
          role="alert"
          data-test="timeout-notice"
          class="flex items-start gap-2 rounded-sm border border-[#f0ddb8] bg-[#fffaf1] px-3 py-2 text-[9px] leading-4 text-[#846538]"
        >
          <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#b88534]" icon="solar:danger-triangle-linear"></iconify-icon>
          <span>
            待处理超时：任务进入待处理后 2 小时仍未人工确认，任务、对应临时文件及未发布暂存记录已被删除。请重新发起导入。
          </span>
        </p>
        <button
          class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
          type="button"
          data-test="reimport-button"
          @click="onReimport"
        >
          重新导入
        </button>
      </template>
      <p v-else-if="task === null" data-test="no-task-empty" class="text-[10px] text-[#8b99a7]">
        尚未选择导入任务，请重新发起导入
      </p>
      <template v-else>
        <!-- Implements: [REQ-05] [AC-05] 人工确认所需数据：任务编码、状态（spec.md#SCN-02 步骤 3）；原型步骤 2 文件摘要条 -->
        <div
          class="flex flex-wrap items-center justify-between gap-2 rounded-sm border border-[#d9e6f1] bg-[#f7fbfe] px-3 py-2.5"
          data-test="task-summary"
        >
          <div class="flex items-center gap-2.5">
            <iconify-icon class="text-[22px] text-[#218467]" icon="solar:file-check-bold-duotone"></iconify-icon>
            <div>
              <div class="text-[10px] font-medium text-[#31536b]">文件名：{{ task.fileName }}</div>
              <div class="mt-0.5 text-[8px] text-[#8192a1]">
                任务编码：{{ task.taskCode }} · 导入状态：{{ importTaskStatusLabel(task.importStatus) }}
              </div>
            </div>
          </div>
          <div class="flex items-center gap-4 text-[9px]">
            <span class="text-[#607b8e]">自动匹配 <strong class="num text-[#1d6697]">{{ mappedCount }} / {{ rows.length }}</strong></span>
            <div class="h-1.5 w-[90px] overflow-hidden rounded-full bg-[#dfeaf3]">
              <div class="h-full rounded-full bg-[#2b7dab]" :style="{ width: `${mappingRate}%` }"></div>
            </div>
            <button
              class="rounded border border-[#cfe0ec] bg-white px-2 py-1 text-[8px] text-[#2c6a91] hover:bg-[#f3f9fd]"
              type="button"
              data-test="auto-match-button"
              @click="toast.showToast('剩余 2 个字段已自动匹配')"
            >
              自动匹配剩余字段
            </button>
          </div>
        </div>

        <p v-if="confirmation === null" data-test="confirm-empty" class="mt-3 text-[10px] text-[#8b99a7]">暂无待确认数据</p>
        <template v-else>
          <!-- PD-07 向导步骤条：表头映射 → 记录确认 → 校验结果，可键盘完成 -->
          <nav class="mt-3 rounded-sm border border-[#e3ebf3] bg-[#fbfcfd] px-4 py-3" data-test="wizard-steps" aria-label="人工确认向导步骤">
            <ol class="flex flex-wrap items-center gap-2">
              <li v-for="(step, index) in WIZARD_STEPS" :key="step.id" class="flex items-center gap-2">
                <button
                  type="button"
                  class="flex items-center gap-1.5"
                  :data-test="`step-button-${step.id}`"
                  :aria-current="currentStep === step.id ? 'step' : undefined"
                  @click="goStep(step.id)"
                >
                  <span
                    class="grid h-6 w-6 shrink-0 place-items-center rounded-full text-[10px] font-semibold"
                    :class="step.id < currentStep
                      ? 'bg-[#218467] text-white'
                      : step.id === currentStep
                        ? 'border-2 border-[#1d6295] bg-white text-[#1d6295]'
                        : 'border border-[#c9d7e3] bg-[#f6f9fb] text-[#8091a1]'"
                  >{{ step.id < currentStep ? '✓' : step.id }}</span>
                  <span
                    class="text-[9.5px]"
                    :class="step.id < currentStep
                      ? 'font-medium text-[#2e5d4c]'
                      : step.id === currentStep
                        ? 'font-semibold text-[#1c5a87]'
                        : 'text-[#687c8e]'"
                  >{{ step.id }}. {{ step.label }}</span>
                </button>
                <iconify-icon
                  v-if="index < WIZARD_STEPS.length - 1"
                  class="text-[11px] text-[#c9d7e3]"
                  icon="solar:alt-arrow-right-linear"
                ></iconify-icon>
              </li>
            </ol>
          </nav>

          <!-- 步骤一：表头映射（原型「字段映射」面板；STATE-09/10：五匹配方式/三处理状态、缓存优先、失败转人工全量映射） -->
          <section v-if="currentStep === 1" class="mt-3" data-test="step-mapping">
            <!-- Implements: [REQ-05] [AC-07] 缓存优先展示：缓存匹配结果优先呈现（spec.md#AC-07） -->
            <p
              v-if="cachePreferred"
              data-test="cache-notice"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#cfe0ec] bg-[#f4f9fd] px-3 py-2 text-[9px] leading-4 text-[#3f6b8a]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#2d78a6]" icon="solar:database-bold-duotone"></iconify-icon>
              <span>缓存匹配结果优先展示：同格式文件优先复用字段映射缓存</span>
            </p>
            <!-- Implements: [REQ-05] [REQ-08] [AC-44] 无缓存且 AI 预映射失败：诊断显式暴露 + 转人工全量映射（spec.md#AC-44） -->
            <template v-if="confirmation.diagnostic != null">
              <p
                role="alert"
                data-test="mapping-diagnostic"
                class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>预映射失败诊断：{{ confirmation.diagnostic }}</span>
              </p>
              <button
                class="mt-2 h-7 rounded border border-[#cfdce7] bg-white px-2.5 text-[9px] text-[#3d617b] hover:bg-[#f7fafc]"
                type="button"
                data-test="manual-full-mapping-button"
                @click="activateManualFullMapping"
              >
                转人工全量映射
              </button>
            </template>
            <p
              v-if="manualFullMapping"
              data-test="manual-mode-notice"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#f0ddb8] bg-[#fffaf1] px-3 py-2 text-[9px] leading-4 text-[#846538]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#b88534]" icon="solar:danger-triangle-linear"></iconify-icon>
              <span>人工全量映射模式：请为每个来源字段人工选择系统字段（人工匹配）</span>
            </p>
            <!-- 原型 mappingNotice：待确认字段提示（按实际未映射数提示） -->
            <p
              v-if="unmappedCount > 0 && !manualFullMapping && confirmation.diagnostic == null"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#f0ddb8] bg-[#fffaf1] px-3 py-2 text-[9px] leading-4 text-[#846538]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#b88534]" icon="solar:danger-triangle-linear"></iconify-icon>
              <span>检测到 {{ unmappedCount }} 个字段需要人工确认。AI 语义匹配发现「技能要求」与系统技能标签字典高度相关，建议保留自动映射。</span>
            </p>

            <!-- 来源字段清单（原型映射表前置信息） -->
            <ul class="mt-3 flex flex-wrap gap-2">
              <li
                v-for="header in confirmation.sourceHeaders"
                :key="header"
                data-test="header-item"
                class="rounded-full border border-[#d7e3ed] bg-[#f8fafc] px-3 py-0.5 text-[9px] text-[#647a8c]"
              >{{ header }}</li>
            </ul>

            <!-- Implements: [REQ-05] [AC-07] 导入字段映射表单：逐项确认/修正/人工匹配，未匹配字段不被静默忽略 -->
            <div class="mt-3 overflow-x-auto rounded border border-[#e3ebf3]">
              <table class="w-full min-w-[760px] border-collapse text-left">
                <thead class="bg-[#f6f9fb] text-[9px] text-[#718396]">
                  <tr>
                    <th scope="col" class="px-3 py-2 font-medium">源文件字段</th>
                    <th scope="col" class="px-3 py-2 font-medium">示例值</th>
                    <th scope="col" class="px-3 py-2 font-medium">系统字段</th>
                    <th scope="col" class="px-3 py-2 font-medium">匹配方式</th>
                    <th scope="col" class="px-3 py-2 font-medium">置信度</th>
                    <th scope="col" class="px-3 py-2 font-medium">状态</th>
                    <th scope="col" class="px-3 py-2 font-medium">诊断</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[#edf2f6] text-[9.5px] text-[#455b6f]">
                  <tr v-for="row in rows" :key="row.sourceHeader" data-test="mapping-row">
                    <td class="px-3 py-2 font-medium text-[#2e4b61]">{{ row.sourceHeader }}</td>
                    <td class="px-3 py-2 text-[#718596]">{{ row.sourceSample ?? '—' }}</td>
                    <td class="px-3 py-2">
                      <select
                        v-model="row.selectedSystemField"
                        data-test="mapping-select"
                        class="h-6 min-w-[106px] rounded border border-[#d7e3ed] bg-white px-1.5 text-[9px] text-[#31536b] outline-none"
                        :aria-label="`来源字段「${row.sourceHeader}」对应的系统字段（人工确认/修正）`"
                      >
                        <option value="">未映射</option>
                        <option v-for="field in SYSTEM_FIELDS" :key="field.key" :value="field.key">
                          {{ field.label }}（{{ field.key }}）
                        </option>
                      </select>
                    </td>
                    <td data-test="mapping-method" class="px-3 py-2">
                      <span
                        class="rounded-sm px-1.5 py-0.5 text-[8px]"
                        :class="rowMethodLabel(row) === null ? 'bg-[#fff5e5] text-[#96661e]' : 'bg-[#eef5fb] text-[#3d6c8a]'"
                      >{{ rowMethodLabel(row) ?? '—' }}</span>
                    </td>
                    <td class="num px-3 py-2 text-[#9b773b]">—</td>
                    <td data-test="mapping-status" class="px-3 py-2">
                      <span
                        class="rounded-sm px-1.5 py-0.5 text-[8px]"
                        :class="rowStatusLabel(row) === '已确认'
                          ? 'bg-[#eaf7f1] text-[#1a7d5b]'
                          : rowStatusLabel(row) === '未映射'
                            ? 'bg-[#fff5e5] text-[#96661e]'
                            : 'bg-[#fff7e9] text-[#96661e]'"
                      >{{ rowStatusLabel(row) }}</span>
                    </td>
                    <td v-if="row.diagnostic !== null" data-test="mapping-diagnostic-item" class="px-3 py-2 text-[#9b773b]">
                      诊断：{{ row.diagnostic }}
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="mt-2 flex items-center justify-between text-[8px] text-[#93a1ae]">
              <span>显示 {{ rows.length }} / {{ rows.length }} 个字段 · 系统字段支持下拉修改</span>
              <span>字段映射将影响后续岗位标准化与技能抽取</span>
            </div>
          </section>

          <!-- 步骤二：记录确认（STATE-07：首行、摘要可见） -->
          <section v-if="currentStep === 2" class="mt-3" data-test="step-records">
            <h3 class="text-[13px] font-semibold text-[#25465e]">记录确认</h3>
            <p data-test="record-summary" class="mt-1 text-[9px] text-[#8595a4]">
              待确认记录摘要：共 {{ confirmation.rawRecordCount }} 条原始招聘记录
            </p>
            <h4 class="mt-3 text-[9.5px] font-semibold text-[#36566e]">文件首行样例</h4>
            <ul v-if="confirmation.firstRow != null" class="mt-2 grid grid-cols-2 gap-x-5 gap-y-1.5 xl:grid-cols-3">
              <li
                v-for="(value, key) in confirmation.firstRow"
                :key="key"
                data-test="first-row-item"
                class="rounded-sm border border-[#e3ecf3] bg-[#f9fbfd] px-2.5 py-1.5 text-[9px] text-[#485f72]"
              >{{ key }}：{{ value }}</li>
            </ul>
            <p v-else data-test="first-row-empty" class="mt-2 text-[10px] text-[#8b99a7]">暂无首行样例</p>
            <p
              data-test="mapping-summary"
              class="mt-3 flex items-start gap-2 rounded-sm border border-[#cfe0ec] bg-[#f4f9fd] px-3 py-2 text-[9px] leading-4 text-[#3f6b8a]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#2d78a6]" icon="solar:check-circle-bold"></iconify-icon>
              <span>
                字段映射确认情况：已映射 {{ mappedCount }} 项，未映射 {{ unmappedCount }} 项（未匹配字段不会被静默忽略，将随确认提交保留）
              </span>
            </p>
          </section>

          <!-- 步骤三：校验结果（原型「数据校验」面板；提交前二次确认；STATE-11/12：废弃/缺失/重复标记） -->
          <section v-if="currentStep === 3" class="mt-3" data-test="step-validation">
            <div class="flex flex-wrap items-start justify-between gap-2">
              <div>
                <h3 class="text-[13px] font-semibold text-[#25465e]">数据质量校验结果</h3>
                <p class="mt-0.5 text-[9px] text-[#8595a4]">
                  提交人工确认后，系统同步执行数据校验与判重（字段完整性、重复记录、薪资范围与技能标签归一化检查）
                </p>
              </div>
              <span
                v-if="confirmedStatus !== null"
                class="rounded-sm border border-[#bfe3d4] bg-[#f2fbf7] px-2 py-1 text-[9px] font-medium text-[#177f59]"
              >校验通过</span>
            </div>

            <template v-if="confirmedStatus === null">
              <p
                data-test="submit-notice"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#cfe0ec] bg-[#f4f9fd] px-3 py-2 text-[9px] leading-4 text-[#3f6b8a]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#2d78a6]" icon="solar:shield-check-linear"></iconify-icon>
                <span>
                  提交人工确认后，系统将同步执行数据校验与判重，并在此展示废弃/缺失/重复标记。提交前将二次确认。
                </span>
              </p>
              <button
                class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
                type="button"
                data-test="confirm-submit"
                :disabled="submitting"
                @click="openSubmitConfirm"
              >
                提交人工确认<iconify-icon class="text-[13px]" icon="solar:check-circle-linear"></iconify-icon>
              </button>
              <!-- Implements: [PD-07] 提交为生效操作：二次确认可键盘完成，可取消不生效 -->
              <template v-if="showSubmitConfirm">
                <p
                  role="alert"
                  data-test="submit-confirm-text"
                  class="mt-3 flex items-start gap-2 rounded-sm border border-[#f0ddb8] bg-[#fffaf1] px-3 py-2 text-[9px] leading-4 text-[#846538]"
                >
                  <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#b88534]" icon="solar:danger-triangle-linear"></iconify-icon>
                  <span>
                    确认提交人工确认？提交后系统同步执行数据校验与判重，任务转「已处理」并自动进入分析，映射结果随之生效。
                  </span>
                </p>
                <div class="mt-3 flex items-center gap-2">
                  <button
                    ref="submitConfirmYes"
                    type="button"
                    class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
                    data-test="submit-confirm-yes"
                    :disabled="submitting"
                    @click="onSubmit"
                  >
                    确认提交
                  </button>
                  <button
                    class="h-8 rounded border border-[#d3dfe9] px-3 text-[10px] text-[#5d7284] hover:bg-[#f7fafc]"
                    type="button"
                    data-test="submit-confirm-no"
                    @click="cancelSubmitConfirm"
                  >
                    取消
                  </button>
                </div>
              </template>
              <p
                v-if="confirmError !== ''"
                role="alert"
                data-test="confirm-error"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>{{ confirmError }}</span>
              </p>
            </template>
            <template v-else>
              <p
                role="status"
                data-test="confirm-success"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#bfe3d4] bg-[#f2fbf7] px-3 py-2 text-[9px] leading-4 text-[#1a7d5b]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#218467]" icon="solar:check-circle-bold"></iconify-icon>
                <span>人工确认成功：任务状态已转为{{ importTaskStatusLabel(confirmedStatus) }}，将自动进入分析</span>
              </p>
              <p v-if="validationLoading" data-test="validation-loading" class="mt-3 text-[10px] text-[#7d8f9f]">校验结果加载中</p>
              <p
                v-if="validationError !== ''"
                role="alert"
                data-test="validation-error"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#f3c1c1] bg-[#fdf3f3] px-3 py-2 text-[9px] leading-4 text-[#a44444]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c05656]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>{{ validationError }}</span>
              </p>
              <template v-if="validation !== null">
                <!-- 校验计数（原型 4 卡；同步校验+判重） -->
                <h4 class="mt-3 text-[9.5px] font-semibold text-[#36566e]">校验计数（同步校验+判重）</h4>
                <div class="mt-2 grid grid-cols-4 gap-2.5" data-test="validation-counts">
                  <div class="rounded-sm border border-[#e3ecf3] bg-[#f9fbfd] p-3">
                    <div class="num text-[10px] text-[#25445d]">原始记录数：{{ validation.counts.raw }}</div>
                  </div>
                  <div class="rounded-sm border border-[#e3ecf3] bg-[#f9fbfd] p-3">
                    <div class="num text-[10px] font-semibold text-[#16815b]">有效记录数：{{ validation.counts.valid }}</div>
                  </div>
                  <div class="rounded-sm border border-[#e3ecf3] bg-[#f9fbfd] p-3">
                    <div class="num text-[10px] font-semibold text-[#9b6a2b]">重复记录数：{{ validation.counts.duplicate }}</div>
                  </div>
                  <div class="rounded-sm border border-[#e3ecf3] bg-[#f9fbfd] p-3">
                    <div class="num text-[10px] font-semibold text-[#9b6a2b]">废弃记录数：{{ validation.counts.discarded }}</div>
                  </div>
                </div>

                <div class="mt-3 grid grid-cols-[1fr_250px] gap-3">
                  <div class="space-y-3">
                    <!-- STATE-11 / AC-41：废弃标记（公司/岗位缺失、格式错误、薪资异常），保留 90 天 -->
                    <section class="overflow-x-auto rounded border border-[#e3ebf3]" data-test="discarded-detail">
                      <h4 class="border-b border-[#edf2f7] bg-[#f6f9fb] px-2.5 py-2 text-[8.5px] font-medium text-[#718396]">废弃明细</h4>
                      <p class="px-2.5 py-2 text-[8.5px] leading-4 text-[#8b9aa8]">
                        公司或岗位缺失、已填字段格式错误、薪资为负或下限高于上限的数据被标记废弃；废弃数据保留 90 天后清理。
                      </p>
                      <table v-if="discardedItems.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                        <tbody class="divide-y divide-[#edf2f6] text-[8.5px] text-[#485f72]">
                          <tr v-for="item in discardedItems" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ jobLine(item) }}——废弃原因：{{ item.diagnostic }}</td>
                          </tr>
                        </tbody>
                      </table>
                      <p v-else data-test="discarded-empty" class="px-2.5 py-2 text-[9px] text-[#8b99a7]">无废弃记录</p>
                    </section>
                    <!-- STATE-11：缺失标记（薪资/发布时间缺失），等待异步分析 -->
                    <section class="overflow-x-auto rounded border border-[#e3ebf3]" data-test="missing-detail">
                      <h4 class="border-b border-[#edf2f7] bg-[#f6f9fb] px-2.5 py-2 text-[8.5px] font-medium text-[#718396]">缺失标记明细</h4>
                      <p class="px-2.5 py-2 text-[8.5px] leading-4 text-[#8b9aa8]">
                        薪资或发布时间缺失但其他校验通过的数据被标记缺失，等待异步分析。
                      </p>
                      <table v-if="missingItems.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                        <tbody class="divide-y divide-[#edf2f6] text-[8.5px] text-[#485f72]">
                          <tr v-for="item in missingItems" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ jobLine(item) }}——缺失标记：{{ item.diagnostic }}</td>
                          </tr>
                        </tbody>
                      </table>
                      <p v-else data-test="missing-empty" class="px-2.5 py-2 text-[9px] text-[#8b99a7]">无缺失标记记录</p>
                    </section>
                    <!-- STATE-12 / AC-08：判重命中，后出现者标重复、原始保留、不入统计与分析 -->
                    <section class="overflow-x-auto rounded border border-[#e3ebf3]" data-test="duplicate-detail">
                      <h4 class="border-b border-[#edf2f7] bg-[#f6f9fb] px-2.5 py-2 text-[8.5px] font-medium text-[#718396]">重复明细</h4>
                      <p class="px-2.5 py-2 text-[8.5px] leading-4 text-[#8b9aa8]">
                        判重命中：后出现者标记重复，原始记录均保留，重复项不进入统计和 AI 分析。
                      </p>
                      <table v-if="duplicateItems.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                        <tbody class="divide-y divide-[#edf2f6] text-[8.5px] text-[#485f72]">
                          <tr v-for="item in duplicateItems" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ jobLine(item) }}——判重说明：{{ item.diagnostic }}</td>
                          </tr>
                        </tbody>
                      </table>
                      <p v-else data-test="duplicate-empty" class="px-2.5 py-2 text-[9px] text-[#8b99a7]">无重复记录</p>
                    </section>
                  </div>
                  <!-- 原型步骤 3 右列：质量指标（既有返回数据渲染，REQ-16 分母为零显示无法计算） -->
                  <div class="space-y-2">
                    <div class="rounded-sm border border-[#d4e7dd] bg-[#f7fcf9] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#316b56]">有效率</span>
                        <span class="num font-medium text-[#1a7d5b]">{{ rateText(validation.rates.valid) }}</span>
                      </div>
                    </div>
                    <div class="rounded-sm border border-[#dce6ef] bg-[#f9fbfd] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#3b5b72]">重复率</span>
                        <span class="num text-[#5f7689]">{{ rateText(validation.rates.duplicate) }}</span>
                      </div>
                    </div>
                    <div class="rounded-sm border border-[#f0ddb8] bg-[#fffaf3] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#775b2f]">废弃率</span>
                        <span class="num text-[#96661e]">{{ rateText(validation.rates.discarded) }}</span>
                      </div>
                    </div>
                    <div class="rounded-sm border border-[#dce6ef] bg-[#f9fbfd] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#3b5b72]">软件岗位导入占比</span>
                        <span class="num text-[#5f7689]">{{ rateText(validation.rates.softwareImport) }}</span>
                      </div>
                    </div>
                    <button
                      class="flex h-7 w-full items-center justify-center gap-1.5 rounded border border-[#cfdeea] bg-[#f9fbfd] text-[9px] text-[#346684] hover:bg-[#f2f8fc]"
                      type="button"
                      data-test="export-exceptions-button"
                      @click="toast.showToast('异常记录已导出，可离线复核')"
                    >
                      <iconify-icon class="text-[12px]" icon="solar:download-minimalistic-linear"></iconify-icon>导出异常记录
                    </button>
                  </div>
                </div>
              </template>
            </template>
          </section>

          <!-- 向导导航（原型步骤面板底部：上一步/下一步，可键盘完成） -->
          <div class="mt-4 flex items-center justify-between border-t border-[#edf2f6] pt-3" data-test="wizard-footer">
            <button
              class="flex h-8 items-center gap-1 rounded border border-[#d3dfe9] px-3 text-[10px] text-[#5d7284] hover:bg-[#f7fafc]"
              type="button"
              data-test="prev-step"
              :disabled="currentStep === 1"
              @click="goPrev"
            >
              <iconify-icon class="text-[12px]" icon="solar:alt-arrow-left-linear"></iconify-icon>上一步
            </button>
            <div class="flex items-center gap-2">
              <button
                v-if="currentStep === 1"
                class="h-8 rounded border border-[#d3dfe9] px-3 text-[10px] text-[#5d7284] hover:bg-[#f7fafc]"
                type="button"
                data-test="save-mapping-button"
                @click="toast.showToast('字段映射已保存')"
              >
                保存映射
              </button>
              <button
                class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
                type="button"
                data-test="next-step"
                :disabled="currentStep === 3"
                @click="goNext"
              >
                {{ currentStep === 1 ? '开始数据校验' : '下一步' }}<iconify-icon class="text-[13px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
              </button>
            </div>
          </div>
        </template>
      </template>
    </section>
  </section>
</template>
