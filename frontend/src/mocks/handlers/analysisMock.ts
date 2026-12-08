// DD-05 多维查询与报告 Mock（prototype-plan.md §6.1 DD-05 / §6.2「审计/日志/导出：Mock 日志与占位导出」）。
// 演示边界（PD-06）：报告产物为占位文件（固定分析报告模板章节占位），不生成真实 Word/PDF；
// 失败态由页面「原型演示控制（模拟）」开关（demoFailures['report-export']）显式触发（STATE-23）。
// 边界样例：STATE-17 默认数据充足、口径呈现；STATE-18 零基期（岗位同比基期为 0 →「暂无对比」）；
// STATE-19 无匹配由筛选自然触发（无匹配→空数组，不伪造）；REQ-27/AC-35 课程覆盖与缺口含数据充分性。
import type { MockRequest, MockResult, MockRoute } from '../types';
import type {
  AnalysisQueryDimension,
  AnalysisQueryView,
  CourseMatchingItem,
  CourseMatchingView,
  JobDemandItem,
  JobDemandView,
} from '../../services/analysisClient';
import { blobResult, demoFailures, errorResult, jsonResult } from '../mockApi';
import {
  comparisonOf,
  coveredTagIdsOf,
  DEMO_JOB_BASELINES,
  DEMO_SKILL_TAGS,
  matchingPostings,
  parseFilterBody,
  parseFilterQuery,
  parsePaging,
  type DemoFilter,
  type DemoPosting,
} from '../data/analysisDemoData';

function demandTotal(postings: DemoPosting[]): number {
  return postings.reduce((total, posting) => total + posting.demandCount, 0);
}

function latestPublishTime(postings: DemoPosting[]): string | null {
  // 发布时间缺失记录 latest=null（STATE-22），不以伪时间冒充
  const times = postings
    .map((posting) => posting.publishTime)
    .filter((time): time is string => time !== null)
    .sort();
  return times.length > 0 ? times[times.length - 1] : null;
}

// —— 岗位需求明细（REQ-15/AC-20；契约样例 contracts/job-demand-view.sample.json）——

function jobsHandler(req: MockRequest): MockResult {
  const paging = parsePaging(req.query);
  if (paging === null) return errorResult(400, 'INVALID_ARGUMENT', 'page/size 参数非法');
  const matched = matchingPostings(parseFilterQuery(req.query));
  const rows: JobDemandItem[] = [...new Set(matched.map((posting) => posting.jobName))]
    .map((name) => {
      const rowsOfJob = matched.filter((posting) => posting.jobName === name);
      const count = demandTotal(rowsOfJob);
      const baseline = DEMO_JOB_BASELINES[name];
      return {
        name,
        count,
        total: count + (baseline?.priorTotal ?? 0),
        latest: latestPublishTime(rowsOfJob),
        // STATE-18 零基期（如「大模型应用开发工程师」）：rate=null/comparisonAvailable=false →「暂无对比」
        yearOnYear: comparisonOf(count, baseline?.priorYearCount ?? 0),
      };
    })
    // 基础清洗精确分组、按数量降序（不合并同义/别名，不展示紧缺指数/状态）
    .sort((a, b) => b.count - a.count);
  const view: JobDemandView = {
    jobs: rows.slice((paging.page - 1) * paging.size, paging.page * paging.size),
    page: paging.page,
    size: paging.size,
    totalCount: rows.length,
    hasMore: paging.page * paging.size < rows.length,
  };
  return jsonResult(view);
}

// —— 多维组合查询（REQ-09/AC-11；契约样例 contracts/analysis-query-view.sample.json）——

const QUERY_DIMENSIONS: readonly AnalysisQueryDimension[] = ['jobName', 'city', 'company', 'standardTag'];

function queryKeys(posting: DemoPosting, dimension: AnalysisQueryDimension): string[] {
  if (dimension === 'jobName') return [posting.jobName];
  if (dimension === 'city') return [posting.city];
  if (dimension === 'company') return [posting.enterpriseName];
  return posting.standardTagIds.map((tagId) => DEMO_SKILL_TAGS.find((tag) => tag.tagId === tagId)?.tagName ?? tagId);
}

