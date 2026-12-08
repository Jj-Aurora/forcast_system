<!-- Implements: [REQ-26] [AC-32] [AC-33] [AC-34] 课程更新审批页（tasks.md T318，来源 spec.md#REQ-26、spec.md#AC-32/33/34、plan.md#2.3）
     教师提交 → 专业负责人最终审批 → 生效；未审批不生效、原正式课程保持不变（AC-32）；
     驳回退回教师，驳回稿可编辑，可修改后重新提交或放弃（AC-33）；
     审批生效后新增内容显示新增标记、既有课程内容不显示“已更新”（AC-34）；
     SCR-15/16 同页按角色呈现：教师提交/修改重提/放弃（FLOW-12），专业负责人通过/驳回（AC-32/33）；
     审批通过/驳回为生效/破坏性操作，PD-07 已批准二次确认（可键盘完成）；
     四态 待审批 PENDING/已生效 EFFECTIVE/已驳回 REJECTED/已放弃 ABANDONED 展示与操作可用性
     严格复用 courseUpdateClient 状态机前置语义，与后端状态机一致（tasks.md T318 完成判据）。 -->
<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import { useAuthStore } from '../../stores/authStore';
import {
  abandonCourseUpdate,
  approveCourseUpdate,
  canPerformCourseUpdateAction,
  createCourseUpdate,
  listCourseUpdates,
  resubmitCourseUpdate,
  updateCourseUpdate,
  type CourseUpdateChangeType,
  type CourseUpdateDecision,
  type CourseUpdateItemRequest,
  type CourseUpdateItemView,
  type CourseUpdateStatus,
  type CourseUpdateSuggestionView,
  type CourseUpdateTargetType,
} from '../../services/courseUpdateClient';

/** 四态标签（plan.md#2.3：待审批/已生效/已驳回/已放弃） */
const STATUS_LABELS: Record<CourseUpdateStatus, string> = {
  PENDING: '待审批',
  EFFECTIVE: '已生效',
  REJECTED: '已驳回',
  ABANDONED: '已放弃',
};

/** 变更项类型标签（db-design.md#ENTITY-27：新增/修改） */
const CHANGE_TYPE_LABELS: Record<CourseUpdateChangeType, string> = {
  INSERT: '新增',
  UPDATE: '修改',
};

/** 变更目标对象标签（课程体系/课程/课程模块/技能知识点） */
const TARGET_TYPE_LABELS: Record<CourseUpdateTargetType, string> = {
  CURRICULUM: '课程体系',
  COURSE: '课程',
  COURSE_MODULE: '课程模块',
  SKILL_KNOWLEDGE_POINT: '技能知识点',
};

