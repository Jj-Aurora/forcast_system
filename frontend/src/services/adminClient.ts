// Implements: [REQ-03] [REQ-31] [AC-51] 系统管理 Client（tasks.md T220/T221）
// 后端路由：user-service AdminUserController/AdminConfigController/AdminJobBackupController、
// ai-service ModelUsageController 实际路由 + plan.md#3.3（/admin/users、/admin/configs/{key}、
// /admin/backups、/model-usage 路由原文无 v1，经网关 /api）。
// plan.md#3.1 系统管理边界：仅用户角色、参数、备份恢复、模型用量只读展示；
// 不提供课程维护入口、不提供 AI 标记修改入口（本任务仅 Client 层）。
// 类型契约唯一事实来源：contracts/model-usage.sample.json。
import type { Page } from '../types/api';
import type { Role } from './authClient';
import { request } from './httpClient';

/** 六类固定角色词表（spec.md 术语表；plan.md#3.5 Role；固定权限矩阵 plan.md#2.1） */
export const ROLES: readonly Role[] = ['SYSTEM_ADMIN', 'SUPER_ADMIN', 'TEACHER', 'DATA_ANALYST', 'PROGRAM_DIRECTOR', 'AUDITOR'];

/** 角色词表转换：取值 → 六类之一；词表外显式抛错（固定权限矩阵，禁静默归类） */
export function toRole(value: string): Role {
  for (const role of ROLES) {
    if (role === value) return role;
  }
  throw new Error(`角色词表外取值（spec.md 六类固定角色）：${value}`);
}

/** 固定角色分配经六类词表转换（REQ-03）；词表外显式抛错不发请求 */
function toRoles(roles: readonly string[]): Role[] {
  return roles.map(toRole);
}

