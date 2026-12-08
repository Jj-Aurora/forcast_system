<!-- Implements: [REQ-03] [REQ-31] [AC-38] [AC-51] 系统管理页（tasks.md T320，来源 spec.md#REQ-03、
     spec.md#REQ-31/术语表“模型用量”、spec.md#AC-38/AC-51、plan.md#2.6 系统备份、plan.md#3.1 系统管理）
     视觉/交互：墨刀原型 admin.html <main> 内容区复刻（Tailwind 工具类 + solar:* 图标）——
       页头（面包屑/标题/操作日志/新增账号）+ 4 张 KPI 卡 + 4 Tab（账号与角色/技能标签体系/数据源配置/AI 大模型配置）+ 操作日志弹窗；
       原型脚本 switchAdminTab→switchTab（toast「已切换至「…」」）、openModal('logModal')→logModalOpen。
     业务功能走既有 service/Mock（adminClient）：用户/角色维护（固定角色分配，版本令牌防覆盖）、系统参数维护、
       备份恢复（逐服务显式，任一失败整体失败，诊断显式不吞错）、模型用量只读展示（实时透传不落库不缓存）；
     标签治理在独立页 TagAdminView（/skills/tags，裁决①），本页标签体系 Tab 只读展示原型词表概览。
     权限：系统管理员 + 超级管理员可写可看（spec.md：超级管理员不受角色功能划分限制）；审计员只读（AC-38，前端隐藏入口，服务端 403 为最终边界）；
       模型用量仅系统管理员/超级管理员（AC-51），路由 /admin/model-usage 深链自动激活「AI 大模型配置」Tab 并滚动聚焦（SCR-18）。 -->
<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import { ApiError } from '../../types/api';
import type { Role } from '../../services/authClient';
import {
  canViewModelUsage,
  createUser,
  getBackupSummary,
  getModelUsage,
  getSystemConfig,
  listUsers,
  MODEL_USAGE_LABELS,
  restoreBackup,
  ROLES,
  runBackup,
  updateUser,
  updateSystemConfig,
  type BackupServiceResult,
  type BackupTask,
  type ModelUsage,
  type SystemConfigView,
  type UserView,
} from '../../services/adminClient';
import { useAuthStore } from '../../stores/authStore';
import { useToast } from '../../composables/useToast';
import DemoFailureToggle from '../../components/DemoFailureToggle.vue';

/** 固定六类角色标签（spec.md#用户与角色：系统管理员/教师/数据分析员/专业负责人/审计员/超级管理员） */
const ROLE_LABELS: Record<Role, string> = {
  SYSTEM_ADMIN: '系统管理员',
  TEACHER: '教师',
  DATA_ANALYST: '数据分析员',
  PROGRAM_DIRECTOR: '专业负责人',
  AUDITOR: '审计员',
  SUPER_ADMIN: '超级管理员',
};

function toUserMessage(error: unknown): string {
  // 错误含原因与恢复方式（PD-04 错误识别与帮助）；403/409/422/503 显式分类（plan.md#3.7 错误反馈），禁吞错
  if (error instanceof ApiError) {
    if (error.category === 'FORBIDDEN') return `无权限（服务端 403 拒绝）：${error.message}（恢复方式：返回授权功能）`;
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}（恢复方式：刷新最新数据后重试）`;
    if (error.status === 422) return `校验未通过：${error.message}（恢复方式：修正输入后重试）`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}（恢复方式：稍后重试）`;
    return `${error.message}（恢复方式：重试或联系管理员）`;
  }
  return `操作失败：${(error as Error).message}（恢复方式：重试或联系管理员）`;
}

const authStore = useAuthStore();
const { showToast } = useToast();
/** 系统管理写操作：系统管理员 + 超级管理员（spec.md#用户与角色：超级管理员不受角色功能划分限制）；
 *  前端隐藏仅改善体验，权限以服务端 403 为准 */
const isSystemAdmin = computed(() => authStore.roles.includes('SYSTEM_ADMIN') || authStore.roles.includes('SUPER_ADMIN'));
// Implements: [REQ-31] [AC-51] 模型用量入口仅系统管理员/超级管理员可见
const canViewUsage = computed(() => canViewModelUsage(authStore.roles));

// —— 用户/角色维护（REQ-03：固定五类角色分配，版本令牌防覆盖）——
const usersLoading = ref(true);
const userError = ref('');
const users = ref<UserView[]>([]);
const editRoles = ref<Record<string, Role[]>>({});
const newUsername = ref('');
const newRoles = ref<Role[]>([]);

async function loadUsers(): Promise<void> {
  usersLoading.value = true;
  userError.value = '';
  try {
    const page = await listUsers();
    users.value = page.items;
    const rolesById: Record<string, Role[]> = {};
    for (const user of page.items) rolesById[user.id] = [...user.roles];
    editRoles.value = rolesById;
  } catch (error) {
    userError.value = toUserMessage(error);
  } finally {
    usersLoading.value = false;
  }
}

// Implements: [REQ-03] 新建用户（用户资料、固定角色分配）：必填不完整不静默提交
async function onCreateUser(): Promise<void> {
  userError.value = '';
  if (newUsername.value.trim() === '') {
    userError.value = '用户名必填，不静默提交';
    return;
  }
  try {
    await createUser({ username: newUsername.value.trim(), roles: newRoles.value });
  } catch (error) {
    userError.value = toUserMessage(error);
    return;
  }
  newUsername.value = '';
  newRoles.value = [];
  await loadUsers();
}

