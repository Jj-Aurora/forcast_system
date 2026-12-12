<!-- Implements: [REQ-19] [AC-24] [AC-46] 标签治理页（tasks.md T312，来源 spec.md#REQ-19/AC-25/AC-46、spec.md#INV-18、plan.md#5.3、plan.md#3.1）
     标准技能标签新增（标签分类限定五类词表）与标签合并单进度/失败/重试显式：
     合并失败可重试、状态显式（T312 完成判据），失败不报告完成、409 版本冲突显式不覆盖。
     SCR-08 补缺（prototype-plan.md §4.1/§4.3 FLOW-08、§5 STATE-24/25、§7.2 PD-04）：
     待映射处理与原始标签→标准技能标签映射追溯（Q3 已裁决并入）、合并为破坏性操作的二次确认（PD-07）、
     审计留痕展示（REQ-19 操作留审计记录、INV-18 合并审计与原始文本保留）。 -->
<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import {
  canRetryTagMerge,
  createSkillTag,
  createTagMerge,
  getTagMerge,
  listSkillTags,
  listTagAuditRecords,
  listTagMappings,
  retryTagMerge,
  TAG_CATEGORIES,
  type RawSkillTagMappingView,
  type SkillTagView,
  type TagAuditRecordView,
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
    // 409 版本冲突/503 显式分类（plan.md#3.7 错误反馈），禁吞错；错误含原因与恢复方式（PD-04）
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}（恢复：刷新最新数据后重新操作）`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}（恢复：稍后重试）`;
    return `${error.message}（恢复：修正后重试）`;
  }
  return `操作失败：${(error as Error).message}（恢复：重试或刷新页面）`;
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
const newTagNameInput = ref<HTMLInputElement | null>(null);

// —— 标签合并（REQ-19/AC-46；合并为破坏性操作 → PD-07 二次确认）——
const selectedSourceIds = ref<string[]>([]);
const targetTagId = ref('');
const mergeError = ref('');
const mergeResult = ref<TagMergeResult | null>(null);
const mergeConfirming = ref(false);
const mergeConfirmButton = ref<HTMLButtonElement | null>(null);
const mergeLoading = ref(false);

// —— 待映射处理与映射追溯（AC-25/STATE-24）、审计留痕（REQ-19/INV-18）：plan.md#3.3 真实端点 ——
const mappingRows = ref<RawSkillTagMappingView[]>([]);
const mappingError = ref('');
const auditRows = ref<TagAuditRecordView[]>([]);
const auditError = ref('');
const pendingRawTagId = ref('');

/** 映射方式词表（plan.md#3.3 mappedBy=AI/MANUAL；待映射无方式） */
const MAPPED_BY_LABELS: Record<'AI' | 'MANUAL', string> = {
  AI: 'AI 自动映射',
  MANUAL: '人工映射',
};

function mappedByLabel(mappedBy: RawSkillTagMappingView['mappedBy']): string {
  return mappedBy === null ? '—' : MAPPED_BY_LABELS[mappedBy];
}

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

/** 读取映射追溯与审计留痕（plan.md#3.3 GET /skills/tags/mappings、/skills/tags/audit；失败显式不吞错） */
async function loadTracePanels(): Promise<void> {
  mappingError.value = '';
  try {
    mappingRows.value = await listTagMappings();
  } catch (error) {
    mappingError.value = toUserMessage(error);
  }
  auditError.value = '';
  try {
    auditRows.value = await listTagAuditRecords();
  } catch (error) {
    auditError.value = toUserMessage(error);
  }
}

