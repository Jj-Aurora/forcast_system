// Implements: [REQ-09] [REQ-15] [REQ-27] [AC-11] [AC-20] [AC-22] [AC-35] 分析域 Mock 端点契约测试（tasks.md T212/T213 配套）
// 来源：prototype-plan.md §6.1 DD-05（全虚构、刷新即重置）、§6.2 Mock 边界、§5 STATE-18/19/23；
// 端点与 services/analysisClient.ts 的 path 完全一致，经 mockApi 的 Mock 传输与 httpClient 真实链路验证
// （含筛选参数逗号拼接 → req.query 解析往返）。报告产物为占位文件（PD-06），失败态由 demoFailures 显式触发。
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { demoFailures, enableMockApi, registerMockRoutes } from '../mockApi';
import { analysisMockRoutes } from './analysisMock';
import type { JobDemandView, CourseMatchingView, AnalysisQueryView } from '../../services/analysisClient';
import { ApiError } from '../../types/api';

// httpClient 的 API_BASE_URL 在模块加载时读取 import.meta.env；浏览器按文档基址解析相对 /api 路径，
// jsdom 测试环境无文档基址，改用绝对基址后仍经 Mock 传输验证「Client path ↔ Mock 路由」往返契约
vi.stubEnv('VITE_API_BASE_URL', 'http://prototype.mock/api');

const { setFileSaver } = await import('../../services/httpClient');
const { exportReport, getCourseMatching, getJobDemand, queryAnalysis } = await import('../../services/analysisClient');

const savedFiles: Array<{ blob: Blob; fileName: string }> = [];

beforeAll(() => {
  registerMockRoutes(...analysisMockRoutes);
  enableMockApi();
  setFileSaver((blob, fileName) => {
    savedFiles.push({ blob, fileName });
  });
});

afterEach(() => {
  demoFailures['report-export'] = false;
  savedFiles.length = 0;
});

afterAll(() => {
  vi.unstubAllEnvs();
});

describe('分析域 Mock 端点 [REQ-09] [REQ-15] [REQ-27] [AC-11] [AC-20] [AC-35]（DD-05）', () => {
  it('AC-11/REQ-09 多维查询（POST /analysis/query）：按维度分组去重且 totalCount=命中记录数，无匹配→空数组不伪造', async () => {
    const view: AnalysisQueryView = await queryAnalysis({ dimension: 'jobName' });
    expect(view.items.length).toBeGreaterThan(0);
    expect(view.items[0].count).toBeGreaterThanOrEqual(view.items[1].count);
    // 分组即去重（不包含重复记录）
    expect(new Set(view.items.map((item) => item.key)).size).toBe(view.items.length);
    expect(view.totalCount).toBe(view.items.reduce((total, item) => total + item.count, 0));

    // STATE-19 无匹配：筛选自然触发，空数组显式返回
    const empty = await queryAnalysis({ dimension: 'jobName', filter: { jobNames: ['不存在岗位'] } });
    expect(empty.items).toEqual([]);
    expect(empty.totalCount).toBe(0);
  });

  it('AC-20/AC-22 岗位需求明细（GET /analysis/jobs）：分页与零基期「暂无对比」（STATE-18）', async () => {
    const page1: JobDemandView = await getJobDemand(undefined, 1, 3);
    expect(page1.jobs).toHaveLength(3);
    expect(page1.page).toBe(1);
    expect(page1.size).toBe(3);
    expect(page1.totalCount).toBe(11);
    expect(page1.hasMore).toBe(true);
    // 降序
    expect(page1.jobs[0].count).toBeGreaterThanOrEqual(page1.jobs[1].count);

    const all: JobDemandView = await getJobDemand(undefined, 1, 20);
    const zeroBaseline = all.jobs.find((job) => job.name === '大模型应用开发工程师');
    // STATE-18 零基期：rate=null/comparisonAvailable=false，本期值照常返回
    expect(zeroBaseline?.yearOnYear.comparisonAvailable).toBe(false);
    expect(zeroBaseline?.yearOnYear.rate).toBeNull();
    expect(Number(zeroBaseline?.yearOnYear.current)).toBeGreaterThan(0);

    // STATE-19 无匹配：空岗位列表
    const empty = await getJobDemand({ jobNames: ['不存在岗位'] }, 1, 10);
    expect(empty.jobs).toEqual([]);
    expect(empty.totalCount).toBe(0);
  });

  it('REQ-27/AC-35 课程匹配（GET /analysis/course-matching）：覆盖/缺口按标准技能标签、数据不足显式、curriculumId 收窄', async () => {
    const view: CourseMatchingView = await getCourseMatching();
    expect(view.coveredTags.map((tag) => tag.tagName)).toContain('MySQL');
    expect(view.gapTags.map((tag) => tag.tagName)).toContain('大模型应用开发');
    expect(view.dataSufficient).toBe(true);

    // curriculumId 收窄覆盖集合
    const narrowed = await getCourseMatching(undefined, 'cur-001');
    expect(narrowed.coveredTags.map((tag) => tag.tagName)).toEqual(['MySQL']);

    // AC-35 数据不足：命中有效岗位记录不足 → 明确提示，不伪造完整结论
    const weak = await getCourseMatching({ cities: ['长春'] });
    expect(weak.dataSufficient).toBe(false);
    expect(weak.dataSufficiencyNote).toContain('有效岗位样本不足');

    // STATE-19 无匹配：空数组不伪造
    const empty = await getCourseMatching({ jobNames: ['不存在岗位'] });
    expect(empty.coveredTags).toEqual([]);
    expect(empty.gapTags).toEqual([]);
  });

  it('AC-11 报告导出（POST /reports）：按 format 输出占位产物与正确 contentType；失败显式不报成功（STATE-23）', async () => {
    const docxBlob = await exportReport('docx');
    expect(savedFiles[0].fileName).toBe('分析报告.docx');
    expect(savedFiles[0].blob.type).toBe(
      'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    );
    expect(docxBlob.type).toBe('application/vnd.openxmlformats-officedocument.wordprocessingml.document');

    savedFiles.length = 0;
    const pdfBlob = await exportReport('pdf');
    expect(savedFiles[0].blob.type).toBe('application/pdf');
    expect(pdfBlob.type).toBe('application/pdf');

    // STATE-23 演示失败开关：导出失败显式上抛 ApiError，不落文件不报成功
    savedFiles.length = 0;
    demoFailures['report-export'] = true;
    const failure = exportReport('docx');
    await expect(failure).rejects.toBeInstanceOf(ApiError);
    await failure.catch((error: unknown) => {
      expect((error as ApiError).code).toBe('EXPORT_FAILED');
      expect((error as ApiError).message).toBe('分析报告导出失败：演示模拟失败');
    });
    expect(savedFiles).toHaveLength(0);
  });
});