// Implements: [REQ-03] 修改用户及固定角色分配（版本令牌）：版本不匹配 409 显式不覆盖
async function onSaveUser(user: UserView): Promise<void> {
  userError.value = '';
  try {
    const updated = await updateUser(user.id, {
      username: user.username,
      roles: editRoles.value[user.id] ?? user.roles,
      version: user.version,
    });
    const index = users.value.findIndex((item) => item.id === updated.id);
    if (index >= 0) users.value.splice(index, 1, updated);
    editRoles.value[updated.id] = [...updated.roles];
  } catch (error) {
    userError.value = toUserMessage(error);
  }
}

// —— 系统参数维护（REQ-03：参数值、版本防并发）——
const configKey = ref('');
const configValue = ref('');
const currentConfig = ref<SystemConfigView | null>(null);
const configError = ref('');

const configDisplayValue = computed<string>(() => {
  const value = currentConfig.value?.value;
  if (value === undefined) return '';
  return Array.isArray(value) ? value.join('、') : value;
});

async function onQueryConfig(): Promise<void> {
  configError.value = '';
  currentConfig.value = null;
  try {
    currentConfig.value = await getSystemConfig(configKey.value.trim());
    configValue.value = configDisplayValue.value;
  } catch (error) {
    configError.value = toUserMessage(error);
  }
}

// Implements: [REQ-03] 参数更新（版本令牌）：版本不匹配 409 显式不覆盖
async function onSaveConfig(): Promise<void> {
  configError.value = '';
  const target = currentConfig.value;
  if (target === null) {
    configError.value = '请先查询参数再更新，不静默提交';
    return;
  }
  try {
    currentConfig.value = await updateSystemConfig(target.key, { value: configValue.value, version: target.version });
    configValue.value = configDisplayValue.value;
  } catch (error) {
    configError.value = toUserMessage(error);
  }
}

// —— 备份恢复（REQ-03/plan.md#2.6：逐服务显式，任一失败整体失败）——
const backupSummaryError = ref('');
const backupResults = ref<BackupServiceResult[]>([]);
const taskError = ref('');
const taskResult = ref<BackupTask | null>(null);
const restoreBackupId = ref('');
/** 备份/恢复为生效操作：PD-07 二次确认后才执行，确认前可取消不落变更 */
const confirmingAction = ref<'BACKUP' | 'RESTORE' | null>(null);

function onBackupIntent(): void {
  taskError.value = '';
  confirmingAction.value = 'BACKUP';
}

// Implements: [PD-07] 恢复为生效/破坏性操作：先校验备份号，再二次确认，可取消不落变更
function onRestoreIntent(): void {
  taskError.value = '';
  if (restoreBackupId.value.trim() === '') {
    taskError.value = '备份号必填，不静默提交';
    return;
  }
  confirmingAction.value = 'RESTORE';
}

function onActionCancel(): void {
  confirmingAction.value = null;
}

function onConfirmBackup(): Promise<void> {
  confirmingAction.value = null;
  return onRunBackup();
}

function onConfirmRestore(): Promise<void> {
  confirmingAction.value = null;
  return onRestoreBackup();
}

async function loadBackupSummary(): Promise<void> {
  backupSummaryError.value = '';
  try {
    backupResults.value = (await getBackupSummary()).results;
  } catch (error) {
    backupSummaryError.value = toUserMessage(error);
  }
}

// Implements: [REQ-03] 手工触发备份：备份结果逐服务显式展示，失败保留诊断不吞错
async function onRunBackup(): Promise<void> {
  taskError.value = '';
  taskResult.value = null;
  try {
    taskResult.value = await runBackup();
  } catch (error) {
    taskError.value = toUserMessage(error);
  }
}

// Implements: [REQ-03] 按备份号恢复：恢复结果逐服务显式展示（spec.md#REQ-03 异常场景保留诊断信息）
async function onRestoreBackup(): Promise<void> {
  taskError.value = '';
  taskResult.value = null;
  if (restoreBackupId.value.trim() === '') {
    taskError.value = '备份号必填，不静默提交';
    return;
  }
  try {
    taskResult.value = await restoreBackup(restoreBackupId.value.trim());
  } catch (error) {
    taskError.value = toUserMessage(error);
  }
}

// —— 模型用量只读展示（REQ-31/AC-51：实时透传不落库不缓存）——
const route = useRoute();
const usageSection = ref<HTMLElement | null>(null);
const usageLoading = ref(false);
const usageError = ref('');
const usage = ref<ModelUsage | null>(null);

// Implements: [REQ-31] [AC-51] 模型用量实时展示：每次查看独立请求；获取失败显式提示，不展示空值或伪造数值
async function onLoadUsage(): Promise<void> {
  usageLoading.value = true;
  usageError.value = '';
  usage.value = null;
  try {
    usage.value = await getModelUsage();
  } catch (error) {
    usageError.value = toUserMessage(error);
  } finally {
    usageLoading.value = false;
  }
}

function usageValue(entry: ModelUsage, key: keyof ModelUsage): string {
  const value = entry[key];
  return typeof value === 'boolean' ? (value ? '是' : '否') : String(value);
}

// —— 原型 Tab 结构（admin.html：账号与角色/技能标签体系/数据源配置/AI 大模型配置）——
type AdminTab = 'accounts' | 'tags' | 'sources' | 'models';
const TAB_LABELS: Record<AdminTab, string> = {
  accounts: '账号与角色',
  tags: '技能标签体系',
  sources: '数据源配置',
  models: 'AI 大模型配置',
};
const TAB_ORDER: AdminTab[] = ['accounts', 'tags', 'sources', 'models'];
const activeTab = ref<AdminTab>('accounts');
// Implements: 原型 switchAdminTab → 切换面板并 toast 反馈（已切换至「…」）
function switchTab(tab: AdminTab): void {
  activeTab.value = tab;
  showToast(`已切换至「${TAB_LABELS[tab]}」`);
}
// 操作日志弹窗（原型 logModal：仅展示最近 90 天，不可编辑删除）
const logModalOpen = ref(false);

