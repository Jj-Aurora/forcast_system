<!-- Implements: [REQ-09] [AC-11] 多维查询与报告页（tasks.md T310，来源 spec.md#REQ-09/AC-11、spec.md#REQ-15/AC-20/AC-22、plan.md#3.1、plan.md#3.7）
     组合条件查询仅使用有效正式数据，无匹配数据明确显示不伪造；固定分析报告模板导出 Word/PDF，
     仅完整成功响应才报告成功（下载一致性由 analysisClient 保证），导出失败显式提示不报成功。 -->
<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ApiError, type AnalysisFilter } from '../../types/api';
import {
  exportReport,
  getJobDemand,
  queryAnalysis,
  toJobDemandDisplay,
  type AnalysisQueryDimension,
  type AnalysisQueryView,
  type JobDemandDisplay,
  type JobDemandView,
  type ReportFormat,
} from '../../services/analysisClient';

const PAGE_SIZE = 10;

/** 查询维度词表（spec.md#REQ-09：岗位名称/城市/企业/标准标签） */
const DIMENSION_LABELS: Record<AnalysisQueryDimension, string> = {
  jobName: '岗位名称',
  city: '城市',
  company: '企业',
  standardTag: '标准标签',
};

/** 报告格式词表（REQ-09/AC-11：固定分析报告模板导出 Word 或 PDF） */
const FORMAT_LABELS: Record<ReportFormat, string> = { docx: 'Word', pdf: 'PDF' };

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 409 版本冲突/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

// —— 统一筛选（plan.md#3.1 统一筛选；spec.md#SCN-03 时间/企业/区域/岗位/技能条件）——
const filterForm = reactive({ from: '', to: '', enterpriseNames: '', cities: '', jobNames: '', standardTagIds: '' });
const dimension = ref<AnalysisQueryDimension>('jobName');
const appliedFilter = ref<AnalysisFilter | undefined>(undefined);

function listValue(raw: string): string[] | undefined {
  const items = raw
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '');
  return items.length > 0 ? items : undefined;
}

function buildFilter(): AnalysisFilter | undefined {
  const filter: AnalysisFilter = {
    from: filterForm.from || undefined,
    to: filterForm.to || undefined,
    enterpriseNames: listValue(filterForm.enterpriseNames),
    cities: listValue(filterForm.cities),
    jobNames: listValue(filterForm.jobNames),
    standardTagIds: listValue(filterForm.standardTagIds),
  };
  return Object.values(filter).some((value) => value !== undefined) ? filter : undefined;
}

// —— 多维查询区块（独立 loading/error/empty，plan.md#3.1）——
const queryLoading = ref(false);
const queryError = ref('');
const queryResult = ref<AnalysisQueryView | null>(null);

// —— 岗位分页区块（REQ-15/AC-20）——
const jobsLoading = ref(true);
const jobsError = ref('');
const jobs = ref<JobDemandView | null>(null);

// —— 报告导出（REQ-09/AC-11）——
const reportFormat = ref<ReportFormat>('docx');
const exporting = ref(false);
const exportError = ref('');
const exportSuccess = ref('');

function onDimensionChange(event: Event): void {
  dimension.value = (event.target as HTMLSelectElement).value as AnalysisQueryDimension;
}

function onFormatChange(event: Event): void {
  reportFormat.value = (event.target as HTMLSelectElement).value as ReportFormat;
}

/** 同比展示（AC-20/AC-22）：后端格式化字符串透传不重算；零基期“暂无对比”不伪 0% */
function yearOnYearText(display: JobDemandDisplay): string {
  return display.yearOnYear.state === 'COMPARABLE' ? `同比：${display.yearOnYear.rate}` : '同比：暂无对比';
}

function jobRows(view: JobDemandView): JobDemandDisplay[] {
  return view.jobs.map(toJobDemandDisplay);
}

async function runQuery(): Promise<void> {
  queryLoading.value = true;
  queryError.value = '';
  try {
    queryResult.value = await queryAnalysis({ dimension: dimension.value, filter: appliedFilter.value });
  } catch (error) {
    // 失败显式（禁吞错）：查询失败不得伪装为无匹配数据
    queryResult.value = null;
    queryError.value = toUserMessage(error);
  } finally {
    queryLoading.value = false;
  }
}

async function loadJobs(page: number): Promise<void> {
  jobsLoading.value = true;
  jobsError.value = '';
  try {
    jobs.value = await getJobDemand(appliedFilter.value, page, PAGE_SIZE);
  } catch (error) {
    jobsError.value = toUserMessage(error);
  } finally {
    jobsLoading.value = false;
  }
}

// Implements: [REQ-09] [AC-11] 组合条件查询：统一筛选同时响应多维查询与岗位分页
async function onSearch(): Promise<void> {
  appliedFilter.value = buildFilter();
  await Promise.all([runQuery(), loadJobs(1)]);
}

