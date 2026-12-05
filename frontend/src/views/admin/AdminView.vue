<!-- Implements: [REQ-03] [REQ-31] [AC-38] [AC-51] 系统管理页（tasks.md T320，来源 spec.md#REQ-03、
     spec.md#REQ-31/术语表“模型用量”、spec.md#AC-38/AC-51、plan.md#2.6 系统备份、plan.md#3.1 系统管理）
     用户/角色维护（固定五类角色分配，版本令牌防覆盖）、系统参数维护（参数值、版本防并发）、
     备份恢复（备份/恢复结果逐服务显式展示，任一服务失败整体失败，诊断显式不吞错）；
     模型用量只读展示（8 字段实时透传不落库不缓存，仅系统管理员；获取失败显式提示，
     不展示空值或伪造数值，AC-51）；
     审计员只读：无写操作入口；权限以服务端 403 为准（AC-38，前端隐藏入口不是权限依据）。 -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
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

/** 固定五类角色标签（spec.md 术语表：系统管理员/教师/数据分析员/专业负责人/审计员） */
const ROLE_LABELS: Record<Role, string> = {
  SYSTEM_ADMIN: '系统管理员',
  TEACHER: '教师',
  DATA_ANALYST: '数据分析员',
  PROGRAM_DIRECTOR: '专业负责人',
  AUDITOR: '审计员',
};

function toUserMessage(error: unknown): string {
  if (error instanceof ApiError) {
    // 403/409/422/503 显式分类（plan.md#3.7 错误反馈），禁吞错
    if (error.category === 'FORBIDDEN') return `无权限（服务端 403 拒绝）：${error.message}`;
    if (error.category === 'CONFLICT') return `版本冲突：${error.message}`;
    if (error.status === 422) return `校验未通过：${error.message}`;
    if (error.category === 'SERVICE_UNAVAILABLE') return `服务暂不可用：${error.message}`;
    return error.message;
  }
  return `操作失败：${(error as Error).message}`;
}

const authStore = useAuthStore();
/** 系统管理写操作仅系统管理员（plan.md#3.1）；前端隐藏仅改善体验，权限以服务端 403 为准 */
const isSystemAdmin = computed(() => authStore.roles.includes('SYSTEM_ADMIN'));
// Implements: [REQ-31] [AC-51] 模型用量入口仅系统管理员可见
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

onMounted(() => {
  if (!isSystemAdmin.value) return;
  void loadUsers();
  void loadBackupSummary();
});
</script>

