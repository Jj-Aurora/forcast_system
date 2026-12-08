// DD-09 审计日志与导出演示数据（prototype-plan.md §6.1）：登录审计 + 关键操作记录
// （操作人/动作/时间/对象，全虚构，内存态刷新即重置），查询过滤可用（SCR-19/AC-37）。
// Mock 边界（§6.2「审计/日志/导出」）：Mock 日志与占位 xlsx 导出，不生成真实产物（PD-06）；
// 失败态：demoFailures['audit-logs'] → 503 LOG_UNAVAILABLE 显式提示，不以伪造空审计结果掩盖（REQ-29）；
// demoFailures['audit-export'] → 500 显式失败，不报告成功、不落半成品文件（REQ-30/AC-39）。
// 审计端点只读（INV-15/AC-38）：任何非 GET 写操作一律 403 拒绝；仅审计员可查询与导出（STATE-03）。
import type { AuditLogView } from '../../services/auditClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { blobResult, demoFailures, errorResult, jsonResult, requireRoles } from '../mockApi';

const XLSX_CONTENT_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

/** DD-09 审计日志（登录 + 关键操作，全虚构）；字段与 contracts/internal-audit-logs.sample.json 同形 */
const AUDIT_LOGS: readonly AuditLogView[] = [
  { id: '1', user_id: '1', username: '系统管理员李四', action: '登录', target_type: 'USER', target_id: '1', detail: '登录成功', created_at: '2026-12-01T08:30:00' },
  { id: '2', user_id: '2', username: '教师王五', action: '登录', target_type: 'USER', target_id: '2', detail: '登录成功', created_at: '2026-12-01T09:05:00' },
  { id: '3', user_id: '3', username: '数据分析员张三', action: '登录', target_type: 'USER', target_id: '3', detail: '登录成功', created_at: '2026-12-01T09:20:00' },
  { id: '4', user_id: '3', username: '数据分析员张三', action: '数据导入确认', target_type: 'IMPORT_TASK', target_id: '12', detail: '{"taskId":"12","confirmed":true}', created_at: '2026-12-02T14:00:00' },
  { id: '5', user_id: '3', username: '数据分析员张三', action: '标签合并', target_type: 'SKILL_TAG', target_id: '101', detail: '{"mergeId":"M20261203001","keptTagId":1,"mergedTagIds":[2,3]}', created_at: '2026-12-03T10:00:00' },
  { id: '6', user_id: '3', username: '数据分析员张三', action: '目标企业维护', target_type: 'TARGET_ENTERPRISE', target_id: '202', detail: '{"added":["示例科技有限公司"],"removed":[]}', created_at: '2026-12-03T11:20:30' },
  { id: '7', user_id: '2', username: '教师王五', action: '课程更新提交', target_type: 'COURSE_UPDATE', target_id: '55', detail: '{"courseId":"8","decision":"提交待审批"}', created_at: '2026-12-03T16:00:00' },
  { id: '8', user_id: '4', username: '专业负责人赵六', action: '登录', target_type: 'USER', target_id: '4', detail: '登录成功', created_at: '2026-12-04T09:50:00' },
  { id: '9', user_id: '4', username: '专业负责人赵六', action: '建议生成', target_type: 'MAJOR_SUGGESTION_BATCH', target_id: '1', detail: '{"batchCode":"MSB-1","suggestionCount":12}', created_at: '2026-12-04T10:00:00' },
  { id: '10', user_id: '4', username: '专业负责人赵六', action: '建议评审', target_type: 'MAJOR_SUGGESTION', target_id: '12', detail: '{"decision":"采纳"}', created_at: '2026-12-04T10:15:00' },
  { id: '11', user_id: '4', username: '专业负责人赵六', action: '课程更新审批', target_type: 'COURSE_UPDATE', target_id: '55', detail: '{"decision":"通过"}', created_at: '2026-12-04T10:30:00' },
  { id: '12', user_id: '1', username: '系统管理员李四', action: '系统参数更新', target_type: 'SYSTEM_CONFIG', target_id: 'school-city', detail: '{"key":"school-city","value":"上海"}', created_at: '2026-12-05T09:00:00' },
  { id: '13', user_id: '1', username: '系统管理员李四', action: '用户角色维护', target_type: 'USER', target_id: '2', detail: '{"username":"教师王五","roles":["TEACHER"]}', created_at: '2026-12-05T09:10:00' },
  { id: '14', user_id: '1', username: '系统管理员李四', action: '备份', target_type: 'BACKUP', target_id: '1000', detail: '{"overallStatus":"SUCCEEDED"}', created_at: '2026-12-05T10:00:00' },
  { id: '15', user_id: '5', username: '审计员钱七', action: '登录', target_type: 'USER', target_id: '5', detail: '登录成功', created_at: '2026-12-06T08:40:00' },
  { id: '16', user_id: '5', username: '审计员钱七', action: '审计报表导出', target_type: 'AUDIT_REPORT', target_id: '0', detail: '{"filters":{"action":"登录"}}', created_at: '2026-12-06T08:45:00' },
];