// Implements: [REQ-09] [AC-11] 固定分析报告模板导出：导出失败不得报告成功（spec.md#REQ-09 异常场景）
async function onExport(): Promise<void> {
  exporting.value = true;
  exportError.value = '';
  exportSuccess.value = '';
  try {
    await exportReport(reportFormat.value, appliedFilter.value);
    // 仅完整成功响应才报告成功（plan.md#3.7 下载一致性）
    exportSuccess.value = `分析报告.${reportFormat.value} 导出成功`;
  } catch (error) {
    exportError.value = toUserMessage(error);
  } finally {
    exporting.value = false;
  }
}

onMounted(() => {
  void loadJobs(1);
});
</script>

<template>
  <section>
    <h1>多维查询与报告</h1>

    <!-- Implements: [REQ-09] [AC-11] 组合条件：时间、企业、区域、岗位、技能（spec.md#SCN-03） -->
    <section data-test="filter-section">
      <h2>组合条件</h2>
      <label>开始时间<input v-model="filterForm.from" type="date" data-test="filter-from" /></label>
      <label>结束时间<input v-model="filterForm.to" type="date" data-test="filter-to" /></label>
      <label>企业（逗号分隔）<input v-model="filterForm.enterpriseNames" data-test="filter-enterprises" /></label>
      <label>区域（逗号分隔）<input v-model="filterForm.cities" data-test="filter-cities" /></label>
      <label>岗位（逗号分隔）<input v-model="filterForm.jobNames" data-test="filter-jobs" /></label>
      <label>标准标签 ID（逗号分隔）<input v-model="filterForm.standardTagIds" data-test="filter-tags" /></label>
      <label>
        查询维度
        <select data-test="dimension-select" :value="dimension" @change="onDimensionChange">
          <option v-for="(label, key) in DIMENSION_LABELS" :key="key" :value="key">{{ label }}</option>
        </select>
      </label>
      <button type="button" data-test="query-button" @click="onSearch">查询</button>
    </section>

    <!-- Implements: [REQ-09] [AC-11] 多维查询结果：无匹配数据明确显示不伪造（spec.md#REQ-09 异常场景） -->
    <section data-test="query-section">
      <h2>查询结果</h2>
      <p v-if="queryLoading">加载中</p>
      <p v-if="queryError !== ''" role="alert" data-test="query-error">{{ queryError }}</p>
      <p v-if="!queryLoading && queryError === '' && queryResult === null" data-test="query-hint">
        设置组合条件后点击查询
      </p>
      <template v-if="queryResult !== null">
        <p v-if="queryResult.items.length === 0" data-test="query-empty">无匹配数据</p>
        <template v-else>
          <table>
            <tbody>
              <tr v-for="item in queryResult.items" :key="item.key" data-test="query-row">
                <td>{{ item.key }}</td>
                <td>{{ item.count }}</td>
              </tr>
            </tbody>
          </table>
          <p>共 {{ queryResult.totalCount }} 条</p>
        </template>
      </template>
    </section>

    <!-- Implements: [REQ-15] [AC-20] 岗位需求明细：精确分组降序、同比；AC-22 零基期“暂无对比” -->
    <section data-test="jobs-section">
      <h2>岗位需求明细</h2>
      <p v-if="jobsLoading">加载中</p>
      <p v-if="jobsError !== ''" role="alert" data-test="jobs-error">{{ jobsError }}</p>
      <template v-if="jobs !== null">
        <p v-if="jobs.jobs.length === 0" data-test="jobs-empty">暂无岗位数据</p>
        <table v-else>
          <tbody>
            <tr v-for="row in jobRows(jobs)" :key="row.name" data-test="job-row">
              <td>{{ row.name }}</td>
              <td>需求数量：{{ row.count }}</td>
              <td>累计：{{ row.total }}</td>
              <td>最近发布时间：{{ row.latest ?? '暂无' }}</td>
              <td>{{ yearOnYearText(row) }}</td>
            </tr>
          </tbody>
        </table>
        <p>第 {{ jobs.page }} 页（共 {{ jobs.totalCount }} 条）</p>
        <button type="button" data-test="jobs-prev" :disabled="jobs.page <= 1" @click="loadJobs(jobs.page - 1)">
          上一页
        </button>
        <button type="button" data-test="jobs-next" :disabled="!jobs.hasMore" @click="loadJobs(jobs.page + 1)">
          下一页
        </button>
      </template>
    </section>

    <!-- Implements: [REQ-09] [AC-11] 固定分析报告模板导出 Word/PDF：失败显式不报成功（T310 完成判据） -->
    <section data-test="report-section">
      <h2>报告导出</h2>
      <label>
        导出格式
        <select data-test="report-format" :value="reportFormat" @change="onFormatChange">
          <option v-for="(label, key) in FORMAT_LABELS" :key="key" :value="key">{{ label }}</option>
        </select>
      </label>
      <button type="button" data-test="export-button" :disabled="exporting" @click="onExport">导出报告</button>
      <p v-if="exporting">导出中</p>
      <p v-if="exportSuccess !== ''" data-test="export-success">{{ exportSuccess }}</p>
      <p v-if="exportError !== ''" role="alert" data-test="export-error">{{ exportError }}</p>
    </section>
  </section>
</template>
