// Implements: [REQ-24] [REQ-25] [AC-30] [AC-31] 专业调整建议 Client（tasks.md T218/T219）
// 后端路由：course-service AdjustmentController（POST /adjustments/suggestions/generation 202 AI 任务）与
//   AdjustmentReviewController（GET /adjustments/suggestions、/{id}、POST /{id}/review）实际 @RequestMapping + plan.md#3.3。
// 生成参数（spec.md 术语表“专业调整建议”）：目标课程体系（学年+版本号）+分析依据周期（可多个季度合并分析）
//   +建议范围（三类可多选）+补充说明；建议范围词表三类固定，词表外显式抛错（AC-30）。
// 状态机（plan.md#2.3）：专业调整建议三态 待更新 PENDING_UPDATE→已生效 EFFECTIVE（采纳）/不采纳 NOT_ADOPTED；
//   采纳前显示待更新（REQ-25），终态不可再评审；版本失配/重复评审 409 显式防丢失更新（plan.md#2.7）。
// 依据可追溯（INV-11）：依据快照 snapshot + 来源导入批次；依据不足 basisSufficient=false 显式标注（REQ-25）。
// 类型契约唯一事实来源：contracts/major-suggestion-view.sample.json（MajorSuggestionView）。
import { request } from './httpClient';

// —— 建议范围词表（spec.md 术语表“专业调整建议”：专业方向/课程内容/知识技能点三类，可多选）——

export const SUGGESTION_RANGES = ['专业方向', '课程内容', '知识技能点'] as const;

export type SuggestionRange = (typeof SUGGESTION_RANGES)[number];

/** 建议范围组码（每条建议标注三类之一，MajorSuggestionView.recommendedType 与列表筛选用） */
export type SuggestionRangeCode = 'MAJOR_DIRECTION' | 'COURSE_CONTENT' | 'SKILL_POINT';

/** 评审决定（spec.md#REQ-25 用语：采纳/不采纳） */
export type MajorSuggestionDecision = '采纳' | '不采纳';

/** 专业调整建议状态三态（plan.md#2.3：待更新/已生效/不采纳） */
export type MajorSuggestionStatus = 'PENDING_UPDATE' | 'EFFECTIVE' | 'NOT_ADOPTED';

/** 建议优先级（spec.md#AC-30：高/中/低） */
export type MajorSuggestionPriority = 'HIGH' | 'MEDIUM' | 'LOW';

// —— 建议生成 DTO（plan.md#3.3 /adjustments/suggestions/generation）——

/**
 * 建议生成参数（spec.md 术语表“专业调整建议”）。
 * 目标课程体系（学年+版本号）经 GET /curricula?academicYear&versionNo 定位为 curriculumId 提交。
 */
export interface MajorSuggestionGenerationRequest {
  /** 目标课程体系定位 ID（学年+版本号 → GET /curricula 定位） */
  curriculumId: string;
  /** 来源导入批次（plan.md#3.3 importId，INV-11 依据可追溯） */
  importId: string;
  /** 分析依据周期（可多个季度合并分析，如 "2026 Q1-Q2"） */
  analysisPeriod: string;
  /** 建议范围（三类可多选，提交前经 toSuggestionRange 词表转换） */
  recommendedTypes: string[];
  /** 补充说明 */
  notes?: string;
}

/** 建议生成任务视图（202 AI 任务；taskStatus：RUNNING/SUCCEEDED/FAILED） */
export interface SuggestionGenerationView {
  batchId: string;
  batchCode: string;
  taskStatus: 'RUNNING' | 'SUCCEEDED' | 'FAILED';
  suggestionCount: number;
}

// —— 建议/依据/评审 DTO（REQ-25/AC-31；契约样例 contracts/major-suggestion-view.sample.json）——

/** 依据快照（INV-11 建议可追溯产生依据） */
export interface MajorSuggestionSnapshot {
  jobDemandTotal: number;
  sourceImportBatches: Array<{ taskId: string; taskCode: string }>;
  dataSufficient: boolean;
}

/** 变更明细元素（2026-12-12 方案 A：AI 直出变更载荷，plan.md#2.3/#3.5；契约样例同形） */
export interface MajorSuggestionChangeItem {
  /** 变更对象类型（plan.md#2.3 四类词表） */
  targetType: 'CURRICULUM' | 'COURSE' | 'COURSE_MODULE' | 'SKILL_KNOWLEDGE_POINT';
  /** 修改现有对象=对象 ID；新增对象=null（采纳回放置 is_new=1） */
  targetId: string | null;
  /** 行字段变更载荷（INSERT 必填字段/UPDATE 合并字段） */
  changePayload: Record<string, unknown>;
}

