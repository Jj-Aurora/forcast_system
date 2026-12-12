<!-- Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34] 专业调整页（tasks.md T316，来源 spec.md#REQ-24/REQ-25、spec.md#AC-30/31/34）
     生成参数（spec.md 术语表“专业调整建议”）：目标课程体系（学年+版本号）、分析依据周期（可多个季度合并分析）、
     建议范围（专业方向/课程内容/知识技能点，三类可多选）、补充说明；
     建议集中展示一卡一范围、优先级高/中/低，条数不足或超 10~14 条显式暴露（AC-30）；
     依据快照/本轮评审进度（三态计数）可查看（AC-31；调整影响评估等无后端接口的原型演示区块按 2026-12-10 裁决删除），依据不足不得以完整依据状态展示（REQ-25 异常场景）；
     采纳即生效、不采纳留痕，状态三态 待更新/已生效/不采纳（plan.md#2.3）；
     AC-34 标记：未采纳前新增内容显示待更新，采纳生效后显示新增标记，不显示“已更新”。
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） adjustments.html <main> 内容区 + 生成建议弹窗复刻（Tailwind 工具类 + solar:* 图标；
     原型 <style> 自定义类 .num/.content-scroll/.side-scroll 已由 App.vue 全局提供，无需重复定义）；
     原型脚本函数映射为 Vue 方法（filterRecommendations→filterRecommendations 页签前端过滤、toggleEvidence→toggleEvidence、
     acceptRecommendation→onReviewIntent('采纳')+reviewMajorSuggestion（PD-07 二次确认后真实落 Mock）、
     openGenerateModal/closeGenerateModal/generatePlan→openGenerateModal/closeGenerateModal/onGenerate
     （原型导出清单/加载全部为无后端接口的演示操作，按 2026-12-10 裁决删除，不伪造导出）。
     取舍（原型差异）：生成弹窗「来源导入批次」为 service 契约必填（INV-11 依据可追溯，原型无此字段），
     弹窗字段顺序为 目标课程体系→来源导入批次→分析依据周期→建议范围→补充说明（先选批次再选周期，2026-12-11 用户反馈）；
     「分析依据周期」以年份+起止季度双下拉选择（静态近年份），拼装「2026 Q1」/「2026 Q1-Q2」提交（REQ-24 可多个季度合并分析）；
     选中批次后按批次有效记录发布日期范围（ImportResultView.publishRange，2026-12-11 用户裁决）自动填充年份+起止季度，
     跨年按覆盖月份更多的一年截断、无范围/字段缺失（旧后端）/取数失败显式提示，手放下拉保留可手动调整；
     选中批次后同时提示该批次分析范围内公司清单/家数（ImportResultView.analysisCompanies，2026-12-11 用户裁决，
     REQ-24 分析范围仅限软数智云企业数据；缺字段/空/非空三分支均显式提示）；
     评审意见输入 / 不采纳按钮 / PD-07 二次确认为 spec.md#REQ-25 与测试锚点要求（原型未提供），按原型控件样式内嵌排版；
     生成进度（2026-12-12 用户反馈）：点击开始生成后展示不确定态进度条+已耗时（后端同步生成无中间进度端点，真实百分比不可得，
     禁伪造百分比冒充），生成期间禁用提交/取消/关闭防重复提交，失败显式展示并恢复可重试（plan.md#3.7 失败显式）。 -->
<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import {
  canReviewMajorSuggestion,
  generateMajorSuggestions,
  listMajorSuggestions,
  reviewMajorSuggestion,
  SUGGESTION_RANGES,
  type MajorSuggestionChangeItem,
  type MajorSuggestionDecision,
  type MajorSuggestionPriority,
  type MajorSuggestionReviewProgress,
  type MajorSuggestionStatus,
  type MajorSuggestionView,
  type SuggestionGenerationView,
  type SuggestionRange,
  type SuggestionRangeCode,
} from '../../services/adjustmentClient';
import { listCurricula, type CurriculumView } from '../../services/curriculumClient';
import { getImportResult, listImportTasks, importTaskStatusLabel } from '../../services/importClient';
import type { ImportResultView, ImportTaskView } from '../../types/import';

const toast = useToast();

/** 建议范围词表标签（spec.md 术语表“专业调整建议”：专业方向/课程内容/知识技能点） */
const RANGE_LABELS: Record<SuggestionRangeCode, string> = {
  MAJOR_DIRECTION: '专业方向',
  COURSE_CONTENT: '课程内容',
  SKILL_POINT: '知识技能点',
};

/** 建议优先级标签（spec.md#AC-30：高/中/低） */
const PRIORITY_LABELS: Record<MajorSuggestionPriority, string> = {
  HIGH: '高',
  MEDIUM: '中',
  LOW: '低',
};

/** 建议状态三态标签（plan.md#2.3：待更新/已生效/不采纳） */
const STATUS_LABELS: Record<MajorSuggestionStatus, string> = {
  PENDING_UPDATE: '待更新',
  EFFECTIVE: '已生效',
  NOT_ADOPTED: '不采纳',
};

/** 变更对象类型标签（plan.md#2.3 四类词表：课程体系/课程/课程模块/技能知识点） */
const CHANGE_TARGET_LABELS: Record<MajorSuggestionChangeItem['targetType'], string> = {
  CURRICULUM: '课程体系',
  COURSE: '课程',
  COURSE_MODULE: '课程模块',
  SKILL_KNOWLEDGE_POINT: '技能知识点',
};

/** 建议生成任务状态标签（plan.md#3.3 202 AI 任务） */
const GENERATION_STATUS_LABELS: Record<SuggestionGenerationView['taskStatus'], string> = {
  RUNNING: '生成中',
  SUCCEEDED: '已完成',
  FAILED: '失败',
};

/** 原型徽标配色映射（adjustments.html rec 卡片：范围/优先级/状态徽标） */
const RANGE_BADGE_CLASSES: Record<SuggestionRangeCode, string> = {
  MAJOR_DIRECTION: 'border border-[#243a49] bg-[#172a3d] text-[#9fc2db]',
  COURSE_CONTENT: 'border border-[#6561b7] bg-[#1c173d] text-[#9193bf]',
  SKILL_POINT: 'border border-[#244936] bg-[#193c28] text-[#a7ddcb]',
};
const PRIORITY_BADGE_CLASSES: Record<MajorSuggestionPriority, string> = {
  HIGH: 'bg-[#3d2017] text-[#d39a8b]',
  MEDIUM: 'bg-[#3d3017] text-[#d9bf9b]',
  LOW: 'bg-[#1e2a36] text-[#a2afbb]',
};
const STATUS_BADGE_CLASSES: Record<MajorSuggestionStatus, string> = {
  PENDING_UPDATE: 'border border-[#493c24] bg-[#3d2f17] text-[#d9bf9a]',
  EFFECTIVE: 'border border-[#24493a] bg-[#173d2c] text-[#a9decb]',
  NOT_ADOPTED: 'border border-[#243849] bg-[#212f36] text-[#98a3ad]',
};

