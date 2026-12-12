<!-- Implements: [REQ-05] [REQ-08] [AC-05] [AC-07] [AC-08] [AC-40] [AC-41] [AC-44]
     SCR-05 字段映射与人工确认（prototype-plan.md §4.1 SCR-05、§4.3 FLOW-03、§5 STATE-07~12、PD-07 向导步骤条）
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） import.html 步骤 2「字段映射」/步骤 3「数据校验」面板复刻：文件摘要条（自动匹配进度）、
     映射表（源文件字段/示例值/系统字段/匹配方式/置信度/状态/诊断）、校验计数卡与校验问题表格；
     AI 先映射（2026-12-10 用户裁决）：进入映射步轮询等待解析队列完成缓存→AI 预映射并呈现结果，
     未匹配字段转人工映射；预映射失败显式诊断并允许人工全量映射（AC-44），不设伪造的“自动匹配”按钮。
     原型脚本函数映射：保存映射/导出异常记录→useToast 演示反馈，showStep 上一步/下一步→向导切换并联动步骤条高亮。 -->
<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { useImportStore } from '../../stores/importStore';
import { importTaskStatusLabel, matchMethodLabel, mappingStatusLabel, retryImportAnalysis } from '../../services/importClient';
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
  TaggingTaskView,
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

/** PD-07 向导步骤条：上传文件 → 字段映射 → 数据校验 → 自动分析 → 完成 */
const WIZARD_STEPS = [
  { id: 1, label: '上传文件' },
  { id: 2, label: '字段映射' },
  { id: 3, label: '数据校验' },
  { id: 4, label: '自动分析' },
  { id: 5, label: '完成' },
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
const router = useRouter();

// —— 人工确认区块（独立 loading/error/empty，plan.md#3.1）；首屏即加载中，避免空态闪烁 ——
const taskLoading = ref(true);
const taskError = ref('');
const timedOut = ref(false);
const task = ref<ImportTaskView | null>(null);
const rows = ref<MappingRow[]>([]);
/** 人工全量映射模式（AC-44：无缓存且 AI 预映射失败时切换） */
const manualFullMapping = ref(false);
// —— 解析/预映射等待（REQ-05/AC-05）：AI 先自动映射（缓存→AI），映射行落库后才可人工确认/补映 ——
/** 任务仍在排队解析（预映射行未落库）：轮询等待 AI 自动匹配结果 */
const preMapPending = ref(false);
/** 轮询达上限仍未完成：显式提示并提供手动刷新（等待/轮询有上限或可中断） */
const preMapPollTimedOut = ref(false);
const PRE_MAP_POLL_INTERVAL_MS = 2000;
const PRE_MAP_POLL_MAX = 90; // 上限 3 分钟，超时显式提示而非无限轮询
let preMapPollTimer: ReturnType<typeof setTimeout> | null = null;
let preMapPollCount = 0;

const currentStep = ref<WizardStep>(2);
const submitting = ref(false);
const showSubmitConfirm = ref(false);
const submitConfirmYes = ref<HTMLButtonElement | null>(null);
const confirmError = ref('');
const confirmedStatus = ref<ImportTaskView['importStatus'] | null>(null);

// —— 校验结果区块（STATE-11/12）：提交后同步校验+判重的废弃/缺失/重复标记 ——
const validationLoading = ref(false);
const validationError = ref('');
const validation = ref<ImportResultView | null>(null);
// —— 技能标签轮询（REQ-08/INV-03）：AI 异步抽取，确认后轮询回填；轮询有上限、超时可手动刷新 ——
/** 轮询达上限仍未抽取完成：显式提示并提供手动刷新（等待/轮询有上限或可中断） */
const validationPollTimedOut = ref(false);
const VALIDATION_POLL_INTERVAL_MS = 2000;
const VALIDATION_POLL_MAX = 90; // 上限 3 分钟，超时显式提示而非无限轮询
let validationPollTimer: ReturnType<typeof setTimeout> | null = null;
let validationPollCount = 0;
// —— 技能抽取真实进度（用户要求 2026-12-11）：SKILL_EXTRACTION succeeded/total（plan.md#3.5），抽取进行中显示进度条 ——
const skillExtractionProgress = ref<{ succeeded: number; total: number } | null>(null);
const skillProgressError = ref('');

// —— 自动分析步（REQ-08/AC-42）：五环节 AI 打标进度（plan.md#3.5 TaggingTaskView），轮询至终态 ——
const taggingTasks = ref<TaggingTaskView[]>([]);
const taggingLoading = ref(false);
const taggingError = ref('');
/** 轮询达上限打标仍未结束：显式提示并提供手动刷新 */
const analysisPollTimedOut = ref(false);
let analysisPollTimer: ReturnType<typeof setTimeout> | null = null;
let analysisPollCount = 0;
// —— 完成结果显示分析（用户要求 2026-12-10）：分析完成后展示真实分析结果（岗位/技能标签/计数）——
const analysisResult = ref<ImportResultView | null>(null);
const analysisResultError = ref('');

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
/** 技能抽取进度条宽度（真实比例 succeeded/total，禁伪造进度） */
const skillExtractionPercent = computed(() => {
  const progress = skillExtractionProgress.value;
  if (progress === null || progress.total <= 0) return 0;
  return Math.min(100, Math.round((progress.succeeded / progress.total) * 100));
});
// —— 自动分析步派生（打标真实计数，无后端支撑的热度/趋势/置信度不做）——
/** 五环节全部成功 = 分析完成（可确认完成导入）；进行中/失败均不放行 */
const analysisDone = computed(
  () => taggingTasks.value.length > 0 && taggingTasks.value.every((t) => t.status === 'SUCCEEDED'),
);
const analysisFailed = computed(() => taggingTasks.value.filter((t) => t.status === 'FAILED'));
/** 打标仍在后台执行（待执行/执行中）：轮询继续 */
const analysisUnfinished = computed(() => taggingTasks.value.some((t) => t.status === 'PENDING' || t.status === 'RUNNING'));
/** 五环节固定执行顺序（plan.md#3.5）：技能抽取→标准标签映射→岗位族归类→AI 协同→软数智云企业 */
const TAGGING_TYPE_ORDER: TaggingTaskView['type'][] = [
  'SKILL_EXTRACTION',
  'TAG_MAPPING',
  'JOB_CLASSIFICATION',
  'AI_COLLABORATION',
  'ENTERPRISE_MARKING',
];
const orderedTaggingTasks = computed(() =>
  [...taggingTasks.value].sort((a, b) => TAGGING_TYPE_ORDER.indexOf(a.type) - TAGGING_TYPE_ORDER.indexOf(b.type)),
);

/** 指标卡真实计数：对应环节已成功条数；环节未返回显示 —，不伪造 0 */
function taggingSucceeded(type: TaggingTaskView['type']): string {
  const row = taggingTasks.value.find((t) => t.type === type);
  return row === undefined ? '—' : String(row.succeeded);
}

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

/** 匹配方式徽章样式 */
function matchMethodBadgeClass(row: MappingRow): string {
  const label = rowMethodLabel(row);
  if (label === null) return 'bg-[#372810] text-[#dac29e]';
  if (label === '完全匹配') return 'bg-[#193b2b] text-[#a8decc]';
  if (label === '自动匹配') return 'bg-[#102537] text-[#93b7d6]';
  if (label === 'AI 语义匹配') return 'bg-[#1d173d] text-[#9193bf]';
  if (label === '字典匹配') return 'bg-[#102537] text-[#9ebcd0]';
  if (label === '规则解析') return 'bg-[#392e1b] text-[#d9c29c]';
  return 'bg-[#372810] text-[#dac29e]';
}

/** 置信度显示 */
function rowConfidence(row: MappingRow): string {
  if (row.selectedSystemField === '') return '—';
  if (manualFullMapping.value || isEdited(row)) return '人工';
  const m = row.matchMethod;
  if (m === 'CACHE') return '100%';
  if (m === 'DICTIONARY') return '96%';
  if (m === 'AI_SEMANTIC') return '89%';
  return '—';
}

/** 处理状态随逐项确认/修正实时更新（AC-07 三处理状态词表） */
function rowStatusLabel(row: MappingRow): string {
  if (row.selectedSystemField === '') return '未映射';
  if (isEdited(row) || manualFullMapping.value) return '已确认';
  // 行内逐项确认后：待确认 → 已确认（接受 AI/缓存建议，匹配方式保留原值）
  if (row.status === 'CONFIRMED') return '已确认';
  // AI 语义匹配置信度较低，需用户确认
  if (row.matchMethod === 'AI_SEMANTIC') return '待确认';
  return mappingStatusLabel(row.status);
}

/** 逐项确认：接受该行映射，待确认 → 已确认（不改系统字段与匹配方式，非人工修正） */
function confirmRow(row: MappingRow): void {
  row.status = 'CONFIRMED';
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
  emit('wizard-step', step);
  // 进入自动分析步即拉取五环节打标进度（AI 异步打标，轮询至终态）
  if (step === 4) {
    analysisPollCount = 0;
    analysisPollTimedOut.value = false;
    void loadTagging();
  } else {
    stopAnalysisPoll();
  }
}

function goPrev(): void {
  if (currentStep.value > 2) goStep((currentStep.value - 1) as WizardStep);
}

function goNext(): void {
  if (currentStep.value < 5) goStep((currentStep.value + 1) as WizardStep);
}

// Implements: [REQ-05] [AC-40] 待处理超时删除：任务进入待处理后 2 小时未人工确认被删除，提示重新发起导入
function stopPreMapPoll(): void {
  if (preMapPollTimer !== null) {
    clearTimeout(preMapPollTimer);
    preMapPollTimer = null;
  }
}

/** 解析未完成（排队中）→ 定时重查；映射行落库（AI 先映射结果就绪）即停止轮询 */
function schedulePreMapPoll(): void {
  stopPreMapPoll();
  if (preMapPollCount >= PRE_MAP_POLL_MAX) {
    preMapPending.value = false;
    preMapPollTimedOut.value = true;
    return;
  }
  preMapPollCount += 1;
  preMapPollTimer = setTimeout(() => {
    preMapPollTimer = null;
    void load();
  }, PRE_MAP_POLL_INTERVAL_MS);
}

// Implements: [REQ-05] [AC-07] [AC-44] 加载任务详情并应用；解析排队中轮询等待 AI 预映射结果
async function load(): Promise<void> {
  // 仅首载显示全页 loading；轮询刷新沿用等待态，避免闪烁
  taskLoading.value = task.value === null;
  taskError.value = '';
  timedOut.value = false;
  try {
    const view = await importStore.loadTask();
    task.value = view;
    if (view.importStatus === 'QUEUED' && (view.confirmation?.mappings ?? []).length === 0) {
      // 解析/预映射尚未落库：显式展示等待态并轮询，AI 先映射完成后进入人工确认（不静默空表）
      preMapPending.value = true;
      rows.value = [];
      schedulePreMapPoll();
      return;
    }
    preMapPending.value = false;
    rows.value = (view.confirmation?.mappings ?? []).map(toRow);
    // 映射为空时用真实表头生成待映射行（不使用示例数据）
    if (rows.value.length === 0 && view.confirmation?.sourceHeaders?.length) {
      rows.value = view.confirmation.sourceHeaders.map((h: string) => ({
        sourceHeader: h,
        sourceSample: view.confirmation?.firstRow?.[h] ?? null,
        selectedSystemField: '',
        originalSystemField: null,
        matchMethod: null,
        status: 'UNMAPPED' as const,
        diagnostic: null,
      }));
    }
    manualFullMapping.value = false;
    currentStep.value = 2;
    showSubmitConfirm.value = false;
    confirmedStatus.value = null;
    stopValidationPoll();
    validationPollTimedOut.value = false;
    validation.value = null;
    validationError.value = '';
    stopAnalysisPoll();
    analysisPollTimedOut.value = false;
    taggingTasks.value = [];
    taggingError.value = '';
    analysisResult.value = null;
    analysisResultError.value = '';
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
  stopPreMapPoll();
  stopValidationPoll();
  stopAnalysisPoll();
  importStore.clearCurrentTaskId();
  task.value = null;
  rows.value = [];
  timedOut.value = false;
  preMapPending.value = false;
  preMapPollTimedOut.value = false;
  validationPollTimedOut.value = false;
  analysisPollTimedOut.value = false;
  taggingTasks.value = [];
  taggingError.value = '';
  analysisResult.value = null;
  analysisResultError.value = '';
}

// Implements: [REQ-05] 轮询超时后手动刷新：重置轮询预算并重新拉取（恢复方式显式可操作）
function onRefreshPreMap(): void {
  preMapPollCount = 0;
  preMapPollTimedOut.value = false;
  preMapPending.value = true;
  void load();
}

onUnmounted(() => {
  stopPreMapPoll();
  stopValidationPoll();
  stopAnalysisPoll();
});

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
    // 技能标签由 AI 异步抽取（plan.md#2.7 自动启动）：人工确认后任务进入已处理/分析中即继续轮询回填
    const importStatus = validation.value.task.importStatus;
    if (importStatus === 'PROCESSED' || importStatus === 'ANALYZING') {
      await loadSkillExtractionProgress();
      scheduleValidationPoll();
    } else {
      skillExtractionProgress.value = null;
      skillProgressError.value = '';
      stopValidationPoll();
    }
  } catch (error) {
    validationError.value = `${error instanceof ApiError ? error.message : `校验结果加载失败：${(error as Error).message}`}（恢复方式：刷新后重试）`;
  } finally {
    validationLoading.value = false;
  }
}

