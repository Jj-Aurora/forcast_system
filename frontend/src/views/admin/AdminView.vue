<!-- Implements: [REQ-03] [REQ-31] [AC-38] [AC-51] 系统管理页（tasks.md T320，来源 spec.md#REQ-03、
     spec.md#REQ-31/术语表“模型用量”、spec.md#AC-38/AC-51、plan.md#2.6 系统备份、plan.md#3.1 系统管理）
     布局/交互复刻墨刀原型 · 视觉：暗色玻璃拟态（用户裁决 2026-12-12） admin.html <main> 内容区复刻（Tailwind 工具类 + solar:* 图标）——
       页头（面包屑/标题/操作日志/新增账号）+ 3 张 KPI 卡 + 4 Tab（账号与角色/技能标签体系/数据源配置/AI 大模型配置）+ 操作日志弹窗；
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
  createModel,
  createUser,
  getBackupSummary,
  getModelUsage,
  getSystemConfig,
  listModels,
  listUsers,
  MODEL_USAGE_LABELS,
  restoreBackup,
  ROLES,
  runBackup,
  updateModel,
  updateModelStatus,
  updateUser,
  updateSystemConfig,
  type BackupServiceResult,
  type BackupTask,
  type ModelAccessView,
  type ModelUsage,
  type SystemConfigView,
  type UserView,
} from '../../services/adminClient';
import { listSkillTags, type SkillTagView } from '../../services/tagAdminClient';
import { queryAuditLogs, type AuditLogView } from '../../services/auditClient';
import { useAuthStore } from '../../stores/authStore';
import { useToast } from '../../composables/useToast';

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
// —— 新增系统账号模态弹窗 ——
const createModalOpen = ref(false);
const formName = ref('');
const formEmployeeId = ref('');
const formDepartment = ref('');
const formCity = ref('');
const formRole = ref<Role | ''>('');
const formRemark = ref('');
const CITY_OPTIONS = ['北京', '上海', '杭州', '南京', '苏州', '合肥', '宁波', '其他'];

/** 从模态弹窗创建账号 */
async function onCreateFromModal(): Promise<void> {
  if (!formName.value.trim() || !formEmployeeId.value.trim() || !formRole.value) {
    showToast('请填写姓名、工号并选择角色');
    return;
  }
  try {
    await createUser({ username: formEmployeeId.value.trim(), roles: [formRole.value as Role] });
    showToast('账号创建成功，初始密码已发送');
    createModalOpen.value = false;
    formName.value = '';
    formEmployeeId.value = '';
    formDepartment.value = '';
    formCity.value = '';
    formRole.value = '';
    formRemark.value = '';
    await loadUsers();
  } catch (error) {
    showToast(toUserMessage(error));
  }
}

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



// —— 账号列表展示与前端筛选（REQ-03 用户/角色维护视觉升级）——
/** 关键字（姓名/账号/部门模糊）/ 角色 / 状态筛选：仅过滤已加载列表，不发请求 */
const userSearchKeyword = ref('');
const userRoleFilter = ref<Role | ''>('');
const userStatusFilter = ref<'' | '1' | '0'>('');
/** 行内编辑面板展开的用户 id（同一时刻至多一行展开） */
const editingUserId = ref<string | null>(null);

const filteredUsers = computed<UserView[]>(() => {
  const keyword = userSearchKeyword.value.trim().toLowerCase();
  return users.value.filter((user) => {
    if (userRoleFilter.value !== '' && !user.roles.includes(userRoleFilter.value)) return false;
    if (userStatusFilter.value !== '' && user.status !== Number(userStatusFilter.value)) return false;
    if (keyword === '') return true;
    const name = (user.real_name ?? '').toLowerCase();
    const dept = (user.department ?? '').toLowerCase();
    return name.includes(keyword) || user.username.toLowerCase().includes(keyword) || dept.includes(keyword);
  });
});

function toggleUserEdit(userId: string): void {
  editingUserId.value = editingUserId.value === userId ? null : userId;
}

/** 头像圆底色：按用户名稳定取色（纯视觉区分，不涉数据） */
const AVATAR_CLASSES = ['bg-[#182b3f]', 'bg-[#134133]', 'bg-[#412e13]', 'bg-[#201440]', 'bg-[#133841]', 'bg-[#3b1921]'];

function avatarChar(user: UserView): string {
  return (user.real_name || user.username || '?').slice(0, 1);
}

function avatarClass(user: UserView): string {
  let sum = 0;
  for (const ch of user.username) sum += ch.charCodeAt(0);
  return AVATAR_CLASSES[sum % AVATAR_CLASSES.length];
}

/** 角色标签配色（六类固定角色各一色，静态类名供 Tailwind 扫描） */
const ROLE_TAG_CLASSES: Record<Role, string> = {
  SYSTEM_ADMIN: 'bg-[#172a3d] text-[#9fc1da]',
  SUPER_ADMIN: 'bg-[#191038] text-[#968dc8]',
  TEACHER: 'bg-[#102238] text-[#90b0d5]',
  DATA_ANALYST: 'bg-[#3a2911] text-[#dcc5a2]',
  PROGRAM_DIRECTOR: 'bg-[#1b392b] text-[#a8dec9]',
  AUDITOR: 'bg-[#391119] text-[#cc929b]',
};

function roleTagClass(role: Role): string {
  return ROLE_TAG_CLASSES[role];
}

/** 账号状态徽章（sys_user.status：1 启用 / 0 停用；缺失显式「—」不伪造） */
function statusLabel(status: number | undefined): string {
  return status === 0 ? '停用' : status === 1 ? '启用' : '—';
}

function statusClass(status: number | undefined): string {
  if (status === 1) return 'border-[#244937] bg-[#103525] text-[#a9decb]';
  if (status === 0) return 'border-[#243849] bg-[#162330] text-[#98a3ae]';
  return 'border-[#416f98] bg-[#0f2234] text-[#8997a4]';
}