/** 专业调整建议视图（列表条目与详情同形；ID/时间戳 String 序列化） */
export interface MajorSuggestionView {
  id: string;
  suggestionCode: string;
  batchId: string;
  batchCode: string;
  /** 所属建议范围（专业方向/课程内容/知识技能点之一，AC-30） */
  recommendedType: SuggestionRangeCode;
  priority: MajorSuggestionPriority;
  title: string;
  description: string;
  basisSummary: string;
  basisSource: string;
  responsibleUnit: string;
  targetGrade: string;
  /** 调整影响评估（AC-31） */
  affectedDesc: string;
  /** AI 置信度（十进制字符串透传，INV-13/14 前端不重算） */
  aiConfidence: string;
  sourceImportId: string;
  status: MajorSuggestionStatus;
  snapshot: MajorSuggestionSnapshot;
  aiDiagnostic: string | null;
  /** 依据充分性（REQ-25 依据不足不得以完整依据状态展示） */
  basisSufficient: boolean;
  basisInsufficientReason: string | null;
  /** 变更明细（2026-12-12 方案 A：采纳回放载荷；空数组=无变更明细，plan.md#3.5） */
  changeItems: MajorSuggestionChangeItem[];
  version: number;
  reviewComment: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

/** 本轮（本批次）评审进度：待更新/已生效/不采纳三态计数（spec.md#REQ-25） */
export interface MajorSuggestionReviewProgress {
  pendingUpdate: number;
  effective: number;
  notAdopted: number;
}

/** 专业调整建议列表（条目 + 本轮评审进度） */
export interface MajorSuggestionListView {
  items: MajorSuggestionView[];
  reviewProgress: MajorSuggestionReviewProgress;
}

/** 评审请求（plan.md#3.3 review：decision、comment、version；decision 提交前经词表转换） */
export interface MajorSuggestionReviewRequest {
  decision: string;
  comment?: string | null;
  /** 乐观锁版本（失配 → 409 防丢失更新） */
  version: number;
}

/** 建议范围词表转换：取值 → 三类之一；词表外显式抛错（AC-30 三类固定，禁静默归类） */
export function toSuggestionRange(value: string): SuggestionRange {
  for (const range of SUGGESTION_RANGES) {
    if (range === value) return range;
  }
  throw new Error(`建议范围词表外取值（spec.md 术语表“专业调整建议”三类固定）：${value}`);
}

/** 评审决定词表转换：取值 → 采纳/不采纳（spec.md#REQ-25）；词表外显式抛错 */
export function toMajorSuggestionDecision(value: string): MajorSuggestionDecision {
  if (value === '采纳' || value === '不采纳') return value;
  throw new Error(`评审决定词表外取值（spec.md#REQ-25：采纳/不采纳）：${value}`);
}

/** 评审前置语义（plan.md#2.3 状态机）：仅待更新 PENDING_UPDATE 可评审，已生效/不采纳为终态 */
export function canReviewMajorSuggestion(status: MajorSuggestionStatus): boolean {
  return status === 'PENDING_UPDATE';
}

function toQuery(params: Record<string, string | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = value;
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

// Implements: [REQ-24] [AC-30] 发起专业调整建议生成（202 AI 任务）：建议范围经三类词表转换，词表外显式抛错不发请求
export function generateMajorSuggestions(input: MajorSuggestionGenerationRequest): Promise<SuggestionGenerationView> {
  const recommendedTypes = input.recommendedTypes.map((value) => toSuggestionRange(value));
  return request<SuggestionGenerationView>({
    path: 'adjustments/suggestions/generation',
    method: 'POST',
    body: {
      curriculumId: input.curriculumId,
      importId: input.importId,
      analysisPeriod: input.analysisPeriod,
      recommendedTypes,
      notes: input.notes,
    },
  });
}

// Implements: [REQ-25] [AC-31] 查询专业调整建议及本轮评审进度（批次/状态/类型筛选，plan.md#3.3）
export function listMajorSuggestions(filter?: {
  batchId?: string;
  status?: MajorSuggestionStatus;
  recommendedType?: SuggestionRangeCode;
}): Promise<MajorSuggestionListView> {
  return request<MajorSuggestionListView>({
    path: 'adjustments/suggestions',
    query: toQuery({
      batchId: filter?.batchId,
      status: filter?.status,
      recommendedType: filter?.recommendedType,
    }),
  });
}

// Implements: [REQ-25] [AC-31] [INV-11] 查看建议详情：依据快照、影响评估、依据充分性显式获取
export function getMajorSuggestion(suggestionId: string): Promise<MajorSuggestionView> {
  return request<MajorSuggestionView>({ path: `adjustments/suggestions/${suggestionId}` });
}

// Implements: [REQ-25] [AC-31] [AC-32] 专业负责人采纳或不采纳（decision/comment/version；版本失配 409 显式防覆盖）
export function reviewMajorSuggestion(suggestionId: string, input: MajorSuggestionReviewRequest): Promise<MajorSuggestionView> {
  return request<MajorSuggestionView>({
    path: `adjustments/suggestions/${suggestionId}/review`,
    method: 'POST',
    body: {
      decision: toMajorSuggestionDecision(input.decision),
      comment: input.comment ?? null,
      version: input.version,
    },
  });
}
