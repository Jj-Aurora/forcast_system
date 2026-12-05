<!-- Implements: [REQ-19] [AC-24] [AC-46] 标签治理页（tasks.md T312，来源 spec.md#REQ-19/AC-25/AC-46、spec.md#INV-18、plan.md#5.3、plan.md#3.1）
     标准技能标签新增（标签分类限定五类词表）与标签合并单进度/失败/重试显式：
     合并失败可重试、状态显式（T312 完成判据），失败不报告完成、409 版本冲突显式不覆盖。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import {
  canRetryTagMerge,
  createSkillTag,
  createTagMerge,
  listSkillTags,
  retryTagMerge,
  TAG_CATEGORIES,
  type SkillTagView,
  type TagMergeResult,
  type TagMergeStatus,
  type TagMergeStepStatus,
} from '../../services/tagAdminClient';

/** 标准技能标签状态词表（INV-18：合并后停用） */
const TAG_STATUS_LABELS: Record<SkillTagView['status'], string> = {
  ACTIVE: '可用',
  DISABLED: '已停用',
};

/** 合并单状态词表（plan.md#5.3：失败可重试，不报告完成不吞错） */
const MERGE_STATUS_LABELS: Record<TagMergeStatus, string> = {
  PENDING: '待执行',
  IN_PROGRESS: '进行中',
  SUCCEEDED: '已完成',
  FAILED: '失败',
};

/** 合并单步骤状态词表（plan.md#2.7 合并单持久化进度） */
const STEP_LABELS: Record<TagMergeStepStatus, string> = {
  PENDING: '待执行',
  SUCCEEDED: '已完成',
};

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 409 版本冲突/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

// —— 标签列表区块（独立 loading/error/empty，plan.md#3.1）——
const tagsLoading = ref(true);
const tagsError = ref('');
const tags = ref<SkillTagView[]>([]);
const keyword = ref('');
const category = ref('');

const activeTags = computed(() => tags.value.filter((tag) => tag.status === 'ACTIVE'));

// —— 新增标准技能标签（REQ-19/AC-25）——
const newTagName = ref('');
const newTagCategory = ref<string>(TAG_CATEGORIES[0]);
const createError = ref('');
const createSuccess = ref('');

// —— 标签合并（REQ-19/AC-46）——
const selectedSourceIds = ref<string[]>([]);
const targetTagId = ref('');
const mergeError = ref('');
const mergeResult = ref<TagMergeResult | null>(null);

function tagStatusLabel(status: SkillTagView['status']): string {
  return TAG_STATUS_LABELS[status];
}

function mergeStatusLabel(status: TagMergeStatus): string {
  return MERGE_STATUS_LABELS[status];
}

function stepLabel(status: TagMergeStepStatus): string {
  return STEP_LABELS[status];
}

async function loadTags(): Promise<void> {
  tagsLoading.value = true;
  tagsError.value = '';
  try {
    tags.value = await listSkillTags(keyword.value || undefined, category.value || undefined);
  } catch (error) {
    tagsError.value = toUserMessage(error);
  } finally {
    tagsLoading.value = false;
  }
}

// Implements: [REQ-19] [AC-25] 新增标准技能标签：标签分类经五类词表限定，失败显式不以默认标签掩盖
async function onCreate(): Promise<void> {
  createError.value = '';
  createSuccess.value = '';
  try {
    await createSkillTag({ tagName: newTagName.value, categoryName: newTagCategory.value });
  } catch (error) {
    createError.value = toUserMessage(error);
    return;
  }
  createSuccess.value = '标准技能标签已新增并生效';
  newTagName.value = '';
  await loadTags();
}

// Implements: [REQ-19] [AC-46] 创建跨服务标签合并单：岗位映射与课程关联迁移到保留标签
async function onMerge(): Promise<void> {
  mergeError.value = '';
  if (selectedSourceIds.value.length === 0 || targetTagId.value === '') {
    // 必填不完整不静默提交
    mergeError.value = '请选择源标签与保留标签';
    return;
  }
  try {
    mergeResult.value = await createTagMerge({
      sourceTagIds: [...selectedSourceIds.value],
      targetTagId: targetTagId.value,
    });
  } catch (error) {
    mergeError.value = toUserMessage(error);
  }
}

