<!-- 原型 App 外壳（墨刀原型 dashboard.html 外壳复刻：深蓝侧栏 + 白顶栏 + 内容区）
     差异裁决⑧：全局角色视图选择器按原型操作保留（演示反馈），实际导航可见性仍由登录账号角色决定；
     超级管理员可见并可进入全部功能（spec.md#用户与角色），其余账号按专属页面（路由守卫 guards.ts 拦截越权）。
     保留：skip-link / 单 h1 语义（PD-04）、Mock 演示标识（PD-06）、STATE-03 越权提示、NAV-14 注销、reset-demo。 -->
<script setup lang="ts">
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from './stores/authStore';
import type { Role } from './services/authClient';
import { useToast } from './composables/useToast';

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const toast = useToast();

const BIZ_ROLES: Role[] = ['TEACHER', 'PROGRAM_DIRECTOR', 'DATA_ANALYST'];

interface NavItem {
  label: string;
  to: string;
  icon: string;
  roles: Role[];
  /** 激活态匹配的路由前缀（含详情子路由） */
  match: string[];
}

interface NavGroup {
  group: string;
  items: NavItem[];
}

/** 导航：墨刀原型 7 项 + 裁决保留的独立页入口（①技能标签治理 ②审计 ④课程更新 ⑤目标企业清单） */
const NAV_GROUPS: NavGroup[] = [
  {
    group: '工作台',
    items: [
      {
        label: '产业数据看板',
        to: '/dashboard',
        icon: 'solar:widget-5-bold-duotone',
        roles: BIZ_ROLES,
        match: ['/dashboard'],
      },
    ],
  },
  {
    group: '分析与建议',
    items: [
      {
        label: '岗位与技能分析',
        to: '/analysis/jobs',
        icon: 'solar:chart-2-bold-duotone',
        roles: BIZ_ROLES,
        match: ['/analysis'],
      },
      {
        label: '专业调整建议',
        to: '/adjustments',
        icon: 'solar:diagram-up-bold-duotone',
        roles: ['PROGRAM_DIRECTOR'],
        match: ['/adjustments'],
      },
    ],
  },
  {
    group: '专业建设',
    items: [
      {
        label: '课程与技能点',
        to: '/curricula',
        icon: 'solar:book-2-bold-duotone',
        roles: ['TEACHER'],
        match: ['/curricula', '/courses'],
      },
      {
        label: '课程更新建议与审批',
        to: '/course-updates',
        icon: 'solar:clipboard-check-bold-duotone',
        roles: ['TEACHER', 'PROGRAM_DIRECTOR'],
        match: ['/course-updates'],
      },
    ],
  },
  {
    group: '数据与成果',
    items: [
      {
        label: '数据导入与分析',
        to: '/imports',
        icon: 'solar:cloud-upload-bold-duotone',
        roles: ['DATA_ANALYST'],
        match: ['/imports'],
      },
      {
        label: '报告与成果',
        to: '/reports',
        icon: 'solar:document-text-bold-duotone',
        roles: BIZ_ROLES,
        match: ['/reports'],
      },
      {
        label: '目标企业清单',
        to: '/enterprises/targets',
        icon: 'solar:building-2-bold-duotone',
        roles: ['DATA_ANALYST'],
        match: ['/enterprises'],
      },
      {
        label: '技能标签治理',
        to: '/skills/tags',
        icon: 'solar:tag-bold-duotone',
        roles: ['DATA_ANALYST'],
        match: ['/skills'],
      },
    ],
  },
  {
    group: '系统',
    items: [
      {
        label: '系统管理',
        to: '/admin',
        icon: 'solar:settings-bold-duotone',
        roles: ['SYSTEM_ADMIN'],
        match: ['/admin'],
      },
      {
        label: '审计查询与导出',
        to: '/audit/logs',
        icon: 'solar:archive-check-bold-duotone',
        roles: ['AUDITOR'],
        match: ['/audit'],
      },
    ],
  },
];