// Implements: [REQ-19] [AC-25] 待映射处理（STATE-24）：待映射显式，恢复路径「新增标签再映射」，不以默认标签掩盖
function onMapAgain(row: RawSkillTagMappingView): void {
  pendingRawTagId.value = row.rawTagId;
  newTagName.value = row.rawTagText;
  createError.value = '';
  createSuccess.value = `已带入待映射原始标签「${row.rawTagText}」，保存新标签后映射自动生效`;
  void nextTick(() => newTagNameInput.value?.focus());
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
  const pendingId = pendingRawTagId.value;
  const pendingText = mappingRows.value.find((row) => row.rawTagId === pendingId)?.rawTagText ?? '';
  newTagName.value = '';
  pendingRawTagId.value = '';
  await loadTracePanels();
  await loadTags();
  if (pendingId === '') {
    createSuccess.value = '标准技能标签已新增并生效';
    return;
  }
  const mapped = mappingRows.value.find((row) => row.rawTagId === pendingId);
  // AC-25：映射自动生效且原始标签仍可追溯；未自动映射时显式说明，不以默认标签掩盖
  createSuccess.value =
    mapped?.status === '已映射'
      ? `标准技能标签已新增并生效；待映射原始标签「${pendingText}」映射自动生效（原始标签保留可追溯）`
      : `标准技能标签已新增并生效；待映射原始标签「${pendingText}」仍为待映射（名称不一致未自动映射，不以默认标签掩盖）`;
}

// Implements: [REQ-19] [AC-46] 合并为破坏性操作（PD-07 二次确认）：必填不完整不进入确认，确认前不发起合并
function onMergeClick(): void {
  mergeError.value = '';
  if (selectedSourceIds.value.length === 0 || targetTagId.value === '') {
    // 必填不完整不静默提交
    mergeError.value = '请选择源标签与保留标签';
    return;
  }
  mergeConfirming.value = true;
  void nextTick(() => mergeConfirmButton.value?.focus());
}

function onMergeCancel(): void {
  mergeConfirming.value = false;
}

// Implements: [REQ-19] [AC-46] 创建跨服务标签合并单：岗位映射与课程关联迁移到保留标签
async function onMerge(): Promise<void> {
  mergeError.value = '';
  mergeConfirming.value = false;
  try {
    mergeResult.value = await createTagMerge({
      sourceTagIds: [...selectedSourceIds.value],
      targetTagId: targetTagId.value,
    });
  } catch (error) {
    mergeError.value = toUserMessage(error);
    return;
  }
  await loadTracePanels();
  await loadTags();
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
    return;
  }
  await loadTracePanels();
  await loadTags();
}

// Implements: [REQ-19] [AC-46] 合并进度/失败诊断回查（plan.md#5.3）：审计留痕可回查合并单进度
async function onViewMerge(mergeId: string): Promise<void> {
  mergeError.value = '';
  mergeLoading.value = true;
  try {
    mergeResult.value = await getTagMerge(mergeId);
  } catch (error) {
    mergeError.value = toUserMessage(error);
  } finally {
    mergeLoading.value = false;
  }
}

onMounted(() => {
  void loadTracePanels();
  void loadTags();
});
</script>

