<!-- Implements: [REQ-26] [AC-32] [AC-33] [AC-34] 课程更新审批页（tasks.md T318，来源 spec.md#REQ-26、spec.md#AC-32/33/34、plan.md#2.3）
     教师提交 → 专业负责人最终审批 → 生效；未审批不生效、原正式课程保持不变（AC-32）；
     驳回退回教师，驳回稿可编辑，可修改后重新提交或放弃（AC-33）；
     审批生效后新增内容显示新增标记、既有课程内容不显示“已更新”（AC-34）；
     四态 待审批 PENDING/已生效 EFFECTIVE/已驳回 REJECTED/已放弃 ABANDONED 展示与操作可用性
     严格复用 courseUpdateClient 状态机前置语义，与后端状态机一致（tasks.md T318 完成判据）。 -->
<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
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
    throw new Error('变更项必须是合法 JSON 数组');
  }
  if (!Array.isArray(parsed)) throw new Error('变更项必须是数组');
  return parsed.map((entry) => {
    const record = entry as Record<string, unknown>;
    const changeType = record.changeType;
    const targetType = record.targetType;
    const changePayload = record.changePayload;
    if (changeType !== 'INSERT' && changeType !== 'UPDATE') throw new Error('变更项 changeType 词表外取值（新增/修改）');
    if (
      targetType !== 'CURRICULUM' &&
      targetType !== 'COURSE' &&
      targetType !== 'COURSE_MODULE' &&
      targetType !== 'SKILL_KNOWLEDGE_POINT'
    ) {
      throw new Error('变更项 targetType 词表外取值（课程体系/课程/课程模块/技能知识点）');
    }
    if (typeof changePayload !== 'object' || changePayload === null || Array.isArray(changePayload)) {
      throw new Error('变更项 changePayload 必须是对象');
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
    // 变更内容非法显式失败（AC-32 不静默提交），禁吞错
    submitError.value = '变更内容必须是合法 JSON 对象，不静默提交';
    return;
  }
  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    submitError.value = '变更内容必须是 JSON 对象，不静默提交';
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
async function onApprove(item: CourseUpdateSuggestionView): Promise<void> {
  actionError.value = '';
  try {
    replaceSuggestion(
      await approveCourseUpdate(item.id, {
        decision: reviewDecisions.value[item.id] ?? '通过',
        comment: reviewComments.value[item.id] ?? null,
        version: item.version,
      }),
    );
  } catch (error) {
    actionError.value = toUserMessage(error);
  }
}

onMounted(() => {
  void loadSuggestions();
});
</script>

<template>
  <section>
    <h1>课程更新审批</h1>

    <!-- Implements: [REQ-26] [AC-32] 教师提交课程更新建议（创建即提交→待审批，审批通过前不生效） -->
    <section data-test="submit-form">
      <h2>提交课程更新建议</h2>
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
      <button type="button" data-test="submit-button" @click="onSubmit">提交课程更新建议</button>
      <p v-if="submitError !== ''" role="alert" data-test="submit-error">{{ submitError }}</p>
    </section>

    <section data-test="suggestions-section">
      <h2>课程更新建议</h2>
      <p v-if="suggestionsLoading">加载中</p>
      <p v-if="listError !== ''" role="alert" data-test="list-error">{{ listError }}</p>
      <p v-if="!suggestionsLoading && listError === '' && suggestions.length === 0" data-test="suggestions-empty">
        暂无课程更新建议
      </p>
      <ul>
        <li v-for="item in suggestions" :key="item.id" data-test="suggestion-card">
          <p data-test="suggestion-code">{{ item.suggestionCode }}</p>
          <p data-test="suggestion-status">状态：{{ statusLabel(item.status) }}</p>
          <!-- Implements: [AC-32] [AC-33] 未审批/审批不通过不生效，原正式课程保持不变 -->
          <p v-if="item.status === 'PENDING' || item.status === 'REJECTED'" data-test="not-effective-note">
            {{
              item.status === 'PENDING'
                ? '审批通过前更新不生效，原正式课程保持不变'
                : '审批不通过未生效，原正式课程保持不变，可修改后重新提交或放弃'
            }}
          </p>
          <ul>
            <li v-for="change in item.items" :key="change.id" data-test="item-row">
              <p data-test="item-desc">
                {{ CHANGE_TYPE_LABELS[change.changeType] }} {{ TARGET_TYPE_LABELS[change.targetType] }}
                <template v-if="change.targetId !== null">（目标 ID：{{ change.targetId }}）</template>
                ：{{ JSON.stringify(change.changePayload) }}
              </p>
              <!-- Implements: [AC-34] 新增内容待更新/新增标记；既有内容不显示“已更新” -->
              <p v-if="itemMarker(change, item.status) !== ''" data-test="item-marker">
                标记：{{ itemMarker(change, item.status) }}
              </p>
            </li>
          </ul>
          <!-- 驳回/审批留痕（AC-33） -->
          <p v-if="item.reviewedAt !== null" data-test="review-trace">
            审批留痕：{{ item.reviewedBy ?? '—' }} / {{ item.reviewedAt }} / {{ item.reviewComment ?? '（未填写审批意见）' }}
          </p>

          <!-- Implements: [AC-33] 驳回稿可编辑（PENDING 亦可修改未生效稿） -->
          <button
            v-if="canPerformCourseUpdateAction(item.status, 'MODIFY')"
            type="button"
            data-test="edit-button"
            @click="onEdit(item)"
          >
            修改
          </button>
          <section v-if="editingId === item.id" data-test="edit-form">
            <label>变更项（JSON 数组）<textarea v-model="editItemsText" data-test="edit-items" /></label>
            <button type="button" data-test="save-edit-button" @click="onSaveEdit(item)">保存修改</button>
            <button type="button" data-test="cancel-edit-button" @click="editingId = null">取消</button>
            <p v-if="editError !== ''" role="alert" data-test="edit-error">{{ editError }}</p>
          </section>

          <!-- Implements: [AC-32] 专业负责人最终审批（仅待审批可审批，与后端状态机一致） -->
          <section v-if="canPerformCourseUpdateAction(item.status, 'APPROVE')" data-test="approve-form">
            <label>
              审批决定（通过/驳回）
              <select data-test="decision-select" v-model="reviewDecisions[item.id]">
                <option v-for="decision in DECISIONS" :key="decision" :value="decision">{{ decision }}</option>
              </select>
            </label>
            <label>审批意见<input v-model="reviewComments[item.id]" data-test="approve-comment" /></label>
            <button type="button" data-test="approve-button" @click="onApprove(item)">最终审批</button>
          </section>

          <!-- Implements: [AC-33] 仅已驳回可重新提交或放弃（与后端状态机一致） -->
          <button
            v-if="canPerformCourseUpdateAction(item.status, 'RESUBMIT')"
            type="button"
            data-test="resubmit-button"
            @click="onResubmit(item)"
          >
            重新提交
          </button>
          <button
            v-if="canPerformCourseUpdateAction(item.status, 'ABANDON')"
            type="button"
            data-test="abandon-button"
            @click="onAbandon(item)"
          >
            放弃
          </button>
        </li>
      </ul>
      <p v-if="actionError !== ''" role="alert" data-test="action-error">{{ actionError }}</p>
    </section>
  </section>
</template>