/** 超级管理员不受角色功能划分限制（spec.md#用户与角色） */
const isSuperAdmin = computed(() => authStore.roles.includes('SUPER_ADMIN'));

const visibleGroups = computed<NavGroup[]>(() =>
  NAV_GROUPS.map((navGroup) => ({
    group: navGroup.group,
    items: navGroup.items.filter(
      (item) => isSuperAdmin.value || item.roles.some((role) => authStore.roles.includes(role)),
    ),
  })).filter((navGroup) => navGroup.items.length > 0),
);

function isActive(item: NavItem): boolean {
  return item.match.some((prefix) => route.path === prefix || route.path.startsWith(`${prefix}/`));
}

const isLoginPage = computed(() => route.path === '/login');

/** 顶栏逐页文案（复刻原型各页 header：面包屑 / 搜索占位 / 铃铛演示反馈） */
interface HeaderCopy {
  crumb: string;
  search: string;
  bell: string;
}

const HEADER_COPY: Record<string, HeaderCopy> = {
  dashboard: { crumb: '产业数据看板', search: '搜索岗位 / 技能 / 企业', bell: '当前有 3 条数据更新提醒' },
  analysisJobs: { crumb: '岗位与技能分析', search: '搜索岗位 / 技能 / 企业', bell: '当前有 3 条数据更新提醒' },
  analysisReports: { crumb: '报告编制', search: '搜索岗位 / 技能 / 企业', bell: '当前有 3 条数据更新提醒' },
  courseMatching: { crumb: '课程匹配分析', search: '搜索岗位 / 技能 / 企业', bell: '当前有 3 条数据更新提醒' },
  adjustments: { crumb: '专业调整建议', search: '搜索建议 / 课程 / 技能点', bell: '有 2 条建议等待您评审' },
  curricula: { crumb: '课程与技能点', search: '搜索课程 / 技能点编码', bell: '有 3 条技能变化触发课程更新提示' },
  courseDetail: { crumb: '课程与技能点', search: '搜索课程 / 技能点编码', bell: '有 3 条技能变化触发课程更新提示' },
  courseUpdates: { crumb: '课程更新建议与审批', search: '搜索课程 / 技能点编码', bell: '有 3 条技能变化触发课程更新提示' },
  imports: { crumb: '数据导入与分析', search: '搜索导入任务 / 文件名', bell: '有 1 条数据质量异常待处理' },
  importDetail: { crumb: '数据导入与分析', search: '搜索导入任务 / 文件名', bell: '有 1 条数据质量异常待处理' },
  reports: { crumb: '报告与成果', search: '搜索报告 / 成果名称', bell: '评审反馈已更新：2 条新意见' },
  targetEnterprises: { crumb: '目标企业清单', search: '搜索导入任务 / 文件名', bell: '有 1 条数据质量异常待处理' },
  skillTags: { crumb: '技能标签治理', search: '搜索账号 / 标签 / 数据源', bell: '有 4 项权限申请待审批' },
  admin: { crumb: '系统管理', search: '搜索账号 / 标签 / 数据源', bell: '有 4 项权限申请待审批' },
  auditLogs: { crumb: '审计查询与导出', search: '搜索账号 / 标签 / 数据源', bell: '有 4 项权限申请待审批' },
};

const DEFAULT_HEADER_COPY: HeaderCopy = {
  crumb: '工作台',
  search: '搜索岗位 / 技能 / 企业',
  bell: '当前有 3 条数据更新提醒',
};

const headerCopy = computed<HeaderCopy>(
  () => HEADER_COPY[route.name as string] ?? DEFAULT_HEADER_COPY,
);

/** 角色视图选择器（原型 switchRole 演示操作：仅反馈，不改变账号权限） */
const ROLE_OPTIONS = ['专业建设管理者', '课程与教研教师', '数据运营/系统管理员', '校领导与外部评审'];

function switchRole(value: string): void {
  toast.showToast(`已切换至「${value}」视图权限`);
}

function onBell(): void {
  toast.showToast(headerCopy.value.bell);
}