<template>
  <section>
    <div class="page-header">
      <h1 class="page-title">标签治理</h1>
    </div>

    <div class="content-grid">
      <div class="content-main">
        <!-- 标准技能标签查询（REQ-19：keyword=标签名模糊、category=分类精确） -->
        <section class="card" data-test="tags-section">
          <h2 class="card-title">标准技能标签</h2>
          <div class="filter-row">
            <label class="filter-item">标签名<input v-model="keyword" data-test="tag-keyword" /></label>
            <label class="filter-item">
              标签分类
              <select data-test="tag-category" v-model="category">
                <option value="">全部分类</option>
                <option v-for="item in TAG_CATEGORIES" :key="item" :value="item">{{ item }}</option>
              </select>
            </label>
            <button type="button" class="btn btn--primary" data-test="tag-query-button" @click="loadTags">查询</button>
          </div>
          <p v-if="tagsLoading" aria-live="polite">加载中</p>
          <p v-if="tagsError !== ''" class="state-error" role="alert" data-test="tags-error">{{ tagsError }}</p>
          <p v-if="!tagsLoading && tagsError === '' && tags.length === 0" data-test="tags-empty">暂无标准技能标签</p>
          <table>
            <tbody>
              <tr v-for="tag in tags" :key="tag.id" data-test="tag-row">
                <td><span>{{ tag.id }} {{ tag.tagName }} / {{ tag.categoryName }} / {{ tagStatusLabel(tag.status) }}</span></td>
                <td>
                  <label v-if="tag.status === 'ACTIVE'">
                    <input type="checkbox" data-test="source-checkbox" :value="tag.id" v-model="selectedSourceIds" />
                    选为源标签
                  </label>
                </td>
              </tr>
            </tbody>
          </table>
        </section>

        <!-- Implements: [REQ-19] [AC-25] 待映射处理与原始标签→标准技能标签映射追溯（STATE-24、Q3 并入）：
             映射保存自动生效；原始标签文本保留可追溯、不被覆盖；待映射显式，不以默认标签掩盖 -->
        <section class="card" data-test="mapping-section">
          <h2 class="card-title">原始标签与标准技能标签映射（待映射处理 / 追溯）</h2>
          <p>
            映射保存后自动生效；原始标签文本保留可追溯且不被覆盖（AC-25）。「待映射」表示暂无合适标准标签，
            不以默认标签掩盖，可通过「新增标签再映射」完成映射。
          </p>
          <p v-if="mappingError !== ''" class="state-error" role="alert" data-test="mapping-error">{{ mappingError }}</p>
          <p v-if="mappingRows.length === 0" data-test="mapping-empty">暂无原始标签映射记录</p>
          <table v-else>
            <thead>
              <tr>
                <th scope="col">原始技能标签文本</th>
                <th scope="col">映射状态</th>
                <th scope="col">标准技能标签</th>
                <th scope="col">映射方式</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in mappingRows" :key="row.rawTagId" data-test="mapping-row">
                <td data-test="mapping-raw-text">{{ row.rawTagText }}</td>
                <td data-test="mapping-status">{{ row.status }}</td>
                <td data-test="mapping-target">{{ row.standardTagName ?? '—（待映射，未绑定默认标签）' }}</td>
                <td>{{ mappedByLabel(row.mappedBy) }}</td>
                <td>
                  <button
                    v-if="row.status === '待映射'"
                    type="button"
                    class="btn btn--secondary btn--sm"
                    data-test="map-again-button"
                    @click="onMapAgain(row)"
                  >
                    新增标签再映射
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </section>

        <!-- Implements: [REQ-19] [AC-46] 审计留痕展示：操作留审计记录（REQ-19），合并保留原始技能标签文本与合并审计记录（INV-18） -->
        <section class="card" data-test="audit-section">
          <h2 class="card-title">审计留痕</h2>
          <p>标签治理操作留审计记录（REQ-19）；合并保留原始技能标签文本与合并审计记录（INV-18）。</p>
          <p v-if="auditError !== ''" class="state-error" role="alert" data-test="audit-error">{{ auditError }}</p>
          <p v-if="auditRows.length === 0" data-test="audit-empty">暂无审计记录</p>
          <table v-else>
            <thead>
              <tr>
                <th scope="col">时间</th>
                <th scope="col">操作人</th>
                <th scope="col">动作</th>
                <th scope="col">对象</th>
                <th scope="col">说明</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in auditRows" :key="row.auditId" data-test="audit-row">
                <td>{{ row.createdAt }}</td>
                <td>{{ row.operator }}</td>
                <td>{{ row.action }}</td>
                <td>{{ row.target }}</td>
                <td>{{ row.detail }}</td>
                <td>
                  <button
                    v-if="row.mergeId !== null"
                    type="button"
                    class="btn btn--secondary btn--sm"
                    data-test="view-merge-button"
                    @click="onViewMerge(row.mergeId)"
                  >
                    查看合并进度
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </section>
      </div>

      <aside class="content-side">
        <!-- Implements: [REQ-19] [AC-25] 新增标准技能标签：标签分类五类词表（spec.md 术语表“标签分类”） -->
        <section class="card" data-test="create-section">
          <h2 class="card-title">新增标准技能标签</h2>
          <label class="filter-item">标签名<input ref="newTagNameInput" v-model="newTagName" data-test="new-tag-name" /></label>
          <label class="filter-item">
            标签分类
            <select data-test="new-tag-category" v-model="newTagCategory">
              <option v-for="item in TAG_CATEGORIES" :key="item" :value="item">{{ item }}</option>
            </select>
          </label>
          <button type="button" class="btn btn--primary" data-test="create-button" @click="onCreate">新增</button>
          <p v-if="createSuccess !== ''" class="state-success" data-test="create-success" aria-live="polite">{{ createSuccess }}</p>
          <p v-if="createError !== ''" class="state-error" role="alert" data-test="create-error">{{ createError }}</p>
        </section>

        <!-- Implements: [REQ-19] [AC-46] 标签合并：进度/失败/重试反馈显式（spec.md#AC-46、INV-18、plan.md#5.3）；
             合并为破坏性操作，二次确认（PD-07），确认可键盘完成 -->
        <section class="card" data-test="merge-section">
          <h2 class="card-title">标签合并</h2>
          <label class="filter-item">
            保留标签
            <select data-test="target-select" v-model="targetTagId">
              <option value="" disabled>请选择</option>
              <option v-for="tag in activeTags" :key="tag.id" :value="tag.id">{{ tag.id }} {{ tag.tagName }}</option>
            </select>
          </label>
          <button type="button" class="btn btn--primary" data-test="merge-button" @click="onMergeClick">发起合并</button>
          <section v-if="mergeConfirming" class="confirm-box" data-test="merge-confirm" role="group" aria-label="标签合并二次确认">
            <p>确认合并？岗位映射与课程技能知识点关联将迁移到保留标签，源标签将被停用（破坏性操作，不可撤销）。</p>
            <button ref="mergeConfirmButton" type="button" class="btn btn--danger btn--sm" data-test="merge-confirm-button" @click="onMerge">
              确认合并
            </button>
            <button type="button" class="btn btn--secondary btn--sm" data-test="merge-cancel-button" @click="onMergeCancel">取消</button>
          </section>
          <p v-if="mergeError !== ''" class="state-error" role="alert" data-test="merge-error">{{ mergeError }}</p>
          <p v-if="mergeLoading" aria-live="polite">合并进度加载中</p>
          <section v-if="mergeResult !== null" class="merge-result" data-test="merge-result" aria-live="polite">
            <p>源标签：{{ mergeResult.sourceTagIds.join('、') }}</p>
            <p>保留标签：{{ mergeResult.targetTagId }}</p>
            <p>合并状态：{{ mergeStatusLabel(mergeResult.status) }}</p>
            <p>课程关联迁移：{{ stepLabel(mergeResult.courseStep) }}</p>
            <p>本地岗位映射迁移：{{ stepLabel(mergeResult.localStep) }}</p>
            <p v-if="mergeResult.diagnostic !== null" class="state-error" data-test="merge-diagnostic">诊断：{{ mergeResult.diagnostic }}</p>
            <button v-if="canRetryTagMerge(mergeResult)" type="button" class="btn btn--secondary btn--sm" data-test="retry-button" @click="onRetry">
              重试合并
            </button>
          </section>
        </section>
      </aside>
    </div>
  </section>
</template>

<style scoped>
/* PD-10 布局：主栏（标签表格/映射/审计）+ 右侧栏（新增/合并），复用全局 .card/.btn/.state-* */
.content-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 16px;
  align-items: start;
}
.filter-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px;
}
.filter-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: var(--color-muted);
}
.filter-item input,
.filter-item select {
  min-width: 150px;
  padding: 4px 8px;
  border: 1px solid var(--color-border);
  border-radius: 6px;
  background: var(--color-surface);
  color: var(--color-text);
}
.content-side .btn {
  margin-top: 8px;
}
.confirm-box {
  margin: 12px 0;
  padding: 12px;
  border: 1px solid var(--color-demo-border);
  border-radius: 8px;
  background: var(--color-demo-bg);
}
.merge-result {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--color-border);
  border-radius: 8px;
  background: #142230;
}
@media (max-width: 1023px) {
  .content-grid {
    grid-template-columns: 1fr;
  }
}
</style>
