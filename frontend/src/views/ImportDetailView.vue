<!--
  Implements: [REQ-05] 导入任务详情容器（plan.md#3.1 数据导入与分析，/imports/:id）
  仅组合既有页面：人工确认（ImportConfirmView，待处理阶段）与打标状态/结果面板（ImportResultView），
  不承载业务规则（业务规则在 Client/Store 层）。
-->
<template>
  <section data-testid="import-detail-view">
    <h2>导入任务详情</h2>
    <ImportConfirmView />
    <ImportResultView />
  </section>
</template>

<script setup lang="ts">
import ImportConfirmView from './imports/ImportConfirmView.vue';
import ImportResultView from './imports/ImportResultView.vue';
</script>
