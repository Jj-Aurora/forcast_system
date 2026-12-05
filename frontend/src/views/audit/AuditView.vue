<!-- Implements: [REQ-29] [REQ-30] [AC-37] [AC-38] [AC-39] 审计页（tasks.md T320，来源 spec.md#REQ-29/REQ-30、
     spec.md#AC-37/38/39、plan.md#3.1 审计）
     登录审计/操作日志条件查询（AC-37：操作者/动作/对象/时间/分页）；
     审计员只读：仅查询与导出，无写操作入口；权限以服务端 403 为准（AC-38，前端隐藏入口不是权限依据）；
     审计报表 xlsx 导出与查询范围一致（同筛选条件），报表包含查询字段、筛选条件和导出时间（AC-39），
     导出失败显式提示，不生成不完整却标记成功的文件；
     日志不可用显式提示，失败态与空结果分离，不展示伪造空审计结果（REQ-29）。 -->
<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { ApiError, type Page } from '../../types/api';
import {
  exportAuditReport,
  queryAuditLogs,
  type AuditLogQuery,
  type AuditLogView,
} from '../../services/auditClient';

const PAGE_SIZE = 20;

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 403/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'FORBIDDEN') return `无权限（服务端 403 拒绝）：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

// —— 查询条件（plan.md#3.3 GET /audit/logs：操作者、动作、对象、时间、分页）——
const filterOperator = ref('');
const filterAction = ref('');
const filterTargetType = ref('');
const filterFrom = ref('');
const filterTo = ref('');

const logsLoading = ref(true);
const logsError = ref('');
const logs = ref<Page<AuditLogView>>({ items: [], page: 1, size: PAGE_SIZE, total: 0 });

const exportError = ref('');
const exportResult = ref('');

/** 筛选条件（查询与导出同筛选条件，AC-39 导出与查询范围一致） */
function filterQuery(): AuditLogQuery {
  const query: AuditLogQuery = {};
  if (filterOperator.value.trim() !== '') query.operator = filterOperator.value.trim();
  if (filterAction.value.trim() !== '') query.action = filterAction.value.trim();
  if (filterTargetType.value.trim() !== '') query.targetType = filterTargetType.value.trim();
  if (filterFrom.value.trim() !== '') query.from = filterFrom.value.trim();
  if (filterTo.value.trim() !== '') query.to = filterTo.value.trim();
  return query;
}

async function loadLogs(page: number): Promise<void> {
  logsLoading.value = true;
  logsError.value = '';
  try {
    logs.value = await queryAuditLogs({ ...filterQuery(), page, size: PAGE_SIZE });
  } catch (error) {
    // REQ-29 日志不可用显式提示：失败态与空结果分离，不以伪造空审计结果掩盖失败
    logsError.value = toUserMessage(error);
  } finally {
    logsLoading.value = false;
  }
}

function onQuery(): void {
  void loadLogs(1);
}

function onReset(): void {
  filterOperator.value = '';
  filterAction.value = '';
  filterTargetType.value = '';
  filterFrom.value = '';
  filterTo.value = '';
  void loadLogs(1);
}

function onPrev(): void {
  void loadLogs(logs.value.page - 1);
}

function onNext(): void {
  void loadLogs(logs.value.page + 1);
}

// Implements: [REQ-30] [AC-39] 审计报表 xlsx 导出：与查询范围一致（同筛选条件）；
// 失败显式不报告成功，不生成不完整却标记成功的文件（plan.md#3.7 下载一致性）
async function onExport(): Promise<void> {
  exportError.value = '';
  exportResult.value = '';
  try {
    await exportAuditReport(filterQuery());
  } catch (error) {
    exportError.value = `导出失败：${toUserMessage(error)}`;
    return;
  }
  exportResult.value = '审计报表.xlsx 导出成功';
}

onMounted(() => {
  void loadLogs(1);
});
</script>

<template>
  <section>
    <h1>审计</h1>
    <!-- Implements: [AC-38] 审计员只读：无写操作入口，权限以服务端 403 为准 -->
    <p data-test="readonly-note">
      审计员只读：仅提供登录审计/操作日志查询与审计报表导出，无写操作入口；权限以服务端 403 拒绝为准
    </p>

    <!-- Implements: [REQ-29] [AC-37] 日志条件查询（操作者、动作、对象、时间） -->
    <section data-test="query-form">
      <h2>登录审计/操作日志查询</h2>
      <label>操作者<input v-model="filterOperator" data-test="filter-operator" /></label>
      <label>动作<input v-model="filterAction" data-test="filter-action" /></label>
      <label>对象类型<input v-model="filterTargetType" data-test="filter-target-type" /></label>
      <label>开始时间<input v-model="filterFrom" data-test="filter-from" /></label>
      <label>结束时间<input v-model="filterTo" data-test="filter-to" /></label>
      <button type="button" data-test="query-button" @click="onQuery">查询</button>
      <button type="button" data-test="reset-button" @click="onReset">重置</button>
    </section>

    <section data-test="logs-section">
      <h2>审计记录</h2>
      <p v-if="logsLoading">加载中</p>
      <p v-if="logsError !== ''" role="alert" data-test="logs-error">{{ logsError }}</p>
      <p v-if="!logsLoading && logsError === '' && logs.items.length === 0" data-test="logs-empty">暂无审计记录</p>
      <ul>
        <li v-for="entry in logs.items" :key="entry.id" data-test="log-row">
          <p data-test="log-username">{{ entry.username }}（用户 ID：{{ entry.user_id }}）</p>
          <p data-test="log-action">动作：{{ entry.action }}</p>
          <p data-test="log-target">对象：{{ entry.target_type }}（ID：{{ entry.target_id }}）</p>
          <p data-test="log-detail">详情：{{ entry.detail }}</p>
          <p data-test="log-created-at">时间：{{ entry.created_at }}</p>
        </li>
      </ul>
      <p data-test="page-info">第 {{ logs.page }} 页 / 共 {{ logs.total }} 条</p>
      <button type="button" data-test="prev-button" :disabled="logs.page <= 1" @click="onPrev">上一页</button>
      <button
        type="button"
        data-test="next-button"
        :disabled="logs.page * logs.size >= logs.total"
        @click="onNext"
      >
        下一页
      </button>
    </section>

    <!-- Implements: [REQ-30] [AC-39] 审计报表导出一致性提示（查询字段、筛选条件、导出时间） -->
    <section data-test="export-section">
      <h2>审计报表导出</h2>
      <p data-test="export-hint">导出与当前查询条件一致，报表包含查询字段、筛选条件和导出时间</p>
      <button type="button" data-test="export-button" @click="onExport">导出审计报表（xlsx）</button>
      <p v-if="exportResult !== ''" data-test="export-result">{{ exportResult }}</p>
      <p v-if="exportError !== ''" role="alert" data-test="export-error">{{ exportError }}</p>
    </section>
  </section>
</template>
