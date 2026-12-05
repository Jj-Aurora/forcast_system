// Implements: [REQ-09] [AC-11] 多维查询与报告页组件测试（tasks.md T309，测试先行）
// 来源：spec.md#REQ-09/AC-11（组合条件查询结果符合筛选条件且不含重复记录；固定分析报告模板导出 Word/PDF；
// 无结果时明确显示无匹配数据不得伪造结果；导出失败不得报告成功）、
// spec.md#REQ-15/AC-20（岗位需求明细精确分组降序、同比）、spec.md#AC-22（零基期展示本期值与“暂无对比”）、
// plan.md#3.1（统一筛选、各区块独立 loading/error/empty）、plan.md#3.7（下载一致性：导出失败不报成功）。
// 组件测试 mock Client 层（analysisClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import querySampleJson from '../../../../contracts/analysis-query-view.sample.json';
import jobSampleJson from '../../../../contracts/job-demand-view.sample.json';
import { ApiError } from '../../types/api';
import type {
  AnalysisQueryView,
  JobDemandView,
  ReportFormat,
} from '../../services/analysisClient';
import { exportReport, getJobDemand, queryAnalysis } from '../../services/analysisClient';
import AnalysisView from './AnalysisView.vue';

vi.mock('../../services/analysisClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/analysisClient')>();
  return {
    ...actual,
    queryAnalysis: vi.fn(),
    getJobDemand: vi.fn(),
    exportReport: vi.fn(),
  };
});

const queryAnalysisMock = vi.mocked(queryAnalysis);
const getJobDemandMock = vi.mocked(getJobDemand);
const exportReportMock = vi.mocked(exportReport);

const querySample = querySampleJson as unknown as AnalysisQueryView;
const jobSample = jobSampleJson as unknown as JobDemandView;

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function queryFixture(mutate?: (view: AnalysisQueryView) => void): AnalysisQueryView {
  const view = clone(querySample);
  mutate?.(view);
  return view;
}

function jobPage(mutate?: (view: JobDemandView) => void): JobDemandView {
  const view = clone(jobSample);
  mutate?.(view);
  return view;
}

function mountView(): VueWrapper {
  return mount(AnalysisView);
}