<template>
  <section>
    <h1>系统管理</h1>

    <!-- Implements: [AC-38] 非系统管理员（审计员只读）：无写操作入口，权限以服务端 403 为准 -->
    <p v-if="!isSystemAdmin" data-test="admin-readonly-note">
      当前角色无系统管理写操作权限（审计员只读）：无写操作入口；权限以服务端 403 拒绝为准
    </p>

    <template v-if="isSystemAdmin">
      <!-- Implements: [REQ-03] 用户/角色维护（固定五类角色分配） -->
      <section data-test="users-section">
        <h2>用户与角色维护</h2>
        <p v-if="usersLoading">加载中</p>
        <p v-if="userError !== ''" role="alert" data-test="user-error">{{ userError }}</p>
        <ul>
          <li v-for="user in users" :key="user.id" data-test="user-row">
            <p data-test="user-username">{{ user.username }}</p>
            <p data-test="user-roles">
              角色：{{ user.roles.map((role) => ROLE_LABELS[role]).join('、') || '（未分配）' }}
            </p>
            <p data-test="user-version">版本：{{ user.version }}</p>
            <fieldset>
              <legend>修改固定角色分配</legend>
              <label v-for="role in ROLES" :key="role">
                <input type="checkbox" data-test="user-role-check" :value="role" v-model="editRoles[user.id]" />
                {{ ROLE_LABELS[role] }}
              </label>
            </fieldset>
            <button type="button" data-test="save-user-button" @click="onSaveUser(user)">保存用户</button>
          </li>
        </ul>
        <section data-test="create-user-form">
          <h3>新建用户</h3>
          <label>用户名<input v-model="newUsername" data-test="new-username" /></label>
          <fieldset>
            <legend>固定角色分配</legend>
            <label v-for="role in ROLES" :key="role">
              <input type="checkbox" data-test="new-role-check" :value="role" v-model="newRoles" />
              {{ ROLE_LABELS[role] }}
            </label>
          </fieldset>
          <button type="button" data-test="create-user-button" @click="onCreateUser">新建用户</button>
        </section>
      </section>

      <!-- Implements: [REQ-03] 系统参数维护（参数值、版本防并发） -->
      <section data-test="configs-section">
        <h2>系统参数维护</h2>
        <label>参数键<input v-model="configKey" data-test="config-key" /></label>
        <button type="button" data-test="config-query-button" @click="onQueryConfig">查询参数</button>
        <p v-if="currentConfig !== null" data-test="config-view">
          参数值：{{ configDisplayValue }} / 版本：{{ currentConfig.version }} /
          {{ currentConfig.configured ? '已配置' : '未配置' }}
        </p>
        <label>参数值<input v-model="configValue" data-test="config-value" /></label>
        <button type="button" data-test="config-save-button" @click="onSaveConfig">保存参数</button>
        <p v-if="configError !== ''" role="alert" data-test="config-error">{{ configError }}</p>
      </section>

      <!-- Implements: [REQ-03] 备份恢复（plan.md#2.6：逐服务显式，任一失败整体失败） -->
      <section data-test="backup-section">
        <h2>任务调度与备份恢复</h2>
        <p>每日备份，RPO 不超过 24 小时、RTO 不超过 8 小时（spec.md#REQ-03）</p>
        <h3>备份汇总</h3>
        <p v-if="backupSummaryError !== ''" role="alert" data-test="backup-summary-error">{{ backupSummaryError }}</p>
        <ul>
          <li v-for="item in backupResults" :key="item.service" data-test="backup-service-row">
            {{ item.service }} / {{ item.status }} / {{ item.message ?? '—' }}
          </li>
        </ul>
        <button type="button" data-test="run-backup-button" @click="onRunBackup">手工触发备份</button>
        <label>备份号<input v-model="restoreBackupId" data-test="restore-backup-id" /></label>
        <button type="button" data-test="restore-button" @click="onRestoreBackup">按备份号恢复</button>
        <p v-if="taskError !== ''" role="alert" data-test="task-error">{{ taskError }}</p>
        <!-- 恢复/备份结果逐服务显式展示（tasks.md T320 完成判据） -->
        <template v-if="taskResult !== null">
          <p data-test="task-overall-status">整体状态：{{ taskResult.overallStatus }}（备份号：{{ taskResult.backupId }}）</p>
          <ul>
            <li v-for="item in taskResult.results" :key="item.service" data-test="task-result-row">
              {{ item.service }} / {{ item.status }} / {{ item.message ?? '—' }}
            </li>
          </ul>
        </template>
      </section>
    </template>

    <!-- Implements: [REQ-31] [AC-51] 模型用量只读展示（实时透传不落库不缓存，仅系统管理员） -->
    <section data-test="model-usage-section">
      <h2>模型用量</h2>
      <template v-if="canViewUsage">
        <button type="button" data-test="model-usage-refresh-button" @click="onLoadUsage">查询模型用量</button>
        <p v-if="usageLoading" data-test="model-usage-loading">加载中</p>
        <p v-if="usageError !== ''" role="alert" data-test="model-usage-error">{{ usageError }}</p>
        <ul v-if="usage !== null" data-test="model-usage-fields">
          <li v-for="(label, key) in MODEL_USAGE_LABELS" :key="key" data-test="model-usage-field">
            {{ label }}：{{ usageValue(usage, key) }}
          </li>
        </ul>
      </template>
      <p v-else data-test="model-usage-denied">模型用量仅系统管理员可见，其他角色不展示入口</p>
    </section>
  </section>
</template>
