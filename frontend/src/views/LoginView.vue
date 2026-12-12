<!-- Implements: [REQ-01] [AC-01] [AC-02] 登录页（tasks.md T302，来源 spec.md#REQ-01、spec.md#AC-01/AC-02、plan.md#3.1 登录：登录、失败反馈、令牌恢复入口）
     视觉：暗色玻璃拟态（用户裁决 2026-12-12）；操作基准：墨刀原型 login.html（差异裁决⑨：登录保留真实校验，其余按原型） -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from '../stores/authStore';
import { homeForRoles } from '../router/guards';
import { useToast } from '../composables/useToast';

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const toast = useToast();

const username = ref('');
const password = ref('');
const remember = ref(true);
const showPassword = ref(false);
const isSubmitting = ref(false);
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
  isSubmitting.value = true;
  try {
    await authStore.login(username.value, password.value, remember.value);
    if (authStore.errorMessage !== '') {
      // AC-02 错误态仅展示用户级 message（plan.md#3.5），不泄露业务数据/内部诊断
      errorMessage.value = authStore.errorMessage;
      return;
    }
    await navigateToRoleHome();
  } finally {
    isSubmitting.value = false;
  }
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

// 原型 togglePassword：显示/隐藏密码
function togglePassword(): void {
  showPassword.value = !showPassword.value;
}

// 原型 showToast（忘记密码为演示性操作反馈）
function onForgotPassword(): void {
  toast.showToast('请联系系统管理员重置密码');
}

// 原型 autoLogin：已登录访问登录页直接进入角色功能导航
onMounted(() => {
  if (authStore.isAuthenticated) void navigateToRoleHome();
});
</script>

