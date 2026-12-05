<!-- Implements: [REQ-11] [REQ-12] [REQ-13] [REQ-14] [AC-13] 看板图表容器（tasks.md T308）：
     ECharts 仅消费数据服务已计算指标展示（plan.md#1.1、plan.md#3.1），INV-13/14 前端不重算；
     无数据/不可计算显示对应空态而非 0%（tasks.md T308 完成判据、spec.md#REQ-14/AC-19/AC-22）。
     图表渲染在组件测试中 mock（vi.mock('echarts')），空态分支由 DashboardView.test.ts 真实断言。 -->
<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import * as echarts from 'echarts';

const props = defineProps<{
  /** 后端指标转换出的图表配置；null = 无数据/不可计算 → 渲染空态，不渲染伪 0% 图形 */
  option: echarts.EChartsOption | null;
  emptyText: string;
}>();

const host = ref<HTMLDivElement | null>(null);
let chart: echarts.ECharts | null = null;

function render(): void {
  if (props.option === null) return;
  if (chart === null) {
    if (host.value === null) return;
    chart = echarts.init(host.value);
  }
  chart.setOption(props.option, true);
}

onMounted(render);
watch(() => props.option, render);

onBeforeUnmount(() => {
  chart?.dispose();
  chart = null;
});
</script>

<template>
  <p v-if="option === null" data-test="chart-empty">{{ emptyText }}</p>
  <div v-else ref="host" data-test="chart-host" />
</template>