const ROLE_LABELS: Record<Role, string> = {
  SUPER_ADMIN: '超级管理员',
  SYSTEM_ADMIN: '系统管理员',
  AUDITOR: '审计员',
  TEACHER: '教师',
  DATA_ANALYST: '数据分析员',
  PROGRAM_DIRECTOR: '专业负责人',
};

const roleLabel = computed(() => ROLE_LABELS[authStore.roles[0] ?? 'TEACHER']);
const avatarChar = computed(() => roleLabel.value.slice(0, 1));

/** STATE-03 越权拒绝提示（guards.ts 以 denied 查询参数回传被拒路径） */
const deniedPath = computed(() => {
  const value = route.query.denied;
  return typeof value === 'string' ? value : '';
});

function dismissDenied(): void {
  void router.replace({ query: {} });
}

/** PD-05：内存 Mock 刷新即重置，此处以「重置演示数据」显式执行同语义 */
function onResetDemo(): void {
  window.location.reload();
}

async function onLogout(): Promise<void> {
  // NAV-14 注销：撤销令牌并回登录页
  await authStore.logout();
  void router.push('/login');
}
</script>

<template>
  <div class="flex h-screen w-full overflow-hidden bg-[#f3f6fa] text-[#1f2d3d] antialiased">
    <a class="skip-link" href="#main-content">跳到主要内容</a>

    <!-- 登录页：整页呈现（原型 login.html 为独立全屏页） -->
    <main v-if="isLoginPage" id="main-content" class="h-full w-full" tabindex="-1">
      <router-view />
    </main>

    <!-- 业务页：原型 App 外壳 -->
    <template v-else>
      <!-- 左侧导航 -->
      <aside class="flex w-[232px] shrink-0 flex-col bg-[#0b355f] text-white" aria-label="主导航">
        <div class="flex h-16 shrink-0 items-center gap-3 border-b border-white/10 px-5">
          <div class="grid h-9 w-9 place-items-center rounded-md border border-white/15 bg-white/10">
            <iconify-icon class="text-[22px] text-[#81c7ff]" icon="solar:buildings-3-bold-duotone"></iconify-icon>
          </div>
          <div class="min-w-0">
            <div class="truncate text-[14px] font-semibold tracking-wide">产业人才智库</div>
            <div class="mt-0.5 text-[9px] tracking-[0.16em] text-[#8fb4d4]">DATA · TALENT · FORECAST</div>
          </div>
        </div>
        <div class="mx-4 mt-4 rounded-md border border-white/10 bg-white/[0.06] px-3 py-2.5">
          <div class="flex items-center gap-2 text-[11px] font-medium text-[#dbeeff]">
            <iconify-icon class="text-[15px] text-[#77c0ff]" icon="solar:shield-check-bold-duotone"></iconify-icon>
            南京工业职业技术大学
          </div>
          <div class="mt-1 pl-[23px] text-[10px] leading-4 text-[#91b5d3]">计算机与软件学院 · 人工智能学院</div>
        </div>
        <nav class="side-scroll mt-4 flex-1 overflow-y-auto px-3 pb-3">
          <template v-for="(navGroup, groupIndex) in visibleGroups" :key="navGroup.group">
            <div
              class="px-3 pb-2 text-[10px] font-medium tracking-[0.14em] text-[#7fa6c7]"
              :class="groupIndex > 0 ? 'pt-5' : ''"
            >{{ navGroup.group }}</div>
            <router-link
              v-for="item in navGroup.items"
              :key="item.to"
              :to="item.to"
              class="flex h-10 items-center gap-3 rounded-md px-3 text-[12px]"
              :class="isActive(item)
                ? 'bg-[#18558a] font-medium text-white shadow-[inset_3px_0_0_#64bdff]'
                : 'text-[#cfe2f3] hover:bg-white/10'"
            >
              <iconify-icon
                class="text-[17px]"
                :class="isActive(item) ? 'text-[#8fd0ff]' : 'text-[#94bfe2]'"
                :icon="item.icon"
              ></iconify-icon>
              {{ item.label }}
            </router-link>
          </template>
        </nav>
        <div class="m-3 shrink-0 rounded-md border border-white/10 bg-white/[0.05] p-3">
          <div class="flex items-center justify-between">
            <span class="text-[10px] text-[#9bbbd6]">数据服务状态</span>
            <span class="flex items-center gap-1 text-[10px] text-[#7ee2b8]">
              <span class="h-1.5 w-1.5 rounded-full bg-[#58d6a5]"></span>正常
            </span>
          </div>
          <div class="mt-2 text-[10px] leading-4 text-[#8eafc9]">
            最近更新 2026-11-12 02:30<br>数据质量评分 <span class="num text-[#c7e5ff]">96.4</span>
          </div>
        </div>
      </aside>

      <!-- 主区域 -->
      <div class="flex min-w-0 flex-1 flex-col">
        <header class="flex h-16 shrink-0 items-center justify-between gap-4 border-b border-[#dce5ef] bg-white px-6">
          <div class="min-w-0">
            <div class="flex items-center gap-2 text-[10px] text-[#8796a8]">
              <span>长三角产业数据库</span>
              <iconify-icon class="text-[11px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
              <span class="text-[#3d5d7c]">{{ headerCopy.crumb }}</span>
            </div>
            <div class="mt-0.5 flex items-center gap-2 text-[11px] text-[#54677b]">
              <span class="flex items-center gap-1.5">
                <span class="h-1.5 w-1.5 rounded-full bg-[#2a9d72]"></span>
                数据已同步
              </span>
              <span class="text-[#c1cad5]">|</span>
              <span>2026-11-12 02:30</span>
              <span class="rounded-sm border border-[#cfe1f3] bg-[#f4f9ff] px-1.5 text-[10px] text-[#1d67a7]">季度更新</span>
            </div>
          </div>
          <div class="flex shrink-0 items-center gap-2.5">
            <div class="hidden h-8 w-[190px] items-center gap-2 rounded-md border border-[#d8e2ed] bg-[#f8fafc] px-2.5 xl:flex">
              <iconify-icon class="text-[15px] text-[#8191a3]" icon="solar:magnifer-linear"></iconify-icon>
              <input
                class="w-full bg-transparent text-[11px] outline-none placeholder:text-[#9eabb9]"
                type="text"
                disabled
                :placeholder="headerCopy.search"
                :aria-label="`${headerCopy.search}（原型占位，未启用）`"
              >
            </div>
            <div class="flex h-8 items-center gap-2 rounded-md border border-[#d8e2ed] bg-white px-2.5">
              <iconify-icon class="text-[17px] text-[#1e6096]" icon="solar:user-circle-bold-duotone"></iconify-icon>
              <select
                class="bg-transparent text-[11px] font-medium text-[#2d4358] outline-none"
                aria-label="切换角色视图（演示反馈）"
                data-test="role-switcher"
                @change="switchRole(($event.target as HTMLSelectElement).value)"
              >
                <option v-for="option in ROLE_OPTIONS" :key="option" :value="option">{{ option }}</option>
              </select>
            </div>
            <button
              class="relative grid h-8 w-8 place-items-center rounded-md border border-[#dce4ee] bg-white text-[#526579] hover:bg-[#f5f8fb]"
              type="button"
              aria-label="数据更新提醒"
              @click="onBell"
            >
              <iconify-icon class="text-[17px]" icon="solar:bell-line-duotone"></iconify-icon>
              <span class="absolute right-1.5 top-1.5 h-1.5 w-1.5 rounded-full border border-white bg-[#d84a4a]"></span>
            </button>
            <div class="grid h-8 w-8 place-items-center rounded-md bg-[#dbeafe] text-[12px] font-semibold text-[#15548e]" :title="roleLabel">
              {{ avatarChar }}
            </div>
            <span class="text-[11px] font-medium text-[#2d4358]">{{ roleLabel }}</span>
            <button
              class="flex h-8 items-center gap-1.5 rounded-md border border-[#dce4ee] bg-white px-2.5 text-[11px] font-medium text-[#526579] hover:bg-[#f5f8fb]"
              type="button"
              data-test="logout-button"
              @click="onLogout"
            >
              <iconify-icon class="text-[15px]" icon="solar:logout-2-linear"></iconify-icon>
              注销
            </button>
          </div>
        </header>

        <!-- PD-06：Mock/模拟/非生产限制显式标识 -->
        <p class="demo-banner flex items-center justify-between gap-3" data-test="demo-banner">
          <span>原型演示模式：页面数据均为演示模拟（Mock），非真实系统集成；导出产物为占位；刷新页面即重置演示数据。</span>
          <button type="button" class="link-button" data-test="reset-demo" @click="onResetDemo">重置演示数据</button>
        </p>

        <main id="main-content" class="content-scroll flex-1 overflow-y-auto overflow-x-hidden" tabindex="-1">
          <div class="mx-auto w-full max-w-[1560px] px-6 py-5 pb-8">
            <!-- STATE-03：越权访问显式拒绝提示（aria-live 通告），仍可使用授权功能 -->
            <p v-if="deniedPath !== ''" class="denied-notice state-error" role="alert" data-test="access-denied-notice">
              访问被拒绝：当前角色无权访问「{{ deniedPath }}」，已返回授权功能页。
              <button type="button" class="link-button" data-test="access-denied-dismiss" @click="dismissDenied">知道了</button>
            </p>
            <router-view />
          </div>
        </main>
      </div>
    </template>

    <!-- 全局操作反馈（原型 showToast） -->
    <div
      v-if="toast.visible.value"
      class="pointer-events-none fixed bottom-5 left-1/2 z-[60] flex -translate-x-1/2 items-center gap-2 rounded-md border border-[#2e5778] bg-[#123a5d] px-4 py-2.5 text-[11px] text-white shadow-xl"
      role="status"
      data-test="toast"
    >
      <iconify-icon class="text-[15px] text-[#8fe0bd]" icon="solar:check-circle-bold"></iconify-icon>
      <span>{{ toast.message.value }}</span>
    </div>
  </div>
