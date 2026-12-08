<!-- Implements: [REQ-27] [AC-35] 课程匹配分析入口（SCR-12，tasks.md T308 钻取目标）
     差异裁决③：课程匹配并入「岗位与技能分析」页为第 4 个 Tab（功能见 CourseMatchingPanel.vue）。
     本组件为薄包装：渲染 AnalysisView 并强制激活课程匹配 Tab（initialTab），
     路由 /analysis/course-matching（name: courseMatching）无需改动。 -->
<script setup lang="ts">
import AnalysisView from './AnalysisView.vue';
</script>

<template>
  <AnalysisView initial-tab="course" />
</template>
