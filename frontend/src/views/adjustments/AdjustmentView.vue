<!-- Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] [AC-34] 专业调整页（tasks.md T316，来源 spec.md#REQ-24/REQ-25、spec.md#AC-30/31/34）
     生成参数（spec.md 术语表“专业调整建议”）：目标课程体系（学年+版本号）、分析依据周期（可多个季度合并分析）、
     建议范围（专业方向/课程内容/知识技能点，三类可多选）、补充说明；
     建议集中展示一卡一范围、优先级高/中/低，条数不足或超 10~14 条显式暴露（AC-30）；
     依据快照/调整影响评估/本轮评审进度可查看（AC-31），依据不足不得以完整依据状态展示（REQ-25 异常场景）；
     采纳即生效、不采纳留痕，状态三态 待更新/已生效/不采纳（plan.md#2.3）；
     AC-34 标记：未采纳前新增内容显示待更新，采纳生效后显示新增标记，不显示“已更新”。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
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

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 409/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.status === 422) return `校验未通过：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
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

// Implements: [REQ-24] [AC-30] 发起专业调整建议生成：建议范围三类可多选经词表限定，必填不完整不静默提交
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
  await loadSuggestions();
}

// Implements: [REQ-25] [AC-31] 专业负责人采纳或不采纳：采纳后生效结果可见、不采纳留痕（plan.md#2.3 三态）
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
}

onMounted(() => {
  void loadSuggestions();
  void (async () => {
    try {
      curricula.value = await listCurricula();
    } catch (error) {
      genError.value = toUserMessage(error);
    }
  })();
});
</script>

<template>
  <section>
    <h1>专业调整</h1>

    <!-- Implements: [REQ-24] [AC-30] 建议生成参数（spec.md 术语表“专业调整建议”） -->
    <section data-test="generation-form">
      <h2>建议生成参数</h2>
      <label>
        目标课程体系（学年）
        <select data-test="gen-academic-year" v-model="genAcademicYear">
          <option v-for="year in academicYears" :key="year" :value="year">{{ year }}</option>
        </select>
      </label>
      <label>
        目标课程体系（版本号）
        <select data-test="gen-version-no" v-model="genVersionNo">
          <option v-for="version in versionOptions" :key="version" :value="version">{{ version }}</option>
        </select>
      </label>
      <label>分析依据周期（可多个季度合并分析）<input v-model="genAnalysisPeriod" data-test="gen-analysis-period" /></label>
      <fieldset>
        <legend>建议范围（专业方向/课程内容/知识技能点，可多选）</legend>
        <label v-for="range in SUGGESTION_RANGES" :key="range">
          <input type="checkbox" data-test="gen-range" :value="range" v-model="selectedRanges" />
          {{ range }}
        </label>
      </fieldset>
      <label>来源导入批次（依据可追溯 INV-11）<input v-model="genImportId" data-test="gen-import-id" /></label>
      <label>补充说明<textarea v-model="genNotes" data-test="gen-notes" /></label>
      <button type="button" data-test="gen-submit-button" @click="onGenerate">生成专业调整建议</button>
      <p v-if="genError !== ''" role="alert" data-test="gen-error">{{ genError }}</p>
      <p v-if="genResult !== null" data-test="gen-result">
        批次：{{ genResult.batchCode }} / 任务状态：{{ GENERATION_STATUS_LABELS[genResult.taskStatus] }} / 建议条数：{{ genResult.suggestionCount }}
      </p>
    </section>

    <!-- Implements: [REQ-25] [AC-31] 本轮评审进度（待更新/已生效/不采纳三态计数） -->
    <section data-test="progress-section">
      <h2>本轮评审进度</h2>
      <p data-test="progress-text">
        本轮评审进度：待更新 {{ reviewProgress.pendingUpdate }} / 已生效 {{ reviewProgress.effective }} / 不采纳 {{ reviewProgress.notAdopted }}
      </p>
    </section>

    <!-- Implements: [AC-30] 建议集中展示：一卡一范围、优先级高/中/低；条数不足或超范围显式暴露 -->
    <section data-test="suggestions-section">
      <h2>专业调整建议</h2>
      <p v-if="countWarning !== ''" role="alert" data-test="count-warning">{{ countWarning }}</p>
      <p v-if="suggestionsLoading">加载中</p>
      <p v-if="suggestionsError !== ''" role="alert" data-test="suggestions-error">{{ suggestionsError }}</p>
      <p v-if="!suggestionsLoading && suggestionsError === '' && suggestions.length === 0" data-test="suggestions-empty">暂无专业调整建议</p>
      <ul>
        <li v-for="item in suggestions" :key="item.id" data-test="suggestion-card">
          <p data-test="suggestion-code">{{ item.suggestionCode }}：{{ item.title }}</p>
          <p data-test="suggestion-range">建议范围：{{ rangeLabel(item.recommendedType) }}</p>
          <p data-test="suggestion-priority">优先级：{{ priorityLabel(item.priority) }}</p>
          <p data-test="suggestion-status">状态：{{ statusLabel(item.status) }}</p>
          <p v-if="suggestionMarker(item.status) !== ''" data-test="suggestion-marker">标记：{{ suggestionMarker(item.status) }}</p>
          <!-- Implements: [REQ-25] [INV-11] 依据快照可追溯（岗位需求总数、来源导入批次） -->
          <p data-test="suggestion-basis">依据快照：岗位需求总数 {{ item.snapshot.jobDemandTotal }}；来源导入批次 {{ sourceBatches(item) }}</p>
          <!-- Implements: [REQ-25] 依据不足不得以完整依据状态展示 -->
          <p data-test="suggestion-basis-sufficiency">
            {{ item.basisSufficient ? '依据充分' : `依据不足：${item.basisInsufficientReason ?? '原因未提供'}` }}
          </p>
          <!-- Implements: [AC-31] 调整影响评估 -->
          <p data-test="suggestion-affected">调整影响评估：{{ item.affectedDesc }}</p>
          <section v-if="canReviewMajorSuggestion(item.status)" data-test="review-form">
            <label>评审意见<input v-model="reviewComments[item.id]" data-test="review-comment" /></label>
            <button type="button" data-test="adopt-button" @click="onReview(item, '采纳')">采纳</button>
            <button type="button" data-test="reject-button" @click="onReview(item, '不采纳')">不采纳</button>
          </section>
          <!-- 不采纳留痕：状态、评审意见与评审人可追溯（tasks.md T316 完成判据） -->
          <p v-if="item.reviewedAt !== null" data-test="review-trace">
            评审留痕：{{ item.reviewedBy ?? '—' }} / {{ item.reviewedAt }} / {{ item.reviewComment ?? '（未填写评审意见）' }}
          </p>
        </li>
      </ul>
      <p v-if="reviewError !== ''" role="alert" data-test="review-error">{{ reviewError }}</p>
    </section>
  </section>
</template>
