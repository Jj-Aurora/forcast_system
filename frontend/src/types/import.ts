// Implements: [REQ-04] [AC-47] 导入域公共 DTO 类型映射（tasks.md T207，来源 plan.md#3.5）
// 唯一事实来源：contracts/import-upload-session.sample.json、contracts/import-task-view.sample.json、
// contracts/import-result-view.sample.json（ImportResultView，tasks.md T208）。
// 类型契约 [plan.md#3.7]：TS 类型与公共 DTO 一致；ID/时间戳字段一律 String 序列化。
import type { Page, RatioValue } from './api';

/** 分片上传会话（plan.md#3.5 ImportUploadSessionView；契约样例 contracts/import-upload-session.sample.json） */
export interface ImportUploadSessionView {
  uploadId: string;
  fileName: string;
  fileSize: number;
  chunkSize: number;
  totalChunks: number;
  uploadedChunkIndexes: number[];
  taskId?: string | null;
}

/** 导入任务对外状态（spec.md 术语表“导入任务”：排队中/待处理/已处理/分析中/已完成/失败） */
export type ImportTaskStatus = 'QUEUED' | 'PENDING' | 'PROCESSED' | 'ANALYZING' | 'COMPLETED' | 'FAILED';

/** AI 打标子任务状态（plan.md#3.5，与导入主任务分开跟踪） */
export type TaggingTaskStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';

export interface TaggingTaskView {
  id: string;
  type: 'SKILL_EXTRACTION' | 'TAG_MAPPING' | 'JOB_CLASSIFICATION' | 'AI_COLLABORATION' | 'ENTERPRISE_MARKING';
  status: TaggingTaskStatus;
  total: number;
  succeeded: number;
  failed: number;
  diagnostic?: string | null;
}

/** 导入字段映射匹配方式（spec.md 术语表“导入字段映射”：缓存匹配/完全匹配/字典匹配/AI 语义匹配/人工匹配） */
export type MatchMethod = 'CACHE' | 'EXACT' | 'DICTIONARY' | 'AI_SEMANTIC' | 'MANUAL';

/** 导入字段映射处理状态（spec.md 术语表“导入字段映射”：待确认/已确认/未映射） */
export type MappingStatus = 'PENDING_CONFIRMATION' | 'CONFIRMED' | 'UNMAPPED';

/** 导入字段映射（spec.md 术语表“导入字段映射”） */
export interface ImportMappingItem {
  sourceHeader: string;
  sourceSample?: string | null;
  systemField?: string | null;
  matchMethod: MatchMethod | null;
  status: MappingStatus;
  diagnostic?: string | null;
}

export interface ImportConfirmationData {
  sourceHeaders: string[];
  firstRow?: Record<string, string> | null;
  rawRecordCount: number;
  mappings: ImportMappingItem[];
  diagnostic?: string | null;
}

/** 导入任务（plan.md#3.5 ImportTaskView；契约样例 contracts/import-task-view.sample.json） */
export interface ImportTaskView {
  id: string;
  taskCode: string;
  fileName: string;
  importerName: string;
  createdAt: string;
  pendingAt?: string | null;
  completedAt?: string | null;
  importStatus: ImportTaskStatus;
  taggingStatus: 'NOT_STARTED' | TaggingTaskStatus;
  exceptionReason?: string | null;
  confirmation?: ImportConfirmationData | null;
  version: number;
}

/** 结果面板岗位条目（plan.md#3.5 ImportResultView.jobs 条目；REQ-07 结果面板字段；skills=AI 抽取原文技能标签 INV-03） */
export interface ImportResultJobItem {
  rawRecordId: string;
  enterpriseName: string;
  jobName: string;
  status: string;
  diagnostic?: string | null;
  skills: string[];
}

/** 批次有效记录发布日期范围（plan.md#3.5 ImportResultView.publishRange，2026-12-11 用户裁决）：
 *  口径=有效记录（is_duplicate=0 AND is_discarded=0）publish_time min/max（yyyy-MM-dd）；无有效发布日期=null */
export interface ImportPublishRange {
  min: string;
  max: string;
}

/** 导入结果面板（REQ-07/AC-43；plan.md#3.5 ImportResultView；契约样例 contracts/import-result-view.sample.json） */
export interface ImportResultView {
  task: ImportTaskView;
  counts: { raw: number; valid: number; duplicate: number; discarded: number; softwareRelated: number };
  rates: {
    valid: RatioValue;
    duplicate: RatioValue;
    discarded: RatioValue;
    softwareImport: RatioValue;
    aiTaggingSuccess: RatioValue;
  };
  publishRange: ImportPublishRange | null;
  /** 批次分析范围内公司清单（plan.md#3.5，2026-12-11 用户裁决，REQ-24/INV-11）：
   *  有效记录中软数智云企业（enterprise_track=1）清洗后企业名称精确去重升序（数据覆盖企业口径，不合并别名）；无=空数组 */
  analysisCompanies: string[];
  jobs: Page<ImportResultJobItem>;
}
