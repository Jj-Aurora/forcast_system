// Implements: [REQ-09] [REQ-15] [REQ-27] [AC-11] [AC-20] [AC-35] 查询与报告 Client（tasks.md T212/T213）
// 后端路由：data-service AnalysisQueryController/JobDemandController/CourseMatchingController/ReportController
// 实际 @RequestMapping + plan.md#3.3（/analysis/**、/reports，经网关 /api）。
// 报告导出（plan.md#3.3 POST /reports：filter、format=docx|pdf 文件流）仅完整成功响应才保存文件，
// 失败读取 ApiError 不落半成品（plan.md#3.7 下载一致性）。
// INV-13/14：同比/PP“XX.XX%”“+X.XX个百分点”为后端已格式化字符串透传，前端不重算。
// 类型契约唯一事实来源：contracts/analysis-query-view.sample.json、job-demand-view.sample.json、
// course-matching-view.sample.json。
import type { AnalysisFilter, ComparisonValue } from '../types/api';
import { toComparisonDisplay, type ComparisonDisplay } from './dashboardClient';
import { downloadFile, request } from './httpClient';

// —— 查询与报告 DTO（plan.md#3.5；字段与 contracts/*.sample.json 一致）——

/** 多维查询维度（REQ-09/AC-11：岗位名称/城市/企业/标准标签） */
export type AnalysisQueryDimension = 'jobName' | 'city' | 'company' | 'standardTag';

/** 多维组合查询请求（plan.md#3.3 POST /analysis/query：维度 + 组合收窄条件） */
export interface AnalysisQueryRequest {
  dimension: AnalysisQueryDimension;
  filter?: AnalysisFilter;
}

/** 多维查询结果（契约样例 contracts/analysis-query-view.sample.json） */
export interface AnalysisQueryView {
  dimension: AnalysisQueryDimension;
  items: Array<{ key: string; count: number }>;
  totalCount: number;
}

/** 岗位需求明细行（REQ-15/AC-20 基础清洗精确分组；契约样例 contracts/job-demand-view.sample.json） */
export interface JobDemandItem {
  name: string;
  count: number;
  total: number;
  latest: string | null;
  yearOnYear: ComparisonValue;
}

/** 岗位需求明细页（plan.md#3.3 岗位明细页；totalCount=查询命中记录总数） */
export interface JobDemandView {
  jobs: JobDemandItem[];
  page: number;
  size: number;
  totalCount: number;
  hasMore: boolean;
}

/** 课程匹配条目（契约样例 contracts/course-matching-view.sample.json） */
export interface CourseMatchingItem {
  standardTagId: string;
  tagName: string;
  demandCount: number;
}

/** 课程覆盖与缺口（REQ-27/AC-35：覆盖、缺口、数据充分性） */
export interface CourseMatchingView {
  coveredTags: CourseMatchingItem[];
  gapTags: CourseMatchingItem[];
  dataSufficient: boolean;
  dataSufficiencyNote: string;
}

/** 报告导出格式（REQ-09/AC-11：固定分析报告模板导出 Word 或 PDF） */
export type ReportFormat = 'docx' | 'pdf';

/** 筛选条件 → 查询参数（plan.md#3.3；数组按逗号拼接供 @RequestParam List<String> 解析） */
function toQuery(params: Record<string, unknown>): Record<string, string> | undefined {
  const query: Record<string, string> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined) continue;
    query[key] = Array.isArray(value) ? value.join(',') : String(value);
  }
  return Object.keys(query).length > 0 ? query : undefined;
}

// Implements: [REQ-09] [AC-11] 多维组合查询：仅使用有效正式数据，无结果显式返回空清单不伪造
export function queryAnalysis(input: AnalysisQueryRequest): Promise<AnalysisQueryView> {
  return request<AnalysisQueryView>({ path: 'analysis/query', method: 'POST', body: input });
}

// Implements: [REQ-15] [AC-20] 岗位需求明细：基础清洗精确分组、降序、同比（不合并同义/别名，无紧缺指数/状态）
export function getJobDemand(filter?: AnalysisFilter, page?: number, size?: number): Promise<JobDemandView> {
  return request<JobDemandView>({ path: 'analysis/jobs', query: toQuery({ ...filter, page, size }) });
}

// Implements: [REQ-27] [AC-35] 课程覆盖与缺口：filter、课程体系可选（curriculumId，ID String 序列化）
export function getCourseMatching(filter?: AnalysisFilter, curriculumId?: string): Promise<CourseMatchingView> {
  return request<CourseMatchingView>({ path: 'analysis/course-matching', query: toQuery({ ...filter, curriculumId }) });
}

const REPORT_CONTENT_TYPES: Record<ReportFormat, string> = {
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  pdf: 'application/pdf',
};

// Implements: [REQ-09] [AC-11] 固定分析报告导出（docx/pdf 文件流）：导出失败不得报告成功、不落半成品（plan.md#3.7 下载一致性）
export function exportReport(format: ReportFormat, filter?: AnalysisFilter): Promise<Blob> {
  return downloadFile({
    path: 'reports',
    method: 'POST',
    body: { filter, format },
    fileName: `分析报告.${format}`,
    expectedContentType: REPORT_CONTENT_TYPES[format],
  });
}

// —— 展示映射（INV-13/14 仅格式呈现不重算：“XX.XX%”“+X.XX个百分点”为后端格式化字符串透传）——

/** 岗位需求行展示（REQ-15/AC-20/AC-22）：同比可比时透传后端格式化 rate；零基期展示本期值与“暂无对比” */
export interface JobDemandDisplay {
  name: string;
  count: number;
  total: number;
  latest: string | null;
  yearOnYear: ComparisonDisplay;
}

export function toJobDemandDisplay(item: JobDemandItem): JobDemandDisplay {
  return {
    name: item.name,
    count: item.count,
    total: item.total,
    latest: item.latest,
    yearOnYear: toComparisonDisplay(item.yearOnYear),
  };
}