/** 审批决定词表（spec.md#REQ-26：通过/驳回） */
const DECISIONS: readonly CourseUpdateDecision[] = ['通过', '驳回'];

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 409/422/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.status === 422) return `校验未通过：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

const suggestionsLoading = ref(true);
const listError = ref('');
const suggestions = ref<CourseUpdateSuggestionView[]>([]);

// —— 角色分工呈现（SCR-15 教师 / SCR-16 专业负责人，STATE-03）——
const authStore = useAuthStore();
const isTeacher = computed(() => authStore.roles.includes('TEACHER'));
const isDirector = computed(() => authStore.roles.includes('PROGRAM_DIRECTOR'));

// —— PD-07 二次确认：审批通过（生效）/驳回（破坏性）确认后才执行，键盘可完成（Tab/Enter/Escape）——
const confirming = ref<{ id: string; decision: CourseUpdateDecision } | null>(null);
const confirmYesButton = ref<HTMLButtonElement | null>(null);

// —— 教师提交（REQ-26：创建即提交→待审批）——
const submitChangeType = ref<CourseUpdateChangeType>('INSERT');
const submitTargetType = ref<CourseUpdateTargetType>('COURSE');
const submitTargetId = ref('');
const submitPayload = ref('');
const submitError = ref('');

// —— 修改（PENDING 可编辑稿 / REJECTED 驳回稿，AC-33）——
const editingId = ref<string | null>(null);
const editItemsText = ref('');
const editError = ref('');
const actionError = ref('');

// —— 审批（专业负责人最终审批：决定/意见/版本，AC-32）——
const reviewDecisions = ref<Record<string, CourseUpdateDecision>>({});
const reviewComments = ref<Record<string, string>>({});

function statusLabel(status: CourseUpdateStatus): string {
  return STATUS_LABELS[status];
}

// Implements: [AC-34] 审批生效后新增内容显示新增标记；审批前显示待更新；既有内容（修改变更项）不显示“已更新”
function itemMarker(item: CourseUpdateItemView, status: CourseUpdateStatus): string {
  if (item.changeType !== 'INSERT') return '';
  if (status === 'EFFECTIVE') return '新增';
  if (status === 'PENDING' || status === 'REJECTED') return '待更新';
  return '';
}

/** 变更项请求形态（编辑表单 JSON 与提交共用；变更内容与维护链路 payload 同源） */
function toItemRequest(item: CourseUpdateItemView): CourseUpdateItemRequest {
  return { changeType: item.changeType, targetType: item.targetType, targetId: item.targetId, changePayload: item.changePayload };
}

/** 变更项显式校验：非法结构抛出可辨错误，不静默提交（plan.md#3.7 禁吞错） */
function parseItemRequests(raw: string): CourseUpdateItemRequest[] {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new Error('变更项必须是合法 JSON 数组；请修正后重新保存');
  }
  if (!Array.isArray(parsed)) throw new Error('变更项必须是数组；请修正后重新保存');
  return parsed.map((entry) => {
    const record = entry as Record<string, unknown>;
    const changeType = record.changeType;
    const targetType = record.targetType;
    const changePayload = record.changePayload;
    if (changeType !== 'INSERT' && changeType !== 'UPDATE') throw new Error('变更项 changeType 词表外取值（新增/修改）；请修正后重新保存');
    if (
      targetType !== 'CURRICULUM' &&
      targetType !== 'COURSE' &&
      targetType !== 'COURSE_MODULE' &&
      targetType !== 'SKILL_KNOWLEDGE_POINT'
    ) {
      throw new Error('变更项 targetType 词表外取值（课程体系/课程/课程模块/技能知识点）；请修正后重新保存');
    }
    if (typeof changePayload !== 'object' || changePayload === null || Array.isArray(changePayload)) {
      throw new Error('变更项 changePayload 必须是对象；请修正后重新保存');
    }
    return {
      changeType,
      targetType,
      targetId: record.targetId == null ? null : String(record.targetId),
      changePayload: changePayload as Record<string, unknown>,
    };
  });
}

function replaceSuggestion(updated: CourseUpdateSuggestionView): void {
  const index = suggestions.value.findIndex((suggestion) => suggestion.id === updated.id);
  if (index >= 0) suggestions.value.splice(index, 1, updated);
}

async function loadSuggestions(): Promise<void> {
  suggestionsLoading.value = true;
  listError.value = '';
  try {
    suggestions.value = await listCourseUpdates();
  } catch (error) {
    listError.value = toUserMessage(error);
  } finally {
    suggestionsLoading.value = false;
  }
}

// Implements: [REQ-26] [AC-32] 教师提交课程更新建议（创建即提交→待审批 PENDING）：变更内容非法显式失败不静默提交
async function onSubmit(): Promise<void> {
  submitError.value = '';
  let parsed: unknown;
  try {
    parsed = JSON.parse(submitPayload.value) as unknown;
  } catch {
    // 变更内容非法显式失败（AC-32 不静默提交），禁吞错；提示含原因与恢复方式（PD-04）
    submitError.value = '变更内容必须是合法 JSON 对象，不静默提交；请修正变更内容后重新提交';
    return;
  }
  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    submitError.value = '变更内容必须是 JSON 对象，不静默提交；请修正变更内容后重新提交';
    return;
  }
  const items: CourseUpdateItemRequest[] = [
    {
      changeType: submitChangeType.value,
      targetType: submitTargetType.value,
      targetId: submitTargetId.value.trim() === '' ? null : submitTargetId.value.trim(),
      changePayload: parsed as Record<string, unknown>,
    },
  ];
  try {
    await createCourseUpdate({ items });
  } catch (error) {
    submitError.value = toUserMessage(error);
    return;
  }
  submitPayload.value = '';
  submitTargetId.value = '';
  await loadSuggestions();
}

// Implements: [AC-33] 驳回稿可编辑：进入编辑预填变更项 JSON
function onEdit(item: CourseUpdateSuggestionView): void {
  editingId.value = item.id;
  editError.value = '';
  editItemsText.value = JSON.stringify(item.items.map(toItemRequest), null, 2);
}

// Implements: [REQ-26] [AC-33] 保存修改（PUT 变更项+版本令牌，plan.md#2.7 版本失配 409 防覆盖）
async function onSaveEdit(item: CourseUpdateSuggestionView): Promise<void> {
  editError.value = '';
  let items: CourseUpdateItemRequest[];
  try {
    items = parseItemRequests(editItemsText.value);
  } catch (error) {
    editError.value = toUserMessage(error);
    return;
  }
  try {
    replaceSuggestion(await updateCourseUpdate(item.id, { items, version: item.version }));
  } catch (error) {
    // 409 版本冲突显式分类：失败不覆盖并发变更，驳回稿保持可编辑
    editError.value = toUserMessage(error);
    return;
  }
  editingId.value = null;
}

// Implements: [REQ-26] [AC-33] 驳回后重新提交（REJECTED→待审批）/放弃（REJECTED→已放弃），均携带版本令牌
async function onResubmit(item: CourseUpdateSuggestionView): Promise<void> {
  actionError.value = '';
  try {
    replaceSuggestion(await resubmitCourseUpdate(item.id, item.version));
  } catch (error) {
    actionError.value = toUserMessage(error);
  }
}

async function onAbandon(item: CourseUpdateSuggestionView): Promise<void> {
  actionError.value = '';
  try {
    replaceSuggestion(await abandonCourseUpdate(item.id, item.version));
  } catch (error) {
    actionError.value = toUserMessage(error);
  }
}

// Implements: [REQ-26] [AC-32] [AC-33] 专业负责人最终审批（通过→已生效/驳回→已驳回留痕），决定经词表限定
async function onApprove(item: CourseUpdateSuggestionView, decision: CourseUpdateDecision): Promise<void> {
  actionError.value = '';
  try {
    replaceSuggestion(
      await approveCourseUpdate(item.id, {
        decision,
        comment: reviewComments.value[item.id] ?? null,
        version: item.version,
      }),
    );
  } catch (error) {
    actionError.value = toUserMessage(error);
  }
}

// Implements: [AC-32] [AC-33] PD-07 二次确认：通过为生效操作、驳回为破坏性操作，确认前不发起审批
function onStartApprove(item: CourseUpdateSuggestionView): void {
  confirming.value = { id: item.id, decision: reviewDecisions.value[item.id] ?? '通过' };
  void nextTick(() => confirmYesButton.value?.focus());
}

/** 确认按钮模板 ref（函数 ref，避开 v-for 下 ref 数组收集） */
function setConfirmYesButton(el: unknown): void {
  confirmYesButton.value = el instanceof HTMLButtonElement ? el : null;
}

function confirmText(decision: CourseUpdateDecision): string {
  return decision === '通过'
    ? '确认审批通过？通过后变更立即生效，正式课程将被更新（AC-32）。'
    : '确认驳回该课程更新建议？驳回后原正式课程保持不变，退回教师修改后重新提交或放弃（AC-33）。';
}

function cancelConfirm(): void {
  confirming.value = null;
}

async function onConfirmApprove(item: CourseUpdateSuggestionView): Promise<void> {
  const pending = confirming.value;
  if (pending === null) return;
  confirming.value = null;
  await onApprove(item, pending.decision);
}

onMounted(() => {
  void loadSuggestions();
});
</script>

<template>
  <section class="course-update-view">
    <h1 class="page-title">课程更新审批</h1>

    <!-- Implements: [REQ-26] [AC-32] 教师提交课程更新建议（创建即提交→待审批，审批通过前不生效）；仅教师可见（SCR-15/16 同页按角色呈现） -->
    <section v-if="isTeacher" class="card" data-test="submit-form">
      <h2 class="card-title">提交课程更新建议</h2>
      <label>
        变更类型
        <select data-test="submit-change-type" v-model="submitChangeType">
          <option value="INSERT">新增</option>
          <option value="UPDATE">修改</option>
        </select>
      </label>
      <label>
        变更目标对象
        <select data-test="submit-target-type" v-model="submitTargetType">
          <option value="CURRICULUM">课程体系</option>
          <option value="COURSE">课程</option>
          <option value="COURSE_MODULE">课程模块</option>
          <option value="SKILL_KNOWLEDGE_POINT">技能知识点</option>
        </select>
      </label>
      <label>目标 ID（新增时为空）<input v-model="submitTargetId" data-test="submit-target-id" /></label>
      <label>变更内容（JSON）<textarea v-model="submitPayload" data-test="submit-payload" /></label>
      <button type="button" class="btn btn--primary" data-test="submit-button" @click="onSubmit">提交课程更新建议</button>
      <p v-if="submitError !== ''" class="state-error" role="alert" data-test="submit-error">{{ submitError }}</p>
    </section>

    <section class="suggestions" data-test="suggestions-section">
      <h2 class="card-title">课程更新建议</h2>
      <p v-if="suggestionsLoading">加载中</p>
      <p v-if="listError !== ''" role="alert" data-test="list-error">{{ listError }}</p>
      <p v-if="!suggestionsLoading && listError === '' && suggestions.length === 0" data-test="suggestions-empty">
        暂无课程更新建议
      </p>
      <ul class="suggestion-list">
        <li v-for="item in suggestions" :key="item.id" class="card suggestion-card" data-test="suggestion-card">
          <p class="suggestion-code" data-test="suggestion-code">{{ item.suggestionCode }}</p>
          <p class="suggestion-status" :class="'is-' + item.status.toLowerCase()" data-test="suggestion-status" aria-live="polite">状态：{{ statusLabel(item.status) }}</p>
          <!-- Implements: [AC-32] [AC-33] 未审批/审批不通过不生效，原正式课程保持不变 -->
          <p v-if="item.status === 'PENDING' || item.status === 'REJECTED'" class="state-warning" data-test="not-effective-note">
            {{
              item.status === 'PENDING'
                ? '审批通过前更新不生效，原正式课程保持不变'
                : '审批不通过未生效，原正式课程保持不变，可修改后重新提交或放弃'
            }}
          </p>
          <ul class="change-list">
            <li v-for="change in item.items" :key="change.id" class="change-item" data-test="item-row">
              <p class="item-desc" data-test="item-desc">
                {{ CHANGE_TYPE_LABELS[change.changeType] }} {{ TARGET_TYPE_LABELS[change.targetType] }}
                <template v-if="change.targetId !== null">（目标 ID：{{ change.targetId }}）</template>
                ：{{ JSON.stringify(change.changePayload) }}
              </p>
              <!-- Implements: [AC-34] 新增内容待更新/新增标记；既有内容不显示“已更新” -->
              <p v-if="itemMarker(change, item.status) !== ''" class="item-marker" data-test="item-marker">
                标记：{{ itemMarker(change, item.status) }}
              </p>
            </li>
          </ul>
          <!-- 评审进度与状态跟踪（STATE-28）：提交/更新时间显式可见 -->
          <p class="meta-line" data-test="review-progress">提交时间：{{ item.createdAt }}；最近更新：{{ item.updatedAt }}</p>
          <!-- 驳回/审批留痕（AC-33） -->
          <p v-if="item.reviewedAt !== null" class="meta-line" data-test="review-trace">
            审批留痕：{{ item.reviewedBy ?? '—' }} / {{ item.reviewedAt }} / {{ item.reviewComment ?? '（未填写审批意见）' }}
          </p>

          <!-- Implements: [AC-33] 驳回稿可编辑（PENDING 亦可修改未生效稿）；教师操作（FLOW-12） -->
          <button
            v-if="isTeacher && canPerformCourseUpdateAction(item.status, 'MODIFY')"
            type="button"
            class="btn btn--secondary btn--sm"
            data-test="edit-button"
            @click="onEdit(item)"
          >
            修改
          </button>
          <section v-if="editingId === item.id" class="form-panel" data-test="edit-form">
            <label>变更项（JSON 数组）<textarea v-model="editItemsText" data-test="edit-items" /></label>
            <button type="button" class="btn btn--primary btn--sm" data-test="save-edit-button" @click="onSaveEdit(item)">保存修改</button>
            <button type="button" class="btn btn--secondary btn--sm" data-test="cancel-edit-button" @click="editingId = null">取消</button>
            <p v-if="editError !== ''" class="state-error" role="alert" data-test="edit-error">{{ editError }}</p>
          </section>

          <!-- Implements: [AC-32] 专业负责人最终审批（仅待审批可审批、仅专业负责人可见，与后端状态机一致） -->
          <section
            v-if="isDirector && canPerformCourseUpdateAction(item.status, 'APPROVE')"
            class="form-panel"
            data-test="approve-form"
          >
            <label>
              审批决定（通过/驳回）
              <select data-test="decision-select" v-model="reviewDecisions[item.id]">
                <option v-for="decision in DECISIONS" :key="decision" :value="decision">{{ decision }}</option>
              </select>
            </label>
            <label>审批意见<input v-model="reviewComments[item.id]" data-test="approve-comment" /></label>
            <button type="button" class="btn btn--primary" data-test="approve-button" @click="onStartApprove(item)">最终审批</button>
            <!-- PD-07 二次确认：生效/破坏性操作确认后才执行，键盘可完成（Tab/Enter/Escape） -->
            <section
              v-if="confirming !== null && confirming.id === item.id"
              class="confirm-overlay"
              data-test="approve-confirm"
              role="alertdialog"
              aria-label="审批二次确认"
              @keydown.escape="cancelConfirm"
            >
              <div class="confirm-box">
                <p data-test="approve-confirm-text">{{ confirmText(confirming.decision) }}</p>
                <div class="confirm-actions">
                  <button
                    :ref="setConfirmYesButton"
                    type="button"
                    class="btn btn--primary"
                    data-test="approve-confirm-yes"
                    @click="onConfirmApprove(item)"
                  >
                    确认{{ confirming.decision }}
                  </button>
                  <button type="button" class="btn btn--secondary" data-test="approve-confirm-no" @click="cancelConfirm">取消</button>
                </div>
              </div>
            </section>
          </section>

          <!-- Implements: [AC-33] 仅已驳回可重新提交或放弃（与后端状态机一致）；教师操作（FLOW-12） -->
          <button
            v-if="isTeacher && canPerformCourseUpdateAction(item.status, 'RESUBMIT')"
            type="button"
            class="btn btn--secondary btn--sm"
            data-test="resubmit-button"
            @click="onResubmit(item)"
          >
            重新提交
          </button>
          <button
            v-if="isTeacher && canPerformCourseUpdateAction(item.status, 'ABANDON')"
            type="button"
            class="btn btn--secondary btn--sm"
            data-test="abandon-button"
            @click="onAbandon(item)"
          >
            放弃
          </button>
        </li>
      </ul>
      <p v-if="actionError !== ''" class="state-error" role="alert" data-test="action-error">{{ actionError }}</p>
    </section>
  </section>
</template>

<style scoped>
.course-update-view {
  display: grid;
  gap: 16px;
}

.suggestions {
  display: grid;
  gap: 12px;
}

.suggestion-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(420px, 1fr));
  gap: 16px;
  align-items: start;
}

.suggestion-card {
  display: grid;
  gap: 10px;
}

.suggestion-code {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--color-navy);
}

.suggestion-status {
  justify-self: start;
  margin: 0;
  padding: 2px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
}

.suggestion-status.is-pending {
  background: #fef3c7;
  color: var(--color-warning);
}

.suggestion-status.is-effective {
  background: #dcfce7;
  color: var(--color-success);
}

.suggestion-status.is-rejected {
  background: #fee2e2;
  color: var(--color-danger);
}

.suggestion-status.is-abandoned {
  background: #e2e8f0;
  color: var(--color-muted);
}

.change-list {
  list-style: none;
  margin: 0;
  padding: 0;
  border-top: 1px solid var(--color-border);
}

.change-item {
  padding: 8px 0;
  border-bottom: 1px solid var(--color-border);
  font-size: 13px;
}

.item-desc {
  margin: 0;
  word-break: break-all;
}

.item-marker {
  display: inline-block;
  margin: 4px 0 0;
  padding: 1px 10px;
  border-radius: 999px;
  background: #e0ecff;
  color: var(--color-primary);
  font-size: 12px;
}

.meta-line {
  margin: 0;
  font-size: 12px;
  color: var(--color-muted);
}

.form-panel {
  padding: 14px 16px;
  background: #f7f9fc;
  border: 1px solid var(--color-border);
  border-radius: 8px;
}

.form-panel label,
.card > label {
  display: grid;
  grid-template-columns: 150px minmax(0, 1fr);
  gap: 8px;
  align-items: center;
  margin: 8px 0;
  font-size: 13px;
}

.form-panel input,
.form-panel select,
.form-panel textarea,
.card > label input,
.card > label select,
.card > label textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 6px 10px;
  border: 1px solid var(--color-border);
  border-radius: 6px;
  font: inherit;
}

.form-panel textarea {
  min-height: 88px;
  resize: vertical;
}

.card > label textarea {
  min-height: 88px;
  resize: vertical;
}

.form-panel > .btn,
.card > .btn {
  margin: 10px 8px 0 0;
}

.confirm-overlay {
  position: fixed;
  inset: 0;
  z-index: 100;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(13, 43, 78, 0.45);
}

.confirm-box {
  width: min(440px, calc(100vw - 32px));
  padding: 20px;
  background: var(--color-surface);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.confirm-box p {
  margin: 0;
  font-size: 14px;
  line-height: 1.6;
}

.confirm-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 16px;
}

.confirm-actions .btn {
  margin: 0;
}
</style>
