<!-- 暗色玻璃拟态 App 外壳（用户裁决 2026-12-12；布局沿用墨刀原型 dashboard.html：侧栏 + 顶栏 + 内容区）
     差异裁决⑧：全局角色视图选择器按原型操作保留（演示反馈），实际导航可见性仍由登录账号角色决定；
     超级管理员可见并可进入全部功能（spec.md#用户与角色），其余账号按专属页面（路由守卫 guards.ts 拦截越权）。
     保留：skip-link / 单 h1 语义（PD-04）、STATE-03 越权提示、NAV-14 注销。 -->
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

/** 导航：墨刀原型 7 项 + 裁决保留的独立页入口（①技能标签治理 ②审计 ⑤目标企业清单） */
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

/** 顶栏逐页文案（复刻原型各页 header：面包屑 / 搜索占位；原型铃铛假提醒计数无后端接口，按 2026-12-10 裁决删除） */
interface HeaderCopy {
  crumb: string;
  search: string;
}

const HEADER_COPY: Record<string, HeaderCopy> = {
  dashboard: { crumb: '产业数据看板', search: '搜索岗位 / 技能 / 企业' },
  analysisJobs: { crumb: '岗位与技能分析', search: '搜索岗位 / 技能 / 企业' },
  analysisReports: { crumb: '报告编制', search: '搜索岗位 / 技能 / 企业' },
  courseMatching: { crumb: '课程匹配分析', search: '搜索岗位 / 技能 / 企业' },
  adjustments: { crumb: '专业调整建议', search: '搜索建议 / 课程 / 技能点' },
  curricula: { crumb: '课程与技能点', search: '搜索课程 / 技能点编码' },
  courseDetail: { crumb: '课程与技能点', search: '搜索课程 / 技能点编码' },
  imports: { crumb: '数据导入与分析', search: '搜索导入任务 / 文件名' },
  importDetail: { crumb: '数据导入与分析', search: '搜索导入任务 / 文件名' },
  targetEnterprises: { crumb: '目标企业清单', search: '搜索导入任务 / 文件名' },
  skillTags: { crumb: '技能标签治理', search: '搜索账号 / 标签 / 数据源' },
  admin: { crumb: '系统管理', search: '搜索账号 / 标签 / 数据源' },
  auditLogs: { crumb: '审计查询与导出', search: '搜索账号 / 标签 / 数据源' },
};

const DEFAULT_HEADER_COPY: HeaderCopy = {
  crumb: '工作台',
  search: '搜索岗位 / 技能 / 企业',
};

const headerCopy = computed<HeaderCopy>(
  () => HEADER_COPY[route.name as string] ?? DEFAULT_HEADER_COPY,
);

/** 角色视图选择器（原型 switchRole 演示操作：仅反馈，不改变账号权限） */
const ROLE_OPTIONS = ['专业建设管理者', '课程与教研教师', '数据运营/系统管理员', '校领导与外部评审'];