</template>

<style>
/* 视觉布局基准（墨刀原型）+ 语义色基线（PD-09）；.card/.btn 等通用类供未改造视图过渡使用 */
:root {
  --color-text: #1f2a3d;
  --color-bg: #eef1f6;
  --color-surface: #ffffff;
  --color-border: #e2e8f0;
  --color-muted: #64748b;
  --color-primary: #2563eb;
  --color-primary-dark: #1d4ed8;
  --color-success: #15803d;
  --color-warning: #b45309;
  --color-danger: #dc2626;
  --color-info: #2563eb;
  --color-navy: #0d2b4e;
  --color-navy-light: #143963;
  --color-navy-text: #c6d4e4;
  --color-navy-muted: #8fa6c0;
  --color-demo-bg: #fff8e1;
  --color-demo-border: #b98900;
  --radius-card: 10px;
  --shadow-card: 0 1px 3px rgba(16, 42, 80, 0.08), 0 1px 2px rgba(16, 42, 80, 0.04);
}

* {
  box-sizing: border-box;
}

html,
body {
  margin: 0;
  height: 100%;
  font-family: 'PingFang SC', 'Microsoft YaHei', 'Noto Sans SC', system-ui, sans-serif;
  font-size: 14px;
  line-height: 1.6;
  color: var(--color-text);
  background: var(--color-bg);
}

