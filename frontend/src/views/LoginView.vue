<!-- Implements: [REQ-01] [AC-01] [AC-02] 登录页（tasks.md T302，来源 spec.md#REQ-01、spec.md#AC-01/AC-02、plan.md#3.1 登录：登录、失败反馈、令牌恢复入口） -->
<script setup lang="ts">
import { computed, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from '../stores/authStore';
import { homeForRoles } from '../router/guards';

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();

const username = ref('');
const password = ref('');
const errorMessage = ref('');

/** 路由守卫拦截后的明确提示（AC-02：拒绝访问且明确提示，不泄露业务数据） */
const guardNotice = computed(() => route.query.redirect !== undefined);

// Implements: [REQ-01] [AC-01] 五角色登录后进入对应功能导航（plan.md#3.1 各角色可入页面）
async function navigateToRoleHome(): Promise<void> {
  const home = homeForRoles(authStore.roles);
  if (home === null) {
    // 失败显式：无角色功能不得静默跳转或伪造导航
    errorMessage.value = '登录成功但未分配角色功能，无法进入功能导航，请联系系统管理员';
    return;
  }
  await router.push(home);
}

async function onSubmit(): Promise<void> {
  errorMessage.value = '';
  await authStore.login(username.value, password.value);
  if (authStore.errorMessage !== '') {
    // AC-02 错误态仅展示用户级 message（plan.md#3.5），不泄露业务数据/内部诊断
    errorMessage.value = authStore.errorMessage;
    return;
  }
  await navigateToRoleHome();
}

// Implements: [REQ-01] 令牌恢复入口（plan.md#3.1 登录：令牌恢复入口）：/auth/me 校验登录令牌后恢复会话
async function onRestore(): Promise<void> {
  errorMessage.value = '';
  await authStore.restoreSession();
  if (authStore.errorMessage !== '') {
    errorMessage.value = authStore.errorMessage;
    return;
  }
  await navigateToRoleHome();
}
</script>

<template>
  <section>
    <h1>登录</h1>
    <!-- Implements: [REQ-01] [AC-02] 未登录访问业务功能被拒绝后的明确提示，不泄露业务数据 -->
    <p v-if="guardNotice" data-test="login-notice">请先登录后访问业务功能</p>
    <form @submit.prevent="onSubmit">
      <label>
        用户名
        <input v-model="username" name="username" type="text" autocomplete="username" required>
      </label>
      <label>
        密码
        <input v-model="password" name="password" type="password" autocomplete="current-password" required>
      </label>
      <button type="submit">登录</button>
    </form>
    <p v-if="errorMessage !== ''" role="alert">{{ errorMessage }}</p>
    <!-- Implements: [REQ-01] 令牌恢复入口：携带登录令牌时可恢复会话（spec.md 术语表“登录令牌”） -->
    <div v-if="authStore.isAuthenticated" data-test="token-restore">
      <p>检测到登录令牌，可恢复会话</p>
      <button type="button" data-test="restore-button" @click="onRestore">恢复登录令牌</button>
    </div>
  </section>
</template>