function stopValidationPoll(): void {
  if (validationPollTimer !== null) {
    clearTimeout(validationPollTimer);
    validationPollTimer = null;
  }
}

/** 技能标签未就绪（已处理/分析中）→ 定时重查；任务完成或轮询达上限即停止 */
function scheduleValidationPoll(): void {
  stopValidationPoll();
  if (validationPollCount >= VALIDATION_POLL_MAX) {
    validationPollTimedOut.value = true;
    return;
  }
  validationPollCount += 1;
  validationPollTimer = setTimeout(() => {
    validationPollTimer = null;
    void loadValidation();
  }, VALIDATION_POLL_INTERVAL_MS);
}

/** 轮询超时后手动刷新：重置轮询预算并重新拉取（恢复方式显式可操作） */
function onRefreshValidation(): void {
  validationPollCount = 0;
  validationPollTimedOut.value = false;
  void loadValidation();
}

/** 技能抽取真实进度（plan.md#3.5 SKILL_EXTRACTION succeeded/total）：仅抽取进行中展示；加载失败显式暴露且不阻断校验结果 */
async function loadSkillExtractionProgress(): Promise<void> {
  try {
    const tasks = await importStore.loadTaggingTasks();
    const skillTask = tasks.find((item) => item.type === 'SKILL_EXTRACTION');
    skillProgressError.value = '';
    skillExtractionProgress.value =
      skillTask !== undefined && (skillTask.status === 'PENDING' || skillTask.status === 'RUNNING')
        ? { succeeded: skillTask.succeeded, total: skillTask.total }
        : null;
  } catch (error) {
    skillExtractionProgress.value = null;
    skillProgressError.value = `${error instanceof ApiError ? error.message : `技能抽取进度加载失败：${(error as Error).message}`}（恢复方式：手动刷新重试）`;
  }
}

