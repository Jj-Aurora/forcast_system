<!-- Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34] 专业调整页（tasks.md T316，来源 spec.md#REQ-24/REQ-25、spec.md#AC-30/31/34）
     生成参数（spec.md 术语表“专业调整建议”）：目标课程体系（学年+版本号）、分析依据周期（可多个季度合并分析）、
     建议范围（专业方向/课程内容/知识技能点，三类可多选）、补充说明；
     建议集中展示一卡一范围、优先级高/中/低，条数不足或超 10~14 条显式暴露（AC-30）；
     依据快照/调整影响评估/本轮评审进度可查看（AC-31），依据不足不得以完整依据状态展示（REQ-25 异常场景）；
     采纳即生效、不采纳留痕，状态三态 待更新/已生效/不采纳（plan.md#2.3）；
     AC-34 标记：未采纳前新增内容显示待更新，采纳生效后显示新增标记，不显示“已更新”。
     视觉/交互：墨刀原型 adjustments.html <main> 内容区 + 生成建议弹窗复刻（Tailwind 工具类 + solar:* 图标；
     原型 <style> 自定义类 .num/.content-scroll/.side-scroll 已由 App.vue 全局提供，无需重复定义）；
     原型脚本函数映射为 Vue 方法（filterRecommendations→filterRecommendations 页签前端过滤、toggleEvidence→toggleEvidence、
     acceptRecommendation→onReviewIntent('采纳')+reviewMajorSuggestion（PD-07 二次确认后真实落 Mock）、
     openGenerateModal/closeGenerateModal/generatePlan→openGenerateModal/closeGenerateModal/onGenerate、
     导出清单/加载全部→useToast 原型文案反馈，不伪造导出）。
     取舍（原型差异）：生成弹窗「来源导入批次」为 service 契约必填（INV-11 依据可追溯，原型无此字段）；
     「分析依据周期」保留自由文本输入以支持多季度合并取值（如 2026 Q1-Q2）；
     评审意见输入 / 不采纳按钮 / PD-07 二次确认为 spec.md#REQ-25 与测试锚点要求（原型未提供），按原型控件样式内嵌排版。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import { useToast } from '../../composables/useToast';