function toQuery(params: Record<string, string | number | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = String(value);
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

// —— 用户/角色维护 [REQ-03]（plan.md#3.3 /admin/users）——

/** 用户详情（plan.md#3.3：用户资料、角色、版本；ID String 序列化 plan.md#3.7） */
export interface UserView {
  id: string;
  username: string;
  /** 固定角色分配（五类词表） */
  roles: Role[];
  /** 版本（并发控制，409 防覆盖） */
  version: number;
  /** 姓名（sys_user.real_name，可空——展示用，缺失回退 username） */
  real_name?: string | null;
  /** 所属部门（sys_user.department，可空） */
  department?: string | null;
  /** 所在城市（sys_user.city，可空） */
  city?: string | null;
  /** 账号状态 1 启用 / 0 停用（sys_user.status） */
  status?: number;
  /** 创建时间（ISO 字符串，sys_user.created_at String 序列化） */
  created_at?: string;
}

/** 用户查询（plan.md#3.3：查询条件、分页） */
export type UserQuery = {
  page?: number;
  size?: number;
};

/** 新建用户资料（plan.md#3.3 POST /admin/users：用户资料、固定角色分配） */
export interface UserSaveRequest {
  username: string;
  roles: Role[];
}

/** 修改用户请求（plan.md#3.3 PUT /admin/users/{id}：用户资料、角色、版本） */
export interface UserUpdateRequest extends UserSaveRequest {
  version: number;
}

/** 线上行 ID 可能为数字（后端 Long），按 plan.md#3.7 归一为 String */
type WireId = string | number;
type UserRow = Omit<UserView, 'id'> & { id: WireId };

function toUserView(row: UserRow): UserView {
  return { ...row, id: String(row.id) };
}

/** 用户列表（plan.md#3.3 GET /admin/users：查询条件 → 用户页） */
export async function listUsers(query: UserQuery = {}): Promise<Page<UserView>> {
  const page = await request<Page<UserRow>>({ path: 'admin/users', query: toQuery(query) });
  return { ...page, items: page.items.map(toUserView) };
}

// Implements: [REQ-03] 新建用户（用户资料、固定角色分配），角色经五类词表转换
export function createUser(input: UserSaveRequest): Promise<UserView> {
  return request<UserRow>({
    path: 'admin/users',
    method: 'POST',
    body: { username: input.username, roles: toRoles(input.roles) },
  }).then(toUserView);
}

// Implements: [REQ-03] 修改用户及固定角色分配（用户资料、角色、版本）：版本不匹配 → 409 显式提示不覆盖
export function updateUser(id: string, input: UserUpdateRequest): Promise<UserView> {
  return request<UserRow>({
    path: `admin/users/${id}`,
    method: 'PUT',
    body: { username: input.username, roles: toRoles(input.roles), version: input.version },
  }).then(toUserView);
}

// —— 系统参数维护 [REQ-03]（plan.md#3.3 /admin/configs/{key}）——

/** 系统参数详情（plan.md#3.3：参数值、版本；key/configured/value/version） */
export interface SystemConfigView {
  key: string;
  configured: boolean;
  value: string | string[];
  version: number;
}

/** 系统参数更新请求（plan.md#3.3：参数值、版本；版本不匹配 → 409 防覆盖） */
export interface SystemConfigUpdateRequest {
  value: string | string[];
  version: number;
}

/** 参数查询（plan.md#3.3 GET /admin/configs/{key}：参数详情） */
export function getSystemConfig(key: string): Promise<SystemConfigView> {
  return request<SystemConfigView>({ path: `admin/configs/${key}` });
}

// Implements: [REQ-03] 参数更新（参数值、版本防并发）：版本不匹配 → 409 显式提示不覆盖
export function updateSystemConfig(key: string, input: SystemConfigUpdateRequest): Promise<SystemConfigView> {
  return request<SystemConfigView>({ path: `admin/configs/${key}`, method: 'PUT', body: input });
}

// —— 备份任务 [REQ-03]（plan.md#3.3 /admin/backups、/admin/backups/{id}/restore）——

/** 服务备份/恢复回执（plan.md#3.4：service/status/message；逐服务显式） */
export interface BackupServiceResult {
  service: string;
  status: string;
  message: string | null;
}

/** 备份汇总（plan.md#3.3 GET /admin/backups：逐服务显式） */
export interface BackupSummary {
  results: BackupServiceResult[];
}

/** 备份/恢复任务（plan.md#3.3：202 任务；恢复结果逐服务显式） */
export interface BackupTask {
  type: 'BACKUP' | 'RESTORE';
  /** 备份号（ID String 序列化 plan.md#3.7） */
  backupId: string;
  overallStatus: string;
  results: BackupServiceResult[];
}

type BackupTaskRow = Omit<BackupTask, 'backupId'> & { backupId: WireId };

function toBackupTask(row: BackupTaskRow): BackupTask {
  return { ...row, backupId: String(row.backupId) };
}

/** 备份汇总查询（逐服务显式，未执行显示 NOT_RUN） */
export function getBackupSummary(): Promise<BackupSummary> {
  return request<BackupSummary>({ path: 'admin/backups' });
}

// Implements: [REQ-03] 发起备份（触发原因）→ 202 备份任务；任一服务失败整体失败，诊断显式不吞错
export function runBackup(reason = ''): Promise<BackupTask> {
  return request<BackupTaskRow>({ path: 'admin/backups', method: 'POST', body: { reason } }).then(toBackupTask);
}

// Implements: [REQ-03] 按备份号恢复：恢复结果逐服务显式展示（spec.md#REQ-03 异常场景保留诊断信息）
export function restoreBackup(backupId: string, reason = ''): Promise<BackupTask> {
  return request<BackupTaskRow>({ path: `admin/backups/${backupId}/restore`, method: 'POST', body: { reason } }).then(
    toBackupTask,
  );
}

// —— 模型用量只读展示 [REQ-31] [AC-51]（plan.md#3.3 GET /model-usage 路由原文无 v1）——

/** 模型用量（大模型套餐余量，plan.md#3.5 ModelUsage；实时透传不落库不缓存，仅系统管理员只读） */
export interface ModelUsage {
  planCode: string;
  periodStart: string;
  periodEnd: string;
  totalCredits: number;
  usedCredits: number;
  remainingCredits: number;
  autoRenew: boolean;
  clawEnabled: boolean;
}

/** 模型用量 8 字段展示映射（spec.md 术语表“模型用量”） */
export const MODEL_USAGE_LABELS: Record<keyof ModelUsage, string> = {
  planCode: '套餐标识',
  periodStart: '计费周期起',
  periodEnd: '计费周期止',
  totalCredits: '周期积分总额度',
  usedCredits: '已用积分',
  remainingCredits: '剩余积分',
  autoRenew: '是否自动续费',
  clawEnabled: '是否启用 MiMo Claw',
};

// Implements: [REQ-31] [AC-51] ModelUsage 8 字段映射：缺字段/类型非法显式失败，不以空值或伪造数值冒充
function toModelUsage(raw: unknown): ModelUsage {
  if (typeof raw !== 'object' || raw === null) {
    throw new Error('模型用量响应结构非法（AC-51 不展示空值或伪造数值）');
  }
  const record = raw as Record<string, unknown>;
  if (
    typeof record.planCode !== 'string' ||
    typeof record.periodStart !== 'string' ||
    typeof record.periodEnd !== 'string' ||
    typeof record.totalCredits !== 'number' ||
    typeof record.usedCredits !== 'number' ||
    typeof record.remainingCredits !== 'number' ||
    typeof record.autoRenew !== 'boolean' ||
    typeof record.clawEnabled !== 'boolean'
  ) {
    throw new Error('模型用量响应结构非法：8 字段缺失或类型不符（AC-51 不展示空值或伪造数值）');
  }
  return {
    planCode: record.planCode,
    periodStart: record.periodStart,
    periodEnd: record.periodEnd,
    totalCredits: record.totalCredits,
    usedCredits: record.usedCredits,
    remainingCredits: record.remainingCredits,
    autoRenew: record.autoRenew,
    clawEnabled: record.clawEnabled,
  };
}

// Implements: [REQ-31] [AC-51] 模型用量查询：实时透传不落库不缓存（每次查询独立请求）；
// 获取失败显式上抛，不展示空值或伪造数值
export async function getModelUsage(): Promise<ModelUsage> {
  const raw = await request<unknown>({ path: 'model-usage' });
  return toModelUsage(raw);
}

// Implements: [REQ-31] [AC-51] 模型用量仅系统管理员/超级管理员可查看；其他角色按角色禁用入口/显式无权限
// （spec.md#用户与角色：超级管理员不受角色功能划分限制；plan.md#3.1 前端入口门仅改善体验，网关与业务服务为最终权限边界）
export function canViewModelUsage(roles: readonly Role[]): boolean {
  return roles.includes('SYSTEM_ADMIN') || roles.includes('SUPER_ADMIN');
}

// —— 模型接入登记 [REQ-32] [AC-53]（plan.md#3.3 /admin/models；API Key 不入库不回传）——

/** 模型接入登记视图（plan.md#3.3 ModelAccessView；id String 序列化；**不含 API Key**） */
export interface ModelAccessView {
  id: string;
  /** 模型名称（唯一） */
  model_name: string;
  /** 服务商 */
  provider: string;
  /** 接入方式（API） */
  access_mode: string;
  /** API Base URL（登记参考，实际调用地址由 ai-service 环境变量持有） */
  base_url?: string | null;
  /** 1 启用 / 0 停用（软状态，不物理删除） */
  status: number;
  /** 备注 */
  remark?: string | null;
  /** 版本（并发控制，409 防覆盖） */
  version: number;
}

/** 新增/编辑模型接入登记请求（plan.md#3.3：modelName、provider、accessMode、baseUrl、remark；**不含 API Key**） */
export interface ModelAccessSaveRequest {
  modelName: string;
  provider: string;
  accessMode?: string;
  baseUrl?: string | null;
  remark?: string | null;
}

/** 编辑请求附加版本（plan.md#3.3 版本防并发覆盖，版本不匹配 → 409 显式不覆盖） */
export interface ModelAccessUpdateRequest extends ModelAccessSaveRequest {
  version: number;
}

type ModelAccessRow = Omit<ModelAccessView, 'id'> & { id: WireId };

function toModelAccessView(row: ModelAccessRow): ModelAccessView {
  return { ...row, id: String(row.id) };
}

/** 请求体映射：只携带元数据字段，**禁止携带 apiKey/api_key**（AC-53 API Key 不入库不回传） */
function toModelAccessBody(input: ModelAccessSaveRequest): Record<string, unknown> {
  return {
    modelName: input.modelName,
    provider: input.provider,
    accessMode: input.accessMode ?? 'API',
    baseUrl: input.baseUrl ?? null,
    remark: input.remark ?? null,
  };
}

// Implements: [REQ-32] [AC-53] 模型接入台账查询：响应不含任何 API Key 字段
export async function listModels(): Promise<ModelAccessView[]> {
  const body = await request<{ items: ModelAccessRow[] }>({ path: 'admin/models' });
  return (body.items ?? []).map(toModelAccessView);
}

// Implements: [REQ-32] [AC-53] 新增模型接入登记（名称唯一 409；API Key 不入库，仅提示运维写入 ai-service 环境变量）
export function createModel(input: ModelAccessSaveRequest): Promise<ModelAccessView> {
  return request<ModelAccessRow>({ path: 'admin/models', method: 'POST', body: toModelAccessBody(input) }).then(
    toModelAccessView,
  );
}

// Implements: [REQ-32] [AC-53] 编辑模型接入登记（版本防并发覆盖）：版本不匹配 → 409 显式提示不覆盖
export function updateModel(id: string, input: ModelAccessUpdateRequest): Promise<ModelAccessView> {
  return request<ModelAccessRow>({
    path: `admin/models/${id}`,
    method: 'PUT',
    body: { ...toModelAccessBody(input), version: input.version },
  }).then(toModelAccessView);
}

// Implements: [REQ-32] [AC-53] 启用/停用（软状态不物理删除）：请求携带 status 与 version
export function updateModelStatus(id: string, status: number, version: number): Promise<ModelAccessView> {
  return request<ModelAccessRow>({ path: `admin/models/${id}/status`, method: 'PUT', body: { status, version } }).then(
    toModelAccessView,
  );
}