/** 审计检索条件（plan.md#3.3 GET /audit/logs：操作者、动作、对象、时间、分页） */
interface AuditFilter {
  operator: string | null;
  action: string | null;
  targetType: string | null;
  from: string | null;
  to: string | null;
}

function filterOf(query: URLSearchParams): AuditFilter {
  return {
    operator: query.get('operator'),
    action: query.get('action'),
    targetType: query.get('targetType'),
    from: query.get('from'),
    to: query.get('to'),
  };
}

/** 时间条件按前缀长度比较：支持日期（2026-12-03）与完整时间（2026-12-03T10:00:00）两种输入 */
function inTimeRange(createdAt: string, from: string | null, to: string | null): boolean {
  if (from !== null && createdAt.slice(0, from.length) < from) return false;
  if (to !== null && createdAt.slice(0, to.length) > to) return false;
  return true;
}

function filterLogs(filter: AuditFilter): AuditLogView[] {
  return AUDIT_LOGS.filter(
    (log) =>
      (filter.operator === null || log.username.includes(filter.operator)) &&
      (filter.action === null || log.action.includes(filter.action)) &&
      (filter.targetType === null || log.target_type.includes(filter.targetType)) &&
      inTimeRange(log.created_at, filter.from, filter.to),
  );
}

// Implements: [REQ-29] [AC-37] 登录审计/操作日志检索（操作者、动作、对象、时间、分页）；
// demoFailures['audit-logs'] → 503 LOG_UNAVAILABLE 显式提示，不以伪造空审计结果掩盖失败
function logsHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['AUDITOR']);
  if (denied !== null) return denied;
  if (demoFailures['audit-logs']) {
    return errorResult(503, 'LOG_UNAVAILABLE', '日志不可用');
  }
  const filtered = filterLogs(filterOf(req.query));
  const page = Math.max(1, Number(req.query.get('page') ?? '1') || 1);
  const size = Math.max(1, Number(req.query.get('size') ?? '20') || 20);
  return jsonResult({ items: filtered.slice((page - 1) * size, page * size), page, size, total: filtered.length });
}

function describeFilter(filter: AuditFilter): string {
  const fields: Array<[string, string | null]> = [
    ['操作者', filter.operator],
    ['动作', filter.action],
    ['对象类型', filter.targetType],
    ['开始时间', filter.from],
    ['结束时间', filter.to],
  ];
  return fields.map(([label, value]) => `${label}=${value ?? '未设置'}`).join('；');
}

// Implements: [REQ-30] [AC-39] 审计报表 xlsx 导出：占位产物含查询字段/筛选条件/导出时间，
// 与查询范围一致（同筛选条件）；demoFailures['audit-export'] → 500 显式失败，不报告成功
function exportHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['AUDITOR']);
  if (denied !== null) return denied;
  if (demoFailures['audit-export']) {
    return errorResult(500, 'EXPORT_FAILED', '审计报表导出失败（演示模拟失败，未生成文件）');
  }
  const filter = filterOf(req.query);
  const matched = filterLogs(filter);
  // 占位产物（PD-06：演示环境产物为占位，不生成真实 xlsx）：包含查询字段、筛选条件和导出时间
  const content = [
    '审计报表（原型演示占位产物，非真实 xlsx 文件）',
    '查询字段：操作者、动作、对象类型、开始时间、结束时间',
    `筛选条件：${describeFilter(filter)}`,
    `导出时间：${new Date().toISOString()}`,
    `匹配记录条数：${matched.length}`,
    ...matched.map((log) => `${log.created_at} | ${log.username} | ${log.action} | ${log.target_type} | ${log.target_id}`),
  ].join('\n');
  return blobResult(new Blob([content], { type: XLSX_CONTENT_TYPE }), XLSX_CONTENT_TYPE);
}

// INV-15/AC-38 审计端点只读：任何非 GET 写操作一律 403 拒绝（服务端为最终权限边界）
function readOnlyHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['AUDITOR']);
  if (denied !== null) return denied;
  return errorResult(403, 'FORBIDDEN', '审计端点只读（INV-15）：不接受任何写操作');
}

const WRITE_METHODS = ['POST', 'PUT', 'PATCH', 'DELETE'] as const;

export const auditMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'audit/logs', handler: logsHandler },
  { method: 'GET', pattern: 'audit/logs/export', handler: exportHandler },
  ...WRITE_METHODS.map((method) => ({ method, pattern: 'audit/logs', handler: readOnlyHandler }) as MockRoute),
  ...WRITE_METHODS.map((method) => ({ method, pattern: 'audit/logs/export', handler: readOnlyHandler }) as MockRoute),
];
