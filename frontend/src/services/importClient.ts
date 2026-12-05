// Implements: [REQ-05] [REQ-07] [REQ-08] [AC-07] [AC-42] [AC-43] 导入任务 Client（tasks.md T208/T209）
// 后端路由：data-service ImportQueryController/ImportConfirmationController/TaggingTaskController/ImportResultController
// 实际 @RequestMapping + plan.md#3.3（/imports/**，经网关 /api）。
// 类型契约唯一事实来源：contracts/import-task-view.sample.json、import-result-view.sample.json、tagging-task-view.sample.json。
import type { Page } from '../types/api';
import type {
  ImportMappingItem,
  ImportResultView,
  ImportTaskStatus,
  ImportTaskView,
  MatchMethod,
  MappingStatus,
  TaggingTaskView,
} from '../types/import';
import { request } from './httpClient';

/** 导入任务列表查询（plan.md#3.3 GET /imports：六态、时间、分页） */
export type ImportTaskQuery = {
  importStatus?: ImportTaskStatus;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
};

/** 人工确认或修正映射提交（plan.md#3.3 POST /imports/{id}/confirmation：映射项、版本） */
export interface ConfirmImportInput {
  mappings: ImportMappingItem[];
  version: number;
}

/** 确认提交结果（plan.md#3.3：已处理状态；分析任务由系统后续启动，REQ-05） */
export interface ConfirmImportResult {
  importStatus: ImportTaskStatus;
}

function toQuery(params: Record<string, string | number | undefined>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query[key] = String(value);
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

/** 任务列表（plan.md#3.3 GET /imports：六态、时间、分页） */
export function listImportTasks(query: ImportTaskQuery = {}): Promise<Page<ImportTaskView>> {
  return request<Page<ImportTaskView>>({ path: 'imports', query: toQuery(query) });
}

/** 任务详情（plan.md#3.3 GET /imports/{id}：排队、待确认数据、质量和异常摘要，REQ-05 确认数据） */
export function getImportTask(taskId: string): Promise<ImportTaskView> {
  return request<ImportTaskView>({ path: `imports/${taskId}` });
}

// Implements: [REQ-05] [AC-07] 人工确认或修正映射并提交（映射项、版本），成功后转为“已处理”（spec.md#REQ-05）
export function confirmImportTask(taskId: string, input: ConfirmImportInput): Promise<ConfirmImportResult> {
  return request<ConfirmImportResult>({ path: `imports/${taskId}/confirmation`, method: 'POST', body: input });
}

// Implements: [REQ-07] [AC-42] 打标子任务独立查询：与导入任务分开跟踪，不因长运行隐藏状态
export function listTaggingTasks(taskId: string): Promise<TaggingTaskView[]> {
  return request<TaggingTaskView[]>({ path: `imports/${taskId}/tagging-tasks` });
}

// Implements: [REQ-07] [AC-43] 结果面板：质量指标（计数/比率）与岗位分页
export function getImportResult(
  taskId: string,
  query: { page?: number; size?: number } = {},
): Promise<ImportResultView> {
  return request<ImportResultView>({ path: `imports/${taskId}/results`, query: toQuery(query) });
}

// Implements: [REQ-08] [AC-10] 失败重试：仅重试失败/未完成 AI 环节（plan.md#3.3 POST /imports/{id}/analysis：版本 → 202 打标任务集合）
export function retryImportAnalysis(taskId: string, version: number): Promise<TaggingTaskView[]> {
  return request<TaggingTaskView[]>({ path: `imports/${taskId}/analysis`, method: 'POST', body: { version } });
}

// —— 导入任务对外状态词表（spec.md 术语表“导入任务”：排队中/待处理/已处理/分析中/已完成/失败）——
// Implements: [REQ-04] [AC-05] 任务状态六态可见（全程状态可见，tasks.md T304 完成判据）
export const IMPORT_STATUS_LABELS: Record<ImportTaskStatus, string> = {
  QUEUED: '排队中',
  PENDING: '待处理',
  PROCESSED: '已处理',
  ANALYZING: '分析中',
  COMPLETED: '已完成',
  FAILED: '失败',
};

export function importTaskStatusLabel(status: ImportTaskStatus): string {
  return IMPORT_STATUS_LABELS[status];
}

// —— 导入字段映射枚举转换（spec.md 术语表“导入字段映射”词表 ↔ 后端枚举，plan.md#3.5）——

/** 五匹配方式词表：缓存匹配/完全匹配/字典匹配/AI 语义匹配/人工匹配（AC-07 仅使用该词表） */
export const MATCH_METHOD_LABELS: Record<MatchMethod, string> = {
  CACHE: '缓存匹配',
  EXACT: '完全匹配',
  DICTIONARY: '字典匹配',
  AI_SEMANTIC: 'AI 语义匹配',
  MANUAL: '人工匹配',
};

/** 三处理状态词表：待确认/已确认/未映射（AC-07 仅使用该词表） */
export const MAPPING_STATUS_LABELS: Record<MappingStatus, string> = {
  PENDING_CONFIRMATION: '待确认',
  CONFIRMED: '已确认',
  UNMAPPED: '未映射',
};

/** 匹配方式 → 展示词表；未映射行 matchMethod=null 不展示匹配方式（AC-07 未匹配字段不被静默忽略，行保留） */
export function matchMethodLabel(method: MatchMethod | null): string | null {
  return method === null ? null : MATCH_METHOD_LABELS[method];
}

export function mappingStatusLabel(status: MappingStatus): string {
  return MAPPING_STATUS_LABELS[status];
}

/** 展示词表 → 匹配方式（AC-07 人工选择系统字段保存）；词表外取值显式抛错（失败显式，禁静默归类） */
export function matchMethodFromLabel(label: string): MatchMethod {
  return fromLabel(MATCH_METHOD_LABELS, label, '匹配方式');
}

export function mappingStatusFromLabel(label: string): MappingStatus {
  return fromLabel(MAPPING_STATUS_LABELS, label, '处理状态');
}

function fromLabel<T extends string>(labels: Record<T, string>, label: string, vocabulary: string): T {
  for (const [enumValue, text] of Object.entries(labels) as Array<[T, string]>) {
    if (text === label) return enumValue;
  }
  throw new Error(`${vocabulary}词表外取值（spec.md 术语表“导入字段映射”）：${label}`);
}
