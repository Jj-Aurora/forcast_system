<!-- Implements: [REQ-09] [AC-11] 多维查询与报告（报告编制 Tab，tasks.md T310，来源 spec.md#REQ-09/AC-11、
     spec.md#REQ-15/AC-20/AC-22、plan.md#3.1、plan.md#3.7）
     组合条件查询仅使用有效正式数据，无匹配数据明确显示不伪造；固定分析报告模板导出 Word/PDF，
     仅完整成功响应才报告成功（下载一致性由 analysisClient 保证），导出失败显式提示不报成功。
     视觉按 analysis.html Tab 面板的卡片/表格/徽标风格（差异裁决：报告编制为独立 Tab，流程不变）。 -->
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
import DemoFailureToggle from '../../components/DemoFailureToggle.vue';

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
    // 失败显式（禁吞错）：查询失败不得伪装为无匹配数据；错误含原因与恢复方式（PD-04）
    queryResult.value = null;
    queryError.value = `${toUserMessage(error)}；恢复方式：请调整查询条件后重新查询，或稍后重试`;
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
    // 失败显式不报成功（AC-11）；错误含原因与恢复方式（PD-04）
    exportError.value = `${toUserMessage(error)}；恢复方式：可重新点击「导出报告」重试，或稍后导出`;
  } finally {
    exporting.value = false;
  }
}

onMounted(() => {
  void loadJobs(1);
});
</script>