<template>
  <div class="flex h-full w-full overflow-hidden bg-[#182b3f] text-[#c6d2e0] antialiased">

    <!-- ============ 左侧品牌区 ============ -->
    <section class="relative hidden w-[46%] shrink-0 flex-col justify-between overflow-hidden bg-[#4177af] p-12 text-white lg:flex">
      <!-- 背景光效 -->
      <div class="glow-1 -left-24 -top-24"></div>
      <div class="glow-2 -bottom-20 -right-16"></div>
      <div class="brand-grid pointer-events-none absolute inset-0 opacity-70"></div>

      <!-- 顶部 Logo -->
      <div class="fade-up relative z-10 flex items-center gap-3">
        <div class="grid h-11 w-11 place-items-center rounded-md border border-[#242e49]/15 bg-[#101c30e6]/10">
          <iconify-icon class="text-[26px] text-[#5992c0]" icon="solar:buildings-3-bold-duotone"></iconify-icon>
        </div>
        <div>
          <div class="text-[16px] font-semibold tracking-wide">产业人才智库</div>
          <div class="mt-0.5 text-[10px] tracking-[0.2em] text-[#6192bb]">DATA · TALENT · FORECAST</div>
        </div>
      </div>

      <!-- 中部主标题 -->
      <div class="relative z-10 fade-up delay-1">
        <div class="inline-flex items-center gap-2 rounded-full border border-[#242e49]/15 bg-[#101c30e6]/[0.06] px-3 py-1 text-[11px] text-[#598ec0]">
          <iconify-icon class="text-[13px] text-[#5dc197]" icon="solar:shield-check-bold-duotone"></iconify-icon>
          南京工业职业技术大学 · 计算机与软件学院
        </div>
        <h1 class="mt-6 text-[40px] font-semibold leading-[1.25] tracking-tight text-white">
          产业数据库与<br>人才需求预测系统
        </h1>
        <p class="mt-4 max-w-[420px] text-[14px] leading-7 text-[#5e8fba]">
          聚焦长三角软件与信息技术产业，为专业建设与人才培养提供数据驱动的决策依据。
        </p>

        <!-- 预览指标卡 -->
        <div class="mt-10 grid max-w-[440px] grid-cols-3 gap-3">
          <div class="rounded-md border border-[#242e49]/10 bg-[#101c30e6]/[0.05] p-3.5 backdrop-blur-sm">
            <div class="flex items-center gap-1.5 text-[10px] text-[#6192bb]">
              <iconify-icon class="text-[12px] text-[#5995c0]" icon="solar:case-minimalistic-bold-duotone"></iconify-icon>
              产业数据分析
            </div>
            <div class="mt-1.5 text-[12px] font-medium text-[#668db2]">岗位需求趋势</div>
            <div class="mt-1 text-[10px] text-[#6d8dac]">导入数据后生成</div>
          </div>
          <div class="rounded-md border border-[#242e49]/10 bg-[#101c30e6]/[0.05] p-3.5 backdrop-blur-sm">
            <div class="flex items-center gap-1.5 text-[10px] text-[#6192bb]">
              <iconify-icon class="text-[12px] text-[#7059c0]" icon="solar:medal-ribbons-star-bold-duotone"></iconify-icon>
              技能标签
            </div>
            <div class="mt-1.5 text-[12px] font-medium text-[#668db2]">技能体系治理</div>
            <div class="mt-1 text-[10px] text-[#6d8dac]">导入数据后生成</div>
          </div>
          <div class="rounded-md border border-[#242e49]/10 bg-[#101c30e6]/[0.05] p-3.5 backdrop-blur-sm">
            <div class="flex items-center gap-1.5 text-[10px] text-[#6192bb]">
              <iconify-icon class="text-[12px] text-[#5dc197]" icon="solar:building-2-bold-duotone"></iconify-icon>
              企业覆盖
            </div>
            <div class="mt-1.5 text-[12px] font-medium text-[#668db2]">多城市数据</div>
            <div class="mt-1 text-[10px] text-[#6d8dac]">导入数据后生成</div>
          </div>
        </div>
      </div>

      <!-- 底部信息 -->
      <div class="fade-up delay-2 relative z-10 flex items-center justify-between text-[11px] text-[#85a1ba]">

        <div>© 2026 产业人才智库</div>
      </div>
    </section>

    <!-- ============ 右侧登录表单区 ============ -->
    <section class="relative flex w-full flex-col items-center justify-center bg-[#1a283a] px-6 lg:w-[54%]">
      <!-- 移动端 Logo（大屏时隐藏） -->
      <div class="absolute top-6 left-6 flex items-center gap-2.5 lg:hidden">
        <div class="grid h-9 w-9 place-items-center rounded-md bg-[#182b3f]">
          <iconify-icon class="text-[20px] text-[#5992c0]" icon="solar:buildings-3-bold-duotone"></iconify-icon>
        </div>
        <div>
          <div class="text-[13px] font-semibold text-[#b9cfe5]">产业人才智库</div>
          <div class="text-[9px] tracking-[0.16em] text-[#85a1ba]">DATA · TALENT · FORECAST</div>
        </div>
      </div>

      <div class="fade-up delay-3 w-full max-w-[400px]">
        <!-- 标题 -->
        <div class="mb-8">
          <h2 class="text-[28px] font-semibold tracking-tight text-[#c1d3e7]">欢迎登录</h2>
          <p class="mt-2 text-[13px] text-[#9eaab5]">产业数据库与人才需求预测系统 · 请输入您的账号信息</p>
        </div>

        <!-- Implements: [REQ-01] [AC-02] 未登录访问业务功能被拒绝后的明确提示，不泄露业务数据 -->
        <p v-if="guardNotice" class="mb-6 rounded-md border border-[#493e24] bg-[#372b10] px-3.5 py-2.5 text-[12px] text-[#dbc9a1]" data-test="login-notice">
          请先登录后访问业务功能
        </p>

        <!-- 登录表单（测试钩子：name=username/password/remember、form、alert、login-button） -->
        <form id="loginForm" class="space-y-4" @submit.prevent="onSubmit">
          <!-- 账号 -->
          <div>
            <label class="mb-1.5 block text-[12px] font-medium text-[#a6bbcf]" for="username">账号</label>
            <div id="accountField" class="field flex h-11 items-center gap-2.5 rounded-md border border-[#243649] bg-[#101c30e6] px-3.5 transition-all">
              <iconify-icon class="text-[18px] text-[#919eac]" icon="solar:user-circle-linear"></iconify-icon>
              <input id="username"
                v-model="username"
                name="username"
                class="w-full bg-transparent text-[13px] text-[#bfd3e7] outline-none placeholder:text-[#8191a1]"
                placeholder="请输入账号"
                type="text"
                autocomplete="username"
              >
            </div>
          </div>

          <!-- 密码 -->
          <div>
            <label class="mb-1.5 block text-[12px] font-medium text-[#a6bbcf]" for="password">密码</label>
            <div id="passwordField" class="field flex h-11 items-center gap-2.5 rounded-md border border-[#243649] bg-[#101c30e6] px-3.5 transition-all">
              <iconify-icon class="text-[18px] text-[#919eac]" icon="solar:lock-password-linear"></iconify-icon>
              <input id="password"
                v-model="password"
                name="password"
                class="w-full bg-transparent text-[13px] text-[#bfd3e7] outline-none placeholder:text-[#8191a1]"
                placeholder="请输入密码"
                :type="showPassword ? 'text' : 'password'"
                autocomplete="current-password"
              >
              <button type="button" class="text-[#919eac] hover:text-[#a6bbcf]" aria-label="显示/隐藏密码" @click="togglePassword">
                <iconify-icon class="text-[18px]" :icon="showPassword ? 'solar:eye-closed-linear' : 'solar:eye-linear'"></iconify-icon>
              </button>
            </div>
          </div>

          <!-- 记住我 / 忘记密码 -->
          <div class="flex items-center justify-between pt-1">
            <label class="flex cursor-pointer select-none items-center gap-2 text-[12px] text-[#a8b4c1]">
              <input v-model="remember" name="remember" type="checkbox" class="peer sr-only">
              <span class="grid h-[18px] w-[18px] place-items-center rounded-[4px] border border-[#243649] bg-[#101c30e6] transition-all peer-checked:border-[#243849] peer-checked:bg-[#427cad]">
                <iconify-icon class="text-[12px] text-white opacity-0 peer-checked:opacity-100" icon="solar:check-bold"></iconify-icon>
              </span>
              记住我
            </label>
            <button type="button" class="text-[12px] font-medium text-[#9cbfd9] hover:text-[#adc7e0]" data-test="forgot-password" @click="onForgotPassword">
              忘记密码？
            </button>
          </div>

          <!-- 登录按钮 -->
          <button id="loginBtn"
            type="submit"
            data-test="login-button"
            :disabled="isSubmitting"
            class="group mt-2 flex h-11 w-full items-center justify-center gap-2 rounded-md bg-[#427cad] text-[13px] font-medium text-white shadow-[0_10px_24px_rgba(37,99,235,0.35)] transition-all hover:bg-[#528abc] active:scale-[0.99] disabled:opacity-60"
          >
            <span id="btnText">{{ isSubmitting ? '登录中...' : '登 录' }}</span>
            <iconify-icon id="btnSpinner" class="text-[16px] animate-spin" :class="isSubmitting ? '' : 'hidden'" icon="solar:loader-circle-linear"></iconify-icon>
            <iconify-icon class="text-[15px] transition-transform group-hover:translate-x-0.5" icon="solar:arrow-right-linear"></iconify-icon>
          </button>

        </form>

        <!-- AC-02 错误态仅展示用户级 message（plan.md#3.5），不泄露业务数据/内部诊断 -->
        <p v-if="errorMessage !== ''" class="mt-4 rounded-md border border-[#c05959] bg-[#361010] px-3.5 py-2.5 text-[12px] text-[#d28888]" role="alert">
          {{ errorMessage }}
        </p>

        <!-- Implements: [REQ-01] 令牌恢复入口：携带登录令牌时可恢复会话（spec.md 术语表“登录令牌”） -->
        <div v-if="authStore.isAuthenticated" class="mt-4 rounded-md border border-dashed border-[#243649] bg-[#101c30e6]/70 px-3.5 py-3" data-test="token-restore">
          <p class="text-[12px] text-[#a8b4c1]">检测到登录令牌，可恢复会话</p>
          <button type="button" class="mt-2 rounded-md border border-[#243649] bg-[#101c30e6] px-3 py-1.5 text-[12px] font-medium text-[#9cbfd9] transition-all hover:bg-[#122534]" data-test="restore-button" @click="onRestore">
            恢复登录令牌
          </button>
        </div>

        <!-- 测试账号提示 -->
        <p class="mt-6 text-[11px] leading-5 text-[#8494a5]">
          测试账号（密码均 <code class="rounded bg-[#1a293a] px-1 text-[#a8b4c1]">demo123</code>）：admin / auditor / teacher / analyst / director / superadmin（超级管理员）
        </p>

        <!-- 底部版权 -->
        <div class="mt-10 text-center text-[11px] text-[#8494a5]">
          南京工业职业技术大学 · 计算机与软件学院<br>
          人工智能学院 · 产业人才智库项目组
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.num {
  font-variant-numeric: tabular-nums;
}

