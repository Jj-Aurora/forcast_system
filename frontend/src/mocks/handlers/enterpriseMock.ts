// DD-08 目标企业清单 Mock（prototype-plan.md §6.1 DD-08 清单部分、§6.2 Mock 边界）：内存态、刷新即重置（PD-05/06）。
// 端点与 services/targetEnterpriseClient.ts 路径完全一致（plan.md#3.3 /enterprises/targets，经网关 /api）。
// 业务规则：AC-15 手工/Excel 维护保存生效、逐行失败明细显式不吞错、删除带版本 409 防覆盖、清单为空显式（STATE-20）；
// INV-04/STATE-26 软数智云归属 AI 自动判定三态（1/0/null）自动生效、无任何人工修正入口（请求体中的归属字段一律忽略）。
import type {
  TargetEnterpriseImportFailure,
  TargetEnterpriseImportResult,
  TargetEnterpriseView,
} from '../../services/targetEnterpriseClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { errorResult, jsonResult, noContentResult, requireRoles } from '../mockApi';
import { targetEnterprises } from '../data/targetEnterprisesState';

const ALLOWED_ROLES = ['DATA_ANALYST'] as const;

/** 基础清洗口径（spec.md：仅统一首尾空白、连续空白、英文大小写和全半角后精确匹配，不合并同义名称） */
function normalizeName(value: string): string {
  return value.normalize('NFKC').trim().replace(/\s+/g, ' ').toLowerCase();
}

function nowText(): string {
  return new Date().toISOString().slice(0, 19);
}

let enterpriseSeq = 100;

function nextId(): string {
  enterpriseSeq += 1;
  return String(enterpriseSeq);
}

function createEntry(enterpriseName: string, source: TargetEnterpriseView['source']): TargetEnterpriseView {
  const now = nowText();
  const created: TargetEnterpriseView = {
    id: nextId(),
    enterpriseName,
    source,
    status: 'ACTIVE',
    createdBy: 'demo-analyst',
    // INV-04/STATE-26：归属由 AI 判定自动生效；AI 未执行保持 null=未判定，不以 0 冒充
    softDataIntelCloud: null,
    version: 'v1',
    createdAt: now,
    updatedAt: now,
  };
  targetEnterprises.push(created);
  return created;
}

// —— GET /enterprises/targets（keyword=企业名模糊；清单为空显式返回空数组，STATE-20）——
function listHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const keyword = req.query.get('keyword') ?? '';
  return jsonResult(
    targetEnterprises.filter((item) => keyword === '' || item.enterpriseName.includes(keyword)),
  );
}

// —— POST /enterprises/targets（AC-15 手工新增；INV-04 归属无修正入口）——
function createHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { enterpriseName?: unknown };
  const enterpriseName = typeof body.enterpriseName === 'string' ? body.enterpriseName.trim() : '';
  if (enterpriseName === '') {
    return errorResult(400, 'INVALID_ARGUMENT', '企业名称必填（基础清洗后为空不保存）');
  }
  if (targetEnterprises.some((item) => normalizeName(item.enterpriseName) === normalizeName(enterpriseName))) {
    return errorResult(409, 'CONFLICT', `目标企业「${enterpriseName}」已在清单中（基础清洗后精确匹配），不重复保存`);
  }
  // 请求体中的软数智云归属字段一律忽略（INV-04 无修正入口，归属仅由 AI 判定）
  return jsonResult(createEntry(enterpriseName, 'MANUAL'));
}

// —— DELETE /enterprises/targets/{id}（AC-15 删除并留审计；query version → 409 防覆盖）——
function deleteHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const index = targetEnterprises.findIndex((item) => item.id === params.id);
  if (index < 0) return errorResult(404, 'NOT_FOUND', `目标企业不存在：${params.id}`);
  const version = req.query.get('version');
  const item = targetEnterprises[index];
  if (version !== item.version) {
    return errorResult(409, 'CONFLICT', '目标企业版本不匹配，删除被拒绝（请刷新后重试，不覆盖并发变更）');
  }
  targetEnterprises.splice(index, 1);
  return noContentResult();
}

// —— POST /enterprises/targets/imports（AC-15 Excel 批量维护：保存结果与逐行失败明细显式）——
function importHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const body = req.body;
  if (!(body instanceof FormData)) {
    return errorResult(400, 'INVALID_ARGUMENT', '请选择要导入的 Excel 文件（multipart file）');
  }
  const file = body.get('file');
  if (file === null || typeof file === 'string') {
    return errorResult(400, 'INVALID_ARGUMENT', '请选择要导入的 Excel 文件（multipart file）');
  }
  if (!file.name.toLowerCase().endsWith('.xlsx')) {
    return errorResult(415, 'UNSUPPORTED_MEDIA_TYPE', `仅支持 xlsx 文件：${file.name}`);
  }
  // §6.3 文件解析服务：上传文件不被真实解析，按内置虚构样例行演示导入结果与失败明细（刷新即重置）
  const demoRows: { row: number; enterpriseName: string }[] = [
    { row: 2, enterpriseName: '鼎新智能科技有限公司' },
    { row: 3, enterpriseName: '' },
    { row: 4, enterpriseName: '晨曦数字技术有限公司' },
    { row: 5, enterpriseName: '星河智联科技有限公司' },
    { row: 6, enterpriseName: '博远软件工程有限公司' },
  ];
  const successes: TargetEnterpriseView[] = [];
  const failures: TargetEnterpriseImportFailure[] = [];
  for (const row of demoRows) {
    const enterpriseName = row.enterpriseName.trim();
    if (enterpriseName === '') {
      failures.push({ row: row.row, enterpriseName: row.enterpriseName, reason: '企业名称缺失（必填，基础清洗后为空不保存）' });
      continue;
    }
    if (targetEnterprises.some((item) => normalizeName(item.enterpriseName) === normalizeName(enterpriseName))) {
      failures.push({ row: row.row, enterpriseName, reason: '与清单内已有企业重名（基础清洗后精确匹配），未重复保存' });
      continue;
    }
    successes.push(createEntry(enterpriseName, 'IMPORT'));
  }
  const result: TargetEnterpriseImportResult = {
    total: demoRows.length,
    successCount: successes.length,
    failureCount: failures.length,
    successes,
    failures,
  };
  return jsonResult(result);
}

export const enterpriseMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'enterprises/targets', handler: listHandler },
  { method: 'POST', pattern: 'enterprises/targets', handler: createHandler },
  { method: 'DELETE', pattern: 'enterprises/targets/:id', handler: deleteHandler },
  { method: 'POST', pattern: 'enterprises/targets/imports', handler: importHandler },
];