function queryHandler(req: MockRequest): MockResult {
  const body = (req.body ?? {}) as { dimension?: unknown; filter?: unknown };
  const dimension = body.dimension;
  if (typeof dimension !== 'string' || !QUERY_DIMENSIONS.includes(dimension as AnalysisQueryDimension)) {
    return errorResult(400, 'INVALID_ARGUMENT', 'dimension 仅支持 jobName/city/company/standardTag');
  }
  const matched = matchingPostings(parseFilterBody(body.filter));
  const counts = new Map<string, number>();
  for (const posting of matched) {
    for (const key of queryKeys(posting, dimension as AnalysisQueryDimension)) {
      counts.set(key, (counts.get(key) ?? 0) + posting.demandCount);
    }
  }
  const items = [...counts.entries()]
    .map(([key, count]) => ({ key, count }))
    .sort((a, b) => b.count - a.count);
  const view: AnalysisQueryView = {
    dimension: dimension as AnalysisQueryDimension,
    // 按维度键分组即去重（AC-11 不含重复记录）；STATE-19 无匹配 → 空数组不伪造
    items,
    totalCount: items.reduce((total, item) => total + item.count, 0),
  };
  return jsonResult(view);
}

// —— 课程覆盖与缺口（REQ-27/AC-35；契约样例 contracts/course-matching-view.sample.json）——

/** 数据充分性阈值（演示口径）：命中有效岗位记录少于 3 条不足以形成完整匹配结论（AC-35） */
const DATA_SUFFICIENCY_MIN_RECORDS = 3;

function courseMatchingHandler(req: MockRequest): MockResult {
  const filter: DemoFilter = parseFilterQuery(req.query);
  const curriculumId = req.query.get('curriculumId')?.trim() || undefined;
  const matched = matchingPostings(filter);
  if (matched.length === 0) {
    // STATE-19 无匹配：空数组不伪造覆盖/缺口结论
    return jsonResult({
      coveredTags: [],
      gapTags: [],
      dataSufficient: false,
      dataSufficiencyNote: '筛选条件下无有效岗位样本',
    } satisfies CourseMatchingView);
  }
  const demandByTag = new Map<string, number>();
  for (const posting of matched) {
    for (const tagId of posting.standardTagIds) {
      demandByTag.set(tagId, (demandByTag.get(tagId) ?? 0) + posting.demandCount);
    }
  }
  const items: CourseMatchingItem[] = [...demandByTag.entries()]
    .map(([standardTagId, demandCount]) => ({
      standardTagId,
      tagName: DEMO_SKILL_TAGS.find((tag) => tag.tagId === standardTagId)?.tagName ?? standardTagId,
      demandCount,
    }))
    .sort((a, b) => b.demandCount - a.demandCount);
  const coveredIds = new Set(coveredTagIdsOf(curriculumId));
  const view: CourseMatchingView = {
    // 按相同标准技能标签匹配岗位需求与课程技能知识点关联（REQ-27）
    coveredTags: items.filter((item) => coveredIds.has(item.standardTagId)),
    gapTags: items.filter((item) => !coveredIds.has(item.standardTagId)),
    dataSufficient: matched.length >= DATA_SUFFICIENCY_MIN_RECORDS,
    dataSufficiencyNote:
      matched.length >= DATA_SUFFICIENCY_MIN_RECORDS
        ? ''
        : `有效岗位样本不足：当前筛选仅命中 ${matched.length} 条有效岗位记录`,
  };
  return jsonResult(view);
}

// —— 分析报告导出（REQ-09/AC-11：固定分析报告模板 Word/PDF 占位产物）——

const REPORT_CONTENT_TYPES = {
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  pdf: 'application/pdf',
} as const;

const REPORT_PLACEHOLDER_TEXT = [
  '演示环境产物为占位（prototype-plan.md PD-06），不生成真实文件。',
  '固定分析报告模板章节占位：封面（报告标题、年份、编制单位、密级标识）；',
  '元信息（版本、发布编号、摘要、覆盖范围、生成时间、评审状态）；',
  '建设成效指标卡（年度汇总报告、建议采纳执行率、课程更新完成率）；年度关键结论列表。',
].join('\n');

function reportsHandler(req: MockRequest): MockResult {
  // STATE-23/AC-11 导出失败显式：失败不得报告成功（页面开关驱动，刷新即恢复默认）
  if (demoFailures['report-export']) {
    return errorResult(500, 'EXPORT_FAILED', '分析报告导出失败：演示模拟失败');
  }
  const body = (req.body ?? {}) as { format?: unknown };
  const format = body.format;
  if (format !== 'docx' && format !== 'pdf') {
    return errorResult(400, 'INVALID_ARGUMENT', 'format 仅支持 docx 或 pdf');
  }
  const contentType = REPORT_CONTENT_TYPES[format];
  return blobResult(new Blob([REPORT_PLACEHOLDER_TEXT], { type: contentType }), contentType);
}

export const analysisMockRoutes: MockRoute[] = [
  { method: 'GET', pattern: 'analysis/jobs', handler: jobsHandler },
  { method: 'POST', pattern: 'analysis/query', handler: queryHandler },
  { method: 'GET', pattern: 'analysis/course-matching', handler: courseMatchingHandler },
  { method: 'POST', pattern: 'reports', handler: reportsHandler },
];