function toUserMessage(error: unknown): string {
  // 错误含原因与恢复方式（PD-04 错误识别与帮助）；403/409/422/503 显式分类（plan.md#3.7 错误反馈），禁吞错
  if (error instanceof ApiError) {
    if (error.category === 'FORBIDDEN') return `无权限（服务端 403 拒绝）：${error.message}（恢复方式：返回授权功能）`;
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}（恢复方式：刷新最新数据后重试）`;
    if (error.status === 422) return `校验未通过：${error.message}（恢复方式：修正生成参数后重试）`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}（恢复方式：稍后重试）`;
    return `${error.message}（恢复方式：重试或联系管理员）`;
  }
  return `操作失败：${(error as Error).message}（恢复方式：重试或联系管理员）`;
}

// —— 生成参数（REQ-24：目标课程体系（学年+版本号）、分析依据周期、建议范围、补充说明）——
const curricula = ref<CurriculumView[]>([]);
// 目标课程体系：单下拉全称展示（2026-12-12 用户裁决 B，与课程页「课程体系筛选」文案一致），值为 curriculumId（REQ-24 学年+版本号定位不变）
const genCurriculumId = ref('');
// 分析依据周期（REQ-24 可多个季度合并分析）：年份+起止季度双下拉选择，拼装「2026 Q1」/「2026 Q1-Q2」
const genPeriodYear = ref('');
const genPeriodStart = ref('');
const genPeriodEnd = ref('');

/** 分析依据周期可选年份（静态近年份）与季度 */
const GEN_PERIOD_YEARS = ['2024', '2025', '2026', '2027', '2028'];
const GEN_PERIOD_QUARTERS = ['Q1', 'Q2', 'Q3', 'Q4'];

/** 起止季度拼装 analysisPeriod 标签："2026 Q1" / "2026 Q1-Q2"（后端 parseQuarterRange 格式契约） */
const genAnalysisPeriodLabel = computed<string>(() => {
  if (genPeriodYear.value === '' || genPeriodStart.value === '' || genPeriodEnd.value === '') return '';
  return genPeriodStart.value === genPeriodEnd.value
    ? `${genPeriodYear.value} ${genPeriodStart.value}`
    : `${genPeriodYear.value} ${genPeriodStart.value}-${genPeriodEnd.value}`;
});
const genImportId = ref('');
// 来源导入批次下拉数据源（INV-11 依据可追溯）：导入任务清单与加载失败诊断
const genImportOptions = ref<ImportTaskView[]>([]);
const genImportLoadError = ref('');
// —— 分析依据周期自动推导（2026-12-11 用户裁决）：选中批次后按批次有效记录发布日期范围自动填充的提示与诊断 ——
const genPeriodAutoHint = ref('');
const genPeriodAutoError = ref('');
const genImportCompaniesHint = ref('');
const genImportCompaniesError = ref('');
/** 请求序号：换批次后旧响应作废，只采纳最后一次选择的自动填充 */
let genImportRequestSeq = 0;
const genNotes = ref('');
const selectedRanges = ref<SuggestionRange[]>([]);
const genError = ref('');
const genResult = ref<SuggestionGenerationView | null>(null);
// —— 生成进度（2026-12-12 用户反馈：点击开始生成后加进度条）——
// 后端 POST /adjustments/suggestions/generation 同步生成、无中间进度端点（plan.md#3.3 202 任务），
// 真实百分比不可得：仅不确定态进度条 + 真实已耗时，禁伪造百分比冒充（宪法：不渲染假数据）
const genGenerating = ref(false);
const genElapsedSeconds = ref(0);
let genElapsedTimer: ReturnType<typeof setInterval> | null = null;

function startGenElapsedTimer(): void {
  stopGenElapsedTimer();
  genElapsedSeconds.value = 0;
  genElapsedTimer = setInterval(() => {
    genElapsedSeconds.value += 1;
  }, 1000);
}

function stopGenElapsedTimer(): void {
  if (genElapsedTimer !== null) {
    clearInterval(genElapsedTimer);
    genElapsedTimer = null;
  }
}

onUnmounted(stopGenElapsedTimer);

// —— 建议集中展示与本轮评审进度（REQ-25/AC-30/AC-31）——
const suggestionsLoading = ref(true);
const suggestionsError = ref('');
const suggestions = ref<MajorSuggestionView[]>([]);
const reviewProgress = ref<MajorSuggestionReviewProgress>({ pendingUpdate: 0, effective: 0, notAdopted: 0 });
const reviewComments = ref<Record<string, string>>({});
const reviewError = ref('');
/** 失败错误归属卡片（2026-12-12 用户报障：错误条渲染在列表底部视区外，误判「采纳点不了」；错误必须在出错卡片内显式可见） */
const reviewErrorId = ref<string | null>(null);
/** 采纳/不采纳为生效操作：PD-07 二次确认后才提交，确认前可取消不生效 */
const confirmingId = ref<string | null>(null);
const confirmingDecision = ref<MajorSuggestionDecision>('采纳');

// —— 原型交互（adjustments.html script）：筛选页签 / 依据展开收起 / 生成建议弹窗 ——
const activeCategory = ref<'all' | SuggestionRangeCode>('all');
const evidenceOpenMap = ref<Record<string, boolean>>({});
const generateModalOpen = ref(false);

const curriculumTarget = computed<CurriculumView | null>(
  () => curricula.value.find((item) => item.id === genCurriculumId.value) ?? null,
);

/** AC-30 每次生成 10~14 条，条数不足或超范围显式暴露 */
const countWarning = computed<string>(() => {
  const count = suggestions.value.length;
  return count > 0 && (count < 10 || count > 14)
    ? `本轮建议 ${count} 条，未落在每次生成 10~14 条范围，显式暴露不掩盖（AC-30）`
    : '';
});

/** 原型 filterRecommendations 等价：按建议范围页签前端过滤建议清单 */
const filteredSuggestions = computed<MajorSuggestionView[]>(() =>
  activeCategory.value === 'all'
    ? suggestions.value
    : suggestions.value.filter((item) => item.recommendedType === activeCategory.value),
);

const highPriorityCount = computed<number>(
  () => suggestions.value.filter((item) => item.priority === 'HIGH').length,
);

function rangeLabel(recommendedType: SuggestionRangeCode): string {
  return RANGE_LABELS[recommendedType];
}

function priorityLabel(priority: MajorSuggestionPriority): string {
  return PRIORITY_LABELS[priority];
}

function statusLabel(status: MajorSuggestionStatus): string {
  return STATUS_LABELS[status];
}

// Implements: [AC-34] AI 建议未采纳前新增内容显示待更新，采纳生效后显示新增标记，既有内容不显示“已更新”
function suggestionMarker(status: MajorSuggestionStatus): string {
  if (status === 'PENDING_UPDATE') return '待更新';
  if (status === 'EFFECTIVE') return '新增';
  return '';
}

function sourceBatches(item: MajorSuggestionView): string {
  const codes = (item.snapshot?.sourceImportBatches ?? []).map((batch) => batch.taskCode);
  return codes.length > 0 ? codes.join('、') : '（无）';
}

