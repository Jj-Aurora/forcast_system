<!-- 原型演示控制（模拟）：STATE-23 等失败态的显式演示开关（prototype-plan.md §6.2 失败状态列）。
     开关状态由 Mock 数据层 demoFailures 读取，页面内显式标识为模拟，刷新即恢复默认。 -->
<script setup lang="ts">
import { demoFailures, type DemoFailureKey } from '../mocks';

const props = defineProps<{ feature: DemoFailureKey; label?: string }>();

function onChange(event: Event): void {
  demoFailures[props.feature] = (event.target as HTMLInputElement).checked;
}
</script>

<template>
  <p class="demo-control state-warning" data-test="demo-failure-toggle">
    <label>
      <input type="checkbox" :checked="demoFailures[feature]" @change="onChange" />
      原型演示控制（模拟）：{{ label ?? '模拟失败' }}
    </label>
  </p>
</template>