// Implements: [REQ-19] [AC-46] 合并失败可重试（plan.md#5.3、INV-18）：幂等重试未完成合并步骤，409 显式不覆盖
async function onRetry(): Promise<void> {
  const current = mergeResult.value;
  if (current === null) return;
  mergeError.value = '';
  try {
    mergeResult.value = await retryTagMerge(current.mergeId, current.version);
  } catch (error) {
    mergeError.value = toUserMessage(error);
  }
}

onMounted(() => {
  void loadTags();
});
</script>

<template>
  <section>
    <h1>标签治理</h1>

    <!-- 标准技能标签查询（REQ-19：keyword=标签名模糊、category=分类精确） -->
    <section data-test="tags-section">
      <h2>标准技能标签</h2>
      <label>标签名<input v-model="keyword" data-test="tag-keyword" /></label>
      <label>
        标签分类
        <select data-test="tag-category" v-model="category">
          <option value="">全部分类</option>
          <option v-for="item in TAG_CATEGORIES" :key="item" :value="item">{{ item }}</option>
        </select>
      </label>
      <button type="button" data-test="tag-query-button" @click="loadTags">查询</button>
      <p v-if="tagsLoading">加载中</p>
      <p v-if="tagsError !== ''" role="alert" data-test="tags-error">{{ tagsError }}</p>
      <p v-if="!tagsLoading && tagsError === '' && tags.length === 0" data-test="tags-empty">暂无标准技能标签</p>
      <ul>
        <li v-for="tag in tags" :key="tag.id" data-test="tag-row">
          <label v-if="tag.status === 'ACTIVE'">
            <input type="checkbox" data-test="source-checkbox" :value="tag.id" v-model="selectedSourceIds" />
            选为源标签
          </label>
          <span>{{ tag.id }} {{ tag.tagName }} / {{ tag.categoryName }} / {{ tagStatusLabel(tag.status) }}</span>
        </li>
      </ul>
    </section>

    <!-- Implements: [REQ-19] [AC-25] 新增标准技能标签：标签分类五类词表（spec.md 术语表“标签分类”） -->
    <section data-test="create-section">
      <h2>新增标准技能标签</h2>
      <label>标签名<input v-model="newTagName" data-test="new-tag-name" /></label>
      <label>
        标签分类
        <select data-test="new-tag-category" v-model="newTagCategory">
          <option v-for="item in TAG_CATEGORIES" :key="item" :value="item">{{ item }}</option>
        </select>
      </label>
      <button type="button" data-test="create-button" @click="onCreate">新增</button>
      <p v-if="createSuccess !== ''" data-test="create-success">{{ createSuccess }}</p>
      <p v-if="createError !== ''" role="alert" data-test="create-error">{{ createError }}</p>
    </section>

    <!-- Implements: [REQ-19] [AC-46] 标签合并：进度/失败/重试反馈显式（spec.md#AC-46、INV-18、plan.md#5.3） -->
    <section data-test="merge-section">
      <h2>标签合并</h2>
      <label>
        保留标签
        <select data-test="target-select" v-model="targetTagId">
          <option value="" disabled>请选择</option>
          <option v-for="tag in activeTags" :key="tag.id" :value="tag.id">{{ tag.id }} {{ tag.tagName }}</option>
        </select>
      </label>
      <button type="button" data-test="merge-button" @click="onMerge">发起合并</button>
      <p v-if="mergeError !== ''" role="alert" data-test="merge-error">{{ mergeError }}</p>
      <section v-if="mergeResult !== null" data-test="merge-result">
        <p>源标签：{{ mergeResult.sourceTagIds.join('、') }}</p>
        <p>保留标签：{{ mergeResult.targetTagId }}</p>
        <p>合并状态：{{ mergeStatusLabel(mergeResult.status) }}</p>
        <p>课程关联迁移：{{ stepLabel(mergeResult.courseStep) }}</p>
        <p>本地岗位映射迁移：{{ stepLabel(mergeResult.localStep) }}</p>
        <p v-if="mergeResult.diagnostic !== null" data-test="merge-diagnostic">诊断：{{ mergeResult.diagnostic }}</p>
        <button v-if="canRetryTagMerge(mergeResult)" type="button" data-test="retry-button" @click="onRetry">
          重试合并
        </button>
      </section>
    </section>
  </section>
</template>
