// Implements: [REQ-10] [AC-15] [INV-04] 目标企业清单 Client（tasks.md T214/T215）
// 后端路由：data-service TargetEnterpriseController 实际 @RequestMapping + plan.md#3.3
// （/enterprises/targets，经网关 /api）。
// 软数智云归属由 AI 自动判定、自动生效、不可人工修正（INV-04）：Client 不提供任何归属写入口。
// 类型契约 [plan.md#3.7]：ID/版本/时间戳 String 序列化。
import { ApiError } from '../types/api';
import { request } from './httpClient';

/** 目标企业（REQ-10/AC-15；spec.md 术语表“目标企业清单”条目） */
export interface TargetEnterpriseView {
  id: string;
  /** 企业名称（基础清洗后） */
  enterpriseName: string;
  /** MANUAL=手工维护 / IMPORT=Excel 导入（REQ-10 目标企业清单维护） */
  source: 'MANUAL' | 'IMPORT';
  status: string;
  /** 维护人（ID String 序列化） */
  createdBy: string;
  /** 软数智云归属：1=是 / 0=否 / null=未判定（AI 自动判定，INV-04 不可人工修正） */
  softDataIntelCloud: number | null;
  /** 乐观锁版本（删除带版本 → 409 防覆盖，String 序列化） */
  version: string;
  createdAt: string;
  updatedAt: string;
}

/** Excel 导入单行失败明细（plan.md#3.3 保存结果、失败明细；逐行给出原因，不吞错） */
export interface TargetEnterpriseImportFailure {
  row: number;
  enterpriseName: string;
  reason: string;
}

/** Excel 批量维护目标企业结果（plan.md#3.3：保存结果、失败明细） */
export interface TargetEnterpriseImportResult {
  total: number;
  successCount: number;
  failureCount: number;
  successes: TargetEnterpriseView[];
  failures: TargetEnterpriseImportFailure[];
}

/** 查询目标企业清单（REQ-10/AC-15；plan.md#3.3 GET /enterprises/targets：keyword=企业名模糊） */
export function listTargetEnterprises(keyword?: string): Promise<TargetEnterpriseView[]> {
  return request<TargetEnterpriseView[]>({
    path: 'enterprises/targets',
    query: keyword === undefined ? undefined : { keyword },
  });
}

// Implements: [REQ-10] [AC-15] 手工新增目标企业（仅企业名称）：软数智云归属由 AI 判定（INV-04 无修正入口）
export function createTargetEnterprise(input: { enterpriseName: string }): Promise<TargetEnterpriseView> {
  return request<TargetEnterpriseView>({ path: 'enterprises/targets', method: 'POST', body: { enterpriseName: input.enterpriseName } });
}

/** 删除目标企业并留审计（REQ-10/AC-15；plan.md#3.3 DELETE /enterprises/targets/{id}：版本 → 204；409 防覆盖） */
export function deleteTargetEnterprise(id: string, version: string): Promise<void> {
  return request<void>({ path: `enterprises/targets/${id}`, method: 'DELETE', query: { version } });
}

// Implements: [REQ-10] [AC-15] Excel 批量维护目标企业（multipart file）：保存结果与逐行失败明细显式返回
export function importTargetEnterprises(file: File): Promise<TargetEnterpriseImportResult> {
  const form = new FormData();
  form.append('file', file);
  return request<TargetEnterpriseImportResult>({ path: 'enterprises/targets/imports', method: 'POST', rawBody: form });
}

// —— 展示映射（INV-04 软数智云归属：AI 判定三态，不可人工修正，不得以 0 冒充未判定）——

/** 软数智云归属展示（REQ-10/INV-04）：1=是 / 0=否 / null=未判定 */
export type SoftDataIntelCloudDisplay = { state: 'YES' } | { state: 'NO' } | { state: 'UNDETERMINED' };

export function toSoftDataIntelCloudDisplay(target: TargetEnterpriseView): SoftDataIntelCloudDisplay {
  if (target.softDataIntelCloud === null) return { state: 'UNDETERMINED' };
  if (target.softDataIntelCloud === 1) return { state: 'YES' };
  if (target.softDataIntelCloud === 0) return { state: 'NO' };
  // 归属契约违背显式失败，不静默归类（plan.md#3.5 附注）
  throw ApiError.clientFailure(
    'INVALID_CONTRACT',
    `软数智云归属契约违背：${target.softDataIntelCloud}（INV-04 仅 1/0/null）`,
    0,
    'CLIENT_ERROR',
  );
}
