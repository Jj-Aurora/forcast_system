<!-- Implements: [REQ-19] [AC-24] [AC-46] 目标企业清单页（tasks.md T312，来源 spec.md#REQ-10/AC-15、spec.md#AC-24/INV-04、spec.md#REQ-20、plan.md#3.3/3.1）
     手工/Excel 维护保存生效并保留审计记录；Excel 导入结果（成功/失败明细）显式展示；
     软数智云归属由 AI 自动判定、自动生效、不可人工修正（INV-04）：仅查询与展示，无任何修改归属的交互入口。
     SCR-09 补缺（prototype-plan.md §4.1/§4.3 FLOW-09、§5 STATE-20/26、§7.2 PD-04）：
     删除为破坏性操作的二次确认（PD-07，可键盘完成）、清单为空明示（STATE-20/AC-15）、状态通告（aria-live）。 -->
<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue';
import { ApiError } from '../../types/api';
import {
  createTargetEnterprise,
  deleteTargetEnterprise,
  importTargetEnterprises,
  listTargetEnterprises,
  toSoftDataIntelCloudDisplay,
  type SoftDataIntelCloudDisplay,
  type TargetEnterpriseImportResult,
  type TargetEnterpriseView,
} from '../../services/targetEnterpriseClient';

/** 来源词表（plan.md#3.5 TargetEnterpriseView.source：手工维护/Excel 导入） */
const SOURCE_LABELS: Record<TargetEnterpriseView['source'], string> = {
  MANUAL: '手工维护',
  IMPORT: 'Excel 导入',
};

/** 软数智云归属三态词表（INV-04：是/否/未判定，未判定不置值不以 0 冒充） */
const SOFT_LABELS: Record<SoftDataIntelCloudDisplay['state'], string> = {
  YES: '是',
  NO: '否',
  UNDETERMINED: '未判定',
};

/** 目标企业展示模型（归属转换在加载内完成，契约违背显式进入错误态，不静默渲染） */
interface TargetEnterpriseDisplay {
  id: string;
  enterpriseName: string;
  source: TargetEnterpriseView['source'];
  createdBy: string;
  version: string;
  softDataIntelCloud: SoftDataIntelCloudDisplay;
}

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 409 版本冲突/503 显式分类（plan.md#3.7 错误反馈），禁吞错；错误含原因与恢复方式（PD-04）
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}（恢复：刷新最新数据后重新操作）`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}（恢复：稍后重试）`;
    return `${error.message}（恢复：修正后重试）`;
  }
  return `操作失败：${(error as Error).message}（恢复：重试或刷新页面）`;
}

// —— 清单区块（独立 loading/error/empty，plan.md#3.1）——
const targetsLoading = ref(true);
const targetsError = ref('');
const targets = ref<TargetEnterpriseDisplay[]>([]);
const keyword = ref('');

// —— 手工维护（REQ-10/AC-15；删除为破坏性操作 → PD-07 二次确认）——
const newEnterpriseName = ref('');
const createSuccess = ref('');
const createError = ref('');
const deleteSuccess = ref('');
const deleteError = ref('');
const pendingDelete = ref<TargetEnterpriseDisplay | null>(null);
const deleteConfirmButton = ref<HTMLButtonElement | null>(null);

// —— Excel 批量维护（REQ-10/AC-15）：保存结果与逐行失败明细显式 ——
const importFile = ref<File | null>(null);
const importResult = ref<TargetEnterpriseImportResult | null>(null);
const importError = ref('');

function sourceLabel(source: TargetEnterpriseView['source']): string {
  return SOURCE_LABELS[source];
}

function softLabel(state: SoftDataIntelCloudDisplay['state']): string {
  return SOFT_LABELS[state];
}

// Implements: [REQ-10] [AC-24] 软数智云归属仅展示三态（toSoftDataIntelCloudDisplay），无任何写入口（INV-04）
function toDisplay(item: TargetEnterpriseView): TargetEnterpriseDisplay {
  return {
    id: item.id,
    enterpriseName: item.enterpriseName,
    source: item.source,
    createdBy: item.createdBy,
    version: item.version,
    softDataIntelCloud: toSoftDataIntelCloudDisplay(item),
  };
}