/* 左侧品牌区背景肌理 */
.brand-grid {
  background-image:
    linear-gradient(rgba(129,199,255,0.06) 1px, transparent 1px),
    linear-gradient(90deg, rgba(129,199,255,0.06) 1px, transparent 1px);
  background-size: 38px 38px;
}
.glow-1 {
  position: absolute;
  width: 520px; height: 520px;
  border-radius: 9999px;
  background: radial-gradient(circle, rgba(100,189,255,0.28) 0%, rgba(11,53,95,0) 68%);
  filter: blur(8px);
}
.glow-2 {
  position: absolute;
  width: 380px; height: 380px;
  border-radius: 9999px;
  background: radial-gradient(circle, rgba(22,128,90,0.18) 0%, rgba(11,53,95,0) 70%);
  filter: blur(6px);
}

/* 动画 */
@keyframes fadeUp {
  from { opacity: 0; transform: translateY(12px); }
  to   { opacity: 1; transform: translateY(0); }
}
.fade-up { animation: fadeUp .6s cubic-bezier(.22,.61,.36,1) both; }
.delay-1 { animation-delay: .06s; }
.delay-2 { animation-delay: .14s; }
.delay-3 { animation-delay: .22s; }

/* 输入框聚焦态 */
.field:focus-within {
  border-color: #225d87;
  box-shadow: 0 0 0 3px rgba(45,127,186,0.12);
}
</style>
