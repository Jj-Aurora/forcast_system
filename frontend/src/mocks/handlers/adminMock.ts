// DD-10 系统管理与模型用量演示数据（prototype-plan.md §6.1）：系统参数（含学校所在城市配置，
// 驱动区域对比「本地」标记，spec.md 术语表）、用户列表（五角色）、备份汇总与备份/恢复任务、
// 模型用量 8 字段（成功/失败两态），全虚构，内存态刷新即重置（PD-05）。
// Mock 边界（§6.2「模型用量」）：套餐余量实时透传不落库不缓存；失败态经 demoFailures 显式失败，
// 不展示空值或伪造数值（STATE-23 / AC-51）。
// 备份/恢复（plan.md#2.6）：逐服务显式返回 service/status/message 结果，任一服务失败整体失败，
// 失败保留诊断不吞错（STATE-23 / REQ-03 异常场景）；失败态经 demoFailures['backup']/['restore'] 触发。
import type { Role } from '../../services/authClient';
import type { BackupServiceResult, BackupTask, ModelUsage, SystemConfigView, UserView } from '../../services/adminClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { demoFailures, errorResult, jsonResult, requireRoles } from '../mockApi';

// —— 用户/角色维护（DD-10 用户列表，五角色各一，全虚构）——

let users: UserView[] = [
  { id: '1', username: '系统管理员李四', roles: ['SYSTEM_ADMIN'], version: 2 },
  { id: '2', username: '教师王五', roles: ['TEACHER'], version: 1 },
  { id: '3', username: '数据分析员张三', roles: ['DATA_ANALYST'], version: 1 },
  { id: '4', username: '专业负责人赵六', roles: ['PROGRAM_DIRECTOR'], version: 1 },
  { id: '5', username: '审计员钱七', roles: ['AUDITOR'], version: 1 },
];
let nextUserId = 6;

const ROLE_VOCABULARY: readonly Role[] = ['SYSTEM_ADMIN', 'TEACHER', 'DATA_ANALYST', 'PROGRAM_DIRECTOR', 'AUDITOR'];

function toRoles(value: unknown): Role[] | null {
  if (!Array.isArray(value)) return null;
  const roles: Role[] = [];
  for (const item of value) {
    if (typeof item !== 'string' || !(ROLE_VOCABULARY as readonly string[]).includes(item)) return null;
    roles.push(item as Role);
  }
  return roles;
}

// —— 系统参数（DD-10；school-city 驱动区域对比「本地」标记，spec.md#REQ-13/AC-18）——

let configs: SystemConfigView[] = [
  { key: 'school-city', configured: true, value: '上海', version: 2 },
  { key: 'region-cities', configured: true, value: ['上海', '南京', '苏州', '杭州', '合肥'], version: 2 },
];

function findConfig(key: string): SystemConfigView | undefined {
  return configs.find((item) => item.key === key);
}

// —— 备份/恢复（DD-10 备份汇总与备份/恢复任务；plan.md#2.6 逐服务显式）——

const BACKUP_SERVICES = ['user-service', 'data-service', 'course-service'] as const;

let backupSummary: BackupServiceResult[] = [
  { service: 'user-service', status: 'SUCCEEDED', message: '最近备份 2026-12-05T02:00:00 完成' },
  { service: 'data-service', status: 'SUCCEEDED', message: '最近备份 2026-12-05T02:00:00 完成' },
  { service: 'course-service', status: 'NOT_RUN', message: '尚未执行备份' },
];
let backupSeq = 1001;
const backupIds = new Set<string>(['1000']);

// —— 模型用量（DD-10；contracts/model-usage.sample.json 虚构套餐余量，实时透传不落库不缓存）——

const MODEL_USAGE_VALUES: ModelUsage = {
  planCode: 'pro',
  periodStart: '2026-09-21 23:59:59',
  periodEnd: '2027-09-21 23:59:59',
  totalCredits: 10000000,
  usedCredits: 1500000,
  remainingCredits: 8500000,
  autoRenew: false,
  clawEnabled: true,
};