/** 变更对象类型中文（plan.md#2.3 四类词表）；词表外原样显式，不静默归类 */
function changeTargetLabel(targetType: MajorSuggestionChangeItem['targetType']): string {
  return CHANGE_TARGET_LABELS[targetType] ?? targetType;
}

/** 新增/修改（targetId 空=新增置 is_new=1，plan.md#2.3） */
function changeModeLabel(change: MajorSuggestionChangeItem): string {
  return change.targetId === null || change.targetId === '' ? '新增' : '修改';
}

/** 载荷摘要（行字段变更一览，plan.md#2.3 变更载荷=行字段映射） */
function changePayloadSummary(payload: MajorSuggestionChangeItem['changePayload']): string {
  const entries = Object.entries(payload ?? {});
  if (entries.length === 0) return '（无字段变更）';
  return entries
    .map(([key, value]) => `${key}：${Array.isArray(value) ? value.join('、') : String(value)}`)
    .join('；');
}

// Implements: [REQ-21] 「查看课程」带参定位（2026-12-12 采纳后可见性）：从变更明细推导 curriculumId/courseId，
//   跳转课程页自动选中目标（课程模块载荷 courseId、课程修改 targetId、课程新增载荷 curriculumId）；
//   推导不出则仅打开课程页，不伪造定位
function courseLinkTarget(item: MajorSuggestionView): { path: string; query: Record<string, string> } {
  const query: Record<string, string> = {};
  for (const change of item.changeItems ?? []) {
    const payload = change.changePayload ?? {};
    const payloadCourseId = payload.courseId;
    const payloadCurriculumId = payload.curriculumId;
    if (change.targetType === 'COURSE' && change.targetId !== null && change.targetId !== '' && query.courseId === undefined) {
      query.courseId = change.targetId;
    }
    if (change.targetType === 'COURSE_MODULE' && payloadCourseId != null && String(payloadCourseId) !== '' && query.courseId === undefined) {
      query.courseId = String(payloadCourseId);
    }
    if (change.targetType === 'CURRICULUM' && change.targetId !== null && change.targetId !== '' && query.curriculumId === undefined) {
      query.curriculumId = change.targetId;
    }
    if (change.targetType === 'COURSE' && payloadCurriculumId != null && String(payloadCurriculumId) !== '' && query.curriculumId === undefined) {
      query.curriculumId = String(payloadCurriculumId);
    }
  }
  return { path: '/curricula', query };
}

function categoryCount(code: SuggestionRangeCode): number {
  return suggestions.value.filter((item) => item.recommendedType === code).length;
}

/** 指标卡注脚（原型“新增 1 · 优化 1”类文案无数据来源，按真实列表优先级构成派生，不伪造数字） */
function categoryPriorityNote(code: SuggestionRangeCode): string {
  const items = suggestions.value.filter((item) => item.recommendedType === code);
  const count = (priority: MajorSuggestionPriority): number => items.filter((item) => item.priority === priority).length;
  return `高 ${count('HIGH')} · 中 ${count('MEDIUM')} · 低 ${count('LOW')}`;
}

function tabClass(category: 'all' | SuggestionRangeCode): string {
  return activeCategory.value === category
    ? 'rounded bg-[#427fad] px-2.5 py-1 text-[10px] font-medium text-white'
    : 'rounded px-2.5 py-1 text-[10px] text-[#a2afbb] hover:bg-[#538cbb]';
}

function filterRecommendations(category: 'all' | SuggestionRangeCode): void {
  activeCategory.value = category;
}

/** 原型 toggleEvidence 等价：展开/收起建议的数据依据与影响分析区块 */
function toggleEvidence(suggestionId: string): void {
  evidenceOpenMap.value[suggestionId] = evidenceOpenMap.value[suggestionId] !== true;
}

/** 原型 openGenerateModal/closeGenerateModal 等价：生成建议弹窗（常驻 DOM 仅切换展示） */
/** 来源导入批次下拉数据源（INV-11 依据可追溯）：导入任务清单（plan.md#3.3 GET /imports），加载失败显式暴露 */
async function loadGenImportOptions(): Promise<void> {
  try {
    genImportOptions.value = (await listImportTasks({ size: 50 })).items;
    genImportLoadError.value = '';
  } catch (error) {
    genImportLoadError.value = `导入批次清单加载失败：${(error as Error).message}`;
  }
}

// Implements: [REQ-24][INV-11] 分析依据周期自动推导（2026-12-11 用户裁决）：选中来源导入批次后按批次有效记录
// 发布日期范围（ImportResultView.publishRange，publish_time min/max）自动填充年份+起止季度；同年内取起止季度，
// 跨年按覆盖月份更多的一年截断（analysisPeriod 仅同年连续区间契约，plan.md#3.5）；手放下拉保留可手动调整，
// 跨年/无范围/取数失败均显式提示（失败显式，REQ-25 异常场景），不静默填充。
function quarterOfMonth(month: number): string {
  return GEN_PERIOD_QUARTERS[Math.floor((month - 1) / 3)];
}

async function onGenImportChange(event: Event): Promise<void> {
  const importId = (event.target as HTMLSelectElement).value;
  genImportRequestSeq += 1;
  const seq = genImportRequestSeq;
  genPeriodAutoHint.value = '';
  genPeriodAutoError.value = '';
  genImportCompaniesHint.value = '';
  genImportCompaniesError.value = '';
  if (importId.trim() === '') return;
  let publishRange: ImportResultView['publishRange'] | undefined;
  let analysisCompanies: string[] | undefined;
  try {
    ({ publishRange, analysisCompanies } = await getImportResult(importId, { page: 1, size: 1 }));
  } catch (error) {
    if (seq !== genImportRequestSeq) return;
    genPeriodAutoError.value = `批次数据范围获取失败：${toUserMessage(error)}，无法自动推导分析依据周期，请手动选择`;
    return;
  }
  if (seq !== genImportRequestSeq) return;
  // 分析范围内公司清单提示（2026-12-11 用户裁决，REQ-24 软数智云企业，INV-11 依据可追溯）：
  // 空/非空/缺字段（旧后端）三分支均显式提示；置于 publishRange 早退之前，缺字段场景两者可同时提示（失败显式）
  if (analysisCompanies === undefined) {
    genImportCompaniesError.value = '接口未返回 analysisCompanies 字段（后端版本可能未升级），无法提示批次分析范围内公司';
  } else if (analysisCompanies.length === 0) {
    genImportCompaniesHint.value = '该批次有效记录中无分析范围内公司（软数智云企业）';
  } else {
    genImportCompaniesHint.value = `分析范围内公司（软数智云企业，共 ${analysisCompanies.length} 家）：${analysisCompanies.join('、')}`;
  }
  if (publishRange === undefined) {
    // 旧后端未升级：响应体无 publishRange 字段（JSON 反序列化为 undefined），显式暴露不静默（失败显式）
    genPeriodAutoError.value = '接口未返回批次数据范围（publishRange 字段缺失，后端版本可能未升级），无法自动推导分析依据周期，请手动选择';
    return;
  }
  if (publishRange === null) {
    genPeriodAutoError.value = '该批次无发布日期范围（有效记录无发布日期），无法自动推导分析依据周期，请手动选择';
    return;
  }
  const min = /^(\d{4})-(\d{2})-\d{2}$/.exec(publishRange.min);
  const max = /^(\d{4})-(\d{2})-\d{2}$/.exec(publishRange.max);
  if (min === null || max === null) {
    genPeriodAutoError.value = `批次数据范围格式无法识别（${publishRange.min} ~ ${publishRange.max}），请手动选择分析依据周期`;
    return;
  }
  const minYear = min[1];
  const minMonth = Number(min[2]);
  const maxYear = max[1];
  const maxMonth = Number(max[2]);
  let year: string;
  let startQuarter: string;
  let endQuarter: string;
  let crossYearNote = '';
  if (minYear === maxYear) {
    year = minYear;
    startQuarter = quarterOfMonth(minMonth);
    endQuarter = quarterOfMonth(maxMonth);
  } else {
    // 跨年：取覆盖月份更多的一年截断（平月取较晚年份），显式提示跨年与截断结果
    const pickMaxYear = maxMonth >= 13 - minMonth;
    year = pickMaxYear ? maxYear : minYear;
    startQuarter = pickMaxYear ? 'Q1' : quarterOfMonth(minMonth);
    endQuarter = pickMaxYear ? quarterOfMonth(maxMonth) : 'Q4';
    crossYearNote = '（跨年批次，已按覆盖月份更多的一年截断）';
  }
  if (!GEN_PERIOD_YEARS.includes(year)) {
    genPeriodAutoError.value = `批次数据年份 ${year} 不在可选年份范围（${GEN_PERIOD_YEARS[0]}~${GEN_PERIOD_YEARS[GEN_PERIOD_YEARS.length - 1]}），无法自动推导分析依据周期，请手动选择`;
    return;
  }
  genPeriodYear.value = year;
  genPeriodStart.value = startQuarter;
  genPeriodEnd.value = endQuarter;
  genPeriodAutoHint.value = `已按批次数据范围（${publishRange.min} ~ ${publishRange.max}）自动填充分析依据周期「${genAnalysisPeriodLabel.value}」${crossYearNote}，可手动调整`;
}

