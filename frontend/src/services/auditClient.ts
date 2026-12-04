// Implements: [REQ-29] [REQ-30] [AC-37] [AC-39] 审计 Client（tasks.md T220/T221）
// 后端路由：user-service AuditController 实际 @RequestMapping + plan.md#3.3
// （/audit/logs、/audit/logs/export，经网关 /api；登录审计/操作日志检索、审计报表 xlsx 导出）。
// REQ-29：日志不可用显式提示，不得伪造空审计结果；REQ-30/AC-39：审计报表 xlsx 与查询范围一致，
// 失败不生成不完整却标记成功的文件（plan.md#3.7 下载一致性）。
// 类型契约唯一事实来源：contracts/internal-audit-logs.sample.json（与用户服务消费同形）。
import type { Page } from '../types/api';
import { downloadFile, request } from './httpClient';

/** 审计检索条件（plan.md#3.3 GET /audit/logs：操作者、动作、对象、时间、分页） */
export type AuditLogQuery = {
  operator?: string;
  action?: string;
  targetType?: string;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
};

/**
 * 审计记录（登录审计/操作日志）视图。
 * 字段与 contracts/internal-audit-logs.sample.json 同形（与用户服务消费同形）；
 * ID/时间戳 String 序列化（plan.md#3.7 类型契约）。
 */
export interface AuditLogView {
  id: string;
  user_id: string;
  username: string;
  action: string;
  target_type: string;
  target_id: string;
  detail: string;
  created_at: string;
}

/** 线上审计记录行：契约样例 ID 为数字，按 plan.md#3.7 归一为 String */
type AuditLogRow = Omit<AuditLogView, 'id' | 'user_id' | 'target_id'> & {
  id: string | number;
  user_id: string | number;
  target_id: string | number;
};

function toQuery(params: Record<string, string | number | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = String(value);
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

/** 审计记录行 → 视图（ID/时间戳 String 序列化；其余字段与契约样例同形透传） */
function toAuditLogView(row: AuditLogRow): AuditLogView {
  return { ...row, id: String(row.id), user_id: String(row.user_id), target_id: String(row.target_id) };
}

// Implements: [REQ-29] [AC-37] 登录审计/操作日志检索（plan.md#3.3 GET /audit/logs：操作者、动作、对象、时间、分页）
export async function queryAuditLogs(query: AuditLogQuery = {}): Promise<Page<AuditLogView>> {
  const page = await request<Page<AuditLogRow>>({ path: 'audit/logs', query: toQuery(query) });
  return { ...page, items: page.items.map(toAuditLogView) };
}

// Implements: [REQ-30] [AC-39] 审计报表 xlsx 导出：与查询范围一致（同筛选条件）；
// 仅完整成功响应才保存文件，失败不落半成品（plan.md#3.7 下载一致性）
export function exportAuditReport(query: AuditLogQuery = {}): Promise<Blob> {
  return downloadFile({
    path: 'audit/logs/export',
    query: toQuery(query),
    fileName: '审计报表.xlsx',
    expectedContentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
}