.num {
  font-variant-numeric: tabular-nums;
}

.side-scroll {
  scrollbar-width: thin;
  scrollbar-color: rgba(255, 255, 255, 0.2) transparent;
}
.side-scroll::-webkit-scrollbar {
  width: 5px;
}
.side-scroll::-webkit-scrollbar-thumb {
  background: rgba(255, 255, 255, 0.18);
  border-radius: 8px;
}
.content-scroll {
  scrollbar-width: none;
}
.content-scroll::-webkit-scrollbar {
  display: none;
}

.skip-link {
  position: absolute;
  left: -9999px;
}
.skip-link:focus {
  left: 8px;
  top: 8px;
  z-index: 100;
  background: var(--color-surface);
  border: 2px solid var(--color-primary);
  padding: 4px 8px;
}

/* 焦点可见（PD-04） */
:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.demo-banner {
  margin: 0;
  padding: 6px 24px;
  border-bottom: 1px solid var(--color-demo-border);
  background: var(--color-demo-bg);
  color: var(--color-warning);
  font-size: 12px;
}

.denied-notice {
  margin: 0 0 16px;
  padding: 10px 14px;
  border: 1px solid #fecaca;
  border-radius: 8px;
  background: #fef2f2;
}

/* ===== 通用卡片 / 页头 / KPI（供未改造视图过渡使用，改造完成后再清理孤儿类） ===== */
.page-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}
.page-title {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
}
.page-desc {
  margin: 4px 0 0;
  color: var(--color-muted);
  font-size: 13px;
}
.page-actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.card {
  background: var(--color-surface);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
  padding: 16px 18px;
  margin-bottom: 16px;
}
.card-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 0 0 12px;
  font-size: 15px;
  font-weight: 700;
}
.card-title::before {
  content: '';
  display: inline-block;
  width: 4px;
  height: 16px;
  border-radius: 2px;
  background: var(--color-primary);
  margin-right: 8px;
}

