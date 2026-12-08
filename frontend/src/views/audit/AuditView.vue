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
import DemoFailureToggle from '../../components/DemoFailureToggle.vue';

const PAGE_SIZE = 20;

function toUserMessage(error: unknown): string {
  // 错误含原因与恢复方式（PD-04 错误识别与帮助）；403/503 显式分类（plan.md#3.7 错误反馈），禁吞错
  if (error instanceof ApiError) {
    if (error.category === 'FORBIDDEN') return `无权限（服务端 403 拒绝）：${error.message}（恢复方式：返回授权功能）`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}（恢复方式：稍后重试）`;
    return `${error.message}（恢复方式：重试或联系管理员）`;
  }
  return `操作失败：${(error as Error).message}（恢复方式：重试或联系管理员）`;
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
    <div class="page-header">
      <h1 class="page-title">审计</h1>
    </div>
    <!-- Implements: [AC-38] 审计员只读：无写操作入口，权限以服务端 403 为准 -->
    <p class="state-warning" data-test="readonly-note">
      审计员只读：仅提供登录审计/操作日志查询与审计报表导出，无写操作入口；权限以服务端 403 拒绝为准
    </p>

    <!-- Implements: [REQ-29] [AC-37] 日志条件查询（操作者、动作、对象、时间） -->
    <section class="card" data-test="query-form">
      <h2 class="card-title">登录审计/操作日志查询</h2>
      <div class="filter-row">
        <label class="filter-item">操作者<input v-model="filterOperator" data-test="filter-operator" /></label>
        <label class="filter-item">动作<input v-model="filterAction" data-test="filter-action" /></label>
        <label class="filter-item">对象类型<input v-model="filterTargetType" data-test="filter-target-type" /></label>
        <label class="filter-item">开始时间<input v-model="filterFrom" data-test="filter-from" /></label>
        <label class="filter-item">结束时间<input v-model="filterTo" data-test="filter-to" /></label>
        <button type="button" class="btn btn--primary" data-test="query-button" @click="onQuery">查询</button>
        <button type="button" class="btn btn--secondary" data-test="reset-button" @click="onReset">重置</button>
      </div>
      <!-- 日志不可用失败态演示开关（STATE-23 / REQ-29：显式提示，不展示伪造空审计结果） -->
      <DemoFailureToggle feature="audit-logs" label="模拟日志不可用" />
    </section>

    <div class="content-grid">
      <div class="content-main">
        <section class="card" data-test="logs-section">
          <h2 class="card-title">审计记录</h2>
          <p v-if="logsLoading" class="state-info">加载中</p>
          <p v-if="logsError !== ''" class="state-error" role="alert" data-test="logs-error">{{ logsError }}</p>
          <p v-if="!logsLoading && logsError === '' && logs.items.length === 0" class="state-info" data-test="logs-empty">暂无审计记录</p>
          <!-- 结果表：表头与数据行（PD-04 语义结构与地标：表格有表头） -->
          <table data-test="logs-table">
            <caption>登录审计/操作日志查询结果</caption>
            <thead>
              <tr>
                <th scope="col">操作人</th>
                <th scope="col">用户 ID</th>
                <th scope="col">动作</th>
                <th scope="col">对象类型</th>
                <th scope="col">对象 ID</th>
                <th scope="col">详情</th>
                <th scope="col">时间</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="entry in logs.items" :key="entry.id" data-test="log-row">
                <td data-test="log-username">{{ entry.username }}</td>
                <td data-test="log-user-id">{{ entry.user_id }}</td>
                <td data-test="log-action">{{ entry.action }}</td>
                <td data-test="log-target-type">{{ entry.target_type }}</td>
                <td data-test="log-target-id">{{ entry.target_id }}</td>
                <td data-test="log-detail">{{ entry.detail }}</td>
                <td data-test="log-created-at">{{ entry.created_at }}</td>
              </tr>
            </tbody>
          </table>
          <p class="pager-info" data-test="page-info">第 {{ logs.page }} 页 / 共 {{ logs.total }} 条</p>
          <div class="pager">
            <button type="button" class="btn btn--secondary btn--sm" data-test="prev-button" :disabled="logs.page <= 1" @click="onPrev">上一页</button>
            <button
              type="button"
              class="btn btn--secondary btn--sm"
              data-test="next-button"
              :disabled="logs.page * logs.size >= logs.total"
              @click="onNext"
            >
              下一页
            </button>
          </div>
        </section>
      </div>

      <!-- Implements: [REQ-30] [AC-39] 审计报表导出一致性提示（查询字段、筛选条件、导出时间） -->
      <aside class="content-side">
        <section class="card" data-test="export-section">
          <h2 class="card-title">审计报表导出</h2>
          <p class="muted-note" data-test="export-hint">导出与当前查询条件一致，报表包含查询字段、筛选条件和导出时间</p>
          <button type="button" class="btn btn--primary" data-test="export-button" @click="onExport">导出审计报表（xlsx）</button>
          <p v-if="exportResult !== ''" class="state-success" data-test="export-result" aria-live="polite">{{ exportResult }}</p>
          <p v-if="exportError !== ''" class="state-error" role="alert" data-test="export-error">{{ exportError }}</p>
          <!-- 导出失败态演示开关（STATE-23 / AC-39：失败显式不报告成功） -->
          <DemoFailureToggle feature="audit-export" label="模拟导出失败" />
        </section>
      </aside>
    </div>
  </section>
</template>

<style scoped>
/* PD-10 布局：筛选卡 + 主栏结果表 / 右侧导出栏（卡片/按钮/状态类复用全局样式） */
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
.content-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 16px;
  align-items: start;
}
.content-main > .card,
.content-side > .card {
  margin-bottom: 16px;
}
.muted-note {
  margin: 0 0 12px;
  font-size: 12px;
  color: var(--color-muted);
}
.pager-info {
  margin: 12px 0 0;
  font-size: 12px;
  color: var(--color-muted);
}
.pager {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}
@media (max-width: 1023px) {
  .content-grid {
    grid-template-columns: 1fr;
  }
}
</style>
