<!-- Implements: [REQ-19] [AC-24] [AC-46] 目标企业清单页（tasks.md T312，来源 spec.md#REQ-10/AC-15、spec.md#AC-24/INV-04、spec.md#REQ-20、plan.md#3.3/3.1）
     手工/Excel 维护保存生效并保留审计记录；Excel 导入结果（成功/失败明细）显式展示；
     软数智云归属由 AI 自动判定、自动生效、不可人工修正（INV-04）：仅查询与展示，无任何修改归属的交互入口。 -->
<script setup lang="ts">
import { onMounted, ref } from 'vue';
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
    // 409 版本冲突/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

// —— 清单区块（独立 loading/error/empty，plan.md#3.1）——
const targetsLoading = ref(true);
const targetsError = ref('');
const targets = ref<TargetEnterpriseDisplay[]>([]);
const keyword = ref('');

// —— 手工维护（REQ-10/AC-15）——
const newEnterpriseName = ref('');
const createSuccess = ref('');
const createError = ref('');
const deleteSuccess = ref('');
const deleteError = ref('');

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

// Implements: [REQ-10] [AC-15] 删除目标企业并留审计（plan.md#3.3 版本 → 204；409 防覆盖）
async function onDelete(item: TargetEnterpriseDisplay): Promise<void> {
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
    importError.value = '请先选择 Excel 文件';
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
    <h1>目标企业清单</h1>

    <!-- Implements: [REQ-10] [AC-24] 软数智云归属不可人工修正（INV-04），仅查询与展示 -->
    <p data-test="soft-notice">
      软数智云归属由 AI 自动判定，自动生效、不可人工修正（INV-04）
    </p>

    <section data-test="targets-section">
      <h2>清单</h2>
      <label>企业名称<input v-model="keyword" data-test="keyword-input" /></label>
      <button type="button" data-test="search-button" @click="load">查询</button>
      <p v-if="targetsLoading">加载中</p>
      <p v-if="targetsError !== ''" role="alert" data-test="targets-error">{{ targetsError }}</p>
      <p v-if="!targetsLoading && targetsError === '' && targets.length === 0" data-test="targets-empty">
        暂无目标企业
      </p>
      <table v-if="targets.length > 0">
        <tbody>
          <tr v-for="row in targets" :key="row.id" data-test="target-row">
            <td>{{ row.enterpriseName }}</td>
            <td>来源：{{ sourceLabel(row.source) }}</td>
            <td>维护人：{{ row.createdBy }}</td>
            <td>软数智云归属：<span data-test="soft-attr">{{ softLabel(row.softDataIntelCloud.state) }}</span></td>
            <td><button type="button" data-test="delete-button" @click="onDelete(row)">删除</button></td>
          </tr>
        </tbody>
      </table>
    </section>

    <!-- Implements: [REQ-10] [AC-15] 手工维护：保存生效并保留审计记录（spec.md#REQ-10/AC-15） -->
    <section data-test="create-section">
      <h2>手工新增</h2>
      <label>企业名称<input v-model="newEnterpriseName" data-test="new-enterprise-name" /></label>
      <button type="button" data-test="create-button" @click="onCreate">新增</button>
      <p v-if="createSuccess !== ''" data-test="create-success">{{ createSuccess }}</p>
      <p v-if="createError !== ''" role="alert" data-test="create-error">{{ createError }}</p>
    </section>

    <section data-test="delete-section">
      <p v-if="deleteSuccess !== ''" data-test="delete-success">{{ deleteSuccess }}</p>
      <p v-if="deleteError !== ''" role="alert" data-test="delete-error">{{ deleteError }}</p>
    </section>

    <!-- Implements: [REQ-10] [AC-15] Excel 批量维护：保存结果与逐行失败明细显式（plan.md#3.3） -->
    <section data-test="import-section">
      <h2>Excel 批量维护</h2>
      <input type="file" accept=".xlsx" data-test="import-file" @change="onFileChange" />
      <button type="button" data-test="import-button" @click="onImport">导入</button>
      <p v-if="importError !== ''" role="alert" data-test="import-error">{{ importError }}</p>
      <section v-if="importResult !== null" data-test="import-result">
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
  </section>
</template>