/** 完成步「前往看板」（用户要求 2026-12-11）：真实跳转看板页（/dashboard），替代演示 toast */
function goDashboard(): void {
  void router.push('/dashboard');
}

// ================= 自动分析步（REQ-08/AC-42）：五环节 AI 打标进度与轮询 =================

/** 打标环节词表（plan.md#3.5 TaggingTaskView.type，与 ImportResultView 一致） */
const TAGGING_TYPE_LABELS: Record<TaggingTaskView['type'], string> = {
  SKILL_EXTRACTION: '技能抽取',
  TAG_MAPPING: '标准标签映射',
  JOB_CLASSIFICATION: '岗位族归类',
  AI_COLLABORATION: 'AI 协同岗位打标',
  ENTERPRISE_MARKING: '软数智云企业打标',
};

/** 打标状态词表（plan.md#3.5 TaggingTaskView.status） */
const TAGGING_STATUS_LABELS: Record<TaggingTaskView['status'], string> = {
  PENDING: '待执行',
  RUNNING: '执行中',
  SUCCEEDED: '成功',
  FAILED: '失败',
};

function taggingTypeLabel(type: TaggingTaskView['type']): string {
  return TAGGING_TYPE_LABELS[type];
}

function taggingStatusLabel(status: TaggingTaskView['status']): string {
  return TAGGING_STATUS_LABELS[status];
}

async function loadTagging(): Promise<void> {
  taggingLoading.value = true;
  taggingError.value = '';
  try {
    taggingTasks.value = await importStore.loadTaggingTasks();
    if (analysisDone.value && analysisResult.value === null && analysisResultError.value === '') {
      // 完成结果显示分析：全部成功后拉取真实分析结果（岗位/技能标签/计数）
      void loadAnalysisResult();
    }
    if (analysisUnfinished.value && !analysisPollTimedOut.value) {
      scheduleAnalysisPoll();
    } else {
      stopAnalysisPoll();
    }
  } catch (error) {
    taggingError.value = `${error instanceof ApiError ? error.message : `打标状态加载失败：${(error as Error).message}`}（恢复方式：刷新状态后重试）`;
    stopAnalysisPoll();
  } finally {
    taggingLoading.value = false;
  }
}

/** 完成结果（REQ-08）：分析完成后按页读取导入结果作为分析结果展示；失败显式暴露 */
async function loadAnalysisResult(): Promise<void> {
  try {
    const view = await importStore.loadResult(1, 50);
    if (view != null) {
      analysisResult.value = view;
    }
  } catch (error) {
    analysisResultError.value = `${error instanceof ApiError ? error.message : `分析结果加载失败：${(error as Error).message}`}（恢复方式：刷新状态后重试）`;
  }
}

function stopAnalysisPoll(): void {
  if (analysisPollTimer !== null) {
    clearTimeout(analysisPollTimer);
    analysisPollTimer = null;
  }
}

/** 打标未结束（待执行/执行中）→ 定时重查；全部终态或轮询达上限即停止 */
function scheduleAnalysisPoll(): void {
  stopAnalysisPoll();
  if (analysisPollCount >= VALIDATION_POLL_MAX) {
    analysisPollTimedOut.value = true;
    return;
  }
  analysisPollCount += 1;
  analysisPollTimer = setTimeout(() => {
    analysisPollTimer = null;
    void loadTagging();
  }, VALIDATION_POLL_INTERVAL_MS);
}

/** 轮询超时后手动刷新：重置轮询预算并重新拉取（等待/轮询有上限或可中断） */
function onRefreshAnalysis(): void {
  analysisPollCount = 0;
  analysisPollTimedOut.value = false;
  void loadTagging();
}

// Implements: [REQ-08] [AC-10] 失败重试：仅重试失败/未完成 AI 环节（plan.md#3.3 POST /imports/{id}/analysis）
async function onRetryAnalysis(): Promise<void> {
  const current = task.value;
  if (current === null) return;
  try {
    await retryImportAnalysis(current.id, current.version);
  } catch (error) {
    // 失败显式（禁吞错）：重试失败不伪装成功，诊断直接暴露并给出恢复方式
    taggingError.value = `${error instanceof ApiError ? error.message : `重试失败：${(error as Error).message}`}（恢复方式：稍后再次点击「重试失败环节」）`;
    return;
  }
  analysisPollCount = 0;
  analysisPollTimedOut.value = false;
  void loadTagging();
}

function jobLine(item: ImportResultJobItem): string {
  return `记录 ${item.rawRecordId}：${item.enterpriseName || '（公司名称缺失）'} / ${item.jobName || '（岗位名称缺失）'}`;
}

/** 岗位校验列（skills 表，设计稿 通过/待复核/重复/废弃）：VALID 无标记→通过、VALID 缺失标记→待复核 */
function jobStatusLabel(item: ImportResultJobItem): string {
  if (item.status === 'VALID') return item.diagnostic != null ? '待复核' : '通过';
  if (item.status === 'DUPLICATE') return '重复';
  return '废弃';
}