function openGenerateModal(): void {
  generateModalOpen.value = true;
  genPeriodAutoHint.value = '';
  genPeriodAutoError.value = '';
  genImportCompaniesHint.value = '';
  genImportCompaniesError.value = '';
  genImportRequestSeq += 1; // 弹窗重开作废在途自动填充
  void loadGenImportOptions();
}

function closeGenerateModal(): void {
  generateModalOpen.value = false;
}

async function loadSuggestions(): Promise<void> {
  suggestionsLoading.value = true;
  suggestionsError.value = '';
  try {
    const view = await listMajorSuggestions();
    suggestions.value = view.items;
    reviewProgress.value = view.reviewProgress;
  } catch (error) {
    suggestionsError.value = toUserMessage(error);
  } finally {
    suggestionsLoading.value = false;
  }
}

// Implements: [REQ-24] [AC-30] 发起专业调整建议生成（原型 generatePlan 等价）：建议范围三类可多选经词表限定，必填不完整不静默提交
// 生成进度（2026-12-12 用户反馈）：生成中展示不确定态进度条+已耗时，禁用提交/取消/关闭防重复提交，失败显式恢复可重试
async function onGenerate(): Promise<void> {
  if (genGenerating.value) return; // 生成中防重复提交（按钮已禁用，逻辑兜底）
  genError.value = '';
  genResult.value = null;
  const target = curriculumTarget.value;
  const ranges = SUGGESTION_RANGES.filter((range) => selectedRanges.value.includes(range));
  if (target === null || genImportId.value.trim() === '' || genAnalysisPeriodLabel.value === '' || ranges.length === 0) {
    genError.value =
      '生成参数必填不完整（目标课程体系（学年+版本号）、来源导入批次、分析依据周期、建议范围（三类可多选）），不静默提交';
    return;
  }
  if (GEN_PERIOD_QUARTERS.indexOf(genPeriodEnd.value) < GEN_PERIOD_QUARTERS.indexOf(genPeriodStart.value)) {
    genError.value = '分析依据周期区间非法（起始季度晚于结束季度），请重新选择';
    return;
  }
  genGenerating.value = true;
  startGenElapsedTimer();
  try {
    genResult.value = await generateMajorSuggestions({
      curriculumId: target.id,
      importId: genImportId.value.trim(),
      analysisPeriod: genAnalysisPeriodLabel.value,
      recommendedTypes: [...ranges],
      notes: genNotes.value.trim() === '' ? undefined : genNotes.value.trim(),
    });
  } catch (error) {
    genError.value = toUserMessage(error);
    return;
  } finally {
    genGenerating.value = false;
    stopGenElapsedTimer();
  }
  // 原型 generatePlan：关闭弹窗 + showToast 反馈（文案照搬原型）
  closeGenerateModal();
  toast.showToast(`已按「${target.academicYear} ${target.versionNo}」课程体系生成建议，正在比对技能点`);
  await loadSuggestions();
}

// Implements: [PD-07] 采纳/不采纳为生效操作：先进入二次确认（原生按钮可键盘完成），确认后才提交
function onReviewIntent(item: MajorSuggestionView, decision: MajorSuggestionDecision): void {
  reviewError.value = '';
  reviewErrorId.value = null;
  confirmingId.value = item.id;
  confirmingDecision.value = decision;
}

function onReviewCancel(): void {
  confirmingId.value = null;
}

function onReviewConfirm(item: MajorSuggestionView): Promise<void> {
  confirmingId.value = null;
  return onReview(item, confirmingDecision.value);
}

// Implements: [REQ-25] [AC-31] 专业负责人采纳或不采纳（原型 acceptRecommendation 等价）：采纳后生效结果可见、不采纳留痕（plan.md#2.3 三态）
async function onReview(item: MajorSuggestionView, decision: MajorSuggestionDecision): Promise<void> {
  reviewError.value = '';
  reviewErrorId.value = null;
  let updated: MajorSuggestionView;
  try {
    updated = await reviewMajorSuggestion(item.id, {
      decision,
      comment: reviewComments.value[item.id] ?? null,
      version: item.version,
    });
  } catch (error) {
    // 409 版本冲突显式分类：失败保持待更新可评审，不覆盖并发变更（plan.md#2.7/plan.md#3.7）
    reviewError.value = toUserMessage(error);
    reviewErrorId.value = item.id;
    return;
  }
  const index = suggestions.value.findIndex((suggestion) => suggestion.id === updated.id);
  if (index >= 0) suggestions.value.splice(index, 1, updated);
  // 本轮评审进度随评审推进（AC-31 三态计数，plan.md#2.3）
  reviewProgress.value = {
    pendingUpdate: Math.max(0, reviewProgress.value.pendingUpdate - 1),
    effective: reviewProgress.value.effective + (updated.status === 'EFFECTIVE' ? 1 : 0),
    notAdopted: reviewProgress.value.notAdopted + (updated.status === 'NOT_ADOPTED' ? 1 : 0),
  };
  // 原型 acceptRecommendation：采纳成功 showToast 反馈（文案照搬原型）
  if (decision === '采纳') toast.showToast('建议已采纳，已同步至培养方案修订任务');
}