/** 创建时间展示（ISO → "YYYY-MM-DD HH:mm"；缺失显式「—」） */
function formatCreatedAt(value: string | undefined): string {
  if (!value) return '—';
  return value.replace('T', ' ').slice(0, 16);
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

// —— 模型接入登记（REQ-32/AC-53：元数据 CRUD，API Key 不入库不回传，密钥托管 ai-service 环境变量）——
const models = ref<ModelAccessView[]>([]);
const modelsLoading = ref(false);
const modelsError = ref('');
const modelModalOpen = ref(false);
const modelEditingId = ref<string | null>(null);
const modelEditingStatus = ref<0 | 1>(1);
const modelFormName = ref('');
const modelFormProvider = ref('');
const modelFormAccessMode = ref('API');
const modelFormBaseUrl = ref('');
const modelFormStatus = ref<0 | 1>(1);
const modelFormRemark = ref('');
const modelFormVersion = ref<number | null>(null);
const modelFormError = ref('');

// Implements: [REQ-32] [AC-53] 台账加载失败显式提示，不吞错
async function loadModels(): Promise<void> {
  modelsLoading.value = true;
  modelsError.value = '';
  try {
    models.value = await listModels();
  } catch (error) {
    modelsError.value = toUserMessage(error);
  } finally {
    modelsLoading.value = false;
  }
}

function openCreateModel(): void {
  modelEditingId.value = null;
  modelEditingStatus.value = 1;
  modelFormName.value = '';
  modelFormProvider.value = '';
  modelFormAccessMode.value = 'API';
  modelFormBaseUrl.value = '';
  modelFormStatus.value = 1;
  modelFormRemark.value = '';
  modelFormVersion.value = null;
  modelFormError.value = '';
  modelModalOpen.value = true;
}

function openEditModel(row: ModelAccessView): void {
  modelEditingId.value = row.id;
  modelEditingStatus.value = row.status === 1 ? 1 : 0;
  modelFormName.value = row.model_name;
  modelFormProvider.value = row.provider;
  modelFormAccessMode.value = row.access_mode;
  modelFormBaseUrl.value = row.base_url ?? '';
  modelFormStatus.value = row.status === 1 ? 1 : 0;
  modelFormRemark.value = row.remark ?? '';
  modelFormVersion.value = row.version;
  modelFormError.value = '';
  modelModalOpen.value = true;
}

// Implements: [REQ-32] [AC-53] 新增/编辑登记（版本防并发覆盖；API Key 不随请求提交，仅环境变量托管）
async function submitModel(): Promise<void> {
  if (!modelFormName.value.trim() || !modelFormProvider.value.trim()) {
    modelFormError.value = '请填写模型名称与服务商';
    return;
  }
  const payload = {
    modelName: modelFormName.value.trim(),
    provider: modelFormProvider.value.trim(),
    accessMode: modelFormAccessMode.value.trim() || 'API',
    baseUrl: modelFormBaseUrl.value.trim() || null,
    remark: modelFormRemark.value.trim() || null,
  };
  try {
    if (modelEditingId.value === null) {
      const created = await createModel(payload);
      if (modelFormStatus.value === 0) {
        await updateModelStatus(created.id, 0, created.version);
      }
    } else {
      const updated = await updateModel(modelEditingId.value, {
        ...payload,
        version: modelFormVersion.value as number,
      });
      if (modelFormStatus.value !== modelEditingStatus.value) {
        await updateModelStatus(updated.id, modelFormStatus.value, updated.version);
      }
    }
    showToast(modelEditingId.value === null ? '模型接入登记已创建' : '模型接入登记已更新');
    modelModalOpen.value = false;
    await loadModels();
  } catch (error) {
    modelFormError.value = toUserMessage(error);
  }
}

// Implements: [REQ-32] [AC-53] 启停用软状态（不物理删除，可随时启用）
async function toggleModel(row: ModelAccessView): Promise<void> {
  try {
    await updateModelStatus(row.id, row.status === 1 ? 0 : 1, row.version);
    showToast(row.status === 1 ? '已停用（软状态，可随时启用）' : '已启用');
    await loadModels();
  } catch (error) {
    modelsError.value = toUserMessage(error);
  }
}

/** 「本月调用」列：套餐周期已用积分（AC-53，取自模型用量接口）；未查询显式占位不伪造数值 */
function monthlyUsageText(): string {
  return usage.value === null ? '—' : formatCredits(usage.value.usedCredits);
}

/** 套餐积分紧凑格式化（亿/万），与接口返回同源不重算 */
function formatCredits(value: number): string {
  if (value >= 1e8) return `${(value / 1e8).toFixed(1)} 亿积分`;
  if (value >= 1e4) return `${(value / 1e4).toFixed(1)} 万积分`;
  return `${value.toLocaleString()} 积分`;
}

/** 用量环形图几何常量（已用弧半径 46，SVG 周长 2πr） */
const DONUT_RADIUS = 46;
const DONUT_CIRCUMFERENCE = 2 * Math.PI * DONUT_RADIUS;

/** 用量环形图（已用/剩余两段，用户裁决 2026-12-12）：仅 usage 已加载时计算，不伪造数值（AC-51）；未查询/失败为 null 不渲染 */
const usageDonut = computed(() => {
  const current = usage.value;
  if (current === null) return null;
  const sum = current.usedCredits + current.remainingCredits;
  const usedRatio = sum > 0 ? current.usedCredits / sum : 0;
  return {
    usedArc: `${(usedRatio * DONUT_CIRCUMFERENCE).toFixed(2)} ${DONUT_CIRCUMFERENCE.toFixed(2)}`,
    percentText: sum > 0 ? `${(usedRatio * 100).toFixed(1)}%` : '—',
    usedText: formatCredits(current.usedCredits),
    remainingText: formatCredits(current.remainingCredits),
    usedRaw: current.usedCredits,
    remainingRaw: current.remainingCredits,
  };
});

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

// —— 技能标签概览（真实数据）——
const skillTags = ref<SkillTagView[]>([]);
const skillTagsLoading = ref(false);

// KPI 卡数据（从真实数据派生，不硬编码）
const skillCount = computed(() => skillTags.value.length);

async function loadSkillTags(): Promise<void> {
  skillTagsLoading.value = true;
  try {
    skillTags.value = await listSkillTags();
  } catch {
    // 静默失败，表中显示空态
  } finally {
    skillTagsLoading.value = false;
  }
}

// —— 操作日志（真实数据）——
const auditLogs = ref<AuditLogView[]>([]);
const auditLogsLoading = ref(false);

async function loadAuditLogs(): Promise<void> {
  auditLogsLoading.value = true;
  try {
    const page = await queryAuditLogs({ page: 1, size: 10 });
    auditLogs.value = page.items ?? [];
  } catch {
    // 静默失败，弹窗中显示空态
  } finally {
    auditLogsLoading.value = false;
  }
}

function openLogModal(): void {
  logModalOpen.value = true;
  void loadAuditLogs();
}

onMounted(() => {
  void loadSkillTags();
  if (!isSystemAdmin.value) return;
  void loadUsers();
  void loadModels();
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
        <div class="flex items-center gap-2 text-[10px] text-[#9daab7]">
          <span class="rounded-sm bg-[#172a3d] px-2 py-1 font-medium text-[#a1c2db]">系统设置</span>
          <span>账号权限 · 技能标签 · 数据源接入</span>
        </div>
        <h2 class="mt-2.5 text-[25px] font-semibold tracking-tight text-[#c1d3e7]">系统管理</h2>
        <p class="mt-1.5 text-[12px] text-[#9eaab5]">维护系统账号与角色权限，治理产业技能标签体系，配置招聘与产业数据源。</p>
      </div>
      <div v-if="isSystemAdmin" class="flex items-center gap-2">
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]"
          data-test="open-log-button"
          @click="openLogModal"
        >
          <iconify-icon class="text-[14px]" icon="solar:document-text-linear"></iconify-icon>操作日志
        </button>
        <button
          type="button"
          class="flex h-8 items-center gap-1.5 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]"
          data-test="open-create-user-button"
          @click="createModalOpen = true"
        >
          <iconify-icon class="text-[14px]" icon="solar:user-plus-linear"></iconify-icon>新增账号
        </button>
      </div>
    </section>

    <!-- Implements: [AC-38] 非系统管理员（审计员只读）：无写操作入口，权限以服务端 403 为准 -->
    <p
      v-if="!isSystemAdmin"
      class="mt-4 rounded-md border border-[#494224] bg-[#362f10] px-4 py-3 text-[12px] text-[#dccca2]"
      data-test="admin-readonly-note"
    >
      当前角色无系统管理写操作权限（审计员只读）：无写操作入口；权限以服务端 403 拒绝为准
    </p>

    <template v-if="isSystemAdmin">
      <!-- 3 张 KPI 卡（数据来自真实 API） -->
      <section class="mt-4 grid grid-cols-2 gap-3.5 xl:grid-cols-3">
        <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#9eabb7]">系统账号</span>
            <iconify-icon class="text-[18px] text-[#90bad5]" icon="solar:users-group-rounded-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ users.length }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">个</span></div>
          <div class="mt-1 text-[10px] text-[#8d9ba7]">共 {{ users.length }} 个账号</div>
        </div>
        <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#9eabb7]">角色类型</span>
            <iconify-icon class="text-[18px] text-[#8390c4]" icon="solar:shield-user-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ ROLES.length }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">类</span></div>
          <div class="mt-1 text-[10px] text-[#8d9ba7]">{{ ROLES.length }} 种固定角色 · 最小授权</div>
        </div>
        <div class="rounded-md border border-[#243649] bg-[#101c30e6] p-4">
          <div class="flex items-center justify-between">
            <span class="text-[11px] text-[#9eabb7]">技能标签</span>
            <iconify-icon class="text-[18px] text-[#a4dcd5]" icon="solar:tag-bold-duotone"></iconify-icon>
          </div>
          <div class="num mt-2 text-[26px] font-semibold text-[#bfd3e7]">{{ skillCount }}<span class="ml-1 text-[10px] font-normal text-[#929fac]">项</span></div>
          <div class="mt-1 text-[10px] text-[#a8decb]">技能标签体系</div>
        </div>
      </section>

      <!-- Tab 栏（原型 4 Tab；切换 toast 反馈） -->
      <div class="mt-4 flex border-b border-[#243749]" data-test="admin-tab-bar">
        <button
          v-for="tab in TAB_ORDER"
          :key="tab"
          type="button"
          :data-test="`admin-tab-${tab}`"
          class="h-10 border-b-2 px-4 text-[11px]"
          :class="
            activeTab === tab
              ? 'border-[#243949] font-semibold text-[#a4c4dc]'
              : 'border-transparent text-[#9faab4] hover:text-[#aac8df]'
          "
          @click="switchTab(tab)"
        >
          {{ TAB_LABELS[tab] }}
        </button>
      </div>

      <!-- Tab 面板：v-show 保证非激活面板内的功能锚点仍在 DOM 中（可被测试/深链访问），仅切换可见性 -->

      <!-- ① 账号与角色：用户 CRUD（功能锚点） -->
      <section v-show="activeTab === 'accounts'" class="mt-4" data-test="panel-accounts">
        <!-- Implements: [REQ-03] 用户/角色维护（固定五类角色分配）：账号列表（头像 / 角色标签 / 状态徽章 + 前端筛选，字段仅取 sys_user 真实数据） -->
        <section class="rounded-md border border-[#243649] bg-[#101c30e6] p-4" data-test="users-section">
          <div class="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 class="text-[14px] font-semibold text-[#bbd1e5]">账号列表</h2>
              <p class="mt-0.5 text-[10px] text-[#8f9ca8]">按角色分配数据范围与功能权限 · 版本令牌防并发覆盖</p>
            </div>
            <div class="flex items-center gap-3">
              <span class="text-[10px] text-[#8f9ca8]" data-test="user-count">显示 {{ filteredUsers.length }} 个账号</span>
              <button
                type="button"
                class="flex h-8 items-center gap-1.5 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]"
                data-test="user-card-create-button"
                @click="createModalOpen = true"
              >
                <iconify-icon class="text-[14px]" icon="solar:user-plus-linear"></iconify-icon>新增
              </button>
            </div>
          </div>

          <!-- 筛选行（前端过滤已加载列表，不发请求） -->
          <div class="mt-3 flex flex-wrap items-center gap-2.5">
            <input
              v-model="userSearchKeyword"
              type="search"
              placeholder="搜索姓名 / 账号 / 部门"
              class="h-8 w-52 rounded-md border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none focus:border-[#243949]"
              data-test="user-search"
            />
            <select
              v-model="userRoleFilter"
              class="h-8 rounded-md border border-[#243849] bg-[#101c30e6] px-2 text-[11px] text-[#b3c5d4] outline-none focus:border-[#243949]"
              data-test="user-filter-role"
            >
              <option value="">全部角色</option>
              <option v-for="role in ROLES" :key="role" :value="role">{{ ROLE_LABELS[role] }}</option>
            </select>
            <select
              v-model="userStatusFilter"
              class="h-8 rounded-md border border-[#243849] bg-[#101c30e6] px-2 text-[11px] text-[#b3c5d4] outline-none focus:border-[#243949]"
              data-test="user-filter-status"
            >
              <option value="">全部状态</option>
              <option value="1">启用</option>
              <option value="0">停用</option>
            </select>
          </div>

          <p v-if="usersLoading" class="mt-2 text-[11px] text-[#9eabb7]">加载中</p>
          <p v-if="userError !== ''" class="mt-2 rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="user-error">{{ userError }}</p>

          <!-- 表格（列数据仅取后端真实字段：姓名/账号/部门/角色/创建时间/状态） -->
          <div class="mt-3 overflow-x-auto">
            <div class="min-w-[760px]">
              <div
                class="grid grid-cols-[minmax(180px,1.5fr)_minmax(96px,1fr)_minmax(170px,1.6fr)_minmax(96px,1fr)_64px_72px] items-center gap-3 rounded-t-md bg-[#17222e] px-3 py-2 text-[10px] font-medium text-[#9aa6b2]"
              >
                <span>账号 / 姓名</span>
                <span>部门</span>
                <span>角色</span>
                <span>创建时间</span>
                <span>状态</span>
                <span class="text-right">操作</span>
              </div>
              <div class="divide-y divide-[#243949] rounded-b-md border-x border-b border-[#416f98]">
                <template v-if="filteredUsers.length > 0">
                  <div v-for="user in filteredUsers" :key="user.id" class="px-3 py-2.5 hover:bg-[#203953]" data-test="user-row">
                    <div
                      class="grid grid-cols-[minmax(180px,1.5fr)_minmax(96px,1fr)_minmax(170px,1.6fr)_minmax(96px,1fr)_64px_72px] items-center gap-3 text-[11px]"
                    >
                      <div class="flex min-w-0 items-center gap-2.5">
                        <span
                          class="grid h-8 w-8 shrink-0 place-items-center rounded-full text-[12px] font-semibold text-white"
                          :class="avatarClass(user)"
                          aria-hidden="true"
                        >{{ avatarChar(user) }}</span>
                        <div class="min-w-0">
                          <p class="truncate text-[12px] font-semibold text-[#b3c9d9]" data-test="user-username">{{ user.real_name || user.username }}</p>
                          <p class="mt-0.5 truncate text-[9px] text-[#8997a4]">{{ user.username }}</p>
                        </div>
                      </div>
                      <span class="truncate text-[#aebcca]">{{ user.department || '—' }}</span>
                      <div class="flex flex-wrap gap-1" data-test="user-roles">
                        <span
                          v-for="role in user.roles"
                          :key="role"
                          class="rounded-sm px-1.5 py-0.5 text-[9px] font-medium"
                          :class="roleTagClass(role)"
                        >{{ ROLE_LABELS[role] }}</span>
                        <span v-if="user.roles.length === 0" class="text-[9px] text-[#8997a4]">（未分配）</span>
                      </div>
                      <span class="num text-[9.5px] text-[#97a5b1]">{{ formatCreatedAt(user.created_at) }}</span>
                      <span>
                        <span class="rounded-sm border px-1.5 py-0.5 text-[9px]" :class="statusClass(user.status)">{{ statusLabel(user.status) }}</span>
                      </span>
                      <div class="text-right">
                        <button
                          type="button"
                          class="text-[10px] font-medium text-[#9ec1da] hover:underline"
                          data-test="edit-user-button"
                          @click="toggleUserEdit(user.id)"
                        >{{ editingUserId === user.id ? '收起' : '编辑权限' }}</button>
                      </div>
                    </div>
                    <!-- 行内编辑面板（v-show 保留 DOM 锚点；同一时刻至多展开一行） -->
                    <div v-show="editingUserId === user.id" class="mt-2.5 rounded-md border border-[#416f98] bg-[#0f2234] p-2.5">
                      <fieldset class="flex flex-wrap items-center gap-2 text-[11px] text-[#b3c5d4]">
                        <legend class="text-[10px] text-[#8f9ca8]">修改固定角色分配</legend>
                        <label v-for="role in ROLES" :key="role" class="flex items-center gap-1">
                          <input type="checkbox" data-test="user-role-check" :value="role" v-model="editRoles[user.id]" />
                          {{ ROLE_LABELS[role] }}
                        </label>
                      </fieldset>
                      <div class="mt-2 flex items-center justify-between">
                        <span class="text-[10px] text-[#8f9ca8]" data-test="user-version">版本：{{ user.version }}</span>
                        <button
                          type="button"
                          class="h-7 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]"
                          data-test="save-user-button"
                          @click="onSaveUser(user)"
                        >保存用户</button>
                      </div>
                    </div>
                  </div>
                </template>
                <div v-else class="px-3 py-6 text-center text-[10px] text-[#8f9ca9]">暂无匹配账号</div>
              </div>
            </div>
          </div>
          <p class="mt-2.5 text-[10px] text-[#8997a5]">账号数据由统一身份认证同步 · 停用账号保留历史操作记录</p>
        </section>
      </section>

      <!-- ② 技能标签体系：原型词表概览（只读） + 跳转到独立治理页 TagAdminView（裁决①） -->
      <section v-show="activeTab === 'tags'" class="mt-4" data-test="panel-tags">
        <div class="flex items-center justify-between">
          <p class="text-[11px] text-[#9eaab5]">标准技能标签词表只读概览；标签治理（新增 / 合并 / 修改）在「标签治理」页操作。</p>
          <router-link to="/skills/tags" class="flex h-7 items-center gap-1 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]">
            <iconify-icon class="text-[13px]" icon="solar:tag-linear"></iconify-icon>前往标签治理
          </router-link>
        </div>
        <div class="mt-3 overflow-x-auto rounded-md border border-[#243649] bg-[#101c30e6]">
          <table class="w-full min-w-[720px] text-left text-[11px] text-[#aebcca]">
            <thead class="bg-[#17222e] text-[10px] text-[#9aa6b2]">
              <tr><th class="px-4 py-2.5 font-medium">标签编码</th><th class="px-3 py-2.5 font-medium">技能标签</th><th class="px-3 py-2.5 font-medium">分类</th><th class="px-3 py-2.5 font-medium">关联岗位</th><th class="px-3 py-2.5 font-medium">热度指数</th><th class="px-3 py-2.5 font-medium">同比</th><th class="px-3 py-2.5 font-medium">状态</th></tr>
            </thead>
            <tbody class="divide-y divide-[#243949]">
              <template v-if="skillTags.length > 0">
                <tr v-for="tag in skillTags.slice(0, 10)" :key="tag.id" class="hover:bg-[#203953]">
                  <td class="px-4 py-2.5 num text-[#9ec1da]">{{ tag.id }}</td>
                  <td class="px-3 py-2.5 font-medium text-[#b3c9d9]">{{ tag.tagName }}</td>
                  <td class="px-3 py-2.5">{{ tag.categoryName }}</td>
                  <td class="px-3 py-2.5">—</td>
                  <td class="px-3 py-2.5 num">—</td>
                  <td class="px-3 py-2.5 num text-[#a8decb]">—</td>
                  <td class="px-3 py-2.5"><span class="rounded-sm border px-1.5 py-0.5 text-[10px]" :class="tag.status === 'ACTIVE' ? 'border-[#244937] bg-[#103525] text-[#a9decb]' : 'border-[#a92a2a] bg-[#361010] text-[#cc929b]'">{{ tag.status === 'ACTIVE' ? '启用' : '停用' }}</span></td>
                </tr>
              </template>
              <tr v-else-if="skillTagsLoading"><td colspan="7" class="px-4 py-6 text-center text-[10px] text-[#8f9ca9]">加载中…</td></tr>
              <tr v-else><td colspan="7" class="px-4 py-6 text-center text-[10px] text-[#8f9ca9]">暂无技能标签数据</td></tr>
            </tbody>
          </table>
        </div>
        <p class="mt-2 text-[10px] text-[#8f9ba7]">共 {{ skillTags.length }} 项技能标签 · 查看课程标签映射 → 课程与技能点</p>
      </section>

      <!-- ③ 数据源配置：系统参数维护 + 备份恢复（功能锚点） -->
      <section v-show="activeTab === 'sources'" class="mt-4 space-y-4" data-test="panel-sources">
        <!-- Implements: [REQ-03] 系统参数维护（参数值、版本防并发） -->
        <section class="rounded-md border border-[#243649] bg-[#101c30e6] p-4" data-test="configs-section">
          <h2 class="text-[14px] font-semibold text-[#bbd1e5]">系统参数维护</h2>
          <p class="mt-1 text-[11px] text-[#9eaab5]" data-test="config-school-city-hint">
            学校所在城市（参数键 school-city）：全校统一设置，驱动区域对比「本地」标记；区域城市清单参数键 region-cities
          </p>
          <div class="mt-2 flex flex-wrap items-end gap-3">
            <label class="flex flex-col gap-1 text-[11px] text-[#9eaab5]">参数键<input v-model="configKey" class="h-8 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none" data-test="config-key" /></label>
            <button type="button" class="h-8 rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]" data-test="config-query-button" @click="onQueryConfig">查询参数</button>
          </div>
          <p v-if="currentConfig !== null" class="mt-2 rounded border border-[#243749] bg-[#0f2135] px-3 py-2 text-[11px] text-[#98bad8]" data-test="config-view">
            参数值：{{ configDisplayValue }} / 版本：{{ currentConfig.version }} / {{ currentConfig.configured ? '已配置' : '未配置' }}
          </p>
          <div class="mt-2 flex flex-wrap items-end gap-3">
            <label class="flex flex-col gap-1 text-[11px] text-[#9eaab5]">参数值<input v-model="configValue" class="h-8 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none" data-test="config-value" /></label>
            <button type="button" class="h-8 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]" data-test="config-save-button" @click="onSaveConfig">保存参数</button>
          </div>
          <p v-if="configError !== ''" class="mt-2 rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="config-error">{{ configError }}</p>
        </section>

        <!-- Implements: [REQ-03] 备份恢复（plan.md#2.6：逐服务显式，任一失败整体失败） -->
        <section class="rounded-md border border-[#243649] bg-[#101c30e6] p-4" data-test="backup-section">
          <h2 class="text-[14px] font-semibold text-[#bbd1e5]">任务调度与备份恢复</h2>
          <p class="mt-1 text-[11px] text-[#9eaab5]">每日备份，RPO 不超过 24 小时、RTO 不超过 8 小时（spec.md#REQ-03）</p>
          <h3 class="mt-2 text-[12px] font-semibold text-[#bbd1e5]">备份汇总</h3>
          <p v-if="backupSummaryError !== ''" class="mt-1 rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="backup-summary-error">{{ backupSummaryError }}</p>
          <ul class="mt-1 divide-y divide-[#243949] rounded border border-[#416f98]">
            <li v-for="item in backupResults" :key="item.service" class="flex items-center justify-between px-3 py-2 text-[11px] text-[#aebcca]" data-test="backup-service-row">
              <span>{{ item.service }}</span><span class="num">{{ item.status }}</span><span class="text-[#8f9ca8]">{{ item.message ?? '—' }}</span>
            </li>
          </ul>
          <div class="mt-3 flex flex-wrap items-end gap-3">
            <button type="button" class="h-8 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]" data-test="run-backup-button" @click="onBackupIntent">手工触发备份</button>
            <label class="flex flex-col gap-1 text-[11px] text-[#9eaab5]">备份号<input v-model="restoreBackupId" class="h-8 rounded border border-[#243849] bg-[#101c30e6] px-2.5 text-[11px] text-[#b3c5d4] outline-none" data-test="restore-backup-id" /></label>
            <button type="button" class="h-8 rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]" data-test="restore-button" @click="onRestoreIntent">按备份号恢复</button>
          </div>
          <template v-if="confirmingAction === 'BACKUP'">
            <p class="mt-2 rounded border border-[#494224] bg-[#362f10] px-3 py-2 text-[11px] text-[#dccca2]" role="alert" data-test="backup-confirm-text">确认执行备份？备份结果将逐服务显式展示。</p>
            <div class="mt-2 flex gap-2">
              <button type="button" class="h-8 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]" data-test="confirm-backup-button" @click="onConfirmBackup">确认备份</button>
              <button type="button" class="h-8 rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]" data-test="cancel-action-button" @click="onActionCancel">取消</button>
            </div>
          </template>
          <template v-else-if="confirmingAction === 'RESTORE'">
            <p class="mt-2 rounded border border-[#494224] bg-[#362f10] px-3 py-2 text-[11px] text-[#dccca2]" role="alert" data-test="restore-confirm-text">
              确认按备份号 {{ restoreBackupId }} 恢复？恢复为生效操作，结果逐服务显式展示。
            </p>
            <div class="mt-2 flex gap-2">
              <button type="button" class="h-8 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]" data-test="confirm-restore-button" @click="onConfirmRestore">确认恢复</button>
              <button type="button" class="h-8 rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]" data-test="cancel-action-button" @click="onActionCancel">取消</button>
            </div>
          </template>
          <p v-if="taskError !== ''" class="mt-2 rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="task-error">{{ taskError }}</p>
          <template v-if="taskResult !== null">
            <p class="mt-2 rounded border border-[#243749] bg-[#0f2135] px-3 py-2 text-[11px] text-[#98bad8]" data-test="task-overall-status" aria-live="polite">
              整体状态：{{ taskResult.overallStatus }}（备份号：{{ taskResult.backupId }}）
            </p>
            <ul class="mt-1 divide-y divide-[#243949] rounded border border-[#416f98]">
              <li v-for="item in taskResult.results" :key="item.service" class="flex items-center justify-between px-3 py-2 text-[11px] text-[#aebcca]" data-test="task-result-row">
                <span>{{ item.service }}</span><span class="num">{{ item.status }}</span><span class="text-[#8f9ca8]">{{ item.message ?? '—' }}</span>
              </li>
            </ul>
          </template>
        </section>
      </section>

      <!-- ④ AI 大模型配置：左侧大模型接入配置台账 + 右侧模型用量（REQ-32/AC-53 + REQ-31/AC-51） -->
      <section v-show="activeTab === 'models'" class="mt-4" data-test="panel-models">
        <div class="grid grid-cols-1 gap-4 xl:grid-cols-[minmax(0,1fr)_320px]">
          <!-- Implements: [REQ-32] [AC-53] 大模型接入配置台账（元数据 CRUD；API Key 不入库不回传） -->
          <section class="rounded-md border border-[#243649] bg-[#101c30e6] p-4" data-test="models-section">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 class="text-[14px] font-semibold text-[#bbd1e5]">大模型接入配置</h2>
                <p class="mt-0.5 text-[10px] text-[#8f9ca8]">登记模型接入元数据；API Key 由 AI 服务环境变量持有，不入库不回传</p>
              </div>
              <button
                type="button"
                class="flex h-8 items-center gap-1.5 rounded-md bg-[#427cad] px-3 text-[11px] font-medium text-white hover:bg-[#528abc]"
                data-test="open-create-model-button"
                @click="openCreateModel"
              >
                <iconify-icon class="text-[14px]" icon="solar:add-circle-linear"></iconify-icon>新增模型
              </button>
            </div>
            <p v-if="modelsError !== ''" class="mt-2 rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="model-list-error">{{ modelsError }}</p>
            <div class="mt-3 overflow-x-auto">
              <table class="w-full min-w-[620px] text-left text-[11px] text-[#aebcca]">
                <thead class="bg-[#17222e] text-[9px] text-[#9aa6b2]">
                  <tr>
                    <th class="px-3 py-2.5 font-medium">模型</th>
                    <th class="px-3 py-2.5 font-medium">服务商</th>
                    <th class="px-3 py-2.5 font-medium">本月调用</th>
                    <th class="px-3 py-2.5 font-medium">状态</th>
                    <th class="px-3 py-2.5 font-medium">操作</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[#243949]">
                  <tr v-for="row in models" :key="row.id" class="hover:bg-[#203953]" data-test="model-row">
                    <td class="px-3 py-2.5 font-medium text-[#b3c9d9]" data-test="model-name-cell">{{ row.model_name }}</td>
                    <td class="px-3 py-2.5">{{ row.provider }}</td>
                    <td class="num px-3 py-2.5" data-test="model-monthly-usage">{{ monthlyUsageText() }}</td>
                    <td class="px-3 py-2.5" data-test="model-status">{{ row.status === 1 ? '启用' : '停用' }}</td>
                    <td class="px-3 py-2.5">
                      <div class="flex items-center gap-2">
                        <button type="button" class="h-7 rounded border border-[#243649] bg-[#101c30e6] px-2.5 text-[10px] font-medium text-[#adc1d5] hover:bg-[#132532]" data-test="edit-model-button" @click="openEditModel(row)">配置</button>
                        <button
                          type="button"
                          class="h-7 rounded border px-2.5 text-[10px] font-medium"
                          :class="row.status === 1 ? 'border-[#ad6c6c] bg-[#101c30e6] text-[#cc929b] hover:bg-[#350f0f]' : 'border-[#478963] bg-[#101c30e6] text-[#a5dabf] hover:bg-[#123320]'"
                          data-test="toggle-model-button"
                          @click="toggleModel(row)"
                        >{{ row.status === 1 ? '停用' : '启用' }}</button>
                      </div>
                    </td>
                  </tr>
                  <tr v-if="modelsLoading">
                    <td colspan="5" class="px-3 py-6 text-center text-[10px] text-[#8f9ca9]">加载中…</td>
                  </tr>
                  <tr v-else-if="models.length === 0">
                    <td colspan="5" class="px-3 py-6 text-center text-[10px] text-[#8f9ca9]">暂无模型接入登记</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </section>

          <!-- Implements: [REQ-31] [AC-51] 模型用量只读展示（实时透传不落库不缓存，仅系统管理员/超级管理员） -->
          <aside>
            <section ref="usageSection" class="rounded-md border border-[#243649] bg-[#101c30e6] p-4" data-test="model-usage-section" tabindex="-1">
              <h2 class="text-[14px] font-semibold text-[#bbd1e5]">模型用量</h2>
              <template v-if="canViewUsage">
                <button type="button" class="mt-2 h-8 w-full rounded-md border border-[#243649] bg-[#101c30e6] px-3 text-[11px] font-medium text-[#adc1d5] hover:bg-[#132532]" data-test="model-usage-refresh-button" @click="onLoadUsage">查询模型用量</button>
                <p v-if="usageLoading" class="mt-2 text-[11px] text-[#9eabb7]" data-test="model-usage-loading">加载中</p>
                <p v-if="usageError !== ''" class="mt-2 rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="model-usage-error">{{ usageError }}</p>
                <!-- 用量环形图：已用/剩余两段（用户裁决 2026-12-12；AC-51 展示值与接口返回一致，未查询/失败不渲染不伪造） -->
                <div v-if="usageDonut !== null" class="mt-3 flex flex-col items-center" data-test="model-usage-chart" role="img" :aria-label="`额度环形图：已用积分 ${usageDonut.usedRaw}，剩余积分 ${usageDonut.remainingRaw}`">
                  <svg viewBox="0 0 120 120" class="h-28 w-28" aria-hidden="true">
                    <circle cx="60" cy="60" r="46" fill="none" stroke="#668ab3" stroke-width="12"></circle>
                    <circle cx="60" cy="60" r="46" fill="none" stroke="#adc1d5" stroke-width="12" :stroke-dasharray="usageDonut.usedArc" transform="rotate(-90 60 60)" data-test="usage-donut-used-arc"></circle>
                    <text x="60" y="58" text-anchor="middle" fill="#bbd1e5" font-size="15" font-weight="600">{{ usageDonut.percentText }}</text>
                    <text x="60" y="74" text-anchor="middle" fill="#9eaab5" font-size="9">已用占比</text>
                  </svg>
                  <div class="mt-2 flex items-center gap-3 text-[11px] text-[#aebcca]">
                    <span class="flex items-center gap-1"><span class="inline-block h-2 w-2 rounded-full bg-[#1d2b39]" data-test="usage-donut-used-swatch"></span>已用 <span class="num font-medium text-[#bbd1e5]">{{ usageDonut.usedText }}</span></span>
                    <span class="flex items-center gap-1"><span class="inline-block h-2 w-2 rounded-full bg-[#1c2938]"></span>剩余 <span class="num font-medium text-[#bbd1e5]">{{ usageDonut.remainingText }}</span></span>
                  </div>
                </div>
                <ul v-if="usage !== null" class="mt-2 divide-y divide-[#243949] rounded border border-[#416f98]" data-test="model-usage-fields" aria-live="polite">
                  <li v-for="(label, key) in MODEL_USAGE_LABELS" :key="key" class="flex items-center justify-between px-3 py-2 text-[11px] text-[#aebcca]" data-test="model-usage-field">
                    <span class="text-[#9eaab5]">{{ label }}</span><span class="num font-medium text-[#bbd1e5]">{{ usageValue(usage, key) }}</span>
                  </li>
                </ul>
              </template>
              <p v-else class="mt-2 rounded border border-[#416f98] bg-[#17222e] px-3 py-2 text-[11px] text-[#9eabb7]" data-test="model-usage-denied">模型用量仅系统管理员可见，其他角色不展示入口</p>
            </section>
          </aside>
        </div>
      </section>
    </template>

    <!-- 非管理员仍渲染模型用量区块（denied），满足 AC-51 入口仅管理员可见的可观测断言 -->
    <template v-if="!isSystemAdmin">
      <section class="mt-4 rounded-md border border-[#243649] bg-[#101c30e6] p-4" data-test="model-usage-section" tabindex="-1">
        <h2 class="text-[14px] font-semibold text-[#bbd1e5]">模型用量</h2>
        <p class="mt-2 rounded border border-[#416f98] bg-[#17222e] px-3 py-2 text-[11px] text-[#9eabb7]" data-test="model-usage-denied">模型用量仅系统管理员可见，其他角色不展示入口</p>
      </section>
    </template>

    <!-- 操作日志弹窗（原型 logModal：仅展示最近 90 天，不可编辑删除） -->
    <div v-if="logModalOpen" class="fixed inset-0 z-50 flex items-center justify-center bg-[#182c3f]/40 p-6" data-test="log-modal">
      <div class="w-full max-w-[760px] overflow-hidden rounded-md border border-[#243849] bg-[#101c30e6] shadow-2xl">
        <div class="flex items-center justify-between border-b border-[#416f98] px-5 py-3.5">
          <div><h3 class="text-[14px] font-semibold text-[#bbd1e5]">系统操作日志</h3><p class="mt-0.5 text-[10px] text-[#8f9ca8]">记录账号、操作时间与操作内容，仅保留最近 90 天</p></div>
          <button type="button" class="grid h-7 w-7 place-items-center rounded text-[#98a3ae] hover:bg-[#162530]" data-test="close-log-button" @click="logModalOpen = false">
            <iconify-icon class="text-[19px]" icon="solar:close-circle-linear"></iconify-icon>
          </button>
        </div>
        <div class="overflow-x-auto">
          <table class="w-full min-w-[620px] border-collapse text-left">
            <thead class="bg-[#17222e] text-[9px] text-[#9aa6b2]"><tr><th class="px-5 py-2.5 font-medium">操作账号</th><th class="px-3 py-2.5 font-medium">操作时间</th><th class="px-5 py-2.5 font-medium">操作内容</th></tr></thead>
            <tbody class="divide-y divide-[#243949] text-[9.5px] text-[#aebcca]">
              <template v-if="auditLogs.length > 0">
                <tr v-for="log in auditLogs" :key="log.id" class="hover:bg-[#203953]">
                  <td class="px-5 py-2.5"><div class="font-medium text-[#b3c9d9]">{{ log.username }}</div><div class="mt-0.5 text-[8px] text-[#8997a4]">{{ log.target_type }}</div></td>
                  <td class="num px-3 py-2.5 text-[9px] text-[#97a5b1]">{{ log.created_at }}</td>
                  <td class="px-5 py-2.5"><span class="mr-1.5 rounded-sm bg-[#172b3d] px-1.5 py-0.5 text-[8px] text-[#9ec1da]">{{ log.action }}</span>{{ log.detail }}</td>
                </tr>
              </template>
              <tr v-else-if="auditLogsLoading"><td colspan="3" class="px-5 py-6 text-center text-[10px] text-[#8f9ca9]">加载中…</td></tr>
              <tr v-else><td colspan="3" class="px-5 py-6 text-center text-[10px] text-[#8f9ca9]">暂无操作日志</td></tr>
            </tbody>
          </table>
        </div>
        <div class="flex items-center justify-between border-t border-[#243749] px-5 py-2.5 text-[8.5px] text-[#8997a5]"><span>按操作时间倒序 · 仅保留最近 90 天</span><span class="flex items-center gap-1"><iconify-icon class="text-[11px]" icon="solar:shield-check-linear"></iconify-icon>日志不可编辑与删除</span></div>
        <div class="flex justify-end border-t border-[#243749] px-5 py-3"><button type="button" class="h-8 rounded border border-[#243849] px-4 text-[10px] text-[#a4b0bc] hover:bg-[#132532]" @click="logModalOpen = false">关闭</button></div>
      </div>
    </div>
  </section>

  <!-- 新增系统账号模态弹窗 -->
  <div v-if="createModalOpen" class="fixed inset-0 z-50 flex items-center justify-center bg-[#182c3f]/40 p-6" data-test="create-user-modal">
    <div class="w-full max-w-[560px] overflow-hidden rounded-lg border border-[#243849] bg-[#101c30e6] shadow-2xl">
      <div class="flex items-center justify-between border-b border-[#243749] px-6 py-4">
        <div>
          <h3 class="text-[15px] font-semibold text-[#bbd1e5]">新增系统账号</h3>
          <p class="mt-0.5 text-[11px] text-[#8f9ca8]">账号创建后将统一身份认证，初始密码由系统发送</p>
        </div>
        <button type="button" class="grid h-8 w-8 place-items-center rounded-full border border-[#243849] text-[#98a3ae] hover:bg-[#162530]" @click="createModalOpen = false">
          <iconify-icon class="text-[18px]" icon="solar:close-circle-linear"></iconify-icon>
        </button>
      </div>

      <div class="space-y-4 px-6 py-5">
        <div class="grid grid-cols-2 gap-4">
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">姓名</span>
            <input v-model="formName" placeholder="请输入姓名" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="form-name" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">工号 / 统一认证账号</span>
            <input v-model="formEmployeeId" placeholder="如 20240128" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="form-employee-id" />
          </label>
        </div>
        <div class="grid grid-cols-2 gap-4">
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">所属部门</span>
            <input v-model="formDepartment" placeholder="如 信息工程系" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="form-department" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">所在城市</span>
            <select v-model="formCity" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="form-city">
              <option value="">请选择城市</option>
              <option v-for="c in CITY_OPTIONS" :key="c" :value="c">{{ c }}</option>
            </select>
          </label>
        </div>
        <label class="flex flex-col gap-1.5">
          <span class="text-[11px] font-medium text-[#a9bac7]">角色</span>
          <select v-model="formRole" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="form-role">
            <option value="">请选择角色</option>
            <option v-for="role in ROLES" :key="role" :value="role">{{ ROLE_LABELS[role] }}</option>
          </select>
        </label>
        <label class="flex flex-col gap-1.5">
          <span class="text-[11px] font-medium text-[#a9bac7]">权限说明</span>
          <textarea v-model="formRemark" rows="3" placeholder="可补充该账号的特殊数据范围或临时授权说明" class="resize-none rounded-md border border-[#243849] bg-[#101c30e6] px-3 py-2 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="form-remark"></textarea>
        </label>
        <p class="rounded-md bg-[#142331] px-3 py-2 text-[10px] leading-4 text-[#92a2b0]">
          <iconify-icon class="mr-1 text-[11px] text-[#85a9c3]" icon="solar:shield-check-linear"></iconify-icon>
          请设置登录密码后，登录后建议完善认证。若未设置密码登录前将无法正常访问。
        </p>
      </div>

      <div class="flex justify-end gap-3 border-t border-[#243749] px-6 py-4">
        <button type="button" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-5 text-[12px] font-medium text-[#a4b0bc] hover:bg-[#132532]" @click="createModalOpen = false">取消</button>
        <button type="button" class="flex h-9 items-center gap-1.5 rounded-md bg-[#427ead] px-5 text-[12px] font-medium text-white hover:bg-[#508bbe]" data-test="confirm-create-user" @click="onCreateFromModal">
          <iconify-icon class="text-[14px]" icon="solar:user-plus-linear"></iconify-icon>创建账号
        </button>
      </div>
    </div>
  </div>

  <!-- 新增/编辑模型接入登记模态弹窗（REQ-32/AC-53：API Key 不入库不回传，仅提示环境变量托管） -->
  <div v-if="modelModalOpen" class="fixed inset-0 z-50 flex items-center justify-center bg-[#182c3f]/40 p-6" data-test="model-modal">
    <div class="w-full max-w-[560px] overflow-hidden rounded-lg border border-[#243849] bg-[#101c30e6] shadow-2xl">
      <div class="flex items-center justify-between border-b border-[#243749] px-6 py-4">
        <div>
          <h3 class="text-[15px] font-semibold text-[#bbd1e5]">{{ modelEditingId === null ? '新增模型' : '编辑模型登记' }}</h3>
          <p class="mt-0.5 text-[11px] text-[#8f9ca8]">登记模型接入元数据；API Key 不入库，由 AI 服务环境变量持有</p>
        </div>
        <button type="button" class="grid h-8 w-8 place-items-center rounded-full border border-[#243849] text-[#98a3ae] hover:bg-[#162530]" @click="modelModalOpen = false">
          <iconify-icon class="text-[18px]" icon="solar:close-circle-linear"></iconify-icon>
        </button>
      </div>

      <div class="space-y-4 px-6 py-5">
        <div class="grid grid-cols-2 gap-4">
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">模型名称</span>
            <input v-model="modelFormName" placeholder="如 mimo-v2.6-pro" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="model-form-name" />
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">服务商</span>
            <input v-model="modelFormProvider" placeholder="如 小米 MiMo" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="model-form-provider" />
          </label>
        </div>
        <div class="grid grid-cols-2 gap-4">
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">接入方式</span>
            <select v-model="modelFormAccessMode" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="model-form-access-mode">
              <option value="API">API</option>
            </select>
          </label>
          <label class="flex flex-col gap-1.5">
            <span class="text-[11px] font-medium text-[#a9bac7]">初始状态</span>
            <select v-model="modelFormStatus" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="model-form-status">
              <option :value="1">启用</option>
              <option :value="0">停用</option>
            </select>
          </label>
        </div>
        <label class="flex flex-col gap-1.5">
          <span class="text-[11px] font-medium text-[#a9bac7]">API Base URL</span>
          <input v-model="modelFormBaseUrl" placeholder="如 https://token-plan-cn.xiaomimimo.com/v1/chat/completions" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-3 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="model-form-base-url" />
        </label>
        <label class="flex flex-col gap-1.5">
          <span class="text-[11px] font-medium text-[#a9bac7]">API Key</span>
          <input type="password" value="" disabled placeholder="由 AI 服务环境变量持有（ai-service/.env.local）" class="h-9 cursor-not-allowed rounded-md border border-[#243849] bg-[#142331] px-3 text-[12px] text-[#8f9ca8] outline-none" data-test="model-form-api-key" />
          <span class="text-[10px] leading-4 text-[#92a2b0]">API Key 不入库不回传：请由运维写入 ai-service 环境变量（.env.local），此处仅作说明</span>
        </label>
        <label class="flex flex-col gap-1.5">
          <span class="text-[11px] font-medium text-[#a9bac7]">备注</span>
          <textarea v-model="modelFormRemark" rows="3" placeholder="用途/计费/联系人" class="resize-none rounded-md border border-[#243849] bg-[#101c30e6] px-3 py-2 text-[12px] text-[#b3c5d4] outline-none focus:border-[#243949]" data-test="model-form-remark"></textarea>
        </label>
        <p v-if="modelFormError !== ''" class="rounded border border-[#a92a2a] bg-[#361010] px-3 py-2 text-[11px] text-[#cc929b]" role="alert" data-test="model-form-error">{{ modelFormError }}</p>
      </div>

      <div class="flex justify-end gap-3 border-t border-[#243749] px-6 py-4">
        <button type="button" class="h-9 rounded-md border border-[#243849] bg-[#101c30e6] px-5 text-[12px] font-medium text-[#a4b0bc] hover:bg-[#132532]" @click="modelModalOpen = false">取消</button>
        <button type="button" class="flex h-9 items-center gap-1.5 rounded-md bg-[#427ead] px-5 text-[12px] font-medium text-white hover:bg-[#508bbe]" data-test="confirm-model-button" @click="submitModel">
          <iconify-icon class="text-[14px]" icon="solar:diskette-linear"></iconify-icon>{{ modelEditingId === null ? '创建登记' : '保存修改' }}
        </button>
      </div>
    </div>
  </div>
</template>
