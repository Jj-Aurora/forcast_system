// DD-06 标签治理 Mock（prototype-plan.md §6.1 DD-06、§6.2 Mock 边界）：内存态、刷新即重置（PD-05/06）。
// 端点与 services/tagAdminClient.ts 路径完全一致（plan.md#3.3 /skills/tags、/skills/tags/merges，经网关 /api）。
// 业务规则：AC-25 待映射显式、映射保存自动生效、原始标签文本保留可追溯、不以默认标签掩盖失败；
// AC-46/INV-18 合并迁移岗位映射与课程关联、源标签停用、原始技能标签文本与合并审计记录保留；
// plan.md#5.3 合并失败显式可重试、幂等重试未完成步骤；409 版本冲突显式不覆盖（plan.md#3.6）。
import { TAG_CATEGORIES, type SkillTagView, type TagCategory, type TagMergeResult } from '../../services/tagAdminClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { errorResult, jsonResult, requireRoles } from '../mockApi';
import {
  rawSkillTagMappings,
  skillTags,
  tagAuditRecords,
  tagMerges,
  type RawSkillTagMappingView,
  type TagAuditRecordView,
} from '../data/tagAdminState';

const ALLOWED_ROLES = ['DATA_ANALYST'] as const;
/** 词表只读放行三业务角色（用户裁决 2026-12-07 选项 A）：AC-28 教师维护技能知识点须关联标准技能标签、
 * 课程匹配分析（REQ-27）与岗位分析共用词表（spec.md#术语表「标准技能标签…用于岗位分析、课程关联和统计」）。治理类端点仍限数据分析员。 */
const READ_ROLES = ['TEACHER', 'PROGRAM_DIRECTOR', 'DATA_ANALYST'] as const;

/** 基础清洗口径（plan.md#5.2 完全匹配：忽略大小写和首尾空格后说法一致） */
function normalizeName(value: string): string {
  return value.trim().toLowerCase();
}

function nowText(): string {
  return new Date().toISOString().slice(0, 19);
}

let tagSeq = 100;
let mergeSeq = 0;
let auditSeq = 0;

function nextTagId(): string {
  tagSeq += 1;
  return String(tagSeq);
}

function nextMergeId(): string {
  mergeSeq += 1;
  return `M${new Date().toISOString().slice(0, 10).replace(/-/g, '')}${String(mergeSeq).padStart(9, '0')}`;
}

/** 操作留审计记录（REQ-19：SCR-08 操作留审计记录；INV-18 合并审计记录保留） */
function pushAudit(
  action: TagAuditRecordView['action'],
  target: string,
  detail: string,
  mergeId: string | null,
): void {
  auditSeq += 1;
  tagAuditRecords.push({
    auditId: `TA-${new Date().toISOString().slice(0, 10).replace(/-/g, '')}-${auditSeq}`,
    operator: '数据分析员',
    action,
    target,
    detail,
    mergeId,
    createdAt: nowText(),
  });
}

/** 合并迁移（AC-46/INV-18）：岗位映射迁移到保留标签、源标签停用；原始标签文本不改写、不覆盖 */
function applyLocalMigration(sourceTagIds: string[], target: SkillTagView): number {
  let migrated = 0;
  for (const sourceId of sourceTagIds) {
    for (const mapping of rawSkillTagMappings) {
      if (mapping.standardTagId === sourceId) {
        mapping.standardTagId = target.id;
        mapping.standardTagName = target.tagName;
        migrated += 1;
      }
    }
    const source = skillTags.find((tag) => tag.id === sourceId);
    if (source !== undefined) source.status = 'DISABLED';
  }
  return migrated;
}

function sourceNamesOf(sourceTagIds: string[]): string {
  return sourceTagIds
    .map((id) => skillTags.find((tag) => tag.id === id)?.tagName ?? id)
    .join('、');
}

function mergeDetail(sourceTagIds: string[], target: SkillTagView, migrated: number, retry: boolean): string {
  const prefix = retry ? '合并重试完成：仅执行未完成步骤，已完成步骤结果复用（幂等）' : '合并迁移完成';
  return `${prefix}：岗位映射 ${migrated} 条、课程技能知识点关联已迁移到保留标签「${target.tagName}」；源标签「${sourceNamesOf(sourceTagIds)}」停用；原始技能标签文本和合并审计记录保留（INV-18）`;
}

// —— GET /skills/tags（REQ-19：keyword=标签名模糊、category=分类精确）——
function listHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, READ_ROLES);
  if (denied !== null) return denied;
  const keyword = req.query.get('keyword') ?? '';
  const category = req.query.get('category') ?? '';
  if (category !== '' && !TAG_CATEGORIES.includes(category as TagCategory)) {
    // AC-25 五类词表固定：词表外分类显式拒绝，禁静默归类
    return errorResult(400, 'INVALID_ARGUMENT', `标签分类词表外取值（五类固定）：${category}`);
  }
  const items = skillTags.filter(
    (tag) =>
      (keyword === '' || tag.tagName.includes(keyword)) &&
      (category === '' || tag.categoryName === category),
  );
  return jsonResult(items);
}