onMounted(() => {
  if (!isSystemAdmin.value) return;
  void loadUsers();
  void loadBackupSummary();
  // SCR-18：路由为 /admin/model-usage（路径含 model-usage）时先激活「AI 大模型配置」Tab，再滚动并聚焦到模型用量区块
  if (route.path.includes('model-usage')) {
    activeTab.value = 'models';
    void nextTick(() => {
      const el = usageSection.value;
      if (el !== null) {
        el.scrollIntoView?.({ block: 'start' });
        el.focus();
      }
    });
  }
});
</script>

<template>
  <section class="px-6 py-5 pb-8">
    <!-- 页头：面包屑 / 标题 / 操作（原型 admin.html 页头区） -->
    <section class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <div class="flex items-center gap-2 text-[10px] text-[#687e92]">
          <span class="rounded-sm bg-[#eaf3fc] px-2 py-1 font-medium text-[#195d91]">系统设置</span>
          <span>账号权限 · 技能标签 · 数据源接入</span>
        </div>
        <h2 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#112a45]">系统管理</h2>
        <p class="mt-1.5 text-[12px] text-[#6a7d90]">维护系统账号与角色权限，治理产业技能标签体系，配置招聘与产业数据源。</p>
      </div>
      <div v-if="isSystemAdmin" class="flex items-center gap-2">
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]"
          data-test="open-log-button"
          @click="logModalOpen = true"
        >
          <iconify-icon class="text-[14px]" icon="solar:document-text-linear"></iconify-icon>操作日志
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]"
          @click="switchTab('accounts')"
        >
          <iconify-icon class="text-[14px]" icon="solar:user-plus-linear"></iconify-icon>新增账号
        </button>
      </div>
    </section>

    <!-- Implements: [AC-38] 非系统管理员（审计员只读）：无写操作入口，权限以服务端 403 为准 -->
    <p
      v-if="!isSystemAdmin"
      class="mt-4 rounded-md border border-[#e6cf7a] bg-[#fffbeb] px-4 py-3 text-[12px] text-[#8a6d1f]"
      data-test="admin-readonly-note"
    >
      当前角色无系统管理写操作权限（审计员只读）：无写操作入口；权限以服务端 403 拒绝为准
    </p>

    <template v-if="isSystemAdmin">
      <!-- 4 张 KPI 卡（原型页头下统计区） -->
      <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-4">
        <div class="rounded-md border border-[#dce5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#677b8f]">系统账号</span>
            <iconify-icon class="text-[18px] text-[#2d78aa]" icon="solar:users-group-rounded-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">68<span class="ml-1 text-[10px] font-normal text-[#8191a2]">个</span></div>
          <div class="mt-1 text-[10px] text-[#8c9ba9]">今日在线 12 · 待审批 4</div>
        </div>
        <div class="rounded-md border border-[#dce5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#677b8f]">角色类型</span>
            <iconify-icon class="text-[18px] text-[#5b6db7]" icon="solar:shield-user-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">4<span class="ml-1 text-[10px] font-normal text-[#8191a2]">类</span></div>
          <div class="mt-1 text-[10px] text-[#8c9ba9]">18 项权限点 · 最小授权</div>
        </div>
        <div class="rounded-md border border-[#dce5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#677b8f]">技能标签</span>
            <iconify-icon class="text-[18px] text-[#218376]" icon="solar:tag-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">326<span class="ml-1 text-[10px] font-normal text-[#8191a2]">项</span></div>
          <div class="mt-1 text-[10px] text-[#16815b]">本季度新增 18 项 · 待审核 4 项</div>
        </div>
        <div class="rounded-md border border-[#dce5ef] bg-white p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#677b8f]">数据源</span>
            <iconify-icon class="text-[18px] text-[#b17b2b]" icon="solar:database-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#122d49]">12<span class="ml-1 text-[10px] font-normal text-[#8191a2]">个</span></div>
          <div class="mt-1 text-[10px] text-[#8c9ba9]">11 正常 · 1 个需更新凭证</div>
        </div>
      </section>

      <!-- Tab 栏（原型 4 Tab；切换 toast 反馈） -->
      <div class="mt-4 flex border-b border-[#d8e2ec]" data-test="admin-tab-bar">
        <button
          v-for="tab in TAB_ORDER"
          :key="tab"
          type="button"
          :data-test="`admin-tab-${tab}`"
          class="h-10 border-b-2 px-4 text-[11px]"
          :class="
            activeTab === tab
              ? 'border-[#0d5b96] font-semibold text-[#0d5b96]'
              : 'border-transparent text-[#6c7d8e] hover:text-[#234f70]'
          "
          @click="switchTab(tab)"
        >
          {{ TAB_LABELS[tab] }}
        </button>
      </div>

      <!-- Tab 面板：v-show 保证非激活面板内的功能锚点仍在 DOM 中（可被测试/深链访问），仅切换可见性 -->

      <!-- ① 账号与角色：用户 CRUD（功能锚点） + 原型侧栏（角色分布 / 权限矩阵） -->
      <section v-show="activeTab === 'accounts'" class="mt-4 grid grid-cols-1 gap-4 xl:grid-cols-[1fr_300px]" data-test="panel-accounts">
        <!-- Implements: [REQ-03] 用户/角色维护（固定五类角色分配） -->
        <section class="rounded-md border border-[#dce5ef] bg-white p-4" data-test="users-section">
          <div class="flex items-center justify-between">
            <h2 class="text-[14px] font-semibold text-[#17344f]">用户与角色维护</h2>
            <span class="text-[10px] text-[#8a99a7]">固定角色分配 · 版本令牌防并发覆盖</span>
          </div>
          <p v-if="usersLoading" class="mt-2 text-[11px] text-[#677b8f]">加载中</p>
          <p v-if="userError !== ''" class="mt-2 rounded border border-[#f3c9c9] bg-[#fef2f2] px-3 py-2 text-[11px] text-[#a04452]" role="alert" data-test="user-error">{{ userError }}</p>
          <ul class="mt-3 space-y-2">
            <li v-for="user in users" :key="user.id" class="flex flex-wrap items-center justify-between gap-3 rounded border border-[#e5edf4] bg-[#fbfdff] p-3" data-test="user-row">
              <div class="min-w-0">
                <p class="text-[13px] font-semibold text-[#2c4a60]" data-test="user-username">{{ user.username }}</p>
                <p class="mt-0.5 text-[11px] text-[#6a7d90]" data-test="user-roles">
                  角色：{{ user.roles.map((role) => ROLE_LABELS[role]).join('、') || '（未分配）' }}
                </p>
                <p class="text-[11px] text-[#6a7d90]" data-test="user-version">版本：{{ user.version }}</p>
              </div>
              <fieldset class="flex flex-wrap items-center gap-2 text-[11px] text-[#344d62]">
                <legend class="text-[10px] text-[#8a99a7]">修改固定角色分配</legend>
                <label v-for="role in ROLES" :key="role" class="flex items-center gap-1">
                  <input type="checkbox" data-test="user-role-check" :value="role" v-model="editRoles[user.id]" />
                  {{ ROLE_LABELS[role] }}
                </label>
              </fieldset>
              <button type="button" class="h-7 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" data-test="save-user-button" @click="onSaveUser(user)">保存用户</button>
            </li>
          </ul>
          <section class="mt-3 rounded border border-dashed border-[#d3dfe9] bg-[#f9fbfd] p-3" data-test="create-user-form">
            <h3 class="text-[12px] font-semibold text-[#17344f]">新建用户</h3>
            <div class="mt-2 flex flex-wrap items-end gap-3">
              <label class="flex flex-col gap-1 text-[11px] text-[#6a7d90]">用户名<input v-model="newUsername" class="h-8 rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none" data-test="new-username" /></label>
              <fieldset class="flex flex-wrap items-center gap-2 text-[11px] text-[#344d62]">
                <legend class="text-[10px] text-[#8a99a7]">固定角色分配</legend>
                <label v-for="role in ROLES" :key="role" class="flex items-center gap-1">
                  <input type="checkbox" data-test="new-role-check" :value="role" v-model="newRoles" />
                  {{ ROLE_LABELS[role] }}
                </label>
              </fieldset>
              <button type="button" class="h-8 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" data-test="create-user-button" @click="onCreateUser">新建用户</button>
            </div>
          </section>
        </section>

        <!-- 原型侧栏：角色分布 + 权限矩阵（只读展示） -->
        <aside class="space-y-3">
          <div class="rounded-md border border-[#dce5ef] bg-white p-4">
            <h3 class="text-[12px] font-semibold text-[#17344f]">角色分布</h3>
            <div class="mt-3 space-y-2.5">
              <div><div class="flex justify-between text-[10px] text-[#536b7e]"><span>专业建设管理者</span><span class="num">24</span></div><div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full rounded-full bg-[#2d78aa]" style="width:35%"></div></div></div>
              <div><div class="flex justify-between text-[10px] text-[#536b7e]"><span>课程与教研教师</span><span class="num">31</span></div><div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full rounded-full bg-[#5b6db7]" style="width:46%"></div></div></div>
              <div><div class="flex justify-between text-[10px] text-[#536b7e]"><span>数据运营 / 系统管理员</span><span class="num">8</span></div><div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full rounded-full bg-[#b17b2b]" style="width:12%"></div></div></div>
              <div><div class="flex justify-between text-[10px] text-[#536b7e]"><span>校领导与外部评审</span><span class="num">5</span></div><div class="mt-1 h-1.5 overflow-hidden rounded-full bg-[#edf2f6]"><div class="h-full rounded-full bg-[#218376]" style="width:7%"></div></div></div>
            </div>
          </div>
          <div class="rounded-md border border-[#dce5ef] bg-white p-4">
            <h3 class="text-[12px] font-semibold text-[#17344f]">权限矩阵（摘要）</h3>
            <table class="mt-2 w-full text-[10px] text-[#455b6f]">
              <thead class="text-[#718396]"><tr><th class="py-1.5 text-left font-medium">功能</th><th class="py-1.5 font-medium">专业</th><th class="py-1.5 font-medium">教师</th><th class="py-1.5 font-medium">运营</th><th class="py-1.5 font-medium">评审</th></tr></thead>
              <tbody class="divide-y divide-[#edf2f6]">
                <tr><td class="py-1.5">产业看板</td><td class="text-center">✓</td><td class="text-center">✓</td><td class="text-center">✓</td><td class="text-center">✓</td></tr>
                <tr><td class="py-1.5">建议确认</td><td class="text-center">✓</td><td class="text-center"></td><td class="text-center"></td><td class="text-center"></td></tr>
                <tr><td class="py-1.5">课程维护</td><td class="text-center"></td><td class="text-center">✓</td><td class="text-center"></td><td class="text-center"></td></tr>
                <tr><td class="py-1.5">数据导入</td><td class="text-center"></td><td class="text-center"></td><td class="text-center">✓</td><td class="text-center"></td></tr>
                <tr><td class="py-1.5">账号管理</td><td class="text-center"></td><td class="text-center"></td><td class="text-center">✓</td><td class="text-center"></td></tr>
                <tr><td class="py-1.5">报告发布</td><td class="text-center">✓</td><td class="text-center"></td><td class="text-center">✓</td><td class="text-center">✓</td></tr>
              </tbody>
            </table>
          </div>
        </aside>
      </section>

      <!-- ② 技能标签体系：原型词表概览（只读） + 跳转到独立治理页 TagAdminView（裁决①） -->
      <section v-show="activeTab === 'tags'" class="mt-4" data-test="panel-tags">
        <div class="flex items-center justify-between">
          <p class="text-[11px] text-[#6a7d90]">标准技能标签词表只读概览；标签治理（新增 / 合并 / 修改）在「标签治理」页操作。</p>
          <router-link to="/skills/tags" class="flex h-7 items-center gap-1 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]">
            <iconify-icon class="text-[13px]" icon="solar:tag-linear"></iconify-icon>前往标签治理
          </router-link>
        </div>
        <div class="mt-3 overflow-x-auto rounded-md border border-[#dce5ef] bg-white">
          <table class="w-full min-w-[720px] text-left text-[11px] text-[#455b6f]">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]">
              <tr><th class="px-4 py-2.5 font-medium">标签编码</th><th class="px-3 py-2.5 font-medium">技能标签</th><th class="px-3 py-2.5 font-medium">分类</th><th class="px-3 py-2.5 font-medium">关联岗位</th><th class="px-3 py-2.5 font-medium">热度指数</th><th class="px-3 py-2.5 font-medium">同比</th><th class="px-3 py-2.5 font-medium">状态</th></tr>
            </thead>
            <tbody class="divide-y divide-[#edf2f6]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 num text-[#2c6288]">SK-LLM-001</td><td class="px-3 py-2.5 font-medium text-[#2c4a60]">大模型应用开发</td><td class="px-3 py-2.5">AI 工程</td><td class="px-3 py-2.5">大模型应用工程师</td><td class="px-3 py-2.5 num">92</td><td class="px-3 py-2.5 num text-[#16815b]">+18%</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 num text-[#2c6288]">SK-LLM-002</td><td class="px-3 py-2.5 font-medium text-[#2c4a60]">Prompt 工程</td><td class="px-3 py-2.5">AI 工程</td><td class="px-3 py-2.5">AI 产品经理</td><td class="px-3 py-2.5 num">88</td><td class="px-3 py-2.5 num text-[#16815b]">+24%</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 num text-[#2c6288]">SK-DAT-003</td><td class="px-3 py-2.5 font-medium text-[#2c4a60]">数据清洗与标注</td><td class="px-3 py-2.5">数据工程</td><td class="px-3 py-2.5">数据标注工程师</td><td class="px-3 py-2.5 num">76</td><td class="px-3 py-2.5 num text-[#16815b]">+9%</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 num text-[#2c6288]">SK-DEV-014</td><td class="px-3 py-2.5 font-medium text-[#2c4a60]">微服务架构</td><td class="px-3 py-2.5">后端开发</td><td class="px-3 py-2.5">后端开发工程师</td><td class="px-3 py-2.5 num">81</td><td class="px-3 py-2.5 num text-[#16815b]">+5%</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td></tr>
            </tbody>
          </table>
        </div>
        <p class="mt-2 text-[10px] text-[#8b99a7]">词表版本 2026.10 · 共 326 项 · 查看课程标签映射 → 课程与技能点</p>
      </section>

      <!-- ③ 数据源配置：原型数据源表 + 系统参数维护 + 备份恢复（功能锚点） -->
      <section v-show="activeTab === 'sources'" class="mt-4 space-y-4" data-test="panel-sources">
        <div class="overflow-x-auto rounded-md border border-[#dce5ef] bg-white">
          <table class="w-full min-w-[760px] text-left text-[11px] text-[#455b6f]">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]">
              <tr><th class="px-4 py-2.5 font-medium">数据源</th><th class="px-3 py-2.5 font-medium">类型</th><th class="px-3 py-2.5 font-medium">最近同步</th><th class="px-3 py-2.5 font-medium">健康度</th><th class="px-3 py-2.5 font-medium">状态</th><th class="px-4 py-2.5 text-right font-medium">操作</th></tr>
            </thead>
            <tbody class="divide-y divide-[#edf2f6]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#2c4a60]">智联招聘开放接口</td><td class="px-3 py-2.5">招聘 API</td><td class="px-3 py-2.5 num text-[#75899a]">2026-11-12 06:00</td><td class="px-3 py-2.5 num text-[#16815b]">99.8%</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">正常</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="text-[10px] text-[#236a9b] hover:underline" @click="showToast('已发起同步：智联招聘开放接口')">立即同步</button></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#2c4a60]">BOSS 直聘</td><td class="px-3 py-2.5">招聘 API</td><td class="px-3 py-2.5 num text-[#75899a]">2026-11-12 05:30</td><td class="px-3 py-2.5 num text-[#16815b]">99.2%</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">正常</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="text-[10px] text-[#236a9b] hover:underline" @click="showToast('已发起同步：BOSS 直聘')">立即同步</button></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5 font-medium text-[#2c4a60]">浙江省软件行业协会</td><td class="px-3 py-2.5">行业公报</td><td class="px-3 py-2.5 num text-[#75899a]">2026-11-08 10:12</td><td class="px-3 py-2.5 num text-[#a04452]">凭证过期</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#f3c9c9] bg-[#fef2f2] px-1.5 py-0.5 text-[10px] text-[#a04452]">异常</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="text-[10px] text-[#a04452] hover:underline" @click="showToast('请更新数据源凭证')">更新凭证</button></td></tr>
            </tbody>
          </table>
        </div>

        <!-- Implements: [REQ-03] 系统参数维护（参数值、版本防并发） -->
        <section class="rounded-md border border-[#dce5ef] bg-white p-4" data-test="configs-section">
          <h2 class="text-[14px] font-semibold text-[#17344f]">系统参数维护</h2>
          <p class="mt-1 text-[11px] text-[#6a7d90]" data-test="config-school-city-hint">
            学校所在城市（参数键 school-city）：全校统一设置，驱动区域对比「本地」标记；区域城市清单参数键 region-cities
          </p>
          <div class="mt-2 flex flex-wrap items-end gap-3">
            <label class="flex flex-col gap-1 text-[11px] text-[#6a7d90]">参数键<input v-model="configKey" class="h-8 rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none" data-test="config-key" /></label>
            <button type="button" class="h-8 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]" data-test="config-query-button" @click="onQueryConfig">查询参数</button>
          </div>
          <p v-if="currentConfig !== null" class="mt-2 rounded border border-[#cfe1f3] bg-[#f4f9ff] px-3 py-2 text-[11px] text-[#1d67a7]" data-test="config-view">
            参数值：{{ configDisplayValue }} / 版本：{{ currentConfig.version }} / {{ currentConfig.configured ? '已配置' : '未配置' }}
          </p>
          <div class="mt-2 flex flex-wrap items-end gap-3">
            <label class="flex flex-col gap-1 text-[11px] text-[#6a7d90]">参数值<input v-model="configValue" class="h-8 rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none" data-test="config-value" /></label>
            <button type="button" class="h-8 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" data-test="config-save-button" @click="onSaveConfig">保存参数</button>
          </div>
          <p v-if="configError !== ''" class="mt-2 rounded border border-[#f3c9c9] bg-[#fef2f2] px-3 py-2 text-[11px] text-[#a04452]" role="alert" data-test="config-error">{{ configError }}</p>
        </section>

        <!-- Implements: [REQ-03] 备份恢复（plan.md#2.6：逐服务显式，任一失败整体失败） -->
        <section class="rounded-md border border-[#dce5ef] bg-white p-4" data-test="backup-section">
          <h2 class="text-[14px] font-semibold text-[#17344f]">任务调度与备份恢复</h2>
          <p class="mt-1 text-[11px] text-[#6a7d90]">每日备份，RPO 不超过 24 小时、RTO 不超过 8 小时（spec.md#REQ-03）</p>
          <h3 class="mt-2 text-[12px] font-semibold text-[#17344f]">备份汇总</h3>
          <p v-if="backupSummaryError !== ''" class="mt-1 rounded border border-[#f3c9c9] bg-[#fef2f2] px-3 py-2 text-[11px] text-[#a04452]" role="alert" data-test="backup-summary-error">{{ backupSummaryError }}</p>
          <ul class="mt-1 divide-y divide-[#edf2f6] rounded border border-[#e5edf4]">
            <li v-for="item in backupResults" :key="item.service" class="flex items-center justify-between px-3 py-2 text-[11px] text-[#455b6f]" data-test="backup-service-row">
              <span>{{ item.service }}</span><span class="num">{{ item.status }}</span><span class="text-[#8a99a7]">{{ item.message ?? '—' }}</span>
            </li>
          </ul>
          <div class="mt-3 flex flex-wrap items-end gap-3">
            <button type="button" class="h-8 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" data-test="run-backup-button" @click="onBackupIntent">手工触发备份</button>
            <label class="flex flex-col gap-1 text-[11px] text-[#6a7d90]">备份号<input v-model="restoreBackupId" class="h-8 rounded border border-[#d7e2ec] bg-white px-2.5 text-[11px] text-[#344d62] outline-none" data-test="restore-backup-id" /></label>
            <button type="button" class="h-8 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]" data-test="restore-button" @click="onRestoreIntent">按备份号恢复</button>
          </div>
          <template v-if="confirmingAction === 'BACKUP'">
            <p class="mt-2 rounded border border-[#e6cf7a] bg-[#fffbeb] px-3 py-2 text-[11px] text-[#8a6d1f]" role="alert" data-test="backup-confirm-text">确认执行备份？备份结果将逐服务显式展示。</p>
            <div class="mt-2 flex gap-2">
              <button type="button" class="h-8 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" data-test="confirm-backup-button" @click="onConfirmBackup">确认备份</button>
              <button type="button" class="h-8 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]" data-test="cancel-action-button" @click="onActionCancel">取消</button>
            </div>
          </template>
          <template v-else-if="confirmingAction === 'RESTORE'">
            <p class="mt-2 rounded border border-[#e6cf7a] bg-[#fffbeb] px-3 py-2 text-[11px] text-[#8a6d1f]" role="alert" data-test="restore-confirm-text">
              确认按备份号 {{ restoreBackupId }} 恢复？恢复为生效操作，结果逐服务显式展示。
            </p>
            <div class="mt-2 flex gap-2">
              <button type="button" class="h-8 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" data-test="confirm-restore-button" @click="onConfirmRestore">确认恢复</button>
              <button type="button" class="h-8 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]" data-test="cancel-action-button" @click="onActionCancel">取消</button>
            </div>
          </template>
          <p v-if="taskError !== ''" class="mt-2 rounded border border-[#f3c9c9] bg-[#fef2f2] px-3 py-2 text-[11px] text-[#a04452]" role="alert" data-test="task-error">{{ taskError }}</p>
          <template v-if="taskResult !== null">
            <p class="mt-2 rounded border border-[#cfe1f3] bg-[#f4f9ff] px-3 py-2 text-[11px] text-[#1d67a7]" data-test="task-overall-status" aria-live="polite">
              整体状态：{{ taskResult.overallStatus }}（备份号：{{ taskResult.backupId }}）
            </p>
            <ul class="mt-1 divide-y divide-[#edf2f6] rounded border border-[#e5edf4]">
              <li v-for="item in taskResult.results" :key="item.service" class="flex items-center justify-between px-3 py-2 text-[11px] text-[#455b6f]" data-test="task-result-row">
                <span>{{ item.service }}</span><span class="num">{{ item.status }}</span><span class="text-[#8a99a7]">{{ item.message ?? '—' }}</span>
              </li>
            </ul>
          </template>
          <!-- 备份/恢复失败态演示开关（STATE-23 / FLOW-14 失败显式+诊断） -->
          <div class="mt-3 flex flex-wrap gap-3">
            <DemoFailureToggle feature="backup" label="模拟备份失败" />
            <DemoFailureToggle feature="restore" label="模拟恢复失败" />
          </div>
        </section>
      </section>

      <!-- ④ AI 大模型配置：原型模型配置表 + 模型用量（功能锚点，含 model-usage 失败开关） -->
      <section v-show="activeTab === 'models'" class="mt-4 grid grid-cols-1 gap-4 xl:grid-cols-[1fr_320px]" data-test="panel-models">
        <div class="overflow-x-auto rounded-md border border-[#dce5ef] bg-white">
          <div class="flex items-center justify-between border-b border-[#e5edf4] px-4 py-3">
            <h2 class="text-[14px] font-semibold text-[#17344f]">大模型接入配置</h2>
            <div class="flex gap-2">
              <button type="button" class="h-7 rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]" @click="showToast('路由策略：主模型异常时回落至备用模型')">路由策略</button>
              <button type="button" class="h-7 rounded-md bg-[#0d5596] px-3 text-[11px] font-medium text-white hover:bg-[#0a467d]" @click="showToast('新增模型接入：请填写服务商与密钥信息')">新增模型</button>
            </div>
          </div>
          <table class="w-full min-w-[560px] text-left text-[11px] text-[#455b6f]">
            <thead class="bg-[#f7f9fb] text-[10px] text-[#718396]">
              <tr><th class="px-4 py-2.5 font-medium">模型</th><th class="px-3 py-2.5 text-right font-medium">本月调用</th><th class="px-3 py-2.5 font-medium">状态</th><th class="px-4 py-2.5 text-right font-medium">操作</th></tr>
            </thead>
            <tbody class="divide-y divide-[#edf2f6]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#2c4a60]">DeepSeek-V3.2</div><div class="text-[10px] text-[#94a2af]">深度求索 · API 接口</div></td><td class="num px-3 py-2.5 text-right">12,480</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="mr-2 text-[10px] text-[#236a9b] hover:underline" @click="showToast('DeepSeek-V3.2 参数配置已打开')">配置</button><button type="button" class="text-[10px] text-[#a45f35] hover:underline" @click="showToast('模型「DeepSeek-V3.2」已停用，相关任务将回落至备用模型')">停用</button></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#2c4a60]">Qwen2.5-72B</div><div class="text-[10px] text-[#94a2af]">阿里云百炼 · API 接口</div></td><td class="num px-3 py-2.5 text-right">3,260</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="mr-2 text-[10px] text-[#236a9b] hover:underline" @click="showToast('Qwen2.5-72B 参数配置已打开')">配置</button><button type="button" class="text-[10px] text-[#a45f35] hover:underline" @click="showToast('模型「Qwen2.5-72B」已停用')">停用</button></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#2c4a60]">bge-large-zh-v1.5</div><div class="text-[10px] text-[#94a2af]">本地部署 · 向量嵌入</div></td><td class="num px-3 py-2.5 text-right">8,910</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#cfe3d9] bg-[#f2fbf7] px-1.5 py-0.5 text-[10px] text-[#177f59]">启用</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="mr-2 text-[10px] text-[#236a9b] hover:underline" @click="showToast('bge-large-zh-v1.5 参数配置已打开')">配置</button><button type="button" class="text-[10px] text-[#a45f35] hover:underline" @click="showToast('模型「bge-large-zh-v1.5」已停用')">停用</button></td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-4 py-2.5"><div class="font-medium text-[#2c4a60]">GLM-4V-Flash</div><div class="text-[10px] text-[#94a2af]">智谱 AI · 多模态</div></td><td class="num px-3 py-2.5 text-right">410</td><td class="px-3 py-2.5"><span class="rounded-sm border border-[#dae2ea] bg-[#f5f7f9] px-1.5 py-0.5 text-[10px] text-[#748696]">停用</span></td><td class="px-4 py-2.5 text-right"><button type="button" class="mr-2 text-[10px] text-[#236a9b] hover:underline" @click="showToast('GLM-4V-Flash 参数配置已打开')">配置</button><button type="button" class="text-[10px] text-[#1a7d5b] hover:underline" @click="showToast('模型「GLM-4V-Flash」已启用')">启用</button></td></tr>
            </tbody>
          </table>
        </div>

        <!-- Implements: [REQ-31] [AC-51] 模型用量只读展示（实时透传不落库不缓存，仅系统管理员/超级管理员） -->
        <aside>
          <section ref="usageSection" class="rounded-md border border-[#dce5ef] bg-white p-4" data-test="model-usage-section" tabindex="-1">
            <h2 class="text-[14px] font-semibold text-[#17344f]">模型用量</h2>
            <template v-if="canViewUsage">
              <button type="button" class="mt-2 h-8 w-full rounded-md border border-[#cfdbe8] bg-white px-3 text-[11px] font-medium text-[#34516d] hover:bg-[#f7fafc]" data-test="model-usage-refresh-button" @click="onLoadUsage">查询模型用量</button>
              <p v-if="usageLoading" class="mt-2 text-[11px] text-[#677b8f]" data-test="model-usage-loading">加载中</p>
              <p v-if="usageError !== ''" class="mt-2 rounded border border-[#f3c9c9] bg-[#fef2f2] px-3 py-2 text-[11px] text-[#a04452]" role="alert" data-test="model-usage-error">{{ usageError }}</p>
              <ul v-if="usage !== null" class="mt-2 divide-y divide-[#edf2f6] rounded border border-[#e5edf4]" data-test="model-usage-fields" aria-live="polite">
                <li v-for="(label, key) in MODEL_USAGE_LABELS" :key="key" class="flex items-center justify-between px-3 py-2 text-[11px] text-[#455b6f]" data-test="model-usage-field">
                  <span class="text-[#6a7d90]">{{ label }}</span><span class="num font-medium text-[#17344f]">{{ usageValue(usage, key) }}</span>
                </li>
              </ul>
              <!-- 模型用量获取失败态演示开关（STATE-23 / AC-51） -->
              <div class="mt-3">
                <DemoFailureToggle feature="model-usage" label="模拟用量获取失败" />
              </div>
            </template>
            <p v-else class="mt-2 rounded border border-[#e5edf4] bg-[#f7f9fb] px-3 py-2 text-[11px] text-[#677b8f]" data-test="model-usage-denied">模型用量仅系统管理员可见，其他角色不展示入口</p>
          </section>
        </aside>
      </section>
    </template>

    <!-- 非管理员仍渲染模型用量区块（denied），满足 AC-51 入口仅管理员可见的可观测断言 -->
    <template v-if="!isSystemAdmin">
      <section class="mt-4 rounded-md border border-[#dce5ef] bg-white p-4" data-test="model-usage-section" tabindex="-1">
        <h2 class="text-[14px] font-semibold text-[#17344f]">模型用量</h2>
        <p class="mt-2 rounded border border-[#e5edf4] bg-[#f7f9fb] px-3 py-2 text-[11px] text-[#677b8f]" data-test="model-usage-denied">模型用量仅系统管理员可见，其他角色不展示入口</p>
      </section>
    </template>

    <!-- 操作日志弹窗（原型 logModal：仅展示最近 90 天，不可编辑删除） -->
    <div v-if="logModalOpen" class="fixed inset-0 z-50 flex items-center justify-center bg-[#0b2238]/40 p-6" data-test="log-modal">
      <div class="w-full max-w-[760px] overflow-hidden rounded-md border border-[#cbd9e6] bg-white shadow-2xl">
        <div class="flex items-center justify-between border-b border-[#e5edf4] px-5 py-3.5">
          <div><h3 class="text-[14px] font-semibold text-[#17344f]">系统操作日志</h3><p class="mt-0.5 text-[10px] text-[#8a99a7]">记录账号、操作时间与操作内容，仅保留最近 90 天</p></div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#7b8b9a] hover:bg-[#f2f6f9]" data-test="close-log-button" @click="logModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[620px] border-collapse text-left">
            <thead class="bg-[#f7f9fb] text-[9px] text-[#718396]"><tr><th class="px-5 py-2.5 font-medium">操作账号</th><th class="px-3 py-2.5 font-medium">操作时间</th><th class="px-5 py-2.5 font-medium">操作内容</th></tr></thead>
            <tbody class="divide-y divide-[#edf2f6] text-[9.5px] text-[#455b6f]">
              <tr class="hover:bg-[#fafcfe]"><td class="px-5 py-2.5"><div class="font-medium text-[#2c4a60]">周航</div><div class="mt-0.5 text-[8px] text-[#94a2af]">zhou.hang@njuit.edu.cn · 信息中心</div></td><td class="num px-3 py-2.5 text-[9px] text-[#75899a]">2026-11-12 09:20:14</td><td class="px-5 py-2.5"><span class="mr-1.5 rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[8px] text-[#2c6288]">账号</span>新增系统账号「陈明」，分配角色「课程与教研教师」</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-5 py-2.5"><div class="font-medium text-[#2c4a60]">林晓</div><div class="mt-0.5 text-[8px] text-[#94a2af]">lin.xiao@njuit.edu.cn · 计算机与软件学院</div></td><td class="num px-3 py-2.5 text-[9px] text-[#75899a]">2026-11-12 09:18:37</td><td class="px-5 py-2.5"><span class="mr-1.5 rounded-sm bg-[#f1f0fa] px-1.5 py-0.5 text-[8px] text-[#5a5ca5]">权限</span>修改「王立新」数据范围为「人工智能专业群」</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-5 py-2.5"><div class="font-medium text-[#2c4a60]">周航</div><div class="mt-0.5 text-[8px] text-[#94a2af]">zhou.hang@njuit.edu.cn · 信息中心</div></td><td class="num px-3 py-2.5 text-[9px] text-[#75899a]">2026-11-12 08:55:02</td><td class="px-5 py-2.5"><span class="mr-1.5 rounded-sm bg-[#f7f2e9] px-1.5 py-0.5 text-[8px] text-[#8a682f]">数据源</span>更新数据源「智联招聘 API」访问凭证</td></tr>
              <tr class="hover:bg-[#fafcfe]"><td class="px-5 py-2.5"><div class="font-medium text-[#2c4a60]">周航</div><div class="mt-0.5 text-[8px] text-[#94a2af]">zhou.hang@njuit.edu.cn · 信息中心</div></td><td class="num px-3 py-2.5 text-[9px] text-[#75899a]">2026-11-11 15:30:51</td><td class="px-5 py-2.5"><span class="mr-1.5 rounded-sm bg-[#eef5fb] px-1.5 py-0.5 text-[8px] text-[#2c6288]">模型</span>切换主模型为 DeepSeek-V3.2，备用模型 Qwen2.5-72B</td></tr>
            </tbody>
          </table>
        </div>
        <div class="flex items-center justify-between border-t border-[#edf2f7] px-5 py-2.5 text-[8.5px] text-[#93a1af]"><span>按操作时间倒序 · 仅保留最近 90 天</span><span class="flex items-center gap-1"><iconify-icon class="text-[11px]" icon="solar:shield-check-linear"></iconify-icon>日志不可编辑与删除</span></div>
        <div class="flex justify-end border-t border-[#eef3f8] px-5 py-3"><button type="button" class="h-8 rounded border border-[#d3dfe9] px-4 text-[10px] text-[#5e7284] hover:bg-[#f7fafc]" @click="logModalOpen = false">关闭</button></div>
      </div>
    </div>
  </section>
</template>