function switchRole(value: string): void {
  toast.showToast(`已切换至「${value}」视图权限`);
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

async function onLogout(): Promise<void> {
  // NAV-14 注销：撤销令牌并回登录页
  await authStore.logout();
  void router.push('/login');
}
</script>

<template>
  <div class="flex h-screen w-full overflow-hidden bg-transparent text-[#c6d2e0] antialiased">
    <a class="skip-link" href="#main-content">跳到主要内容</a>

    <!-- 登录页：整页呈现（原型 login.html 为独立全屏页） -->
    <main v-if="isLoginPage" id="main-content" class="h-full w-full" tabindex="-1">
      <router-view />
    </main>

    <!-- 业务页：原型 App 外壳 -->
    <template v-else>
      <!-- 左侧导航 -->
      <aside class="flex w-[232px] shrink-0 flex-col bg-[#0c1625f2] text-white" aria-label="主导航">
        <div class="flex h-16 shrink-0 items-center gap-3 border-b border-[#242e49]/10 px-5">
          <div class="grid h-9 w-9 place-items-center rounded-md border border-[#242e49]/15 bg-[#101c30e6]/10">
            <iconify-icon class="text-[22px] text-[#5992c0]" icon="solar:buildings-3-bold-duotone"></iconify-icon>
          </div>
          <div class="min-w-0">
            <div class="truncate text-[14px] font-semibold tracking-wide">产业人才智库</div>
            <div class="mt-0.5 text-[9px] tracking-[0.16em] text-[#6192bb]">DATA · TALENT · FORECAST</div>
          </div>
        </div>
        <div class="mx-4 mt-4 rounded-md border border-[#242e49]/10 bg-[#101c30e6]/[0.06] px-3 py-2.5">
          <div class="flex items-center gap-2 text-[11px] font-medium text-[#598fc0]">
            <iconify-icon class="text-[15px] text-[#5990c0]" icon="solar:shield-check-bold-duotone"></iconify-icon>
            南京工业职业技术大学
          </div>
          <div class="mt-1 pl-[23px] text-[10px] leading-4 text-[#6292ba]">计算机与软件学院 · 人工智能学院</div>
        </div>
        <nav class="side-scroll mt-4 flex-1 overflow-y-auto px-3 pb-3">
          <template v-for="(navGroup, groupIndex) in visibleGroups" :key="navGroup.group">
            <div
              class="px-3 pb-2 text-[10px] font-medium tracking-[0.14em] text-[#7199bb]"
              :class="groupIndex > 0 ? 'pt-5' : ''"
            >{{ navGroup.group }}</div>
            <router-link
              v-for="item in navGroup.items"
              :key="item.to"
              :to="item.to"
              class="flex h-10 items-center gap-3 rounded-md px-3 text-[12px]"
              :class="isActive(item)
                ? 'bg-[#417bae] font-medium text-white shadow-[inset_3px_0_0_#64bdff]'
                : 'text-[#598fc0] hover:bg-[#182742e6]/10'"
            >
              <iconify-icon
                class="text-[17px]"
                :class="isActive(item) ? 'text-[#5995c0]' : 'text-[#5992c0]'"
                :icon="item.icon"
              ></iconify-icon>
              {{ item.label }}
            </router-link>
          </template>
        </nav>
      </aside>

      <!-- 主区域 -->
      <div class="flex min-w-0 flex-1 flex-col">
        <header class="flex h-16 shrink-0 items-center justify-between gap-4 border-b border-[#243649] bg-[#101c30e6] px-6">
          <div class="min-w-0">
            <div class="flex items-center gap-2 text-[10px] text-[#8e9baa]">
              <span>长三角产业数据库</span>
              <iconify-icon class="text-[11px]" icon="solar:alt-arrow-right-linear"></iconify-icon>
              <span class="text-[#a6bbcf]">{{ headerCopy.crumb }}</span>
            </div>
          </div>
          <div class="flex shrink-0 items-center gap-2.5">
            <div class="hidden h-8 w-[190px] items-center gap-2 rounded-md border border-[#243649] bg-[#142230] px-2.5 xl:flex">
              <iconify-icon class="text-[15px] text-[#919eac]" icon="solar:magnifer-linear"></iconify-icon>
              <input
                class="w-full bg-transparent text-[11px] outline-none placeholder:text-[#8191a1]"
                type="text"
                disabled
                :placeholder="headerCopy.search"
                :aria-label="`${headerCopy.search}（原型占位，未启用）`"
              >
            </div>
            <div class="flex h-8 items-center gap-2 rounded-md border border-[#243649] bg-[#101c30e6] px-2.5">
              <iconify-icon class="text-[17px] text-[#9ebfda]" icon="solar:user-circle-bold-duotone"></iconify-icon>
              <select
                class="bg-transparent text-[11px] font-medium text-[#b8c8d8] outline-none"
                aria-label="切换角色视图（演示反馈）"
                data-test="role-switcher"
                @change="switchRole(($event.target as HTMLSelectElement).value)"
              >
                <option v-for="option in ROLE_OPTIONS" :key="option" :value="option">{{ option }}</option>
              </select>
            </div>
            <div class="grid h-8 w-8 place-items-center rounded-md bg-[#112239] text-[12px] font-semibold text-[#a4c1dc]" :title="roleLabel">
              {{ avatarChar }}
            </div>
            <span class="text-[11px] font-medium text-[#b8c8d8]">{{ roleLabel }}</span>
            <button
              class="flex h-8 items-center gap-1.5 rounded-md border border-[#243449] bg-[#101c30e6] px-2.5 text-[11px] font-medium text-[#a9b5c2] hover:bg-[#142331]"
              type="button"
              data-test="logout-button"
              @click="onLogout"
            >
              <iconify-icon class="text-[15px]" icon="solar:logout-2-linear"></iconify-icon>
              注销
            </button>
          </div>
        </header>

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
      class="pointer-events-none fixed bottom-5 left-1/2 z-[60] flex -translate-x-1/2 items-center gap-2 rounded-md border border-[#243949] bg-[#2a7dc6] px-4 py-2.5 text-[11px] text-white shadow-xl"
      role="status"
      data-test="toast"
    >
      <iconify-icon class="text-[15px] text-[#59c093]" icon="solar:check-circle-bold"></iconify-icon>
      <span>{{ toast.message.value }}</span>
    </div>
  </div>
</template>

<style>
/* 视觉基线：暗色玻璃拟态（用户裁决 2026-12-12，布局基准墨刀原型）+ 语义色基线（PD-09）；.card/.btn 等通用类供未改造视图过渡使用 */
:root {
  color-scheme: dark;
  --color-text: #e8eefc;
  --color-bg: #0a1120;
  --color-surface: rgba(16, 28, 48, 0.72);
  --color-border: rgba(122, 162, 255, 0.16);
  --color-muted: #93a7c4;
  --color-primary: #4f8cff;
  --color-primary-dark: #6aa5ff;
  --color-success: #34d399;
  --color-warning: #fbbf24;
  --color-danger: #fb7185;
  --color-info: #38bdf8;
  --color-navy: #0b1220;
  --color-navy-light: #12203a;
  --color-navy-text: #c9d7ee;
  --color-navy-muted: #7d92b5;
  --color-demo-bg: rgba(251, 191, 36, 0.12);
  --color-demo-border: #d4a017;
  --radius-card: 14px;
  --shadow-card: 0 12px 28px rgba(2, 8, 23, 0.45), 0 0 0 1px rgba(122, 162, 255, 0.08);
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
  background-color: var(--color-bg);
  background-image:
    radial-gradient(1100px 520px at 88% -8%, rgba(56, 130, 246, 0.16), transparent 60%),
    radial-gradient(860px 480px at -8% 112%, rgba(34, 211, 238, 0.10), transparent 55%),
    linear-gradient(158deg, #0a1120 0%, #0d1626 52%, #0a1322 100%);
  background-attachment: fixed;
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

.denied-notice {
  margin: 0 0 16px;
  padding: 10px 14px;
  border: 1px solid rgba(251, 113, 133, 0.35);
  border-radius: 10px;
  background: rgba(244, 63, 94, 0.10);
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
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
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
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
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
  background: linear-gradient(135deg, #4f8cff 0%, #22b8f0 100%);
  color: #ffffff;
  box-shadow: 0 6px 18px rgba(59, 130, 246, 0.35);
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
  background: rgba(52, 211, 153, 0.14);
  color: var(--color-success);
}
.badge--warning {
  background: rgba(251, 191, 36, 0.14);
  color: var(--color-warning);
}
.badge--danger {
  background: rgba(244, 63, 94, 0.14);
  color: var(--color-danger);
}
.badge--info {
  background: rgba(56, 189, 248, 0.14);
  color: var(--color-info);
}
.badge--neutral {
  background: rgba(147, 167, 196, 0.14);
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
  background: rgba(13, 22, 38, 0.55);
  color: var(--color-muted);
  font-size: 12px;
  font-weight: 600;
}
tbody tr:hover {
  background: rgba(28, 44, 74, 0.45);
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

/* 毛玻璃面板：批量换肤生成的玻璃底色统一加磨砂（暗色玻璃拟态，用户裁决 2026-12-12） */
[class*="#101c30e6"],
[class*="#182742e6"],
[class*="#1b2c48e6"] {
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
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