onMounted(() => {
  void loadSuggestions();
  void loadGenImportOptions();
  void (async () => {
    try {
      curricula.value = await listCurricula();
      // 原型生成表单默认展示课程体系取值：默认取第一套课程体系
      if (curricula.value.length > 0 && genCurriculumId.value === '') {
        genCurriculumId.value = curricula.value[0].id;
      }
    } catch (error) {
      genError.value = toUserMessage(error);
    }
  })();
});
</script>

<template>
  <section>
    <!-- 页头（原型 main 顶部：培养方案决策标签 + 标题 + 导出清单/生成新建议） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#9daab7]">
          <span class="rounded-sm bg-[#172a3d] px-2 py-1 font-medium text-[#a1c2db]">培养方案决策</span>
          <span>产业分析结果 → 专业、课程、技能点</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#c1d3e7]">2027 级专业动态调整建议</h1>
        <p class="mt-1.5 text-[12px] text-[#9eaab5]">
          依据 2026 年第三季度长三角软件产业岗位与技能分析结果生成，经院内评审、校级审定后进入培养方案修订。
        </p>
      </div>
      <div class="flex items-center gap-2">
        <button
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]"
          type="button"
          data-test="open-generate-button"
          @click="openGenerateModal"
        >
          <iconify-icon class="text-[14px]" icon="solar:magic-stick-3-linear"></iconify-icon>生成新建议
        </button>
      </div>
    </section>

    <!-- 生成结果（REQ-24 202 任务结果）：弹窗关闭后仍可见，批次/任务状态/建议条数显式 -->
    <p
      v-if="genResult !== null"
      class="mt-3 rounded-md border border-[#243849] bg-[#172a3d] px-4 py-2.5 text-[11px] text-[#b1cbdf]"
      data-test="gen-result"
      aria-live="polite"
    >
      批次：{{ genResult.batchCode }} / 任务状态：{{ GENERATION_STATUS_LABELS[genResult.taskStatus] }} / 建议条数：{{ genResult.suggestionCount }}
    </p>

    <!-- 指标卡（原型 4 卡；数字按真实建议列表派生，注脚不伪造） -->
    <section class="mt-4 grid grid-cols-4 gap-3.5">
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#9daab7]">建议总数</span>
          <span class="rounded-sm bg-[#172b3d] px-1.5 py-0.5 text-[8px] text-[#9dbbcf]">{{ suggestions.length }}</span>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#bfd3e7]">{{ suggestions.length }}<span class="ml-1 text-[9px] font-normal text-[#919eab]">条</span></div>
        <div class="mt-1 text-[9px] text-[#8d9aa7]">高优先级 {{ highPriorityCount }} 条</div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#9daab7]">专业方向</span>
          <iconify-icon class="text-[16px] text-[#91bad5]" icon="solar:route-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#bfd3e7]">{{ categoryCount('MAJOR_DIRECTION') }}<span class="ml-1 text-[9px] font-normal text-[#919eab]">项</span></div>
        <div class="mt-1 text-[9px] text-[#8d9aa7]">{{ categoryPriorityNote('MAJOR_DIRECTION') }}</div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#9daab7]">课程调整</span>
          <iconify-icon class="text-[16px] text-[#8490c1]" icon="solar:book-2-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#bfd3e7]">{{ categoryCount('COURSE_CONTENT') }}<span class="ml-1 text-[9px] font-normal text-[#919eab]">门</span></div>
        <div class="mt-1 text-[9px] text-[#8d9aa7]">{{ categoryPriorityNote('COURSE_CONTENT') }}</div>
      </div>
      <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#9daab7]">知识技能点</span>
          <iconify-icon class="text-[16px] text-[#a2dcd4]" icon="solar:checklist-minimalistic-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#bfd3e7]">{{ categoryCount('SKILL_POINT') }}<span class="ml-1 text-[9px] font-normal text-[#919eab]">组</span></div>
        <div class="mt-1 text-[9px] text-[#8d9aa7]">{{ categoryPriorityNote('SKILL_POINT') }}</div>
      </div>
    </section>

    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- 调整建议清单（原型左栏 rec 卡片列表） -->
      <div class="col-span-12 xl:col-span-8">
        <div data-test="suggestions-section" class="overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)]">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#243749] px-4 py-3">
            <div>
              <h3 class="text-[13px] font-semibold text-[#bbd1e5]">调整建议清单</h3>
              <p class="mt-0.5 text-[10px] text-[#8d9ba8]">按建议类型筛选，点击“查看依据”展开数据支撑</p>
            </div>
            <span class="text-[9px] text-[#8f9ca8]" data-test="visible-count">已显示 {{ filteredSuggestions.length }} / {{ suggestions.length }} 条</span>
          </div>
          <p v-if="countWarning !== ''" class="border-b border-[#243749] bg-[#3d2f17] px-4 py-2 text-[10px] text-[#d9bf9a]" role="alert" data-test="count-warning">{{ countWarning }}</p>
          <!-- 原型 filterRecommendations：建议范围页签（全部/专业方向/课程内容/知识技能点） -->
          <div class="flex flex-wrap items-center gap-1 border-b border-[#243749] bg-[#1d2a37] px-4 py-2">
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('all')" @click="filterRecommendations('all')">全部 {{ suggestions.length }}</button>
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('MAJOR_DIRECTION')" @click="filterRecommendations('MAJOR_DIRECTION')">专业方向 {{ categoryCount('MAJOR_DIRECTION') }}</button>
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('COURSE_CONTENT')" @click="filterRecommendations('COURSE_CONTENT')">课程内容 {{ categoryCount('COURSE_CONTENT') }}</button>
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('SKILL_POINT')" @click="filterRecommendations('SKILL_POINT')">知识技能点 {{ categoryCount('SKILL_POINT') }}</button>
          </div>
          <div class="space-y-3 bg-[#1b2a39] p-3">
            <p v-if="suggestionsLoading" class="m-0 px-1 text-[10px] text-[#8d9ba8]">加载中</p>
            <p v-if="suggestionsError !== ''" class="m-0 rounded-md border border-[#c05959] bg-[#3d1717] px-3 py-2 text-[10px] text-[#d59191]" role="alert" data-test="suggestions-error">{{ suggestionsError }}</p>
            <p v-if="!suggestionsLoading && suggestionsError === '' && suggestions.length === 0" class="m-0 rounded-md bg-[#101c30e6] px-3 py-6 text-center text-[10px] text-[#8d9ba8]" data-test="suggestions-empty">
              暂无专业调整建议
            </p>

            <!-- 建议卡片（原型 rec-card：一卡一范围、优先级高/中/低、依据快照/影响评估/评审） -->
            <article
              v-for="item in filteredSuggestions"
              :key="item.id"
              class="rec-card overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6]"
              data-test="suggestion-card"
            >
              <div class="p-4">
                <div class="flex items-start justify-between gap-3">
                  <div class="flex flex-wrap items-center gap-2">
                    <span class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium" :class="RANGE_BADGE_CLASSES[item.recommendedType]" data-test="suggestion-range">{{ rangeLabel(item.recommendedType) }}</span>
                    <span class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium" :class="PRIORITY_BADGE_CLASSES[item.priority]" data-test="suggestion-priority">{{ priorityLabel(item.priority) }}优先级</span>
                    <span v-if="suggestionMarker(item.status) !== ''" class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium" :class="item.status === 'EFFECTIVE' ? 'bg-[#183c28] text-[#a9decc]' : 'bg-[#3d3017] text-[#d9bf9b]'" data-test="suggestion-marker">{{ suggestionMarker(item.status) }}</span>
                    <span class="text-[9px] text-[#8896a5]" data-test="suggestion-code">建议编号 {{ item.suggestionCode }}</span>
                  </div>
                  <span class="shrink-0 rounded-sm px-2 py-0.5 text-[9px] font-medium" :class="STATUS_BADGE_CLASSES[item.status]" data-test="suggestion-status">{{ statusLabel(item.status) }}</span>
                </div>
                <h4 class="mt-2.5 text-[14px] font-semibold text-[#bbd2e5]">{{ item.title }}</h4>
                <p class="mt-1.5 text-[10.5px] leading-5 text-[#a1aeb9]">{{ item.description }}</p>
                <!-- Implements: [REQ-25] [INV-11] 依据快照可追溯（岗位需求总数、来源导入批次） -->
                <div class="mt-2.5 flex flex-wrap gap-1.5" data-test="suggestion-basis">
                  <span class="rounded-sm bg-[#182c3c] px-2 py-1 text-[9px] text-[#a0b8c8]">岗位需求总数 {{ item.snapshot?.jobDemandTotal ?? '—' }}</span>
                  <span class="rounded-sm bg-[#182c3c] px-2 py-1 text-[9px] text-[#a0b8c8]">来源导入批次 {{ sourceBatches(item) }}</span>
                  <span class="rounded-sm bg-[#182c3c] px-2 py-1 text-[9px] text-[#a0b8c8]">模型置信度 {{ item.aiConfidence }}%</span>
                </div>
                <!-- Implements: [REQ-25] 依据不足不得以完整依据状态展示 -->
                <p class="mt-2 text-[9.5px] font-medium" :class="item.basisSufficient ? 'text-[#a8decb]' : 'text-[#d39a8b]'" data-test="suggestion-basis-sufficiency">
                  {{ item.basisSufficient ? '依据充分' : `依据不足：${item.basisInsufficientReason ?? '原因未提供'}` }}
                </p>
                <!-- Implements: [plan.md#2.3][2026-12-12 方案 A] 变更明细（对象类型中文/新增/修改/载荷摘要；空=显式无变更明细，不冒充生效） -->
                <div class="mt-2.5 rounded-sm border border-[#243849] bg-[#172a3d] px-2.5 py-2" data-test="suggestion-change-items">
                  <div class="text-[9px] font-semibold text-[#a8c6da]">变更明细</div>
                  <p v-if="(item.changeItems ?? []).length === 0" class="m-0 mt-1 text-[9px] text-[#8d9ba8]" data-test="change-items-empty">
                    无变更明细（采纳仅记录决策，不改动课程数据）
                  </p>
                  <ul v-else class="m-0 mt-1 list-none space-y-1 p-0">
                    <li v-for="(change, index) in item.changeItems" :key="index" class="text-[9px] text-[#a3b9c8]" data-test="change-item">
                      <span class="rounded-sm bg-[#172b3d] px-1.5 py-0.5 font-medium text-[#a1c5db]" data-test="change-item-type">{{ changeTargetLabel(change.targetType) }}</span>
                      <span
                        class="ml-1 rounded-sm px-1.5 py-0.5 font-medium"
                        :class="changeModeLabel(change) === '新增' ? 'bg-[#183c28] text-[#a9decc]' : 'bg-[#3d3017] text-[#d9bf9b]'"
                        data-test="change-item-mode"
                      >{{ changeModeLabel(change) }}</span>
                      <span v-if="change.targetId !== null && change.targetId !== ''" class="ml-1 text-[#8f9ba6]">#{{ change.targetId }}</span>
                      <span class="ml-1" data-test="change-item-payload">{{ changePayloadSummary(change.changePayload) }}</span>
                    </li>
                  </ul>
                </div>
                <div class="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-[#243949] pt-2.5">
                  <span class="text-[9px] text-[#8f9ba6]">
                    责任单位：{{ item.responsibleUnit }} · 目标年级：{{ item.targetGrade }} ·
                    <span data-test="suggestion-affected">{{ item.affectedDesc }}</span>
                  </span>
                  <div class="flex items-center gap-1.5">
                    <button
                      class="rounded border border-[#243849] px-2.5 py-1 text-[9px] text-[#a3b8c7] hover:bg-[#223f51]"
                      type="button"
                      data-test="evidence-toggle"
                      @click="toggleEvidence(item.id)"
                    >{{ evidenceOpenMap[item.id] ? '收起依据' : '查看依据' }}</button>
                    <router-link
                      v-if="!canReviewMajorSuggestion(item.status)"
                      class="rounded border border-[#24493e] px-2.5 py-1 text-[9px] text-[#a8decc] hover:bg-[#235039]"
                      :to="courseLinkTarget(item)"
                      data-test="view-course-link"
                    >查看课程</router-link>
                  </div>
                </div>
                <!-- Implements: [REQ-25] [AC-31] 评审（原型 acceptRecommendation 等价：采纳/不采纳 + PD-07 二次确认） -->
                <section v-if="canReviewMajorSuggestion(item.status)" class="mt-3 rounded-sm border border-dashed border-[#243849] px-3 py-2.5" data-test="review-form">
                  <label class="flex items-center gap-2 text-[10px] font-medium text-[#a6b6c2]">
                    评审意见
                    <input
                      v-model="reviewComments[item.id]"
                      data-test="review-comment"
                      class="h-7 flex-1 rounded border border-[#243849] bg-[#101c30e6] px-2 text-[10px] text-[#b3c5d4] outline-none"
                    />
                  </label>
                  <div class="mt-2 flex flex-wrap items-center gap-1.5">
                    <button
                      class="rounded bg-[#427fad] px-2.5 py-1 text-[9px] font-medium text-white hover:bg-[#528fbc]"
                      type="button"
                      data-test="adopt-button"
                      @click="onReviewIntent(item, '采纳')"
                    >采纳建议</button>
                    <button
                      class="rounded border border-[#243849] px-2.5 py-1 text-[9px] text-[#a3b8c7] hover:bg-[#223f51]"
                      type="button"
                      data-test="reject-button"
                      @click="onReviewIntent(item, '不采纳')"
                    >不采纳</button>
                  </div>
                  <!-- Implements: [PD-07] 采纳/不采纳为生效操作：二次确认可键盘完成（原生按钮），可取消不生效 -->
                  <template v-if="confirmingId === item.id">
                    <div class="mt-2 rounded-sm border border-[#493c24] bg-[#3d2f17] px-2.5 py-2">
                      <p class="m-0 text-[10px] text-[#decaa7]" role="alert" data-test="review-confirm-text">
                        确认「{{ confirmingDecision }}」该建议？
                        {{ confirmingDecision === '采纳' ? '采纳后直接生效并标记「新增」。' : '不采纳将关闭该建议并保留评审留痕。' }}
                      </p>
                      <div class="mt-2 flex items-center gap-1.5">
                        <button class="rounded bg-[#427fad] px-2.5 py-1 text-[9px] font-medium text-white hover:bg-[#528fbc]" type="button" data-test="confirm-review-button" @click="onReviewConfirm(item)">
                          确认{{ confirmingDecision }}
                        </button>
                        <button class="rounded border border-[#243849] px-2.5 py-1 text-[9px] text-[#a3b8c7] hover:bg-[#223f51]" type="button" data-test="cancel-review-button" @click="onReviewCancel">取消</button>
                      </div>
                    </div>
                  </template>
                  <!-- 失败显式（plan.md#3.7 禁吞错）：错误在出错卡片评审区内可见，不落在列表底部视区外 -->
                  <p
                    v-if="reviewErrorId === item.id && reviewError !== ''"
                    class="m-0 mt-2 rounded-sm border border-[#c05959] bg-[#3d1717] px-2.5 py-2 text-[10px] text-[#d59191]"
                    role="alert"
                    data-test="review-error"
                  >{{ reviewError }}</p>
                </section>
                <!-- 不采纳留痕：状态、评审意见与评审人可追溯（tasks.md T316 完成判据） -->
                <p v-if="item.reviewedAt !== null" class="mt-2 text-[9px] text-[#9aa7b2]" data-test="review-trace">
                  评审留痕：{{ item.reviewedBy ?? '—' }} / {{ item.reviewedAt }} / {{ item.reviewComment ?? '（未填写评审意见）' }}
                </p>
              </div>
              <!-- 原型 toggleEvidence：数据依据与影响分析区块（展开/收起） -->
              <div v-if="evidenceOpenMap[item.id] === true" class="border-t border-[#243849] bg-[#172d3d] px-4 py-3" data-test="evidence-panel">
                <div class="text-[10px] font-semibold text-[#a8c6da]">数据依据与影响分析</div>
                <div class="mt-2 grid grid-cols-3 gap-2">
                  <div class="rounded-sm border border-[#243a49] bg-[#101c30e6] p-2">
                    <div class="text-[9px] text-[#919fab]">岗位需求总数</div>
                    <div class="num mt-1 text-[13px] font-semibold text-[#b5d0e3]">{{ item.snapshot?.jobDemandTotal ?? '—' }}</div>
                    <div class="text-[8px] text-[#a8decb]">{{ item.basisSummary }}</div>
                  </div>
                  <div class="rounded-sm border border-[#243a49] bg-[#101c30e6] p-2">
                    <div class="text-[9px] text-[#919fab]">来源导入批次</div>
                    <div class="num mt-1 text-[13px] font-semibold text-[#b5d0e3]">{{ sourceBatches(item) }}</div>
                    <div class="text-[8px] text-[#d1bb9d]">依据可追溯（INV-11）</div>
                  </div>
                  <div class="rounded-sm border border-[#243a49] bg-[#101c30e6] p-2">
                    <div class="text-[9px] text-[#919fab]">模型置信度</div>
                    <div class="num mt-1 text-[13px] font-semibold text-[#b5d0e3]">{{ item.aiConfidence }}%</div>
                    <div class="text-[8px]" :class="item.basisSufficient ? 'text-[#9fbfd1]' : 'text-[#d39a8b]'">{{ item.basisSufficient ? '依据充分' : '依据不足' }}</div>
                  </div>
                </div>
                <div class="mt-2 flex flex-wrap items-center gap-3 text-[9px] text-[#9aa7b2]">
                  <span>依据来源：{{ item.basisSource }}</span>
                  <span>模型置信度 <strong class="text-[#a1c5db]">{{ item.aiConfidence }}%</strong></span>
                  <router-link class="text-[#9dc1da] hover:underline" to="/analysis/jobs">打开分析依据</router-link>
                </div>
              </div>
            </article>
          </div>
          <div class="flex items-center justify-between border-t border-[#243749] px-4 py-2.5 text-[9px] text-[#8d9aa6]">
            <span>已显示当前筛选条件下的建议，其余建议可通过类型页签查看</span>
          </div>
        </div>
      </div>

      <!-- 右栏：本轮评审进度（真实三态计数，AC-31） -->
      <div class="col-span-12 space-y-4 xl:col-span-4">
        <!-- Implements: [REQ-25] [AC-31] 本轮评审进度（待更新/已生效/不采纳三态计数） -->
        <article class="rounded-md border border-[#243749] bg-[#101c30e6] p-4" data-test="progress-section">
          <div class="flex items-center gap-2">
            <div class="h-4 w-1 rounded-full bg-[#182e3f]"></div>
            <h3 class="text-[13px] font-semibold text-[#bbd1e5]">评审进度</h3>
          </div>
          <p class="mt-3 flex flex-wrap items-center gap-1.5 rounded-sm bg-[#192e3b] px-2.5 py-2 text-[9px] text-[#a0b0bd]" data-test="progress-text" aria-live="polite">
            本轮评审进度：待更新 {{ reviewProgress.pendingUpdate }} / 已生效 {{ reviewProgress.effective }} / 不采纳 {{ reviewProgress.notAdopted }}
          </p>
        </article>
      </div>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#243749] pt-3 text-[9px] text-[#8f9ba7]">
      <span>产业数据库与人才需求预测系统 · 专业动态调整建议</span>
      <span>建议结果需经学术委员会审定后方可执行 · 2027 级培养方案</span>
    </footer>

    <!-- 生成建议弹窗（原型 generateModal：常驻 DOM 仅切换展示） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#182c3f]/40 p-6"
      :class="generateModalOpen ? 'flex' : 'hidden'"
      :aria-hidden="generateModalOpen ? 'false' : 'true'"
      data-test="generate-modal"
    >
      <div class="w-full max-w-[520px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-center justify-between border-b border-[#243849] px-5 py-3.5">
          <div>
            <h3 class="text-[14px] font-semibold text-[#bbd1e5]">生成专业动态调整建议</h3>
            <p class="mt-0.5 text-[10px] text-[#8f9ca8]">基于最新产业分析结果生成 2027 级调整建议</p>
          </div>
          <button
            class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#263c4c] disabled:cursor-not-allowed disabled:opacity-50"
            type="button"
            aria-label="关闭生成弹窗"
            data-test="close-generate-button"
            :disabled="genGenerating"
            @click="closeGenerateModal"
          >
            <iconify-icon class="text-[18px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="p-5" data-test="generation-form">
          <div class="space-y-3">
            <div>
              <label class="text-[10px] font-medium text-[#a6b6c2]">目标课程体系</label>
              <select
                v-model="genCurriculumId"
                data-test="gen-target-curriculum"
                class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none"
                title="选择目标课程体系（学年+版本号）"
                aria-label="目标课程体系（学年+版本号）"
              >
                <option v-for="item in curricula" :key="item.id" :value="item.id">
                  {{ item.majorName }} · {{ item.academicYear }} 学年 · {{ item.versionNo }}
                </option>
              </select>
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#a6b6c2]" for="gen-import-id">来源导入批次（依据可追溯 INV-11）</label>
              <select
                id="gen-import-id"
                v-model="genImportId"
                data-test="gen-import-id"
                class="mt-1.5 h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none"
                @change="onGenImportChange"
              >
                <option value="" disabled>选择导入批次</option>
                <option v-for="task in genImportOptions" :key="task.id" :value="task.id">
                  {{ `#${task.id} · ${task.fileName}（${importTaskStatusLabel(task.importStatus)}）` }}
                </option>
              </select>
              <p v-if="genImportLoadError !== ''" class="mt-1 text-[9px] text-[#d29089]" data-test="gen-import-load-error">
                {{ genImportLoadError }}
              </p>
              <p v-else-if="genImportOptions.length === 0" class="mt-1 text-[9px] text-[#9aa7b2]" data-test="gen-import-empty">
                暂无导入批次，请先在「数据导入」完成导入（INV-11 依据可追溯）
              </p>
              <p v-if="genImportCompaniesHint !== ''" class="mt-1 text-[9px] text-[#9aa7b2]" data-test="gen-import-companies-hint">
                {{ genImportCompaniesHint }}
              </p>
              <p v-if="genImportCompaniesError !== ''" class="mt-1 text-[9px] text-[#d29089]" role="alert" data-test="gen-import-companies-error">
                {{ genImportCompaniesError }}
              </p>
              <p v-if="genPeriodAutoHint !== ''" class="mt-1 text-[9px] text-[#9aa7b2]" data-test="gen-period-auto-hint">
                {{ genPeriodAutoHint }}
              </p>
              <p v-if="genPeriodAutoError !== ''" class="mt-1 text-[9px] text-[#d29089]" role="alert" data-test="gen-period-auto-error">
                {{ genPeriodAutoError }}
              </p>
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#a6b6c2]">分析依据周期（可多个季度合并分析）</label>
              <div class="mt-1.5 grid grid-cols-3 gap-2">
                <select
                  v-model="genPeriodYear"
                  data-test="gen-period-year"
                  class="h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none"
                  title="选择分析依据周期的年份"
                  aria-label="分析依据周期（年份）"
                >
                  <option value="">选择年份</option>
                  <option v-for="year in GEN_PERIOD_YEARS" :key="year" :value="year">{{ year }}</option>
                </select>
                <select
                  v-model="genPeriodStart"
                  data-test="gen-period-start"
                  class="h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none"
                  title="选择起始季度"
                  aria-label="分析依据周期（起始季度）"
                >
                  <option value="">起始季度</option>
                  <option v-for="quarter in GEN_PERIOD_QUARTERS" :key="quarter" :value="quarter">{{ quarter }}</option>
                </select>
                <select
                  v-model="genPeriodEnd"
                  data-test="gen-period-end"
                  class="h-8 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none"
                  title="选择结束季度"
                  aria-label="分析依据周期（结束季度）"
                >
                  <option value="">结束季度</option>
                  <option v-for="quarter in GEN_PERIOD_QUARTERS" :key="quarter" :value="quarter">{{ quarter }}</option>
                </select>
              </div>
              <p class="mt-1 text-[9px] text-[#9aa7b2]" data-test="gen-period-preview">
                {{ genAnalysisPeriodLabel === '' ? '请选择年份与起止季度' : `将按「${genAnalysisPeriodLabel}」合并分析` }}
              </p>
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#a6b6c2]">建议范围</label>
              <div class="mt-1.5 grid grid-cols-2 gap-2 text-[10px] text-[#a9b9c6]">
                <label v-for="range in SUGGESTION_RANGES" :key="range" class="flex items-center gap-2 rounded border border-[#243849] bg-[#172a3d] px-2.5 py-2">
                  <input type="checkbox" data-test="gen-range" :value="range" v-model="selectedRanges" class="accent-[#a3c3dc]" />{{ range }}
                </label>
              </div>
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#a6b6c2]" for="gen-notes">补充说明</label>
              <textarea
                id="gen-notes"
                v-model="genNotes"
                data-test="gen-notes"
                rows="3"
                class="mt-1.5 w-full rounded border border-[#243849] bg-[#101c30e6] px-2.5 py-2 text-[10px] text-[#b3c5d4] outline-none"
                placeholder="例如：优先考虑 AI 协同开发与数据治理方向，兼顾现有师资结构"
              ></textarea>
            </div>
          </div>
          <p v-if="genError !== ''" class="mt-3 rounded-sm border border-[#c05959] bg-[#3d1717] px-3 py-2 text-[10px] text-[#d59191]" role="alert" data-test="gen-error">{{ genError }}</p>
          <div v-if="!genGenerating" class="mt-4 flex items-center justify-between rounded-sm bg-[#172a3d] px-3 py-2 text-[9px] text-[#9aa7b2]">
            <span>预计生成 10—14 条建议，耗时约 20 秒</span>
          </div>
          <!-- 生成进度（2026-12-12 用户反馈）：不确定态进度条 + 真实已耗时；后端同步生成无中间进度端点，禁伪造百分比冒充 -->
          <div
            v-else
            class="mt-4 rounded-sm border border-[#243849] bg-[#172a3d] px-3 py-2.5"
            data-test="gen-progress"
            role="status"
            aria-live="polite"
          >
            <div class="flex items-center justify-between text-[9px] text-[#a0b8c8]">
              <span data-test="gen-progress-label">正在生成建议（AI 分析中），生成期间请勿重复提交</span>
              <span class="num" data-test="gen-progress-elapsed">已耗时 {{ genElapsedSeconds }} 秒</span>
            </div>
            <div class="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-[#1b2b39]">
              <div class="gen-progress-indeterminate h-full w-1/3 rounded-full bg-[#182e3f]" data-test="gen-progress-bar"></div>
            </div>
            <p class="mt-1 text-[8.5px] text-[#8d9ba8]">生成为同步任务、无中间进度接口，此进度条为不确定态，不代表完成百分比</p>
          </div>
          <div class="mt-4 flex justify-end gap-2">
            <button
              class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#223f51] disabled:cursor-not-allowed disabled:opacity-50"
              type="button"
              data-test="cancel-generate-button"
              :disabled="genGenerating"
              @click="closeGenerateModal"
            >取消</button>
            <button
              class="flex h-8 items-center gap-1.5 rounded bg-[#427eae] px-4 text-[10px] font-medium text-white hover:bg-[#508ebe] disabled:cursor-not-allowed disabled:opacity-50"
              type="button"
              data-test="gen-submit-button"
              :disabled="genGenerating"
              @click="onGenerate"
            >
              <iconify-icon class="text-[13px]" icon="solar:magic-stick-3-linear"></iconify-icon>开始生成
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
/* 生成进度条不确定态动画（2026-12-12 用户反馈）：后端无中间进度接口，滑动条不代表完成百分比 */
.gen-progress-indeterminate {
  animation: gen-progress-slide 1.2s ease-in-out infinite;
}

@keyframes gen-progress-slide {
  0% {
    transform: translateX(-100%);
  }

  100% {
    transform: translateX(300%);
  }
}
</style>