// —— 用户/角色维护 ——

// Implements: [REQ-03] 用户列表（查询条件、分页）：五角色演示账号
function listUsersHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  const page = Math.max(1, Number(req.query.get('page') ?? '1') || 1);
  const size = Math.max(1, Number(req.query.get('size') ?? '20') || 20);
  return jsonResult({
    items: users.slice((page - 1) * size, page * size),
    page,
    size,
    total: users.length,
  });
}

// Implements: [REQ-03] 新建用户（用户资料、固定角色分配）：必填/词表外显式校验不静默提交
function createUserHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { username?: unknown; roles?: unknown };
  const username = typeof body.username === 'string' ? body.username.trim() : '';
  if (username === '') return errorResult(422, 'UNPROCESSABLE', '用户名必填，不静默提交');
  const roles = toRoles(body.roles);
  if (roles === null) return errorResult(422, 'UNPROCESSABLE', '角色词表外取值（spec.md 五类固定角色），禁静默归类');
  const user: UserView = { id: String(nextUserId), username, roles, version: 1 };
  nextUserId += 1;
  users = [...users, user];
  return jsonResult(user, 201);
}

// Implements: [REQ-03] 修改用户（用户资料、角色、版本）：版本失配 409 显式不覆盖
function updateUserHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  const index = users.findIndex((item) => item.id === params.id);
  if (index < 0) return errorResult(404, 'NOT_FOUND', `用户不存在：${params.id}`);
  const body = (req.body ?? {}) as { username?: unknown; roles?: unknown; version?: unknown };
  const target = users[index];
  if (typeof body.version !== 'number' || body.version !== target.version) {
    return errorResult(409, 'CONFLICT', '用户版本不匹配（乐观锁校验未通过），请刷新后重试');
  }
  const username = typeof body.username === 'string' ? body.username.trim() : '';
  if (username === '') return errorResult(422, 'UNPROCESSABLE', '用户名必填，不静默提交');
  const roles = toRoles(body.roles);
  if (roles === null) return errorResult(422, 'UNPROCESSABLE', '角色词表外取值（spec.md 五类固定角色），禁静默归类');
  const updated: UserView = { ...target, username, roles, version: target.version + 1 };
  users = users.map((item, position) => (position === index ? updated : item));
  return jsonResult(updated);
}

// —— 系统参数维护 ——

// Implements: [REQ-03] 参数详情（参数值、版本）：未配置键显式返回 configured=false，不猜测值
function getConfigHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  const existing = findConfig(params.key);
  return jsonResult(existing ?? { key: params.key, configured: false, value: '', version: 0 });
}

// Implements: [REQ-03] 参数更新（参数值、版本防并发）：版本失配 409 显式不覆盖
function updateConfigHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { value?: unknown; version?: unknown };
  const existing = findConfig(params.key);
  const currentVersion = existing?.version ?? 0;
  if (typeof body.version !== 'number' || body.version !== currentVersion) {
    return errorResult(409, 'CONFLICT', '参数版本不匹配（乐观锁校验未通过），请刷新后重试');
  }
  const value = body.value;
  const validValue =
    typeof value === 'string' || (Array.isArray(value) && value.every((item) => typeof item === 'string'));
  if (!validValue) return errorResult(422, 'UNPROCESSABLE', '参数值非法（字符串或字符串数组），不静默提交');
  const updated: SystemConfigView = {
    key: params.key,
    configured: true,
    value: value as string | string[],
    version: currentVersion + 1,
  };
  configs = existing === undefined ? [...configs, updated] : configs.map((item) => (item.key === params.key ? updated : item));
  return jsonResult(updated);
}

// —— 备份/恢复（plan.md#2.6：逐服务显式，任一服务失败整体失败）——

function backupServices(failedService: string, diagnostic: string): BackupServiceResult[] {
  return BACKUP_SERVICES.map((service) =>
    service === failedService
      ? { service, status: 'FAILED', message: diagnostic }
      : { service, status: 'SUCCEEDED', message: null },
  );
}