describe('多维查询与报告页 [REQ-09] [AC-11]（tasks.md T309/T310）', () => {
  beforeEach(() => {
    queryAnalysisMock.mockReset();
    getJobDemandMock.mockReset();
    exportReportMock.mockReset();
    queryAnalysisMock.mockResolvedValue(queryFixture());
    getJobDemandMock.mockResolvedValue(jobPage());
    exportReportMock.mockResolvedValue(new Blob(['report']));
  });

  it('AC-11 组合条件查询：时间、企业、区域、岗位、技能组合条件收窄，结果按筛选条件展示（spec.md#AC-11）', async () => {
    queryAnalysisMock.mockResolvedValue(
      queryFixture((view) => {
        view.dimension = 'city';
        view.items = [
          { key: '长春', count: 12 },
          { key: '吉林', count: 5 },
        ];
        view.totalCount = 17;
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="filter-from"]').setValue('2026-01-01');
    await wrapper.get('[data-test="filter-to"]').setValue('2026-06-30');
    await wrapper.get('[data-test="filter-enterprises"]').setValue('甲公司, 乙公司');
    await wrapper.get('[data-test="filter-cities"]').setValue('长春');
    await wrapper.get('[data-test="filter-jobs"]').setValue('Java开发');
    await wrapper.get('[data-test="filter-tags"]').setValue('21,22');
    await wrapper.get('[data-test="dimension-select"]').setValue('city');
    await wrapper.get('[data-test="query-button"]').trigger('click');
    await flushPromises();

    // 组合条件整体下发（plan.md#3.3 POST /analysis/query：维度 + 组合收窄条件）
    expect(queryAnalysisMock).toHaveBeenLastCalledWith({
      dimension: 'city',
      filter: {
        from: '2026-01-01',
        to: '2026-06-30',
        enterpriseNames: ['甲公司', '乙公司'],
        cities: ['长春'],
        jobNames: ['Java开发'],
        standardTagIds: ['21', '22'],
      },
    });
    const section = wrapper.get('[data-test="query-section"]').text();
    expect(section).toContain('长春');
    expect(section).toContain('12');
    expect(section).toContain('共 17 条');
    // 统一筛选：岗位分页响应同一筛选（plan.md#3.1）
    expect(getJobDemandMock).toHaveBeenLastCalledWith(
      expect.objectContaining({ cities: ['长春'], standardTagIds: ['21', '22'] }),
      1,
      10,
    );
  });

  it('AC-11 无匹配数据明确显示不伪造：查询无结果显示无匹配数据，不伪造结果（tasks.md T309 完成判据）', async () => {
    queryAnalysisMock.mockResolvedValue({ dimension: 'jobName', items: [], totalCount: 0 });
    getJobDemandMock.mockResolvedValue(
      jobPage((view) => {
        view.jobs = [];
        view.totalCount = 0;
        view.hasMore = false;
      }),
    );
    const wrapper = mountView();
    await flushPromises();
    await wrapper.get('[data-test="query-button"]').trigger('click');
    await flushPromises();

    // 无结果时明确显示无匹配数据，不得伪造结果（spec.md#REQ-09 异常场景）
    const section = wrapper.get('[data-test="query-section"]').text();
    expect(section).toContain('无匹配数据');
    expect(wrapper.findAll('[data-test="query-row"]')).toHaveLength(0);
    expect(section).not.toContain('Java开发');
    // 岗位明细空态同样显式，不伪造行
    expect(wrapper.get('[data-test="jobs-section"]').text()).toContain('暂无岗位数据');
    expect(wrapper.findAll('[data-test="job-row"]')).toHaveLength(0);
  });

  it('AC-20 岗位分页：按页加载岗位需求明细，精确分组同比透传、零基期暂无对比（AC-22）', async () => {
    const page1 = jobPage((view) => {
      view.jobs = [
        {
          name: 'Java开发',
          count: 3,
          total: 2,
          latest: '2026-03-07 10:00:00',
          yearOnYear: { current: '3', baseline: '2', rate: '50.00%', comparisonAvailable: true },
        },
        {
          name: '前端开发',
          count: 2,
          total: 1,
          latest: null,
          yearOnYear: { current: '2', baseline: null, rate: null, comparisonAvailable: false },
        },
      ];
      view.page = 1;
      view.size = 10;
      view.totalCount = 12;
      view.hasMore = true;
    });
    const page2 = jobPage((view) => {
      view.jobs = [
        {
          name: '测试工程师',
          count: 1,
          total: 1,
          latest: '2026-02-01 09:00:00',
          yearOnYear: { current: '1', baseline: '1', rate: '0.00%', comparisonAvailable: true },
        },
      ];
      view.page = 2;
      view.size = 10;
      view.totalCount = 12;
      view.hasMore = false;
    });
    getJobDemandMock.mockResolvedValueOnce(page1).mockResolvedValueOnce(page2).mockResolvedValue(page1);
    const wrapper = mountView();
    await flushPromises();

    expect(getJobDemandMock).toHaveBeenCalledWith(undefined, 1, 10);
    let section = wrapper.get('[data-test="jobs-section"]').text();
    expect(section).toContain('Java开发');
    expect(section).toContain('同比：50.00%');
    // 零基期展示本期值与“暂无对比”，不得显示 0%（spec.md#AC-22）
    expect(section).toContain('暂无对比');
    expect(section).toContain('第 1 页');
    expect(wrapper.find('[data-test="jobs-prev"]').attributes('disabled')).toBeDefined();

    await wrapper.get('[data-test="jobs-next"]').trigger('click');
    await flushPromises();

    expect(getJobDemandMock).toHaveBeenLastCalledWith(undefined, 2, 10);
    section = wrapper.get('[data-test="jobs-section"]').text();
    expect(section).toContain('测试工程师');
    expect(section).not.toContain('Java开发');
    expect(section).toContain('第 2 页');
  });

  it('AC-11 报告导出交互：固定模板导出 Word/PDF，按查询条件收窄并报告成功（spec.md#AC-11）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="filter-cities"]').setValue('长春');
    await wrapper.get('[data-test="query-button"]').trigger('click');
    await flushPromises();

    await wrapper.get('[data-test="report-format"]').setValue('pdf');
    await wrapper.get('[data-test="export-button"]').trigger('click');
    await flushPromises();

    // 报告内容可按查询条件收窄（spec.md#REQ-09：报告内容取自全部导入数据汇总，可按查询条件收窄）
    expect(exportReportMock).toHaveBeenCalledWith('pdf', expect.objectContaining({ cities: ['长春'] }));
    expect(wrapper.find('[data-test="export-success"]').exists()).toBe(true);
    expect(wrapper.text()).toContain('导出成功');
  });

  it('AC-11 导出失败不报成功（T310 完成判据）：失败显式提示且无成功反馈（spec.md#REQ-09 导出失败不得报告成功）', async () => {
    exportReportMock.mockRejectedValue(
      new ApiError(
        { code: 'SERVICE_UNAVAILABLE', message: '报告生成服务暂不可用', requestId: 'req-503', service: 'data-service' },
        503,
        'SERVICE_UNAVAILABLE',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="export-button"]').trigger('click');
    await flushPromises();

    // 失败显式且 503 显式分类（plan.md#3.7 错误反馈），不报成功
    const error = wrapper.get('[data-test="export-error"]').text();
    expect(error).toContain('服务暂不可用');
    expect(error).toContain('报告生成服务暂不可用');
    expect(wrapper.find('[data-test="export-success"]').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('导出成功');
  });

  it('AC-11 查询失败显式（禁吞错）：失败显示错误，不显示伪造的无匹配数据', async () => {
    queryAnalysisMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '查询服务暂不可用', requestId: 'req-1', service: 'data-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="query-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="query-error"]').text()).toContain('查询服务暂不可用');
    expect(wrapper.find('[data-test="query-empty"]').exists()).toBe(false);
    expect(wrapper.findAll('[data-test="query-row"]')).toHaveLength(0);
  });

  it('报告格式词表固定 Word/PDF（spec.md#REQ-09 固定分析报告模板导出 Word 或 PDF）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const options = wrapper.get('[data-test="report-format"]').findAll('option');
    expect(options.map((option) => option.text())).toEqual(['Word', 'PDF']);
    expect(options.map((option) => option.attributes('value'))).toEqual(['docx', 'pdf'] satisfies ReportFormat[]);
  });
});