// —— POST /skills/tags（AC-25 新增；映射保存自动生效、原始标签可追溯）——
function createHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { tagName?: unknown; categoryName?: unknown };
  const tagName = typeof body.tagName === 'string' ? body.tagName.trim() : '';
  const categoryName = typeof body.categoryName === 'string' ? body.categoryName : '';
  if (tagName === '') {
    return errorResult(422, 'UNPROCESSABLE', '标签名必填：标准技能标签必须是具体技能标签（AC-25）');
  }
  if (!TAG_CATEGORIES.includes(categoryName as TagCategory)) {
    return errorResult(422, 'UNPROCESSABLE', `标签分类词表外取值（spec 术语表“标签分类”五类固定）：${categoryName || '(空)'}`);
  }
  if (skillTags.some((tag) => normalizeName(tag.tagName) === normalizeName(tagName))) {
    return errorResult(409, 'CONFLICT', `标准技能标签「${tagName}」已存在，不重复新增（请检索既有标签）`);
  }
  const now = nowText();
  const created: SkillTagView = {
    id: nextTagId(),
    tagName,
    categoryName: categoryName as TagCategory,
    status: 'ACTIVE',
    version: 'v1',
    createdAt: now,
    updatedAt: now,
  };
  skillTags.push(created);

  // AC-25 映射保存自动生效：同名待映射原始标签自动映射（完全匹配/100%），原始文本保留可追溯
  const autoMapped: RawSkillTagMappingView[] = [];
  for (const mapping of rawSkillTagMappings) {
    if (mapping.status === '待映射' && normalizeName(mapping.rawTagText) === normalizeName(tagName)) {
      mapping.status = '已映射';
      mapping.standardTagId = created.id;
      mapping.standardTagName = created.tagName;
      mapping.matchType = '完全匹配';
      mapping.level = '100%';
      autoMapped.push(mapping);
    }
  }
  const mappingNote =
    autoMapped.length > 0
      ? `；待映射原始标签「${autoMapped.map((item) => item.rawTagText).join('、')}」映射自动生效（完全匹配/100%），原始标签文本保留可追溯（AC-25）`
      : '';
  pushAudit('新增标准技能标签', `${created.tagName}（${created.categoryName}）`, `标准技能标签新增并即时生效${mappingNote}`, null);
  return jsonResult(created);
}

// —— PUT /skills/tags/{id}（AC-25 修改可用标签基础信息；409 版本冲突显式不覆盖）——
function updateHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const tag = skillTags.find((item) => item.id === params.id);
  if (tag === undefined) return errorResult(404, 'NOT_FOUND', `标准技能标签不存在：${params.id}`);
  if (tag.status === 'DISABLED') {
    return errorResult(400, 'INVALID_ARGUMENT', `标准技能标签「${tag.tagName}」已停用（合并后停用，INV-18），不可修改`);
  }
  const body = (req.body ?? {}) as { tagName?: unknown; categoryName?: unknown; version?: unknown };
  const tagName = typeof body.tagName === 'string' ? body.tagName.trim() : '';
  const categoryName = typeof body.categoryName === 'string' ? body.categoryName : '';
  if (tagName === '') return errorResult(400, 'INVALID_ARGUMENT', '标签名必填：标准技能标签必须是具体技能标签（AC-25）');
  if (!TAG_CATEGORIES.includes(categoryName as TagCategory)) {
    return errorResult(400, 'INVALID_ARGUMENT', `标签分类词表外取值（五类固定）：${categoryName || '(空)'}`);
  }
  if (body.version !== tag.version) {
    return errorResult(409, 'CONFLICT', '版本不匹配，标签资料已被他人修改（请刷新后重试，不覆盖并发变更）');
  }
  if (skillTags.some((item) => item.id !== tag.id && normalizeName(item.tagName) === normalizeName(tagName))) {
    return errorResult(409, 'CONFLICT', `标准技能标签「${tagName}」已存在，不重复（请检索既有标签）`);
  }
  tag.tagName = tagName;
  tag.categoryName = categoryName as TagCategory;
  tag.version = `v${Date.now().toString(36)}`;
  tag.updatedAt = nowText();
  pushAudit('修改标准技能标签', `${tag.tagName}（${tag.categoryName}）`, '标准技能标签基础信息修改并即时生效（AC-25）', null);
  return jsonResult(tag);
}

