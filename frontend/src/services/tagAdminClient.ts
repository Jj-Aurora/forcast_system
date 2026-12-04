// Implements: [REQ-19] [AC-25] [AC-46] 标签治理 Client（tasks.md T214/T215）
// 后端路由：data-service SkillTagController/TagMergeController 实际 @RequestMapping + plan.md#3.3
// （/skills/tags、/skills/tags/merges，经网关 /api）。
// 标签分类五类词表（spec.md 术语表“标签分类”，AC-25 五类固定不得扩展）；版本冲突 409 显式提示不覆盖（plan.md#3.3/3.6）；
// 合并失败显式可重试、诊断显式暴露（INV-18/plan.md#5.3）。
// 类型契约唯一事实来源：contracts/tag-merge-result.sample.json。
import { request } from './httpClient';

// —— 标准技能标签 DTO（plan.md#3.5；ID/版本/时间戳 String 序列化）——

/** 标签分类五类词表（spec.md 术语表“标签分类”：AI 工程、基础架构与云服务、数据工程、测试与质量、安全合规与其他） */
export const TAG_CATEGORIES = ['AI 工程', '基础架构与云服务', '数据工程', '测试与质量', '安全合规与其他'] as const;

export type TagCategory = (typeof TAG_CATEGORIES)[number];

/** 标准技能标签（plan.md#3.5 标准技能标签详情） */
export interface SkillTagView {
  id: string;
  tagName: string;
  categoryName: TagCategory;
  /** ACTIVE=可用 / DISABLED=合并后停用（INV-18） */
  status: 'ACTIVE' | 'DISABLED';
  /** 乐观版本令牌（内容指纹，String 序列化） */
  version: string;
  createdAt: string;
  updatedAt: string;
}

/** 标准技能标签新增请求（plan.md#3.3：标签资料） */
export interface SkillTagSaveRequest {
  tagName: string;
  /** 标签分类（提交前经五类词表转换，AC-25） */
  categoryName: string;
}

/** 标准技能标签修改请求（plan.md#3.3：标签资料、版本；版本不匹配 → 409 防覆盖） */
export interface SkillTagUpdateRequest extends SkillTagSaveRequest {
  version: string;
}

// —— 标签合并单 DTO（REQ-19/AC-46；契约样例 contracts/tag-merge-result.sample.json）——

/** 合并单状态（plan.md#5.3：FAILED 可重试，不报告完成不吞错） */
export type TagMergeStatus = 'PENDING' | 'IN_PROGRESS' | 'SUCCEEDED' | 'FAILED';

/** 合并单步骤状态（plan.md#2.7 合并单持久化进度） */
export type TagMergeStepStatus = 'PENDING' | 'SUCCEEDED';

/** 标签合并单结果/进度（ID/时间戳 String 序列化；契约样例 contracts/tag-merge-result.sample.json） */
export interface TagMergeResult {
  mergeId: string;
  sourceTagIds: string[];
  targetTagId: string;
  status: TagMergeStatus;
  courseStep: TagMergeStepStatus;
  localStep: TagMergeStepStatus;
  /** 失败诊断（显式暴露，INV-18） */
  diagnostic: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

/** 标签分类词表转换：取值 → 五类之一；词表外显式抛错（AC-25 五类固定，禁静默归类） */
export function toTagCategory(value: string): TagCategory {
  for (const category of TAG_CATEGORIES) {
    if (category === value) return category;
  }
  throw new Error(`标签分类词表外取值（spec.md 术语表“标签分类”五类固定）：${value}`);
}

/** 筛选条件 → 查询参数（plan.md#3.3） */
function toQuery(params: Record<string, string | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = value;
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

/** 标准技能标签列表/查询（REQ-19；plan.md#3.3 GET /skills/tags：keyword=标签名模糊、category=分类精确） */
export function listSkillTags(keyword?: string, category?: string): Promise<SkillTagView[]> {
  return request<SkillTagView[]>({
    path: 'skills/tags',
    query: toQuery({ keyword, category: category === undefined ? undefined : toTagCategory(category) }),
  });
}

// Implements: [REQ-19] [AC-25] 新增标准技能标签：标签分类经五类词表转换（spec.md 术语表“标签分类”）
export function createSkillTag(input: SkillTagSaveRequest): Promise<SkillTagView> {
  return request<SkillTagView>({
    path: 'skills/tags',
    method: 'POST',
    body: { tagName: input.tagName, categoryName: toTagCategory(input.categoryName) },
  });
}

// Implements: [REQ-19] [AC-25] 修改可用标准技能标签基础信息（标签资料、版本）：版本不匹配 → 409 显式提示不覆盖
export function updateSkillTag(id: string, input: SkillTagUpdateRequest): Promise<SkillTagView> {
  return request<SkillTagView>({
    path: `skills/tags/${id}`,
    method: 'PUT',
    body: { tagName: input.tagName, categoryName: toTagCategory(input.categoryName), version: input.version },
  });
}

// Implements: [REQ-19] [AC-46] 创建跨服务标签合并单：岗位映射与课程关联迁移到保留标签，源标签停用
export function createTagMerge(input: { sourceTagIds: string[]; targetTagId: string }): Promise<TagMergeResult> {
  return request<TagMergeResult>({ path: 'skills/tags/merges', method: 'POST', body: input });
}

/** 查询合并进度/失败原因（plan.md#3.3 GET /skills/tags/merges/{mergeId}：合并状态、诊断） */
export function getTagMerge(mergeId: string): Promise<TagMergeResult> {
  return request<TagMergeResult>({ path: `skills/tags/merges/${mergeId}` });
}

/** 幂等重试未完成合并步骤（plan.md#3.3 POST /skills/tags/merges/{mergeId}/retry：版本 → 202 合并状态；409 防并发重复重试） */
export function retryTagMerge(mergeId: string, version: number): Promise<TagMergeResult> {
  return request<TagMergeResult>({ path: `skills/tags/merges/${mergeId}/retry`, method: 'POST', body: { version } });
}

// Implements: [REQ-19] [AC-46] 合并失败重试入口可见性：失败态必须可重试（plan.md#5.3 合并失败/重试），SUCCEEDED 无重试入口
export function canRetryTagMerge(result: TagMergeResult): boolean {
  return result.status === 'FAILED';
}