async function load(): Promise<void> {
  targetsLoading.value = true;
  targetsError.value = '';
  try {
    targets.value = (await listTargetEnterprises(keyword.value || undefined)).map(toDisplay);
  } catch (error) {
    targets.value = [];
    targetsError.value = toUserMessage(error);
  } finally {
    targetsLoading.value = false;
  }
}

// Implements: [REQ-10] [AC-15] 手工新增目标企业：保存生效并保留审计记录（spec.md#REQ-10）
async function onCreate(): Promise<void> {
  createSuccess.value = '';
  createError.value = '';
  try {
    await createTargetEnterprise({ enterpriseName: newEnterpriseName.value });
  } catch (error) {
    createError.value = toUserMessage(error);
    return;
  }
  createSuccess.value = '已保存并生效，保留审计记录';
  newEnterpriseName.value = '';
  await load();
}

// Implements: [REQ-10] [AC-15] 删除为破坏性操作（PD-07 二次确认）：确认前不删除，确认可键盘完成
function onDeleteClick(row: TargetEnterpriseDisplay): void {
  deleteError.value = '';
  pendingDelete.value = row;
  void nextTick(() => deleteConfirmButton.value?.focus());
}

function onDeleteCancel(): void {
  pendingDelete.value = null;
}

// Implements: [REQ-10] [AC-15] 删除目标企业并留审计（plan.md#3.3 版本 → 204；409 防覆盖）
async function onDelete(item: TargetEnterpriseDisplay): Promise<void> {
  pendingDelete.value = null;
  deleteSuccess.value = '';
  deleteError.value = '';
  try {
    await deleteTargetEnterprise(item.id, item.version);
  } catch (error) {
    deleteError.value = toUserMessage(error);
    return;
  }
  deleteSuccess.value = '已删除并保留审计记录';
  await load();
}

function onFileChange(event: Event): void {
  const files = (event.target as HTMLInputElement).files;
  importFile.value = files === null || files.length === 0 ? null : files[0];
}

// Implements: [REQ-10] [AC-15] Excel 批量维护：保存结果与逐行失败明细显式展示，失败不伪造成功结果
async function onImport(): Promise<void> {
  importResult.value = null;
  importError.value = '';
  const file = importFile.value;
  if (file === null) {
    importError.value = '请先选择 Excel 文件（恢复：选择 .xlsx 文件后重试）';
    return;
  }
  try {
    importResult.value = await importTargetEnterprises(file);
  } catch (error) {
    importError.value = toUserMessage(error);
    return;
  }
  await load();
}

onMounted(() => {
  void load();
});
</script>