// —— POST /skills/tags/merges（AC-46 合并迁移、源标签停用、留审计）——
function createMergeHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { sourceTagIds?: unknown; targetTagId?: unknown };
  const sourceTagIds = Array.isArray(body.sourceTagIds)
    ? [...new Set(body.sourceTagIds.filter((item): item is string => typeof item === 'string'))]
    : [];
  const targetTagId = typeof body.targetTagId === 'string' ? body.targetTagId : '';
  if (sourceTagIds.length === 0 || targetTagId === '') {
    return errorResult(400, 'INVALID_ARGUMENT', '请选择源标签与保留标签（合并为破坏性操作，必填不完整不提交）');
  }
  const target = skillTags.find((tag) => tag.id === targetTagId);
  if (target === undefined) return errorResult(404, 'NOT_FOUND', `保留标签不存在：${targetTagId}`);
  if (target.status !== 'ACTIVE') {
    return errorResult(422, 'UNPROCESSABLE', `保留标签「${target.tagName}」已停用，不可作为保留标签（INV-18）`);
  }
  for (const sourceId of sourceTagIds) {
    const source = skillTags.find((tag) => tag.id === sourceId);
    if (source === undefined) return errorResult(404, 'NOT_FOUND', `源标签不存在：${sourceId}`);
    if (sourceId === targetTagId) {
      return errorResult(422, 'UNPROCESSABLE', `源标签与保留标签不可相同：${source.tagName}`);
    }
    if (source.status !== 'ACTIVE') {
      return errorResult(422, 'UNPROCESSABLE', `源标签「${source.tagName}」已停用，不可再合并（INV-18）`);
    }
  }
  const now = nowText();
  const migrated = applyLocalMigration(sourceTagIds, target);
  const merge: TagMergeResult = {
    mergeId: nextMergeId(),
    sourceTagIds,
    targetTagId,
    status: 'SUCCEEDED',
    courseStep: 'SUCCEEDED',
    localStep: 'SUCCEEDED',
    diagnostic: null,
    version: 1,
    createdAt: now,
    updatedAt: now,
  };
  tagMerges.push(merge);
  pushAudit('标签合并', `${sourceNamesOf(sourceTagIds)} → ${target.tagName}`, mergeDetail(sourceTagIds, target, migrated, false), merge.mergeId);
  return jsonResult(merge);
}

// —— GET /skills/tags/merges/{mergeId}（合并状态、失败诊断显式）——
function getMergeHandler(_req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(_req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const merge = tagMerges.find((item) => item.mergeId === params.mergeId);
  if (merge === undefined) return errorResult(404, 'NOT_FOUND', `标签合并单不存在：${params.mergeId}`);
  return jsonResult(merge);
}

// —— POST /skills/tags/merges/{mergeId}/retry（幂等重试未完成步骤；409 防并发重复重试）——
function retryMergeHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ALLOWED_ROLES);
  if (denied !== null) return denied;
  const merge = tagMerges.find((item) => item.mergeId === params.mergeId);
  if (merge === undefined) return errorResult(404, 'NOT_FOUND', `标签合并单不存在：${params.mergeId}`);
  const body = (req.body ?? {}) as { version?: unknown };
  if (typeof body.version !== 'number' || body.version !== merge.version) {
    return errorResult(409, 'CONFLICT', `合并单版本不匹配（当前版本 ${merge.version}），已拒绝覆盖并发重试`);
  }
  if (merge.status === 'SUCCEEDED') {
    // 幂等：无未完成步骤，原结果原样返回，不重复迁移、不重复留痕
    return jsonResult(merge, 202);
  }
  // 幂等重试：仅执行未完成步骤，已完成步骤结果复用（plan.md#5.3、AC-45）
  const target = skillTags.find((tag) => tag.id === merge.targetTagId);
  if (target === undefined) return errorResult(404, 'NOT_FOUND', `保留标签不存在：${merge.targetTagId}`);
  let migrated = 0;
  if (merge.localStep === 'PENDING') {
    migrated = applyLocalMigration(merge.sourceTagIds, target);
    merge.localStep = 'SUCCEEDED';
  }
  if (merge.courseStep === 'PENDING') merge.courseStep = 'SUCCEEDED';
  merge.status = 'SUCCEEDED';
  merge.diagnostic = null;
  merge.version += 1;
  merge.updatedAt = nowText();
  pushAudit('标签合并', `${sourceNamesOf(merge.sourceTagIds)} → ${target.tagName}`, mergeDetail(merge.sourceTagIds, target, migrated, true), merge.mergeId);
  return jsonResult(merge, 202);
}

export const tagMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'skills/tags', handler: listHandler },
  { method: 'POST', pattern: 'skills/tags', handler: createHandler },
  { method: 'PUT', pattern: 'skills/tags/:id', handler: updateHandler },
  { method: 'POST', pattern: 'skills/tags/merges', handler: createMergeHandler },
  { method: 'GET', pattern: 'skills/tags/merges/:mergeId', handler: getMergeHandler },
  { method: 'POST', pattern: 'skills/tags/merges/:mergeId/retry', handler: retryMergeHandler },
];