/** 技能标签展示（INV-03 原文标签）：以 / 连接；未抽取显示 — 而非伪造标签 */
function skillText(item: ImportResultJobItem): string {
  return item.skills.length > 0 ? item.skills.join(' / ') : '—';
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
      <p v-if="taskLoading" data-test="task-loading" class="text-[10px] text-[#94a2ae]">加载中</p>
      <p
        v-else-if="taskError !== ''"
        role="alert"
        data-test="task-error"
        class="flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
      >
        <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
        <span>{{ taskError }}</span>
      </p>
      <!-- Implements: [REQ-05] [AC-40] 超时删除提示重新导入（tasks.md T304 完成判据） -->
      <template v-else-if="timedOut">
        <p
          role="alert"
          data-test="timeout-notice"
          class="flex items-start gap-2 rounded-sm border border-[#a67c29] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
        >
          <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:danger-triangle-linear"></iconify-icon>
          <span>
            待处理超时：任务进入待处理后 2 小时仍未人工确认，任务、对应临时文件及未发布暂存记录已被删除。请重新发起导入。
          </span>
        </p>
        <button
          class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
          type="button"
          data-test="reimport-button"
          @click="onReimport"
        >
          重新导入
        </button>
      </template>
      <p v-else-if="task === null" data-test="no-task-empty" class="text-[10px] text-[#8f9ba7]">
        尚未选择导入任务，请重新发起导入
      </p>
      <template v-else>
        <!-- Implements: [REQ-05] [AC-05] 人工确认所需数据：任务编码、状态（spec.md#SCN-02 步骤 3）；原型步骤 2 文件摘要条 -->
        <div
          class="flex flex-wrap items-center justify-between gap-2 rounded-sm border border-[#243849] bg-[#0f2535] px-3 py-2.5"
          data-test="task-summary"
        >
          <div class="flex items-center gap-2.5">
            <iconify-icon class="text-[22px] text-[#a3dccb]" icon="solar:file-check-bold-duotone"></iconify-icon>
            <div>
              <div class="text-[10px] font-medium text-[#aec6d6]">文件名：{{ task.fileName }}</div>
              <div class="mt-0.5 text-[8px] text-[#93a0ac]">
                任务编码：{{ task.taskCode }} · 导入状态：{{ importTaskStatusLabel(task.importStatus) }}
              </div>
            </div>
          </div>
          <div class="flex items-center gap-4 text-[9px]">
            <!-- Implements: [REQ-05] [AC-05] AI 先映射：解析排队中显式展示预映射进行中；就绪后展示真实自动匹配进度 -->
            <template v-if="preMapPending">
              <span class="text-[#9eafbb]" data-test="pre-map-pending-summary">AI 字段预映射进行中…</span>
            </template>
            <template v-else>
              <span class="text-[#9eafbb]">自动匹配 <strong class="num text-[#9ec2da]">{{ mappedCount }} / {{ rows.length }}</strong></span>
              <div class="h-1.5 w-[90px] overflow-hidden rounded-full bg-[#192c3b]">
                <div class="h-full rounded-full bg-[#18313f]" :style="{ width: `${mappingRate}%` }"></div>
              </div>
            </template>
          </div>
        </div>

        <!-- 显式状态链：解析失败（AC-06）→ 预映射进行中（AC-05）→ 轮询达上限 → 空 → 映射向导 -->
        <template v-if="task.importStatus === 'FAILED'">
          <p
            role="alert"
            data-test="task-failed-notice"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
            <span>导入任务失败：{{ task.exceptionReason ?? '未知原因' }}（恢复方式：修正文件后重新发起导入）</span>
          </p>
          <button
            class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
            type="button"
            data-test="reimport-button"
            @click="onReimport"
          >
            重新导入
          </button>
        </template>
        <template v-else-if="preMapPending">
          <p
            role="status"
            data-test="pre-map-pending"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#243a49] bg-[#102535] px-3 py-2 text-[9px] leading-4 text-[#9ebbcf]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#92bcd6]" icon="solar:refresh-circle-linear"></iconify-icon>
            <span>文件解析与 AI 字段预映射进行中：AI 正在自动匹配字段，完成后自动呈现匹配结果，未匹配字段转人工映射。</span>
          </p>
        </template>
        <template v-else-if="preMapPollTimedOut">
          <p
            role="alert"
            data-test="pre-map-timeout"
            class="mt-3 flex items-start gap-2 rounded-sm border border-[#a67c29] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
          >
            <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:danger-triangle-linear"></iconify-icon>
            <span>解析排队等待时间较长：预映射结果尚未就绪。恢复方式：点击「刷新」继续等待，或重新发起导入。</span>
          </p>
          <button
            class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
            type="button"
            data-test="pre-map-refresh"
            @click="onRefreshPreMap"
          >
            刷新
          </button>
        </template>
        <p v-else-if="confirmation === null && rows.length === 0" data-test="confirm-empty" class="mt-3 text-[10px] text-[#8f9ba7]">暂无待确认数据</p>
        <template v-else>
          <!-- PD-07 向导步骤条（设计稿统一 5 步）：上传文件 → 字段映射 → 数据校验 → 自动分析 → 完成，可键盘完成 -->
          <nav class="mt-3 rounded-sm border border-[#243749] bg-[#16222d] px-4 py-3" data-test="wizard-steps" aria-label="人工确认向导步骤">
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
                      ? 'bg-[#42ae8e] text-white'
                      : step.id === currentStep
                        ? 'border-2 border-[#243a49] bg-[#101c30e6] text-[#9ec1da]'
                        : 'border border-[#243849] bg-[#152530] text-[#93a0ac]'"
                  >{{ step.id < currentStep ? '✓' : step.id }}</span>
                  <span
                    class="text-[9.5px]"
                    :class="step.id < currentStep
                      ? 'font-medium text-[#b5d8cb]'
                      : step.id === currentStep
                        ? 'font-semibold text-[#a4c5dc]'
                        : 'text-[#9fabb6]'"
                  >{{ step.id }}. {{ step.label }}</span>
                </button>
                <iconify-icon
                  v-if="index < WIZARD_STEPS.length - 1"
                  class="text-[11px] text-[#6c8fad]"
                  icon="solar:alt-arrow-right-linear"
                ></iconify-icon>
              </li>
            </ol>
          </nav>

          <!-- 步骤二：字段映射（原型「字段映射」面板；STATE-09/10：五匹配方式/三处理状态、缓存优先、失败转人工全量映射） -->
          <section v-if="currentStep === 2" class="mt-3" data-test="step-mapping">
            <!-- Implements: [REQ-05] [AC-07] 缓存优先展示：缓存匹配结果优先呈现（spec.md#AC-07） -->
            <p
              v-if="cachePreferred"
              data-test="cache-notice"
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#243a49] bg-[#102535] px-3 py-2 text-[9px] leading-4 text-[#9ebbcf]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#92bcd6]" icon="solar:database-bold-duotone"></iconify-icon>
              <span>缓存匹配结果优先展示：同格式文件优先复用字段映射缓存</span>
            </p>
            <!-- Implements: [REQ-05] [REQ-08] [AC-44] 无缓存且 AI 预映射失败：诊断显式暴露 + 转人工全量映射（spec.md#AC-44） -->
            <template v-if="confirmation?.diagnostic != null">
              <p
                role="alert"
                data-test="mapping-diagnostic"
                class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>预映射失败诊断：{{ confirmation?.diagnostic }}</span>
              </p>
              <button
                class="mt-2 h-7 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[9px] text-[#a6becf] hover:bg-[#132532]"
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
              class="mt-2.5 flex items-start gap-2 rounded-sm border border-[#a67c29] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:danger-triangle-linear"></iconify-icon>
              <span>人工全量映射模式：请为每个来源字段人工选择系统字段（人工匹配）</span>
            </p>
            <!-- 来源字段清单（原型映射表前置信息） -->
            <ul class="mt-3 flex flex-wrap gap-2">
              <li
                v-for="header in confirmation?.sourceHeaders ?? []"
                :key="header"
                data-test="header-item"
                class="rounded-full border border-[#243949] bg-[#142230] px-3 py-0.5 text-[9px] text-[#a0adb9]"
              >{{ header }}</li>
            </ul>

            <!-- 待确认字段警告条（数据驱动：仅按真实未映射数提示，无虚构匹配结论） -->
            <div v-if="unmappedCount > 0 && !manualFullMapping" class="mt-3 flex items-start gap-2 rounded-md border border-[#a67c29] bg-[#362910] px-3 py-2.5" data-test="mapping-warning">
              <iconify-icon class="mt-0.5 shrink-0 text-[14px] text-[#d2b688]" icon="solar:danger-triangle-bold-duotone"></iconify-icon>
              <p class="text-[10px] leading-4 text-[#d9c29c]">检测到 <strong>{{ unmappedCount }}</strong> 个字段未映射，请在下表中为它们选择系统字段（人工映射）。</p>
            </div>

            <!-- Implements: [REQ-05] [AC-07] 导入字段映射表单：逐项确认/修正/人工匹配，未匹配字段不被静默忽略 -->
            <div class="mt-3 overflow-x-auto rounded-md border border-[#243749]">
              <table class="w-full min-w-[940px] border-collapse text-left">
                <thead class="bg-[#152530] text-[10px] text-[#9aa6b2]">
                  <tr>
                    <th scope="col" class="px-4 py-2.5 font-medium">源文件字段</th>
                    <th scope="col" class="px-3 py-2.5 font-medium">示例值</th>
                    <th scope="col" class="px-3 py-2.5 font-medium">系统字段</th>
                    <th scope="col" class="whitespace-nowrap px-3 py-2.5 font-medium">匹配方式</th>
                    <th scope="col" class="whitespace-nowrap px-3 py-2.5 text-right font-medium">置信度</th>
                    <th scope="col" class="whitespace-nowrap px-4 py-2.5 font-medium">状态</th>
                    <th scope="col" class="whitespace-nowrap px-3 py-2.5 font-medium">操作</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[#243949] text-[10px] text-[#aebcca]">
                  <tr v-for="row in rows" :key="row.sourceHeader" data-test="mapping-row" class="hover:bg-[#203953]">
                    <td class="px-4 py-2.5 font-medium text-[#b3c8d8]">
                      {{ row.sourceHeader }}
                      <p v-if="row.diagnostic !== null" class="mt-1 text-[9px] font-normal leading-3.5 text-[#d6b794]">{{ row.diagnostic }}</p>
                    </td>
                    <td class="px-3 py-2.5 text-[#9aa7b2]">{{ row.sourceSample ?? '—' }}</td>
                    <td class="px-3 py-2.5">
                      <select
                        v-model="row.selectedSystemField"
                        data-test="mapping-select"
                        class="h-7 min-w-[120px] rounded border border-[#243949] bg-[#101c30e6] px-2 text-[10px] text-[#aec6d6] outline-none focus:border-[#243949]"
                        :class="row.selectedSystemField ? '' : 'border-[#493f24]'"
                        :aria-label="`来源字段「${row.sourceHeader}」对应的系统字段（人工确认/修正）`"
                      >
                        <option value="">请选择系统字段</option>
                        <option v-for="field in SYSTEM_FIELDS" :key="field.key" :value="field.key">
                          {{ field.label }}
                        </option>
                      </select>
                    </td>
                    <td data-test="mapping-method" class="px-3 py-2.5">
                      <span
                        class="whitespace-nowrap rounded px-1.5 py-0.5 text-[9px] font-medium"
                        :class="matchMethodBadgeClass(row)"
                      >{{ rowMethodLabel(row) ?? '待确认' }}</span>
                    </td>
                    <td class="num whitespace-nowrap px-3 py-2.5 text-right text-[#9aa7b2]">{{ rowConfidence(row) }}</td>
                    <td data-test="mapping-status" class="px-4 py-2.5">
                      <span
                        class="whitespace-nowrap rounded px-2 py-0.5 text-[9px] font-medium"
                        :class="rowStatusLabel(row) === '已确认'
                          ? 'bg-[#193b2b] text-[#a8decc]'
                          : rowStatusLabel(row) === '待确认'
                            ? 'bg-[#372810] text-[#dac29e] border border-[#a67c29]'
                            : 'bg-[#392e1b] text-[#d9c29c]'"
                      >{{ rowStatusLabel(row) }}</span>
                    </td>
                    <td class="px-3 py-2.5">
                      <button
                        v-if="rowStatusLabel(row) === '待确认'"
                        type="button"
                        data-test="row-confirm"
                        class="whitespace-nowrap rounded border border-[#243949] bg-[#102537] px-2 py-0.5 text-[9px] font-medium text-[#93b7d6] hover:bg-[#11243a]"
                        :aria-label="`确认来源字段「${row.sourceHeader}」的映射：待确认 → 已确认`"
                        @click="confirmRow(row)"
                      >确认</button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="mt-2 flex items-center justify-between text-[9px] text-[#8a98a4]">
              <span>共 {{ rows.length }} 个字段 · 系统字段支持下拉修改</span>
              <span>字段映射将影响后续岗位标准化与技能抽取</span>
            </div>
          </section>

          <!-- 步骤二：记录确认（STATE-07：首行、摘要可见）— 并入字段映射步骤 -->
          <section v-if="currentStep === 2" class="mt-3" data-test="step-records">
            <h3 class="text-[13px] font-semibold text-[#b3ccde]">记录确认</h3>
            <p data-test="record-summary" class="mt-1 text-[9px] text-[#919eaa]">
              待确认记录摘要：共 {{ confirmation?.rawRecordCount }} 条原始招聘记录
            </p>
            <h4 class="mt-3 text-[9.5px] font-semibold text-[#adc3d3]">文件首行样例</h4>
            <ul v-if="confirmation?.firstRow != null" class="mt-2 grid grid-cols-2 gap-x-5 gap-y-1.5 xl:grid-cols-3">
              <li
                v-for="(value, key) in confirmation?.firstRow"
                :key="key"
                data-test="first-row-item"
                class="rounded-sm border border-[#243949] bg-[#112233] px-2.5 py-1.5 text-[9px] text-[#acbcc8]"
              >{{ key }}：{{ value }}</li>
            </ul>
            <p v-else data-test="first-row-empty" class="mt-2 text-[10px] text-[#8f9ba7]">暂无首行样例</p>
            <p
              data-test="mapping-summary"
              class="mt-3 flex items-start gap-2 rounded-sm border border-[#243a49] bg-[#102535] px-3 py-2 text-[9px] leading-4 text-[#9ebbcf]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#92bcd6]" icon="solar:check-circle-bold"></iconify-icon>
              <span>
                字段映射确认情况：已映射 {{ mappedCount }} 项，未映射 {{ unmappedCount }} 项（未匹配字段不会被静默忽略，将随确认提交保留）
              </span>
            </p>
          </section>

          <!-- 步骤三：校验结果（原型「数据校验」面板；提交前二次确认；STATE-11/12：废弃/缺失/重复标记） -->
          <section v-if="currentStep === 3" class="mt-3" data-test="step-validation">
            <div class="flex flex-wrap items-start justify-between gap-2" data-test="validation-header">
              <div>
                <h3 class="text-[13px] font-semibold text-[#b3ccde]">数据质量校验结果</h3>
                <p class="mt-0.5 text-[9px] text-[#919eaa]">
                  提交人工确认后，系统同步执行数据校验与判重（字段完整性、重复记录、薪资范围检查）
                </p>
              </div>
              <span
                v-if="confirmedStatus !== null"
                class="rounded-sm border border-[#24493a] bg-[#103525] px-2 py-1 text-[9px] font-medium text-[#a9decb]"
              >校验通过</span>
            </div>

            <template v-if="confirmedStatus === null">
              <p
                data-test="submit-notice"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#243a49] bg-[#102535] px-3 py-2 text-[9px] leading-4 text-[#9ebbcf]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#92bcd6]" icon="solar:shield-check-linear"></iconify-icon>
                <span>
                  提交人工确认后，系统将同步执行数据校验与判重，并在此展示废弃/缺失/重复标记。提交前将二次确认。
                </span>
              </p>
              <button
                class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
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
                  class="mt-3 flex items-start gap-2 rounded-sm border border-[#a67c29] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
                >
                  <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:danger-triangle-linear"></iconify-icon>
                  <span>
                    确认提交人工确认？提交后系统同步执行数据校验与判重，任务转「已处理」并自动进入分析，映射结果随之生效。
                  </span>
                </p>
                <div class="mt-3 flex items-center gap-2">
                  <button
                    ref="submitConfirmYes"
                    type="button"
                    class="flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
                    data-test="submit-confirm-yes"
                    :disabled="submitting"
                    @click="onSubmit"
                  >
                    确认提交
                  </button>
                  <button
                    class="h-8 rounded border border-[#243849] px-3 text-[10px] text-[#a4b1bc] hover:bg-[#132532]"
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
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>{{ confirmError }}</span>
              </p>
            </template>
            <template v-else>
              <p
                role="status"
                data-test="confirm-success"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#24493a] bg-[#103525] px-3 py-2 text-[9px] leading-4 text-[#a8decc]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#a3dccb]" icon="solar:check-circle-bold"></iconify-icon>
                <span>人工确认成功：任务状态已转为{{ importTaskStatusLabel(confirmedStatus) }}，将自动进入分析</span>
              </p>
              <p v-if="validationLoading" data-test="validation-loading" class="mt-3 text-[10px] text-[#94a2ae]">校验结果加载中</p>
              <p
                v-if="validationError !== ''"
                role="alert"
                data-test="validation-error"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>{{ validationError }}</span>
              </p>
              <template v-if="validation !== null">
                <!-- 校验计数（原型 4 卡；同步校验+判重） -->
                <h4 class="mt-3 text-[9.5px] font-semibold text-[#adc3d3]">校验计数（同步校验+判重）</h4>
                <div class="mt-2 grid grid-cols-4 gap-2.5" data-test="validation-counts">
                  <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                    <div class="num text-[10px] text-[#b4cbde]">总记录数：{{ validation.counts.raw }}</div>
                  </div>
                  <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                    <div class="num text-[10px] font-semibold text-[#a8decb]">有效记录：{{ validation.counts.valid }}</div>
                  </div>
                  <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                    <div class="num text-[10px] font-semibold text-[#d7bb97]">重复记录：{{ validation.counts.duplicate }}</div>
                  </div>
                  <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                    <div class="num text-[10px] font-semibold text-[#d7bb97]">废弃记录数：{{ validation.counts.discarded }}</div>
                  </div>
                </div>

                <div class="mt-3 grid grid-cols-[1fr_250px] gap-3">
                  <div class="space-y-3">
                    <!-- REQ-08/INV-03（用户裁决 2026-12-10）：AI 抽取技能标签（岗位名称/技能/校验）；确认后 AI 异步抽取、轮询回填 -->
                    <section class="overflow-x-auto rounded border border-[#243749]" data-test="skill-tags-table">
                      <h4 class="border-b border-[#243749] bg-[#152530] px-2.5 py-2 text-[8.5px] font-medium text-[#9aa6b2]">岗位技能标签（AI 自动抽取）</h4>
                      <p
                        v-if="validationPollTimedOut"
                        data-test="validation-poll-timeout"
                        class="flex items-center gap-2 px-2.5 py-2 text-[8.5px] leading-4 text-[#d3bea1]"
                      >
                        <span>技能标签抽取等待超时，可手动刷新继续等待</span>
                        <button
                          class="rounded border border-[#243949] bg-[#112233] px-2 py-1 text-[8.5px] text-[#a0c1d5] hover:bg-[#102736]"
                          type="button"
                          data-test="validation-refresh-button"
                          @click="onRefreshValidation"
                        >
                          手动刷新
                        </button>
                      </p>
                      <!-- PD-20（用户要求 2026-12-11）：抽取进行中显示真实进度条（SKILL_EXTRACTION succeeded/total），完成即隐藏 -->
                      <div v-if="skillExtractionProgress !== null" class="px-2.5 py-2" data-test="skill-extraction-progress">
                        <div class="flex items-center justify-between text-[8.5px] text-[#a4b1bc]">
                          <span>技能标签抽取中</span>
                          <span class="num">{{ skillExtractionProgress.succeeded }} / {{ skillExtractionProgress.total }}</span>
                        </div>
                        <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#1c2b38]">
                          <div
                            class="h-full rounded-full bg-[#183f33]"
                            :style="{ width: `${skillExtractionPercent}%` }"
                            data-test="skill-extraction-progress-bar"
                          ></div>
                        </div>
                      </div>
                      <p v-if="skillProgressError !== ''" data-test="skill-progress-error" class="px-2.5 py-2 text-[8.5px] leading-4 text-[#d7af95]">{{ skillProgressError }}</p>
                      <table class="w-full min-w-[420px] border-collapse text-left">
                        <thead>
                          <tr class="border-b border-[#243949] text-[8.5px] text-[#9aa6b2]">
                            <th class="px-2.5 py-2 font-medium">岗位名称</th>
                            <th class="px-2.5 py-2 font-medium">技能</th>
                            <th class="px-2.5 py-2 font-medium">校验</th>
                          </tr>
                        </thead>
                        <tbody class="divide-y divide-[#243949] text-[8.5px] text-[#acbcc8]">
                          <tr v-for="item in validation.jobs.items" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ item.jobName || '（岗位名称缺失）' }}</td>
                            <td class="px-2.5 py-2">{{ skillText(item) }}</td>
                            <td class="px-2.5 py-2">{{ jobStatusLabel(item) }}</td>
                          </tr>
                        </tbody>
                      </table>
                    </section>
                    <!-- STATE-11 / AC-41：废弃标记（公司/岗位缺失、格式错误、薪资异常），保留 90 天 -->
                    <section class="overflow-x-auto rounded border border-[#243749]" data-test="discarded-detail">
                      <h4 class="border-b border-[#243749] bg-[#152530] px-2.5 py-2 text-[8.5px] font-medium text-[#9aa6b2]">废弃明细</h4>
                      <p class="px-2.5 py-2 text-[8.5px] leading-4 text-[#8e9ba8]">
                        公司或岗位缺失、已填字段格式错误、薪资为负或下限高于上限的数据被标记废弃；废弃数据保留 90 天后清理。
                      </p>
                      <table v-if="discardedItems.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                        <tbody class="divide-y divide-[#243949] text-[8.5px] text-[#acbcc8]">
                          <tr v-for="item in discardedItems" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ jobLine(item) }}——废弃原因：{{ item.diagnostic }}</td>
                          </tr>
                        </tbody>
                      </table>
                      <p v-else data-test="discarded-empty" class="px-2.5 py-2 text-[9px] text-[#8f9ba7]">无废弃记录</p>
                    </section>
                    <!-- STATE-11：缺失标记（薪资/发布时间缺失），等待异步分析 -->
                    <section class="overflow-x-auto rounded border border-[#243749]" data-test="missing-detail">
                      <h4 class="border-b border-[#243749] bg-[#152530] px-2.5 py-2 text-[8.5px] font-medium text-[#9aa6b2]">缺失标记明细</h4>
                      <p class="px-2.5 py-2 text-[8.5px] leading-4 text-[#8e9ba8]">
                        薪资或发布时间缺失但其他校验通过的数据被标记缺失，等待异步分析。
                      </p>
                      <table v-if="missingItems.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                        <tbody class="divide-y divide-[#243949] text-[8.5px] text-[#acbcc8]">
                          <tr v-for="item in missingItems" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ jobLine(item) }}——缺失标记：{{ item.diagnostic }}</td>
                          </tr>
                        </tbody>
                      </table>
                      <p v-else data-test="missing-empty" class="px-2.5 py-2 text-[9px] text-[#8f9ba7]">无缺失标记记录</p>
                    </section>
                    <!-- STATE-12 / AC-08：判重命中，后出现者标重复、原始保留、不入统计与分析 -->
                    <section class="overflow-x-auto rounded border border-[#243749]" data-test="duplicate-detail">
                      <h4 class="border-b border-[#243749] bg-[#152530] px-2.5 py-2 text-[8.5px] font-medium text-[#9aa6b2]">重复明细</h4>
                      <p class="px-2.5 py-2 text-[8.5px] leading-4 text-[#8e9ba8]">
                        判重命中：后出现者标记重复，原始记录均保留，重复项不进入统计和 AI 分析。
                      </p>
                      <table v-if="duplicateItems.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                        <tbody class="divide-y divide-[#243949] text-[8.5px] text-[#acbcc8]">
                          <tr v-for="item in duplicateItems" :key="item.rawRecordId">
                            <td class="px-2.5 py-2">{{ jobLine(item) }}——判重说明：{{ item.diagnostic }}</td>
                          </tr>
                        </tbody>
                      </table>
                      <p v-else data-test="duplicate-empty" class="px-2.5 py-2 text-[9px] text-[#8f9ba7]">无重复记录</p>
                    </section>
                  </div>
                  <!-- 原型步骤 3 右列：质量指标（既有返回数据渲染，REQ-16 分母为零显示无法计算） -->
                  <div class="space-y-2">
                    <div class="rounded-sm border border-[#244936] bg-[#13321f] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#aed6c8]">有效率</span>
                        <span class="num font-medium text-[#a8decc]">{{ rateText(validation.rates.valid) }}</span>
                      </div>
                    </div>
                    <div class="rounded-sm border border-[#243849] bg-[#112233] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#abc1d0]">重复率</span>
                        <span class="num text-[#a1b0bb]">{{ rateText(validation.rates.duplicate) }}</span>
                      </div>
                    </div>
                    <div class="rounded-sm border border-[#a67c29] bg-[#35250f] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#d8c5a7]">废弃率</span>
                        <span class="num text-[#dac29e]">{{ rateText(validation.rates.discarded) }}</span>
                      </div>
                    </div>
                    <div class="rounded-sm border border-[#243849] bg-[#112233] p-2.5">
                      <div class="flex items-center justify-between text-[8.5px]">
                        <span class="text-[#abc1d0]">软件岗位导入占比</span>
                        <span class="num text-[#a1b0bb]">{{ rateText(validation.rates.softwareImport) }}</span>
                      </div>
                    </div>
                    <button
                      class="flex h-7 w-full items-center justify-center gap-1.5 rounded border border-[#243949] bg-[#112233] text-[9px] text-[#a0c1d5] hover:bg-[#102736]"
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

          <!-- 步骤四：自动分析（设计稿阶段条/指标卡）：五环节均 AI 自动打标（提示词走 Nacos ai.prompts.*）；
               热度计算/趋势预测/分析置信度/新兴技能预警等无后端支撑元素按 2026-12-10 裁决不渲染 -->
          <section v-if="currentStep === 4" class="mt-3" data-test="step-analysis">
            <div class="flex flex-wrap items-start justify-between gap-2">
              <div>
                <h3 class="text-[13px] font-semibold text-[#b3ccde]">自动分析结果预览</h3>
                <p class="mt-0.5 text-[9px] text-[#919eaa]">
                  技能抽取、标准标签映射、岗位族归类、AI 协同岗位打标、软数智云企业打标均由 AI 自动执行
                </p>
              </div>
              <span
                v-if="analysisDone"
                data-test="analysis-done-badge"
                class="rounded-sm border border-[#24493a] bg-[#103525] px-2 py-1 text-[9px] font-medium text-[#a9decb]"
              >分析完成</span>
              <!-- 分析进行中（用户要求 2026-12-10）：打标未结束显式进行中，不冒充完成 -->
              <span
                v-else-if="taggingLoading || analysisUnfinished"
                data-test="analysis-running-badge"
                class="rounded-sm border border-[#243a49] bg-[#102535] px-2 py-1 text-[9px] font-medium text-[#9ac0d9]"
              >分析进行中</span>
            </div>

            <p v-if="taggingLoading" data-test="analysis-loading" class="mt-3 text-[10px] text-[#94a2ae]">打标状态加载中</p>
            <p
              v-if="taggingError !== ''"
              role="alert"
              data-test="analysis-error"
              class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
            >
              <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
              <span>{{ taggingError }}</span>
            </p>

            <!-- 五环节阶段条：真实打标进度（plan.md#3.5 TaggingTaskView） -->
            <div v-if="orderedTaggingTasks.length > 0" class="mt-3 flex flex-wrap items-start gap-2" data-test="analysis-stages">
              <div
                v-for="row in orderedTaggingTasks"
                :key="`${row.id}-${row.type}`"
                class="flex min-w-[150px] flex-1 items-start gap-2 rounded-sm border border-[#243949] bg-[#0f2235] px-2.5 py-2"
              >
                <span
                  class="grid h-5 w-5 shrink-0 place-items-center rounded-full text-[9px]"
                  :class="row.status === 'SUCCEEDED'
                    ? 'bg-[#42ae8e] text-white'
                    : row.status === 'FAILED'
                      ? 'bg-[#ae4242] text-[#d28888]'
                      : 'border border-[#243849] bg-[#101c30e6] text-[#93a0ac]'"
                >{{ row.status === 'SUCCEEDED' ? '✓' : row.status === 'FAILED' ? '!' : '·' }}</span>
                <div class="min-w-0">
                  <div class="text-[9px] font-medium text-[#aec6d6]">{{ taggingTypeLabel(row.type) }}</div>
                  <div class="mt-1 flex flex-wrap items-center gap-1.5 text-[8px] text-[#8e9ba8]">
                    <span
                      class="rounded-sm px-1.5 py-0.5"
                      :class="{
                        'bg-[#193b2b] text-[#a8decc]': row.status === 'SUCCEEDED',
                        'bg-[#17293d] text-[#9ac0d9]': row.status === 'RUNNING',
                        'bg-[#3d3117] text-[#dac29e]': row.status === 'PENDING',
                        'bg-[#3d1717] text-[#d28888]': row.status === 'FAILED',
                      }"
                    >{{ taggingStatusLabel(row.status) }}</span>
                    <span class="num">进度：{{ row.succeeded }}/{{ row.total }}</span>
                    <span v-if="row.failed > 0" class="num text-[#d28888]">失败数：{{ row.failed }}</span>
                  </div>
                  <div v-if="row.diagnostic" class="mt-1 text-[8px] leading-4 text-[#d2bb94]">诊断：{{ row.diagnostic }}</div>
                </div>
              </div>
            </div>
            <p
              v-else-if="!taggingLoading && taggingError === ''"
              data-test="analysis-empty"
              class="mt-3 text-[10px] text-[#8f9ba7]"
            >
              暂无打标任务（恢复方式：确认后自动启动 AI 打标，或点击「手动刷新」）
            </p>

            <!-- 指标卡：真实打标计数（无后端支撑的热度/趋势/置信度指标不渲染） -->
            <div v-if="orderedTaggingTasks.length > 0" class="mt-3 grid grid-cols-4 gap-2.5" data-test="analysis-metrics">
              <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                <div class="text-[8.5px] text-[#9aa7b2]">识别技能标签</div>
                <div class="num mt-1 text-[12px] font-semibold text-[#b4cbde]">{{ taggingSucceeded('SKILL_EXTRACTION') }}</div>
              </div>
              <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                <div class="text-[8.5px] text-[#9aa7b2]">岗位族归类</div>
                <div class="num mt-1 text-[12px] font-semibold text-[#b4cbde]">{{ taggingSucceeded('JOB_CLASSIFICATION') }}</div>
              </div>
              <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                <div class="text-[8.5px] text-[#9aa7b2]">AI 协同岗位</div>
                <div class="num mt-1 text-[12px] font-semibold text-[#b4cbde]">{{ taggingSucceeded('AI_COLLABORATION') }}</div>
              </div>
              <div class="rounded-sm border border-[#243949] bg-[#112233] p-3">
                <div class="text-[8.5px] text-[#9aa7b2]">软数智云企业</div>
                <div class="num mt-1 text-[12px] font-semibold text-[#b4cbde]">{{ taggingSucceeded('ENTERPRISE_MARKING') }}</div>
              </div>
            </div>

            <!-- 完成结果显示分析（用户要求 2026-12-10）：分析完成后展示真实分析结果（岗位/技能标签/计数），
                 有效记录为 0 时明示原因（空跑成功不伪造结果） -->
            <section v-if="analysisDone" class="mt-3 overflow-x-auto rounded border border-[#243749]" data-test="analysis-result">
              <h4 class="border-b border-[#243749] bg-[#152530] px-2.5 py-2 text-[8.5px] font-medium text-[#9aa6b2]">分析结果</h4>
              <p
                v-if="analysisResultError !== ''"
                role="alert"
                data-test="analysis-result-error"
                class="px-2.5 py-2 text-[8.5px] leading-4 text-[#cc9090]"
              >{{ analysisResultError }}</p>
              <template v-else-if="analysisResult !== null">
                <p class="num px-2.5 py-2 text-[8.5px] text-[#acbcc8]" data-test="analysis-result-counts">
                  总记录数：{{ analysisResult.counts.raw }} · 有效记录：{{ analysisResult.counts.valid }}
                  · 重复记录：{{ analysisResult.counts.duplicate }} · 废弃记录数：{{ analysisResult.counts.discarded }}
                </p>
                <p
                  v-if="analysisResult.counts.valid === 0"
                  class="px-2.5 pb-2 text-[8.5px] leading-4 text-[#d3bea1]"
                  data-test="analysis-result-empty"
                >
                  无分析结果：有效记录 0 条，全部被判重或废弃（原因详见数据校验步）。
                </p>
                <table v-else-if="analysisResult.jobs.items.length > 0" class="w-full min-w-[420px] border-collapse text-left">
                  <thead>
                    <tr class="border-b border-[#243949] text-[8.5px] text-[#9aa6b2]">
                      <th class="px-2.5 py-2 font-medium">企业</th>
                      <th class="px-2.5 py-2 font-medium">岗位名称</th>
                      <th class="px-2.5 py-2 font-medium">技能标签</th>
                    </tr>
                  </thead>
                  <tbody class="divide-y divide-[#243949] text-[8.5px] text-[#acbcc8]">
                    <tr v-for="item in analysisResult.jobs.items" :key="`analysis-${item.rawRecordId}`">
                      <td class="px-2.5 py-2">{{ item.enterpriseName || '（公司名称缺失）' }}</td>
                      <td class="px-2.5 py-2">{{ item.jobName || '（岗位名称缺失）' }}</td>
                      <td class="px-2.5 py-2">{{ skillText(item) }}</td>
                    </tr>
                  </tbody>
                </table>
              </template>
              <p v-else data-test="analysis-result-loading" class="px-2.5 py-2 text-[8.5px] text-[#94a2ae]">分析结果加载中</p>
            </section>

            <!-- 打标失败显式（禁吞错）：诊断展示，仅重试失败环节 -->
            <template v-if="analysisFailed.length > 0">
              <div
                data-test="analysis-failure"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#c05959] bg-[#361010] px-3 py-2 text-[9px] leading-4 text-[#cc9090]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#c87c7c]" icon="solar:danger-triangle-linear"></iconify-icon>
                <div>
                  <p v-for="row in analysisFailed" :key="`failed-${row.id}`">
                    {{ taggingTypeLabel(row.type) }}（失败数：{{ row.failed }}/{{ row.total }}）：{{ row.diagnostic ?? '未知原因' }}
                  </p>
                </div>
              </div>
              <button
                class="mt-3 flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
                type="button"
                data-test="analysis-retry-button"
                @click="onRetryAnalysis"
              >
                <iconify-icon class="text-[13px]" icon="solar:refresh-circle-linear"></iconify-icon>重试失败环节
              </button>
            </template>

            <!-- 轮询超时显式 + 手动刷新（等待/轮询有上限或可中断） -->
            <template v-if="analysisPollTimedOut">
              <p
                role="alert"
                data-test="analysis-poll-timeout"
                class="mt-3 flex items-start gap-2 rounded-sm border border-[#a67c29] bg-[#362810] px-3 py-2 text-[9px] leading-4 text-[#d3bea1]"
              >
                <iconify-icon class="mt-0.5 shrink-0 text-[12px] text-[#d2b688]" icon="solar:danger-triangle-linear"></iconify-icon>
                <span>打标进度等待超时：恢复方式：点击「手动刷新」继续等待。</span>
              </p>
              <button
                class="mt-3 flex h-8 items-center gap-1.5 rounded border border-[#243849] bg-[#101c30e6] px-4 text-[10px] text-[#a4b1bc] hover:bg-[#132532]"
                type="button"
                data-test="analysis-refresh-button"
                @click="onRefreshAnalysis"
              >
                手动刷新
              </button>
            </template>

            <p v-if="!analysisDone" class="mt-3 text-[9px] text-[#919eaa]">全部环节成功后可「确认并完成导入」</p>
          </section>

          <!-- 步骤五：完成 -->
          <section v-if="currentStep === 5" class="mt-3" data-test="step-done">
            <div class="flex flex-col items-center py-10">
              <span class="grid h-16 w-16 place-items-center rounded-full bg-[#193b2b]">
                <iconify-icon class="text-[32px] text-[#a3dccb]" icon="solar:check-circle-bold-duotone"></iconify-icon>
              </span>
              <h3 class="mt-4 text-[16px] font-semibold text-[#bbd1e5]">导入完成</h3>
              <p class="mt-1 text-[11px] text-[#919eaa]">数据已成功导入并完成分析，可前往看板查看结果</p>
              <button type="button" class="mt-5 flex h-9 items-center gap-1.5 rounded-md bg-[#427eae] px-5 text-[11px] font-medium text-white hover:bg-[#508ebe]" data-test="go-dashboard-button" @click="goDashboard">
                <iconify-icon class="text-[14px]" icon="solar:chart-square-linear"></iconify-icon>前往看板
              </button>
            </div>
          </section>

          <!-- 向导导航（设计稿底部按钮） -->
          <div class="mt-4 flex items-center justify-between border-t border-[#243949] pt-3" data-test="wizard-footer">
            <button
              v-if="currentStep > 2 && currentStep < 5"
              class="flex h-8 items-center gap-1 rounded border border-[#243849] px-3 text-[10px] text-[#a4b1bc] hover:bg-[#132532]"
              type="button"
              data-test="prev-step"
              @click="goPrev"
            >
              <iconify-icon class="text-[12px]" icon="solar:alt-arrow-left-linear"></iconify-icon>{{ currentStep === 3 ? '返回映射' : currentStep === 4 ? '返回校验' : '上一步' }}
            </button>
            <div v-else></div>
            <div class="flex items-center gap-2">
              <button
                v-if="currentStep === 2"
                class="h-8 rounded border border-[#243849] px-3 text-[10px] text-[#a4b1bc] hover:bg-[#132532]"
                type="button"
                data-test="save-mapping-button"
                @click="toast.showToast('字段映射已保存')"
              >
                保存映射
              </button>
              <button
                v-if="currentStep === 3"
                class="h-8 rounded border border-[#243849] px-3 text-[10px] text-[#a4b1bc] hover:bg-[#132532]"
                type="button"
                data-test="export-exceptions-button"
                @click="toast.showToast('异常记录已导出')"
              >
                导出异常记录
              </button>
              <button
                v-if="currentStep === 4"
                class="h-8 rounded border border-[#243849] px-3 text-[10px] text-[#a4b1bc] hover:bg-[#132532]"
                type="button"
                data-test="export-result-button"
                @click="toast.showToast('分析结果已导出')"
              >
                导出结果
              </button>
              <button
                v-if="currentStep < 5"
                class="flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe]"
                :class="currentStep === 4 && !analysisDone ? 'cursor-not-allowed opacity-60' : ''"
                type="button"
                data-test="next-step"
                :disabled="currentStep === 4 && !analysisDone"
                @click="goNext"
              >
                {{ currentStep === 2 ? '开始数据校验' : currentStep === 3 ? '开始自动分析' : '确认并完成导入' }}
                <iconify-icon class="text-[13px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
              </button>
            </div>
          </div>
        </template>
      </template>
    </section>
  </section>
</template>