// Implements: [REQ-03] 备份汇总（逐服务显式，未执行 NOT_RUN）
function backupSummaryHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  return jsonResult({ results: backupSummary });
}

// Implements: [REQ-03] 手工触发备份（202 备份任务）：demoFailures['backup'] 触发失败态，
// 任一服务失败整体失败，逐服务诊断显式不吞错
function runBackupHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { reason?: unknown };
  const reason = typeof body.reason === 'string' ? body.reason.trim() : '';
  backupSeq += 1;
  backupIds.add(String(backupSeq));
  const results = demoFailures.backup
    ? backupServices('course-service', '磁盘空间不足，course-service 备份失败（演示模拟备份失败）')
    : BACKUP_SERVICES.map((service) => ({ service, status: 'SUCCEEDED', message: null }));
  const failed = results.some((item) => item.status === 'FAILED');
  const task: BackupTask = {
    type: 'BACKUP',
    backupId: String(backupSeq),
    overallStatus: failed ? 'FAILED' : 'SUCCEEDED',
    results,
  };
  backupSummary = results.map((item) => ({
    ...item,
    message: item.message ?? (reason === '' ? null : `触发原因：${reason}`),
  }));
  return jsonResult(task, 202);
}

// Implements: [REQ-03] 按备份号恢复（202 任务）：恢复结果逐服务显式；备份号不存在 404；
// demoFailures['restore'] 触发失败态，诊断显式保留
function restoreBackupHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  if (!backupIds.has(params.id)) return errorResult(404, 'NOT_FOUND', `备份号不存在：${params.id}`);
  const results = demoFailures.restore
    ? BACKUP_SERVICES.map((service) =>
        service === 'user-service'
          ? { service, status: 'SUCCEEDED', message: null }
          : service === 'data-service'
            ? { service, status: 'FAILED', message: '备份包校验和不匹配，恢复中断（演示模拟恢复失败）' }
            : { service, status: 'NOT_RUN', message: '前序服务恢复失败，未执行' },
      )
    : BACKUP_SERVICES.map((service) => ({ service, status: 'SUCCEEDED', message: null }));
  const failed = results.some((item) => item.status === 'FAILED');
  const task: BackupTask = {
    type: 'RESTORE',
    backupId: params.id,
    overallStatus: failed ? 'FAILED' : 'SUCCEEDED',
    results,
  };
  backupSummary = results.map((item) => ({ ...item, message: item.message ?? `最近恢复自备份号 ${params.id}` }));
  return jsonResult(task, 202);
}

// —— 模型用量只读展示 [REQ-31] [AC-51] ——

// Implements: [REQ-31] [AC-51] 模型用量 8 字段实时透传（不落库不缓存）；
// demoFailures['model-usage'] 显式 503 失败，不展示空值或伪造数值
function modelUsageHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['SYSTEM_ADMIN']);
  if (denied !== null) return denied;
  if (demoFailures['model-usage']) {
    return errorResult(503, 'MODEL_USAGE_UNAVAILABLE', '模型用量获取失败：大模型套餐余量接口不可用（演示模拟失败）');
  }
  return jsonResult({ ...MODEL_USAGE_VALUES });
}

export const adminMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'admin/users', handler: listUsersHandler },
  { method: 'POST', pattern: 'admin/users', handler: createUserHandler },
  { method: 'PUT', pattern: 'admin/users/:id', handler: updateUserHandler },
  { method: 'GET', pattern: 'admin/configs/:key', handler: getConfigHandler },
  { method: 'PUT', pattern: 'admin/configs/:key', handler: updateConfigHandler },
  { method: 'GET', pattern: 'admin/backups', handler: backupSummaryHandler },
  { method: 'POST', pattern: 'admin/backups', handler: runBackupHandler },
  { method: 'POST', pattern: 'admin/backups/:id/restore', handler: restoreBackupHandler },
  { method: 'GET', pattern: 'model-usage', handler: modelUsageHandler },
];