.kpi-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}
.kpi-card {
  background: var(--color-surface);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
  padding: 16px 18px;
}
.kpi-label {
  margin: 0;
  color: var(--color-muted);
  font-size: 13px;
}
.kpi-value {
  margin: 4px 0 0;
  font-size: 26px;
  font-weight: 700;
  line-height: 1.2;
}
.kpi-value small {
  font-size: 13px;
  font-weight: 400;
  color: var(--color-muted);
  margin-left: 4px;
}
.kpi-note {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--color-muted);
}

/* ===== 按钮 / 徽章（供未改造视图过渡使用） ===== */
.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 32px;
  padding: 4px 14px;
  border-radius: 6px;
  border: 1px solid transparent;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.btn--primary {
  background: var(--color-primary);
  color: #fff;
}
.btn--primary:hover {
  background: var(--color-primary-dark);
}
.btn--secondary {
  background: var(--color-surface);
  border-color: var(--color-border);
  color: var(--color-text);
}
.btn--sm {
  min-height: 28px;
  padding: 2px 10px;
  font-size: 12px;
}

.badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 10px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.8;
}
.badge--success {
  background: #dcfce7;
  color: var(--color-success);
}
.badge--warning {
  background: #fef3c7;
  color: var(--color-warning);
}
.badge--danger {
  background: #fee2e2;
  color: var(--color-danger);
}
.badge--info {
  background: #dbeafe;
  color: var(--color-info);
}
.badge--neutral {
  background: #f1f5f9;
  color: var(--color-muted);
}

/* ===== 表格（供未改造视图过渡使用） ===== */
table {
  border-collapse: collapse;
  width: 100%;
  background: var(--color-surface);
}
th,
td {
  border-bottom: 1px solid var(--color-border);
  padding: 8px 10px;
  text-align: left;
  vertical-align: top;
}
th {
  background: #f7f9fc;
  color: var(--color-muted);
  font-size: 12px;
  font-weight: 600;
}
tbody tr:hover {
  background: #f8fafc;
}

button,
input,
select,
textarea {
  font: inherit;
  min-height: 28px;
}
button {
  cursor: pointer;
}
button:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}
.link-button {
  border: none;
  background: none;
  color: var(--color-primary);
  padding: 4px 0;
  text-decoration: underline;
  cursor: pointer;
}

/* 状态语义色（附文字，不以颜色单独承载语义 —— PD-04） */
.state-error {
  color: var(--color-danger);
}
.state-warning {
  color: var(--color-warning);
}
.state-success {
  color: var(--color-success);
}
.state-info {
  color: var(--color-info);
}
</style>
