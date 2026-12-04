<!-- Implements: [ARCH-ADR-02] 基础布局壳（tasks.md T201），页面实现见 Phase 5（plan.md#3.1） -->
<script setup lang="ts">
</script>

<template>
  <div>
    <header>
      <nav>
        <router-link to="/login">登录</router-link>
        <router-link to="/dashboard">产业数据看板</router-link>
        <router-link to="/imports">数据导入与分析</router-link>
        <router-link to="/analysis/jobs">多维查询</router-link>
        <router-link to="/analysis/reports">报告</router-link>
        <router-link to="/skills/tags">标签治理</router-link>
        <router-link to="/enterprises/targets">目标企业清单</router-link>
        <router-link to="/curricula">课程维护</router-link>
        <router-link to="/adjustments">专业调整</router-link>
        <router-link to="/course-updates">课程更新审批</router-link>
        <router-link to="/audit/logs">审计</router-link>
        <router-link to="/admin">系统管理</router-link>
      </nav>
    </header>
    <main>
      <router-view />
    </main>
  </div>
</template>
