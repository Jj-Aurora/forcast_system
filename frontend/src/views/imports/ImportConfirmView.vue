<!-- Implements: [REQ-05] [REQ-08] [AC-05] [AC-07] [AC-44] [AC-40] 人工确认表单（tasks.md T304，来源 spec.md#REQ-05/REQ-08、spec.md#AC-05/07/44/40、plan.md#3.1） -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useImportStore } from '../../stores/importStore';
import { importTaskStatusLabel, matchMethodLabel, mappingStatusLabel } from '../../services/importClient';
import { ApiError } from '../../types/api';
import type {
  ImportConfirmationData,
  ImportMappingItem,
  ImportTaskView,
  MatchMethod,
  MappingStatus,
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

const importStore = useImportStore();

// —— 人工确认区块（独立 loading/error/empty，plan.md#3.1）；首屏即加载中，避免空态闪烁 ——
const taskLoading = ref(true);
const taskError = ref('');
const timedOut = ref(false);
const task = ref<ImportTaskView | null>(null);
const rows = ref<MappingRow[]>([]);
/** 人工全量映射模式（AC-44：无缓存且 AI 预映射失败时切换） */
const manualFullMapping = ref(false);

const submitting = ref(false);
const confirmError = ref('');
const confirmedStatus = ref<ImportTaskView['importStatus'] | null>(null);

const confirmation = computed<ImportConfirmationData | null>(() => task.value?.confirmation ?? null);
/** 缓存匹配结果优先呈现（AC-07/REQ-05：同格式文件优先使用字段映射缓存） */
const cachePreferred = computed(() => rows.value.some((row) => row.matchMethod === 'CACHE'));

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

function toSubmitItem(row: MappingRow): ImportMappingItem {
  const systemField = row.selectedSystemField === '' ? null : row.selectedSystemField;
  const edited = row.selectedSystemField !== (row.originalSystemField ?? '');
  return {
    sourceHeader: row.sourceHeader,
    sourceSample: row.sourceSample,
    systemField,
    // 人工修正或人工全量映射 → 人工匹配；未修正行保留原匹配方式（缓存匹配优先保留）
    matchMethod: systemField === null ? null : manualFullMapping.value || edited ? 'MANUAL' : row.matchMethod,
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

// Implements: [REQ-05] [AC-40] 待处理超时删除：任务进入待处理后 2 小时未人工确认被删除，提示重新发起导入
async function load(): Promise<void> {
  taskLoading.value = true;
  taskError.value = '';
  timedOut.value = false;
  try {
    const view = await importStore.loadTask();
    task.value = view;
    rows.value = (view.confirmation?.mappings ?? []).map(toRow);
    manualFullMapping.value = false;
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
  importStore.clearCurrentTaskId();
  task.value = null;
  rows.value = [];
  timedOut.value = false;
}

// Implements: [REQ-05] [AC-05] 人工确认提交：确认或修正映射后任务转为“已处理”，系统自动进入分析
async function onSubmit(): Promise<void> {
  const current = task.value;
  if (current === null) return;
  submitting.value = true;
  confirmError.value = '';
  confirmedStatus.value = null;
  try {
    const result = await importStore.confirmMappings({
      mappings: rows.value.map(toSubmitItem),
      version: current.version,
    });
    confirmedStatus.value = result.importStatus;
  } catch (error) {
    // 失败显式（禁吞错）：确认失败不伪装成功，诊断直接暴露
    confirmError.value = error instanceof ApiError ? error.message : `提交失败：${(error as Error).message}`;
  } finally {
    submitting.value = false;
  }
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
    <h1>数据导入：人工确认</h1>

    <section data-test="confirm-section">
      <p v-if="taskLoading" data-test="task-loading">加载中</p>
      <p v-else-if="taskError !== ''" role="alert" data-test="task-error">{{ taskError }}</p>
      <!-- Implements: [REQ-05] [AC-40] 超时删除提示重新导入（tasks.md T304 完成判据） -->
      <template v-else-if="timedOut">
        <p role="alert" data-test="timeout-notice">
          待处理超时：任务进入待处理后 2 小时仍未人工确认，任务、对应临时文件及未发布暂存记录已被删除。请重新发起导入。
        </p>
        <button type="button" data-test="reimport-button" @click="onReimport">重新导入</button>
      </template>
      <p v-else-if="task === null" data-test="no-task-empty">尚未选择导入任务，请重新发起导入</p>
      <template v-else>
        <!-- Implements: [REQ-05] [AC-05] 人工确认所需数据：任务编码、状态（spec.md#SCN-02 步骤 3） -->
        <div data-test="task-summary">
          <p>任务编码：{{ task.taskCode }}</p>
          <p>文件名：{{ task.fileName }}</p>
          <p>导入状态：{{ importTaskStatusLabel(task.importStatus) }}</p>
        </div>
        <p v-if="confirmation === null" data-test="confirm-empty">暂无待确认数据</p>
        <template v-else>
          <h2>人工确认表单</h2>
          <p data-test="record-summary">待确认记录摘要：共 {{ confirmation.rawRecordCount }} 条原始招聘记录</p>
          <ul>
            <li v-for="header in confirmation.sourceHeaders" :key="header" data-test="header-item">{{ header }}</li>
          </ul>
          <ul v-if="confirmation.firstRow != null">
            <li v-for="(value, key) in confirmation.firstRow" :key="key" data-test="first-row-item">{{ key }}：{{ value }}</li>
          </ul>
          <!-- Implements: [REQ-05] [AC-07] 缓存优先展示：缓存匹配结果优先呈现（spec.md#AC-07） -->
          <p v-if="cachePreferred" data-test="cache-notice">缓存匹配结果优先展示：同格式文件优先复用字段映射缓存</p>
          <!-- Implements: [REQ-05] [REQ-08] [AC-44] 无缓存且 AI 预映射失败：诊断显式暴露 + 转人工全量映射（spec.md#AC-44） -->
          <template v-if="confirmation.diagnostic != null">
            <p role="alert" data-test="mapping-diagnostic">预映射失败诊断：{{ confirmation.diagnostic }}</p>
            <button type="button" data-test="manual-full-mapping-button" @click="activateManualFullMapping">
              转人工全量映射
            </button>
          </template>
          <p v-if="manualFullMapping" data-test="manual-mode-notice">
            人工全量映射模式：请为每个来源字段人工选择系统字段（人工匹配）
          </p>

          <!-- Implements: [REQ-05] [AC-07] 导入字段映射表单：映射选择/修正，五匹配方式/三处理状态词表，未匹配字段不被静默忽略 -->
          <table>
            <tbody>
              <tr v-for="row in rows" :key="row.sourceHeader" data-test="mapping-row">
                <td>{{ row.sourceHeader }}</td>
                <td>{{ row.sourceSample ?? '—' }}</td>
                <td>
                  <select v-model="row.selectedSystemField" data-test="mapping-select">
                    <option value="">未映射</option>
                    <option v-for="field in SYSTEM_FIELDS" :key="field.key" :value="field.key">
                      {{ field.label }}（{{ field.key }}）
                    </option>
                  </select>
                </td>
                <td v-if="row.matchMethod !== null" data-test="mapping-method">
                  匹配方式：{{ matchMethodLabel(row.matchMethod) }}
                </td>
                <td data-test="mapping-status">处理状态：{{ mappingStatusLabel(row.status) }}</td>
                <td v-if="row.diagnostic !== null" data-test="mapping-diagnostic-item">诊断：{{ row.diagnostic }}</td>
              </tr>
            </tbody>
          </table>
          <button type="button" data-test="confirm-submit" :disabled="submitting" @click="onSubmit">提交人工确认</button>
          <p v-if="confirmError !== ''" role="alert" data-test="confirm-error">{{ confirmError }}</p>
          <p v-if="confirmedStatus !== null" data-test="confirm-success">
            人工确认成功：任务状态已转为{{ importTaskStatusLabel(confirmedStatus) }}，将自动进入分析
          </p>
        </template>
      </template>
    </section>
  </section>
</template>