<template>
  <!-- Implements: [REQ-09] [AC-11] 组合条件：时间、企业、区域、岗位、技能（spec.md#SCN-03） -->
  <section
    class="mt-4 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border border-[#dbe5ef] bg-white px-4 py-3 shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
    data-test="filter-section"
  >
    <div class="flex items-center gap-1.5 text-[11px] font-medium text-[#506477]">
      <iconify-icon class="text-[15px] text-[#1d659c]" icon="solar:filter-bold-duotone"></iconify-icon>组合条件
    </div>
    <span class="h-4 w-px bg-[#e3eaf1]"></span>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      开始时间
      <input
        v-model="filterForm.from"
        type="date"
        class="h-7 rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        data-test="filter-from"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      结束时间
      <input
        v-model="filterForm.to"
        type="date"
        class="h-7 rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        data-test="filter-to"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      企业（逗号分隔）
      <input
        v-model="filterForm.enterpriseNames"
        class="h-7 w-[130px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        data-test="filter-enterprises"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      区域（逗号分隔）
      <input
        v-model="filterForm.cities"
        class="h-7 w-[110px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        data-test="filter-cities"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      岗位（逗号分隔）
      <input
        v-model="filterForm.jobNames"
        class="h-7 w-[110px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        data-test="filter-jobs"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      标准标签 ID（逗号分隔）
      <input
        v-model="filterForm.standardTagIds"
        class="h-7 w-[110px] rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        data-test="filter-tags"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
      查询维度
      <select
        data-test="dimension-select"
        class="h-7 rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
        :value="dimension"
        @change="onDimensionChange"
      >
        <option v-for="(label, key) in DIMENSION_LABELS" :key="key" :value="key">{{ label }}</option>
      </select>
    </label>
    <button
      type="button"
      class="h-7 rounded bg-[#0f5b95] px-3 text-[11px] font-medium text-white hover:bg-[#0c4a7b]"
      data-test="query-button"
      @click="onSearch"
    >
      查询
    </button>
  </section>

  <div class="mt-4 grid grid-cols-12 gap-4">
    <!-- Implements: [REQ-09] [AC-11] 多维查询结果：无匹配数据明确显示不伪造（spec.md#REQ-09 异常场景） -->
    <section
      class="col-span-12 rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-8"
      data-test="query-section"
    >
      <div class="flex flex-wrap items-center justify-between gap-3 border-b border-[#edf2f7] px-4 py-3.5">
        <div>
          <h3 class="text-[13px] font-semibold text-[#17344f]">查询结果</h3>
          <p class="mt-0.5 text-[10px] text-[#8b9aa9]">按查询维度分组计数 · 无匹配数据明确显示不伪造</p>
        </div>
      </div>
      <div class="px-4 py-3.5">
        <p v-if="queryLoading" class="text-[11px] text-[#6b7e91]" role="status">加载中</p>
        <p v-if="queryError !== ''" class="text-[11px] text-[#ab4d35]" role="alert" data-test="query-error">{{ queryError }}</p>
        <p v-if="!queryLoading && queryError === '' && queryResult === null" class="text-[11px] text-[#6b7e91]" data-test="query-hint">
          设置组合条件后点击查询
        </p>
        <template v-if="queryResult !== null">
          <p v-if="queryResult.items.length === 0" class="text-[11px] text-[#6b7e91]" data-test="query-empty">无匹配数据</p>
          <template v-else>
            <div class="grid grid-cols-2 gap-2.5 xl:grid-cols-4">
              <div
                v-for="item in queryResult.items"
                :key="item.key"
                class="rounded-sm bg-[#f8fafc] px-3 py-2.5"
                data-test="query-row"
              >
                <div class="text-[9px] text-[#8493a3]">{{ item.key }}</div>
                <div class="num mt-1 text-[14px] font-semibold text-[#173650]">{{ item.count }}</div>
              </div>
            </div>
            <p class="mt-2.5 text-[10px] text-[#8998a7]">共 {{ queryResult.totalCount }} 条</p>
          </template>
        </template>
      </div>
    </section>

    <!-- Implements: [REQ-09] [AC-11] 固定分析报告模板导出 Word/PDF：失败显式不报成功（T310 完成判据） -->
    <section
      class="col-span-12 rounded-md border border-[#dbe5ef] bg-white p-4 shadow-[0_1px_2px_rgba(15,40,70,0.03)] xl:col-span-4"
      data-test="report-section"
    >
      <h3 class="text-[13px] font-semibold text-[#17344f]">报告导出</h3>
      <p class="mt-0.5 text-[10px] text-[#8b9aa9]">固定分析报告模板导出 Word / PDF，内容按查询条件收窄</p>
      <label class="mt-3 flex items-center gap-1.5 text-[11px] text-[#7a8a9b]">
        导出格式
        <select
          data-test="report-format"
          class="h-7 rounded border border-[#d8e3ed] bg-[#fbfdff] px-2 text-[11px] text-[#2e485f] outline-none"
          :value="reportFormat"
          @change="onFormatChange"
        >
          <option v-for="(label, key) in FORMAT_LABELS" :key="key" :value="key">{{ label }}</option>
        </select>
      </label>
      <button
        type="button"
        class="mt-3 h-7 rounded bg-[#0f5b95] px-3 text-[11px] font-medium text-white hover:bg-[#0c4a7b]"
        data-test="export-button"
        :disabled="exporting"
        @click="onExport"
      >
        导出报告
      </button>
      <p v-if="exporting" class="mt-2 text-[10px] text-[#6b7e91]" role="status">导出中</p>
      <p v-if="exportSuccess !== ''" class="mt-2 text-[10px] text-[#177f59]" role="status" data-test="export-success">
        {{ exportSuccess }}
      </p>
      <p v-if="exportError !== ''" class="mt-2 text-[10px] text-[#ab4d35]" role="alert" data-test="export-error">
        {{ exportError }}
      </p>
      <!-- STATE-23 演示失败开关（PD-06）：模拟导出失败，失败显式不报成功 -->
      <DemoFailureToggle feature="report-export" label="模拟导出失败" />
    </section>
  </div>

  <!-- Implements: [REQ-15] [AC-20] 岗位需求明细：精确分组降序、同比；AC-22 零基期“暂无对比” -->
  <section
    class="mt-4 overflow-hidden rounded-md border border-[#dbe5ef] bg-white shadow-[0_1px_2px_rgba(15,40,70,0.03)]"
    data-test="jobs-section"
  >
    <div class="flex flex-wrap items-center justify-between gap-2 border-b border-[#edf2f7] px-4 py-3.5">
      <div>
        <h3 class="text-[13px] font-semibold text-[#17344f]">岗位需求明细</h3>
        <p class="mt-0.5 text-[10px] text-[#8b9aa9]">精确分组降序 · 同比透传后端格式化结果</p>
      </div>
    </div>
    <div class="px-4 py-3.5">
      <p v-if="jobsLoading" class="text-[11px] text-[#6b7e91]" role="status">加载中</p>
      <p v-if="jobsError !== ''" class="text-[11px] text-[#ab4d35]" role="alert" data-test="jobs-error">{{ jobsError }}</p>
      <template v-if="jobs !== null">
        <p v-if="jobs.jobs.length === 0" class="text-[11px] text-[#6b7e91]" data-test="jobs-empty">暂无岗位数据</p>
        <div v-else class="overflow-x-auto">
          <table class="w-full min-w-[820px] border-collapse text-left">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]">
              <tr>
                <th class="px-4 py-2.5 font-medium">岗位名称</th>
                <th class="px-3 py-2.5 text-right font-medium">需求数量</th>
                <th class="px-3 py-2.5 text-right font-medium">累计</th>
                <th class="px-3 py-2.5 font-medium">最近发布时间</th>
                <th class="px-4 py-2.5 font-medium">同比</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-[#edf2f6] text-[10.5px] text-[#43586c]">
              <tr v-for="row in jobRows(jobs)" :key="row.name" class="hover:bg-[#fafcfe]" data-test="job-row">
                <td class="px-4 py-2.5"><div class="font-medium text-[#253f56]">{{ row.name }}</div></td>
                <td class="num px-3 py-2.5 text-right font-semibold text-[#1d3b55]">需求数量：{{ row.count }}</td>
                <td class="num px-3 py-2.5 text-right">累计：{{ row.total }}</td>
                <td class="num px-3 py-2.5">最近发布时间：{{ row.latest ?? '暂无' }}</td>
                <td class="px-4 py-2.5">
                  <span
                    class="rounded-sm border px-2 py-0.5 text-[9px]"
                    :class="row.yearOnYear.state === 'COMPARABLE'
                      ? 'border-[#cfe3d9] bg-[#f2fbf7] text-[#177f59]'
                      : 'border-[#d3e2ed] bg-[#f6fafc] text-[#4d7087]'"
                    >{{ yearOnYearText(row) }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p class="mt-3 text-[10px] text-[#8998a7]">第 {{ jobs.page }} 页（共 {{ jobs.totalCount }} 条）</p>
        <div class="mt-2 flex items-center gap-2">
          <button
            type="button"
            class="rounded border border-[#d6e2ec] px-2 py-1 text-[10px] text-[#315c7f] hover:bg-[#f7fafc]"
            data-test="jobs-prev"
            :disabled="jobs.page <= 1"
            @click="loadJobs(jobs.page - 1)"
          >
            上一页
          </button>
          <button
            type="button"
            class="rounded border border-[#d6e2ec] px-2 py-1 text-[10px] text-[#315c7f] hover:bg-[#f7fafc]"
            data-test="jobs-next"
            :disabled="!jobs.hasMore"
            @click="loadJobs(jobs.page + 1)"
          >
            下一页
          </button>
        </div>
      </template>
    </div>
  </section>
</template>