<template>
  <section>
    <div class="page-header">
      <h1 class="page-title">目标企业清单</h1>
    </div>

    <!-- Implements: [REQ-10] [AC-24] 软数智云归属不可人工修正（INV-04），仅查询与展示（STATE-26 自动生效、无修改入口） -->
    <p class="state-info soft-notice" data-test="soft-notice">
      软数智云归属由 AI 自动判定，自动生效、不可人工修正（INV-04）
    </p>

    <div class="content-grid">
      <div class="content-main">
        <section class="card" data-test="targets-section">
          <h2 class="card-title">清单</h2>
          <div class="filter-row">
            <label class="filter-item">企业名称<input v-model="keyword" data-test="keyword-input" /></label>
            <button type="button" class="btn btn--primary" data-test="search-button" @click="load">查询</button>
          </div>
          <p v-if="targetsLoading" aria-live="polite">加载中</p>
          <p v-if="targetsError !== ''" class="state-error" role="alert" data-test="targets-error">{{ targetsError }}</p>
          <p v-if="!targetsLoading && targetsError === '' && targets.length === 0" data-test="targets-empty">
            暂无目标企业（清单为空）：清单维护保存后生效；清单为空时数据覆盖企业卡显示「暂无覆盖率」（AC-15）
          </p>
          <table v-if="targets.length > 0">
            <thead>
              <tr>
                <th scope="col">企业名称</th>
                <th scope="col">来源</th>
                <th scope="col">维护人</th>
                <th scope="col">软数智云归属</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in targets" :key="row.id" data-test="target-row">
                <td>{{ row.enterpriseName }}</td>
                <td>{{ sourceLabel(row.source) }}</td>
                <td>{{ row.createdBy }}</td>
                <td>
                  <span class="badge" :class="row.softDataIntelCloud.state === 'YES' ? 'badge--success' : row.softDataIntelCloud.state === 'NO' ? 'badge--neutral' : 'badge--warning'" data-test="soft-attr">{{ softLabel(row.softDataIntelCloud.state) }}</span>
                </td>
                <td><button type="button" class="btn btn--secondary btn--sm" data-test="delete-button" @click="onDeleteClick(row)">删除</button></td>
              </tr>
            </tbody>
          </table>
        </section>

        <!-- Implements: [REQ-10] [AC-15] Excel 批量维护：保存结果与逐行失败明细显式（plan.md#3.3） -->
        <section class="card" data-test="import-section">
          <h2 class="card-title">Excel 批量维护</h2>
          <div class="filter-row">
            <label class="filter-item">
              选择 Excel 文件
              <input type="file" accept=".xlsx" data-test="import-file" @change="onFileChange" />
            </label>
            <button type="button" class="btn btn--primary" data-test="import-button" @click="onImport">导入</button>
          </div>
          <p v-if="importError !== ''" class="state-error" role="alert" data-test="import-error">{{ importError }}</p>
          <section v-if="importResult !== null" class="import-result" data-test="import-result" aria-live="polite">
            <p>总数：{{ importResult.total }}</p>
            <p>成功：{{ importResult.successCount }}</p>
            <p>失败：{{ importResult.failureCount }}</p>
            <ul>
              <li v-for="item in importResult.successes" :key="item.id" data-test="import-success-row">
                {{ item.enterpriseName }}
              </li>
            </ul>
            <ul>
              <li v-for="failure in importResult.failures" :key="failure.row" data-test="import-failure-row">
                第 {{ failure.row }} 行：{{ failure.enterpriseName }} — {{ failure.reason }}
              </li>
            </ul>
          </section>
        </section>
      </div>

      <aside class="content-side">
        <!-- Implements: [REQ-10] [AC-15] 手工维护：保存生效并保留审计记录（spec.md#REQ-10/AC-15） -->
        <section class="card" data-test="create-section">
          <h2 class="card-title">手工新增</h2>
          <label class="filter-item">企业名称<input v-model="newEnterpriseName" data-test="new-enterprise-name" /></label>
          <button type="button" class="btn btn--primary" data-test="create-button" @click="onCreate">新增</button>
          <p v-if="createSuccess !== ''" class="state-success" data-test="create-success" aria-live="polite">{{ createSuccess }}</p>
          <p v-if="createError !== ''" class="state-error" role="alert" data-test="create-error">{{ createError }}</p>
        </section>

        <!-- Implements: [REQ-10] [AC-15] 删除二次确认（PD-07，破坏性操作可键盘完成）与删除结果反馈 -->
        <section class="delete-area" data-test="delete-section">
          <section v-if="pendingDelete !== null" class="confirm-box" data-test="delete-confirm" role="group" aria-label="删除目标企业二次确认">
            <p>确认删除「{{ pendingDelete.enterpriseName }}」？删除后清单立即生效并保留审计记录（破坏性操作，需二次确认）。</p>
            <button ref="deleteConfirmButton" type="button" class="btn btn--danger btn--sm" data-test="delete-confirm-button" @click="onDelete(pendingDelete)">
              确认删除
            </button>
            <button type="button" class="btn btn--secondary btn--sm" data-test="delete-cancel-button" @click="onDeleteCancel">取消</button>
          </section>
          <p v-if="deleteSuccess !== ''" class="state-success" data-test="delete-success" aria-live="polite">{{ deleteSuccess }}</p>
          <p v-if="deleteError !== ''" class="state-error" role="alert" data-test="delete-error">{{ deleteError }}</p>
        </section>
      </aside>
    </div>
  </section>
</template>

<style scoped>
/* PD-10 布局：筛选表单行 + 主栏（清单/导入）/右侧栏（新增/删除反馈），复用全局 .card/.btn/.badge/.state-* */
.soft-notice {
  margin-bottom: 16px;
}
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
.filter-item input {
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
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--color-demo-border);
  border-radius: 8px;
  background: var(--color-demo-bg);
}
.delete-area p {
  margin-top: 8px;
}
.import-result {
  margin-top: 12px;
}
@media (max-width: 1023px) {
  .content-grid {
    grid-template-columns: 1fr;
  }
}
</style>
