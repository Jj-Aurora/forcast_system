<!-- 原型 5 步步骤条（import.html 步骤条区 + updateStepper 复刻）：
     上传文件 → 字段映射 → 数据校验 → 自动分析 → 完成；
     节点（✓/序号）、连线着色与状态文案（已完成/进行中/待开始）与原型 updateStepper 一致。 -->
<script setup lang="ts">
import { computed } from 'vue';

const props = defineProps<{ current: number }>();

const STEPS = [
  { id: 1, label: '上传文件' },
  { id: 2, label: '字段映射' },
  { id: 3, label: '数据校验' },
  { id: 4, label: '自动分析' },
  { id: 5, label: '完成' },
] as const;

const current = computed(() => props.current);

/** 原型 updateStepper 状态文案：前序「已完成」、当前「进行中」（第 5 步为「已完成」）、后续「待开始」 */
function stepStatus(step: number): string {
  if (step < current.value) return '已完成';
  if (step === current.value) return step === 5 ? '已完成' : '进行中';
  return '待开始';
}
</script>

<template>
  <div class="border-b border-[#243749] bg-[#16222d] px-5 py-4" data-test="wizard-stepper">
    <div class="grid grid-cols-5">
      <div v-for="(step, index) in STEPS" :key="step.id" class="relative">
        <div
          v-if="index < STEPS.length - 1"
          class="absolute left-5 right-0 top-3 h-px"
          :class="step.id < current ? 'bg-[#183f33]' : 'bg-[#182836]'"
        ></div>
        <div class="relative flex items-center gap-2" :data-test="`wizard-step-node-${step.id}`">
          <span
            v-if="step.id < current"
            class="grid h-6 w-6 shrink-0 place-items-center rounded-full bg-[#42ae8e] text-[10px] font-semibold text-white"
          >✓</span>
          <span
            v-else-if="step.id === current"
            class="grid h-6 w-6 shrink-0 place-items-center rounded-full border-2 border-[#243a49] bg-[#101c30e6] text-[10px] font-semibold text-[#9ec1da]"
          >{{ step.id }}</span>
          <span
            v-else
            class="grid h-6 w-6 shrink-0 place-items-center rounded-full border border-[#243849] bg-[#152530] text-[10px] font-medium text-[#93a0ac]"
          >{{ step.id }}</span>
          <div>
            <div
              class="text-[9.5px]"
              :class="step.id < current
                ? 'font-medium text-[#b5d8cb]'
                : step.id === current
                  ? 'font-semibold text-[#a4c5dc]'
                  : 'text-[#9fabb6]'"
            >{{ step.label }}</div>
            <div
              class="mt-0.5 text-[8px]"
              :class="step.id < current
                ? 'text-[#8a99a5]'
                : step.id === current
                  ? 'text-[#d5b98f]'
                  : 'text-[#8694a2]'"
            >{{ stepStatus(step.id) }}</div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