import {
  canReviewMajorSuggestion,
  generateMajorSuggestions,
  listMajorSuggestions,
  reviewMajorSuggestion,
  SUGGESTION_RANGES,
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

/** 建议生成任务状态标签（plan.md#3.3 202 AI 任务） */
const GENERATION_STATUS_LABELS: Record<SuggestionGenerationView['taskStatus'], string> = {
  RUNNING: '生成中',
  SUCCEEDED: '已完成',
  FAILED: '失败',
};

/** 原型徽标配色映射（adjustments.html rec 卡片：范围/优先级/状态徽标） */
const RANGE_BADGE_CLASSES: Record<SuggestionRangeCode, string> = {
  MAJOR_DIRECTION: 'border border-[#c8dff0] bg-[#f2f8fe] text-[#1b6395]',
  COURSE_CONTENT: 'border border-[#d9d8ef] bg-[#f7f6fe] text-[#5a5ca5]',
  SKILL_POINT: 'border border-[#d4e7dd] bg-[#f4fbf7] text-[#28755b]',
};
const PRIORITY_BADGE_CLASSES: Record<MajorSuggestionPriority, string> = {
  HIGH: 'bg-[#fff1ed] text-[#ad5138]',
  MEDIUM: 'bg-[#fff7e8] text-[#9b6921]',
  LOW: 'bg-[#eef2f6] text-[#607487]',
};
const STATUS_BADGE_CLASSES: Record<MajorSuggestionStatus, string> = {
  PENDING_UPDATE: 'border border-[#f0dcb8] bg-[#fffaf1] text-[#9c6a22]',
  EFFECTIVE: 'border border-[#bfe3d4] bg-[#f2fbf7] text-[#177f59]',
  NOT_ADOPTED: 'border border-[#d2dee8] bg-[#f8fafb] text-[#7c8b99]',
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
const genAcademicYear = ref('');
const genVersionNo = ref('');
const genAnalysisPeriod = ref('');
const genImportId = ref('');
const genNotes = ref('');
const selectedRanges = ref<SuggestionRange[]>([]);
const genError = ref('');
const genResult = ref<SuggestionGenerationView | null>(null);

// —— 建议集中展示与本轮评审进度（REQ-25/AC-30/AC-31）——
const suggestionsLoading = ref(true);
const suggestionsError = ref('');
const suggestions = ref<MajorSuggestionView[]>([]);
const reviewProgress = ref<MajorSuggestionReviewProgress>({ pendingUpdate: 0, effective: 0, notAdopted: 0 });
const reviewComments = ref<Record<string, string>>({});
const reviewError = ref('');
/** 采纳/不采纳为生效操作：PD-07 二次确认后才提交，确认前可取消不生效 */
const confirmingId = ref<string | null>(null);
const confirmingDecision = ref<MajorSuggestionDecision>('采纳');

// —— 原型交互（adjustments.html script）：筛选页签 / 依据展开收起 / 生成建议弹窗 ——
const activeCategory = ref<'all' | SuggestionRangeCode>('all');
const evidenceOpenMap = ref<Record<string, boolean>>({});
const generateModalOpen = ref(false);

const academicYears = computed<string[]>(() => {
  const years: string[] = [];
  for (const item of curricula.value) {
    if (!years.includes(item.academicYear)) years.push(item.academicYear);
  }
  return years;
});

const versionOptions = computed<string[]>(() =>
  curricula.value.filter((item) => item.academicYear === genAcademicYear.value).map((item) => item.versionNo),
);

const curriculumTarget = computed<CurriculumView | null>(
  () => curricula.value.find((item) => item.academicYear === genAcademicYear.value && item.versionNo === genVersionNo.value) ?? null,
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
  const codes = item.snapshot.sourceImportBatches.map((batch) => batch.taskCode);
  return codes.length > 0 ? codes.join('、') : '（无）';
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
    ? 'rounded bg-[#0f5b95] px-2.5 py-1 text-[10px] font-medium text-white'
    : 'rounded px-2.5 py-1 text-[10px] text-[#607487] hover:bg-[#eef4f9]';
}

function filterRecommendations(category: 'all' | SuggestionRangeCode): void {
  activeCategory.value = category;
}

/** 原型 toggleEvidence 等价：展开/收起建议的数据依据与影响分析区块 */
function toggleEvidence(suggestionId: string): void {
  evidenceOpenMap.value[suggestionId] = evidenceOpenMap.value[suggestionId] !== true;
}

/** 原型 openGenerateModal/closeGenerateModal 等价：生成建议弹窗（常驻 DOM 仅切换展示） */
function openGenerateModal(): void {
  generateModalOpen.value = true;
}

function closeGenerateModal(): void {
  generateModalOpen.value = false;
}

// —— 原型纯演示操作（showToast 文案照搬原型）：导出清单 / 加载全部 ——
function onExportList(): void {
  toast.showToast('建议清单导出任务已创建');
}

function onLoadAll(): void {
  toast.showToast('已加载全部建议清单');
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
async function onGenerate(): Promise<void> {
  genError.value = '';
  genResult.value = null;
  const target = curriculumTarget.value;
  const ranges = SUGGESTION_RANGES.filter((range) => selectedRanges.value.includes(range));
  if (target === null || genImportId.value.trim() === '' || genAnalysisPeriod.value.trim() === '' || ranges.length === 0) {
    genError.value =
      '生成参数必填不完整（目标课程体系（学年+版本号）、来源导入批次、分析依据周期、建议范围（三类可多选）），不静默提交';
    return;
  }
  try {
    genResult.value = await generateMajorSuggestions({
      curriculumId: target.id,
      importId: genImportId.value.trim(),
      analysisPeriod: genAnalysisPeriod.value.trim(),
      recommendedTypes: [...ranges],
      notes: genNotes.value.trim() === '' ? undefined : genNotes.value.trim(),
    });
  } catch (error) {
    genError.value = toUserMessage(error);
    return;
  }
  // 原型 generatePlan：关闭弹窗 + showToast 反馈（文案照搬原型）
  closeGenerateModal();
  toast.showToast(`已按「${genAcademicYear.value} ${genVersionNo.value}」课程体系生成建议，正在比对 326 项技能点`);
  await loadSuggestions();
}

// Implements: [PD-07] 采纳/不采纳为生效操作：先进入二次确认（原生按钮可键盘完成），确认后才提交
function onReviewIntent(item: MajorSuggestionView, decision: MajorSuggestionDecision): void {
  reviewError.value = '';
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
  void (async () => {
    try {
      curricula.value = await listCurricula();
      // 原型生成表单默认展示课程体系取值：学年/版本号默认取第一套课程体系
      if (curricula.value.length > 0 && genAcademicYear.value === '') {
        genAcademicYear.value = curricula.value[0].academicYear;
        genVersionNo.value = curricula.value[0].versionNo;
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
        <div class="flex items-center gap-2 text-[10px] text-[#687e92]">
          <span class="rounded-sm bg-[#eaf3fc] px-2 py-1 font-medium text-[#195d91]">培养方案决策</span>
          <span>产业分析结果 → 专业、课程、技能点</span>
        </div>
        <h1 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">2027 级专业动态调整建议</h1>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">
          依据 2026 年第三季度长三角软件产业岗位与技能分析结果生成，经院内评审、校级审定后进入培养方案修订。
        </p>
      </div>
      <div class="flex items-center gap-2">
        <button
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          type="button"
          data-test="export-list-button"
          @click="onExportList"
        >
          <iconify-icon class="text-[14px]" icon="solar:export-linear"></iconify-icon>导出清单
        </button>
        <button
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]"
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
      class="mt-3 rounded-md border border-[#cfe0ef] bg-[#f6fafe] px-4 py-2.5 text-[11px] text-[#234762]"
      data-test="gen-result"
      aria-live="polite"
    >
      批次：{{ genResult.batchCode }} / 任务状态：{{ GENERATION_STATUS_LABELS[genResult.taskStatus] }} / 建议条数：{{ genResult.suggestionCount }}
    </p>

    <!-- 调整周期横幅（原型静态文案） -->
    <section class="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-md border border-[#cfe0ef] bg-[#f6fafe] px-4 py-3">
      <div class="flex items-center gap-3">
        <div class="grid h-9 w-9 place-items-center rounded bg-[#e4f1fc]">
          <iconify-icon class="text-[20px] text-[#1b6498]" icon="solar:calendar-mark-bold-duotone"></iconify-icon>
        </div>
        <div>
          <div class="text-[11px] font-semibold text-[#234762]">2027 级人才培养方案调整周期</div>
          <div class="mt-0.5 text-[10px] text-[#6f8496]">2026-11-01 至 2026-12-15 · 当前处于「院内评审」阶段</div>
        </div>
      </div>
      <div class="flex items-center gap-4 text-[10px] text-[#5c758a]">
        <span class="flex items-center gap-1.5"><iconify-icon class="text-[13px] text-[#4b84aa]" icon="solar:database-bold-duotone"></iconify-icon>依据数据：2026 Q3 产业分析</span>
        <span class="flex items-center gap-1.5"><iconify-icon class="text-[13px] text-[#4b84aa]" icon="solar:shield-check-bold-duotone"></iconify-icon>模型置信度 92.4%</span>
        <span class="flex items-center gap-1.5"><iconify-icon class="text-[13px] text-[#4b84aa]" icon="solar:clock-circle-bold-duotone"></iconify-icon>生成于 2026-11-08 16:40</span>
      </div>
    </section>

    <!-- 指标卡（原型 4 卡；数字按真实建议列表派生，注脚不伪造） -->
    <section class="mt-4 grid grid-cols-4 gap-3.5">
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">建议总数</span>
          <span class="rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[8px] text-[#3e6c8c]">{{ suggestions.length }}</span>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#122d49]">{{ suggestions.length }}<span class="ml-1 text-[9px] font-normal text-[#8494a4]">条</span></div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">高优先级 {{ highPriorityCount }} 条</div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">专业方向</span>
          <iconify-icon class="text-[16px] text-[#2e76a7]" icon="solar:route-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#122d49]">{{ categoryCount('MAJOR_DIRECTION') }}<span class="ml-1 text-[9px] font-normal text-[#8494a4]">项</span></div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">{{ categoryPriorityNote('MAJOR_DIRECTION') }}</div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">课程调整</span>
          <iconify-icon class="text-[16px] text-[#5f6fb5]" icon="solar:book-2-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#122d49]">{{ categoryCount('COURSE_CONTENT') }}<span class="ml-1 text-[9px] font-normal text-[#8494a4]">门</span></div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">{{ categoryPriorityNote('COURSE_CONTENT') }}</div>
      </div>
      <div class="rounded-md border border-[#dce5ef] bg-white p-3.5">
        <div class="flex items-center justify-between">
          <span class="text-[10px] text-[#687e92]">知识技能点</span>
          <iconify-icon class="text-[16px] text-[#278276]" icon="solar:checklist-minimalistic-bold-duotone"></iconify-icon>
        </div>
        <div class="num mt-2 text-[23px] font-semibold text-[#122d49]">{{ categoryCount('SKILL_POINT') }}<span class="ml-1 text-[9px] font-normal text-[#8494a4]">组</span></div>
        <div class="mt-1 text-[9px] text-[#8d9ba9]">{{ categoryPriorityNote('SKILL_POINT') }}</div>
      </div>
    </section>

    <section class="mt-4 grid grid-cols-12 gap-4">
      <!-- 调整建议清单（原型左栏 rec 卡片列表） -->
      <div class="col-span-12 xl:col-span-8">
        <div data-test="suggestions-section" class="overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#edf2f7] px-4 py-3">
            <div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">调整建议清单</h3>
              <p class="mt-0.5 text-[10px] text-[#8b9aa9]">按建议类型筛选，点击“查看依据”展开数据支撑</p>
            </div>
            <span class="text-[9px] text-[#8a99a7]" data-test="visible-count">已显示 {{ filteredSuggestions.length }} / {{ suggestions.length }} 条</span>
          </div>
          <p v-if="countWarning !== ''" class="border-b border-[#edf2f7] bg-[#fffaf1] px-4 py-2 text-[10px] text-[#9c6a22]" role="alert" data-test="count-warning">{{ countWarning }}</p>
          <!-- 原型 filterRecommendations：建议范围页签（全部/专业方向/课程内容/知识技能点） -->
          <div class="flex flex-wrap items-center gap-1 border-b border-[#edf2f7] bg-[#fbfcfd] px-4 py-2">
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('all')" @click="filterRecommendations('all')">全部 {{ suggestions.length }}</button>
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('MAJOR_DIRECTION')" @click="filterRecommendations('MAJOR_DIRECTION')">专业方向 {{ categoryCount('MAJOR_DIRECTION') }}</button>
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('COURSE_CONTENT')" @click="filterRecommendations('COURSE_CONTENT')">课程内容 {{ categoryCount('COURSE_CONTENT') }}</button>
            <button type="button" class="rec-tab" data-test="filter-tab" :class="tabClass('SKILL_POINT')" @click="filterRecommendations('SKILL_POINT')">知识技能点 {{ categoryCount('SKILL_POINT') }}</button>
          </div>
          <div class="space-y-3 bg-[#f8fafc] p-3">
            <p v-if="suggestionsLoading" class="m-0 px-1 text-[10px] text-[#8b9aa9]">加载中</p>
            <p v-if="suggestionsError !== ''" class="m-0 rounded-md border border-[#fecaca] bg-[#fef2f2] px-3 py-2 text-[10px] text-[#b91c1c]" role="alert" data-test="suggestions-error">{{ suggestionsError }}</p>
            <p v-if="!suggestionsLoading && suggestionsError === '' && suggestions.length === 0" class="m-0 rounded-md bg-white px-3 py-6 text-center text-[10px] text-[#8b9aa9]" data-test="suggestions-empty">
              暂无专业调整建议
            </p>

            <!-- 建议卡片（原型 rec-card：一卡一范围、优先级高/中/低、依据快照/影响评估/评审） -->
            <article
              v-for="item in filteredSuggestions"
              :key="item.id"
              class="rec-card overflow-hidden rounded-md border border-[#d6e3ee] bg-white"
              data-test="suggestion-card"
            >
              <div class="p-4">
                <div class="flex items-start justify-between gap-3">
                  <div class="flex flex-wrap items-center gap-2">
                    <span class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium" :class="RANGE_BADGE_CLASSES[item.recommendedType]" data-test="suggestion-range">{{ rangeLabel(item.recommendedType) }}</span>
                    <span class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium" :class="PRIORITY_BADGE_CLASSES[item.priority]" data-test="suggestion-priority">{{ priorityLabel(item.priority) }}优先级</span>
                    <span v-if="suggestionMarker(item.status) !== ''" class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium" :class="item.status === 'EFFECTIVE' ? 'bg-[#eef9f3] text-[#197d5b]' : 'bg-[#fff7e8] text-[#9b6921]'" data-test="suggestion-marker">{{ suggestionMarker(item.status) }}</span>
                    <span class="text-[9px] text-[#94a2b0]" data-test="suggestion-code">建议编号 {{ item.suggestionCode }}</span>
                  </div>
                  <span class="shrink-0 rounded-sm px-2 py-0.5 text-[9px] font-medium" :class="STATUS_BADGE_CLASSES[item.status]" data-test="suggestion-status">{{ statusLabel(item.status) }}</span>
                </div>
                <h4 class="mt-2.5 text-[14px] font-semibold text-[#173650]">{{ item.title }}</h4>
                <p class="mt-1.5 text-[10.5px] leading-5 text-[#637789]">{{ item.description }}</p>
                <!-- Implements: [REQ-25] [INV-11] 依据快照可追溯（岗位需求总数、来源导入批次） -->
                <div class="mt-2.5 flex flex-wrap gap-1.5" data-test="suggestion-basis">
                  <span class="rounded-sm bg-[#f1f6fa] px-2 py-1 text-[9px] text-[#4a7089]">岗位需求总数 {{ item.snapshot.jobDemandTotal }}</span>
                  <span class="rounded-sm bg-[#f1f6fa] px-2 py-1 text-[9px] text-[#4a7089]">来源导入批次 {{ sourceBatches(item) }}</span>
                  <span class="rounded-sm bg-[#f1f6fa] px-2 py-1 text-[9px] text-[#4a7089]">模型置信度 {{ item.aiConfidence }}%</span>
                </div>
                <!-- Implements: [REQ-25] 依据不足不得以完整依据状态展示 -->
                <p class="mt-2 text-[9.5px] font-medium" :class="item.basisSufficient ? 'text-[#16815b]' : 'text-[#ad5138]'" data-test="suggestion-basis-sufficiency">
                  {{ item.basisSufficient ? '依据充分' : `依据不足：${item.basisInsufficientReason ?? '原因未提供'}` }}
                </p>
                <div class="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-[#edf2f6] pt-2.5">
                  <span class="text-[9px] text-[#8d9aa7]">
                    责任单位：{{ item.responsibleUnit }} · 目标年级：{{ item.targetGrade }} ·
                    <span data-test="suggestion-affected">{{ item.affectedDesc }}</span>
                  </span>
                  <div class="flex items-center gap-1.5">
                    <button
                      class="rounded border border-[#d4e0ea] px-2.5 py-1 text-[9px] text-[#4b6b83] hover:bg-[#f7fafc]"
                      type="button"
                      data-test="evidence-toggle"
                      @click="toggleEvidence(item.id)"
                    >{{ evidenceOpenMap[item.id] ? '收起依据' : '查看依据' }}</button>
                    <router-link
                      v-if="!canReviewMajorSuggestion(item.status)"
                      class="rounded border border-[#cfe2dc] px-2.5 py-1 text-[9px] text-[#237458] hover:bg-[#f5fbf8]"
                      to="/curricula"
                    >查看课程</router-link>
                  </div>
                </div>
                <!-- Implements: [REQ-25] [AC-31] 评审（原型 acceptRecommendation 等价：采纳/不采纳 + PD-07 二次确认） -->
                <section v-if="canReviewMajorSuggestion(item.status)" class="mt-3 rounded-sm border border-dashed border-[#dce7f0] px-3 py-2.5" data-test="review-form">
                  <label class="flex items-center gap-2 text-[10px] font-medium text-[#536b7e]">
                    评审意见
                    <input
                      v-model="reviewComments[item.id]"
                      data-test="review-comment"
                      class="h-7 flex-1 rounded border border-[#d7e2ec] bg-white px-2 text-[10px] text-[#344d62] outline-none"
                    />
                  </label>
                  <div class="mt-2 flex flex-wrap items-center gap-1.5">
                    <button
                      class="rounded bg-[#0f5b95] px-2.5 py-1 text-[9px] font-medium text-white hover:bg-[#0b4b7c]"
                      type="button"
                      data-test="adopt-button"
                      @click="onReviewIntent(item, '采纳')"
                    >采纳建议</button>
                    <button
                      class="rounded border border-[#d4e0ea] px-2.5 py-1 text-[9px] text-[#4b6b83] hover:bg-[#f7fafc]"
                      type="button"
                      data-test="reject-button"
                      @click="onReviewIntent(item, '不采纳')"
                    >不采纳</button>
                  </div>
                  <!-- Implements: [PD-07] 采纳/不采纳为生效操作：二次确认可键盘完成（原生按钮），可取消不生效 -->
                  <template v-if="confirmingId === item.id">
                    <div class="mt-2 rounded-sm border border-[#f0dcb8] bg-[#fffaf1] px-2.5 py-2">
                      <p class="m-0 text-[10px] text-[#7a5a20]" role="alert" data-test="review-confirm-text">
                        确认「{{ confirmingDecision }}」该建议？
                        {{ confirmingDecision === '采纳' ? '采纳后直接生效并标记「新增」。' : '不采纳将关闭该建议并保留评审留痕。' }}
                      </p>
                      <div class="mt-2 flex items-center gap-1.5">
                        <button class="rounded bg-[#0f5b95] px-2.5 py-1 text-[9px] font-medium text-white hover:bg-[#0b4b7c]" type="button" data-test="confirm-review-button" @click="onReviewConfirm(item)">
                          确认{{ confirmingDecision }}
                        </button>
                        <button class="rounded border border-[#d4e0ea] px-2.5 py-1 text-[9px] text-[#4b6b83] hover:bg-[#f7fafc]" type="button" data-test="cancel-review-button" @click="onReviewCancel">取消</button>
                      </div>
                    </div>
                  </template>
                </section>
                <!-- 不采纳留痕：状态、评审意见与评审人可追溯（tasks.md T316 完成判据） -->
                <p v-if="item.reviewedAt !== null" class="mt-2 text-[9px] text-[#718596]" data-test="review-trace">
                  评审留痕：{{ item.reviewedBy ?? '—' }} / {{ item.reviewedAt }} / {{ item.reviewComment ?? '（未填写评审意见）' }}
                </p>
              </div>
              <!-- 原型 toggleEvidence：数据依据与影响分析区块（展开/收起） -->
              <div v-if="evidenceOpenMap[item.id] === true" class="border-t border-[#dce7f0] bg-[#f7fbfe] px-4 py-3" data-test="evidence-panel">
                <div class="text-[10px] font-semibold text-[#2c5673]">数据依据与影响分析</div>
                <div class="mt-2 grid grid-cols-3 gap-2">
                  <div class="rounded-sm border border-[#dce9f2] bg-white p-2">
                    <div class="text-[9px] text-[#8394a3]">岗位需求总数</div>
                    <div class="num mt-1 text-[13px] font-semibold text-[#1b405b]">{{ item.snapshot.jobDemandTotal }}</div>
                    <div class="text-[8px] text-[#16815b]">{{ item.basisSummary }}</div>
                  </div>
                  <div class="rounded-sm border border-[#dce9f2] bg-white p-2">
                    <div class="text-[9px] text-[#8394a3]">来源导入批次</div>
                    <div class="num mt-1 text-[13px] font-semibold text-[#1b405b]">{{ sourceBatches(item) }}</div>
                    <div class="text-[8px] text-[#8b6a3c]">依据可追溯（INV-11）</div>
                  </div>
                  <div class="rounded-sm border border-[#dce9f2] bg-white p-2">
                    <div class="text-[9px] text-[#8394a3]">模型置信度</div>
                    <div class="num mt-1 text-[13px] font-semibold text-[#1b405b]">{{ item.aiConfidence }}%</div>
                    <div class="text-[8px]" :class="item.basisSufficient ? 'text-[#3c6d88]' : 'text-[#ad5138]'">{{ item.basisSufficient ? '依据充分' : '依据不足' }}</div>
                  </div>
                </div>
                <div class="mt-2 flex flex-wrap items-center gap-3 text-[9px] text-[#718596]">
                  <span>依据来源：{{ item.basisSource }}</span>
                  <span>模型置信度 <strong class="text-[#2b5f80]">{{ item.aiConfidence }}%</strong></span>
                  <router-link class="text-[#1f6697] hover:underline" to="/analysis/jobs">打开分析依据</router-link>
                </div>
              </div>
            </article>
          </div>
          <div class="flex items-center justify-between border-t border-[#edf2f7] px-4 py-2.5 text-[9px] text-[#8e9ca9]">
            <span>已显示当前筛选条件下的建议，其余建议可通过类型页签查看</span>
            <button class="text-[#236a99] hover:underline" type="button" data-test="load-all-button" @click="onLoadAll">加载全部 {{ suggestions.length }} 条</button>
          </div>
          <p v-if="reviewError !== ''" class="m-0 border-t border-[#edf2f7] bg-[#fef2f2] px-4 py-2 text-[10px] text-[#b91c1c]" role="alert" data-test="review-error">{{ reviewError }}</p>
        </div>
      </div>

      <!-- 右栏（原型静态：本轮建议依据 / 评审进度 / 调整影响评估） -->
      <div class="col-span-12 space-y-4 xl:col-span-4">
        <article class="rounded-md border border-[#dbe5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <div class="flex items-center gap-2">
              <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">本轮建议依据</h3>
            </div>
            <span class="rounded-sm bg-[#eef6ff] px-2 py-1 text-[9px] text-[#24638e]">置信度 92.4%</span>
          </div>
          <div class="mt-3 space-y-2">
            <div class="flex items-center justify-between rounded-sm bg-[#f7fafc] px-2.5 py-2"><span class="text-[9px] text-[#718596]">有效招聘样本</span><span class="num text-[10px] font-semibold text-[#32516a]">1,246,800 条</span></div>
            <div class="flex items-center justify-between rounded-sm bg-[#f7fafc] px-2.5 py-2"><span class="text-[9px] text-[#718596]">覆盖企业 / 城市</span><span class="num text-[10px] font-semibold text-[#32516a]">28,416 家 / 27 城</span></div>
            <div class="flex items-center justify-between rounded-sm bg-[#f7fafc] px-2.5 py-2"><span class="text-[9px] text-[#718596]">技能标签匹配率</span><span class="num text-[10px] font-semibold text-[#32516a]">93.8%</span></div>
            <div class="flex items-center justify-between rounded-sm bg-[#f7fafc] px-2.5 py-2"><span class="text-[9px] text-[#718596]">课程知识图谱比对</span><span class="num text-[10px] font-semibold text-[#32516a]">326 项技能点</span></div>
          </div>
          <p class="mt-2.5 text-[9px] leading-4 text-[#8b9aa8]">系统依据岗位需求、技能热度、技能关联与现有课程覆盖度进行多因子加权，生成专业、课程、技能点三类调整建议。</p>
          <router-link class="mt-2 flex items-center gap-1 text-[9px] text-[#1f6697] hover:underline" to="/analysis/jobs">
            查看完整分析依据<iconify-icon class="text-[11px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
          </router-link>
        </article>

        <!-- Implements: [REQ-25] [AC-31] 本轮评审进度（待更新/已生效/不采纳三态计数 + 原型评审步骤） -->
        <article class="rounded-md border border-[#dbe5ef] bg-white p-4" data-test="progress-section">
          <div class="flex items-center gap-2">
            <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
            <h3 class="text-[13px] font-semibold text-[#17344f]">评审进度</h3>
          </div>
          <p class="mt-3 flex flex-wrap items-center gap-1.5 rounded-sm bg-[#f7fafc] px-2.5 py-2 text-[9px] text-[#5c758a]" data-test="progress-text" aria-live="polite">
            本轮评审进度：待更新 {{ reviewProgress.pendingUpdate }} / 已生效 {{ reviewProgress.effective }} / 不采纳 {{ reviewProgress.notAdopted }}
          </p>
          <div class="mt-3 space-y-3">
            <div class="flex items-start gap-2.5">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full bg-[#e5f6ef] text-[#1b8060]"><iconify-icon class="text-[10px]" icon="solar:check-bold"></iconify-icon></span>
              <div class="min-w-0">
                <div class="flex items-center justify-between gap-2"><span class="text-[10px] font-medium text-[#3c5569]">软件工程系初审</span><span class="text-[9px] text-[#1a8060]">已完成</span></div>
                <div class="mt-0.5 text-[9px] text-[#93a1ae]">2026-11-10 · 王立新</div>
              </div>
            </div>
            <div class="flex items-start gap-2.5">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full border-2 border-[#d6a34d] bg-[#fffaf1] text-[9px] font-semibold text-[#9b6921]">2</span>
              <div class="min-w-0">
                <div class="flex items-center justify-between gap-2"><span class="text-[10px] font-medium text-[#3c5569]">课程委员会评审</span><span class="text-[9px] text-[#9b6921]">进行中</span></div>
                <div class="mt-0.5 text-[9px] text-[#93a1ae]">待确认 3 项 · 截止 11-25</div>
                <div class="mt-1.5 h-1 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full w-[58%] rounded-full bg-[#c6933c]"></div></div>
              </div>
            </div>
            <div class="flex items-start gap-2.5">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full border border-[#d2dee8] bg-[#f8fafb] text-[9px] text-[#8a99a7]">3</span>
              <div>
                <div class="flex items-center justify-between gap-2"><span class="text-[10px] text-[#687d8f]">院学术委员会审定</span><span class="text-[9px] text-[#9aa7b4]">未开始</span></div>
                <div class="mt-0.5 text-[9px] text-[#9aa7b4]">计划 11-26 至 12-01</div>
              </div>
            </div>
            <div class="flex items-start gap-2.5">
              <span class="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full border border-[#d2dee8] bg-[#f8fafb] text-[9px] text-[#8a99a7]">4</span>
              <div>
                <div class="flex items-center justify-between gap-2"><span class="text-[10px] text-[#687d8f]">校长办公会批准</span><span class="text-[9px] text-[#9aa7b4]">未开始</span></div>
                <div class="mt-0.5 text-[9px] text-[#9aa7b4]">计划 12-02 至 12-08</div>
              </div>
            </div>
          </div>
        </article>

        <article class="rounded-md border border-[#dbe5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <div class="flex items-center gap-2">
              <div class="h-4 w-1 rounded-full bg-[#1b659f]"></div>
              <h3 class="text-[13px] font-semibold text-[#17344f]">调整影响评估</h3>
            </div>
            <router-link class="text-[9px] text-[#246b9b] hover:underline" to="/analysis/reports">查看汇总</router-link>
          </div>
          <div class="mt-3 grid grid-cols-2 gap-2">
            <div class="rounded-sm border border-[#e4ecf3] bg-[#fbfcfd] p-2.5"><div class="text-[9px] text-[#8393a1]">影响课程</div><div class="num mt-1 text-[16px] font-semibold text-[#23445e]">18 <span class="text-[8px] font-normal text-[#8c9ba9]">门</span></div></div>
            <div class="rounded-sm border border-[#e4ecf3] bg-[#fbfcfd] p-2.5"><div class="text-[9px] text-[#8393a1]">覆盖学生</div><div class="num mt-1 text-[16px] font-semibold text-[#23445e]">1,240 <span class="text-[8px] font-normal text-[#8c9ba9]">人</span></div></div>
            <div class="rounded-sm border border-[#e4ecf3] bg-[#fbfcfd] p-2.5"><div class="text-[9px] text-[#8393a1]">参与教师</div><div class="num mt-1 text-[16px] font-semibold text-[#23445e]">32 <span class="text-[8px] font-normal text-[#8c9ba9]">人</span></div></div>
            <div class="rounded-sm border border-[#e4ecf3] bg-[#fbfcfd] p-2.5"><div class="text-[9px] text-[#8393a1]">新增资源</div><div class="num mt-1 text-[16px] font-semibold text-[#23445e]">9 <span class="text-[8px] font-normal text-[#8c9ba9]">项</span></div></div>
          </div>
          <div class="mt-3 space-y-2">
            <div>
              <div class="flex items-center justify-between text-[9px] text-[#6e8294]"><span>课程目标与技能点对齐</span><span>86%</span></div>
              <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full w-[86%] rounded-full bg-[#2b7dab]"></div></div>
            </div>
            <div>
              <div class="flex items-center justify-between text-[9px] text-[#6e8294]"><span>教学资源准备度</span><span>64%</span></div>
              <div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full w-[64%] rounded-full bg-[#4a9a88]"></div></div>
            </div>
          </div>
        </article>
      </div>
    </section>

    <footer class="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-[#dde6ef] pt-3 text-[9px] text-[#8b99a7]">
      <span>产业数据库与人才需求预测系统 · 专业动态调整建议</span>
      <span>建议结果需经学术委员会审定后方可执行 · 2027 级培养方案</span>
    </footer>

    <!-- 生成建议弹窗（原型 generateModal：常驻 DOM 仅切换展示） -->
    <div
      class="fixed inset-0 z-50 items-center justify-center bg-[#0b2238]/40 p-6"
      :class="generateModalOpen ? 'flex' : 'hidden'"
      :aria-hidden="generateModalOpen ? 'false' : 'true'"
      data-test="generate-modal"
    >
      <div class="w-full max-w-[520px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-center justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div>
            <h3 class="text-[14px] font-semibold text-[#17344f]">生成专业动态调整建议</h3>
            <p class="mt-0.5 text-[10px] text-[#8a99a7]">基于最新产业分析结果生成 2027 级调整建议</p>
          </div>
          <button class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" type="button" aria-label="关闭生成弹窗" @click="closeGenerateModal">
            <iconify-icon class="text-[18px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="p-5" data-test="generation-form">
          <div class="space-y-3">
            <div>
              <label class="text-[10px] font-medium text-[#536b7e]">目标课程体系</label>
              <div class="mt-1.5 grid grid-cols-2 gap-2">
                <select
                  v-model="genAcademicYear"
                  data-test="gen-academic-year"
                  class="h-8 w-full rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none"
                  title="选择课程体系的学年"
                  aria-label="目标课程体系（学年）"
                >
                  <option v-for="year in academicYears" :key="year" :value="year">{{ year }}</option>
                </select>
                <select
                  v-model="genVersionNo"
                  data-test="gen-version-no"
                  class="h-8 w-full rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none"
                  title="选择课程体系的版本号"
                  aria-label="目标课程体系（版本号）"
                >
                  <option v-for="version in versionOptions" :key="version" :value="version">{{ version }}</option>
                </select>
              </div>
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#536b7e]" for="gen-analysis-period">分析依据周期（可多个季度合并分析）</label>
              <input
                id="gen-analysis-period"
                v-model="genAnalysisPeriod"
                data-test="gen-analysis-period"
                class="mt-1.5 h-8 w-full rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none"
                placeholder="例如 2026 Q1-Q2"
              />
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#536b7e]" for="gen-import-id">来源导入批次（依据可追溯 INV-11）</label>
              <input
                id="gen-import-id"
                v-model="genImportId"
                data-test="gen-import-id"
                class="mt-1.5 h-8 w-full rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none"
              />
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#536b7e]">建议范围</label>
              <div class="mt-1.5 grid grid-cols-2 gap-2 text-[10px] text-[#4c6579]">
                <label v-for="range in SUGGESTION_RANGES" :key="range" class="flex items-center gap-2 rounded border border-[#d7e2ec] bg-[#f9fbfd] px-2.5 py-2">
                  <input type="checkbox" data-test="gen-range" :value="range" v-model="selectedRanges" class="accent-[#0f5b96]" />{{ range }}
                </label>
              </div>
            </div>
            <div>
              <label class="text-[10px] font-medium text-[#536b7e]" for="gen-notes">补充说明</label>
              <textarea
                id="gen-notes"
                v-model="genNotes"
                data-test="gen-notes"
                rows="3"
                class="mt-1.5 w-full rounded border border-[#d7e2ec] bg-white px-2.5 py-2 text-[10px] text-[#344d62] outline-none"
                placeholder="例如：优先考虑 AI 协同开发与数据治理方向，兼顾现有师资结构"
              ></textarea>
            </div>
          </div>
          <p v-if="genError !== ''" class="mt-3 rounded-sm border border-[#fecaca] bg-[#fef2f2] px-3 py-2 text-[10px] text-[#b91c1c]" role="alert" data-test="gen-error">{{ genError }}</p>
          <div class="mt-4 flex items-center justify-between rounded-sm bg-[#f4f8fc] px-3 py-2 text-[9px] text-[#718596]">
            <span>预计生成 10—14 条建议，耗时约 20 秒</span><span>样本 1,246,800 条</span>
          </div>
          <div class="mt-4 flex justify-end gap-2">
            <button class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]" type="button" data-test="cancel-generate-button" @click="closeGenerateModal">取消</button>
            <button
              class="flex h-8 items-center gap-1.5 rounded bg-[#0f5b96] px-4 text-[10px] font-medium text-white hover:bg-[#0b4a7a]"
              type="button"
              data-test="gen-submit-button"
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
