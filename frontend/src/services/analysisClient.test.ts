// Implements: [REQ-09] [REQ-15] [REQ-27] [AC-11] [AC-20] [AC-22] [AC-35] 查询与报告 Client 测试（tasks.md T212）
// 来源：spec.md#REQ-09/REQ-15/REQ-27、spec.md#AC-11/AC-20/AC-22/AC-35、plan.md#3.3 /analysis/**、/reports、plan.md#3.7 下载一致性。
// INV-13/14：同比/PP“XX.XX%”“+X.XX个百分点”为后端已格式化字符串透传，前端不重算。
// 契约唯一事实来源：contracts/analysis-query-view.sample.json、job-demand-view.sample.json、course-matching-view.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import querySample from '../../../contracts/analysis-query-view.sample.json';
import jobDemandSample from '../../../contracts/job-demand-view.sample.json';
import courseMatchingSample from '../../../contracts/course-matching-view.sample.json';
import { ApiError } from '../types/api';
import {
  exportReport,
  getCourseMatching,
  getJobDemand,
  queryAnalysis,
  toJobDemandDisplay,
  type JobDemandItem,
  type JobDemandView,
} from './analysisClient';
import { setFileSaver } from './httpClient';

interface FakeResponseOptions {
  status: number;
  jsonBody?: unknown;
  contentType?: string;
  blobBytes?: number;
  blobReadError?: Error;
}

function fakeResponse(options: FakeResponseOptions): Response {
  const headerMap: Record<string, string> = {};
  if (options.contentType !== undefined) headerMap['content-type'] = options.contentType;
  return {
    status: options.status,
    headers: {
      get: (name: string): string | null => headerMap[name.toLowerCase()] ?? null,
    },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      return JSON.parse('<html>not json</html>');
    },
    blob: async (): Promise<Blob> => {
      if (options.blobReadError) throw options.blobReadError;
      return new Blob([new Uint8Array(options.blobBytes ?? 0)]);
    },
  } as unknown as Response;
}

// 禁止未处理 Promise：失败必须显式上抛类型化 ApiError（plan.md#3.7 异常拦截）
async function captureError(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw new Error(`期望上抛 ApiError，实际为 ${String(error)}`);
  }
  throw new Error('期望上抛 ApiError，但调用成功返回');
}

function assertSameShape(expected: unknown, actual: unknown, path = '$'): void {
  if (Array.isArray(expected)) {
    expect(Array.isArray(actual), `${path} 应为数组`).toBe(true);
    const actualItems = actual as unknown[];
    expect(actualItems.length, `${path} 数组长度应与契约一致`).toBe(expected.length);
    expected.forEach((item, index) => assertSameShape(item, actualItems[index], `${path}[${index}]`));
    return;
  }
  if (typeof expected === 'object' && expected !== null) {
    expect(actual, `${path} 应为对象`).toBeTypeOf('object');
    expect(actual, `${path} 不应为空`).not.toBeNull();
    for (const [key, value] of Object.entries(expected)) {
      expect(actual, `${path}.${key} 应存在`).toHaveProperty(key);
      assertSameShape(value, (actual as Record<string, unknown>)[key], `${path}.${key}`);
    }
    return;
  }
  expect(typeof actual, `${path} 字段形态应与契约一致`).toBe(typeof expected);
}

const fetchMock = vi.fn();

describe('多维组合查询 [REQ-09] [AC-11]（plan.md#3.3 POST /analysis/query）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-11 组合条件查询：POST /api/analysis/query（维度+组合收窄条件），结果映射 AnalysisQueryView', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: querySample, contentType: 'application/json' }));

    const view = await queryAnalysis({
      dimension: 'jobName',
      filter: {
        from: '2026-01-01',
        to: '2026-12-31',
        enterpriseNames: ['示例科技有限公司'],
        cities: ['上海'],
        jobNames: ['Java开发'],
        standardTagIds: ['9001'],
      },
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/analysis/query');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({
      dimension: 'jobName',
      filter: {
        from: '2026-01-01',
        to: '2026-12-31',
        enterpriseNames: ['示例科技有限公司'],
        cities: ['上海'],
        jobNames: ['Java开发'],
        standardTagIds: ['9001'],
      },
    });
    expect(view.dimension).toBe('jobName');
    expect(view.items).toEqual([{ key: 'Java开发', count: 3 }]);
    expect(view.totalCount).toBe(3);
  });

  it('AC-11 无匹配数据：显式返回空清单 totalCount=0，不伪造结果（REQ-09 异常场景）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { dimension: 'city', items: [], totalCount: 0 }, contentType: 'application/json' }),
    );

    const view = await queryAnalysis({ dimension: 'city' });

    expect(view.items).toEqual([]);
    expect(view.totalCount).toBe(0);
  });
});

describe('岗位需求明细 [REQ-15] [AC-20] [AC-22]（plan.md#3.3 GET /analysis/jobs）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-20 岗位分页查询参数组装（filter 数组逗号拼接+分页），岗位精确分组降序结果映射 JobDemandView', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: jobDemandSample, contentType: 'application/json' }));

    const view: JobDemandView = await getJobDemand(
      {
        from: '2026-01-01',
        to: '2026-12-31',
        cities: ['上海', '苏州'],
        standardTagIds: ['9001'],
      },
      1,
      10,
    );

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/analysis/jobs');
    expect(parsed.searchParams.get('from')).toBe('2026-01-01');
    expect(parsed.searchParams.get('to')).toBe('2026-12-31');
    expect(parsed.searchParams.get('cities')).toBe('上海,苏州');
    expect(parsed.searchParams.get('standardTagIds')).toBe('9001');
    expect(parsed.searchParams.get('page')).toBe('1');
    expect(parsed.searchParams.get('size')).toBe('10');
    // AC-20：精确分组岗位明细（name/count/total/latest），totalCount=查询命中记录总数
    expect(view.jobs[0]).toEqual(jobDemandSample.jobs[0]);
    expect(view.totalCount).toBe(3);
    expect(view.hasMore).toBe(false);
  });
});

describe('JobDemandItem 同比/PP 映射 [REQ-15] [REQ-17] [AC-20] [AC-22]（INV-13/14 仅格式呈现不重算）', () => {
  const baseItem: JobDemandItem = {
    name: 'Java开发',
    count: 3,
    total: 2,
    latest: '2026-03-07 10:00:00',
    yearOnYear: { current: '3', baseline: '2', rate: '50.00%', comparisonAvailable: true },
  };

  it('AC-20 同比映射：rate“XX.XX%”为后端格式化字符串透传不重算', () => {
    expect(toJobDemandDisplay(baseItem).yearOnYear).toEqual({
      state: 'COMPARABLE',
      current: '3',
      baseline: '2',
      rate: '50.00%',
    });
  });

  it('REQ-17 同比/PP 后端格式化字符串（“XX.XX%”“+X.XX个百分点”）原样透传，不换算不重排', () => {
    const percentDisplay = toJobDemandDisplay(baseItem).yearOnYear;
    const ppDisplay = toJobDemandDisplay({
      ...baseItem,
      yearOnYear: { current: '3', baseline: '2', rate: '+5.00个百分点', comparisonAvailable: true },
    }).yearOnYear;

    expect(percentDisplay).toMatchObject({ state: 'COMPARABLE', rate: '50.00%' });
    expect(ppDisplay).toMatchObject({ state: 'COMPARABLE', rate: '+5.00个百分点' });
  });

  it('AC-22 零基期：展示本期数量与“暂无对比”，不得伪 0%', () => {
    const display = toJobDemandDisplay({
      ...baseItem,
      yearOnYear: { current: '5', baseline: '0', rate: null, comparisonAvailable: false },
    }).yearOnYear;

    expect(display).toEqual({ state: 'NO_COMPARISON', current: '5' });
    expect(JSON.stringify(display)).not.toContain('0.00%');
  });
});

describe('课程覆盖与缺口 [REQ-27] [AC-35]（plan.md#3.3 GET /analysis/course-matching）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-35 课程匹配查询（filter+课程体系可选）：覆盖、缺口、数据充分性映射', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: courseMatchingSample, contentType: 'application/json' }),
    );

    const view = await getCourseMatching({ standardTagIds: ['9002'] }, '7');

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/analysis/course-matching');
    expect(parsed.searchParams.get('standardTagIds')).toBe('9002');
    expect(parsed.searchParams.get('curriculumId')).toBe('7');
    expect(view.coveredTags[0]).toEqual({ standardTagId: '9002', tagName: 'MySQL', demandCount: 2 });
    expect(view.gapTags[0].tagName).toBe('Kubernetes');
    expect(view.dataSufficient).toBe(true);
  });

  it('AC-35 远程失败 503：显式上抛 ApiError，不伪造覆盖/缺口结论（plan.md#3.6）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 503,
        jsonBody: { code: 'SERVICE_UNAVAILABLE', message: '课程服务暂不可用', requestId: 'req-503', service: 'course-service' },
        contentType: 'application/json',
      }),
    );

    const error = await captureError(getCourseMatching());

    expect(error).toMatchObject({ code: 'SERVICE_UNAVAILABLE', status: 503, category: 'SERVICE_UNAVAILABLE' });
  });
});

describe('报告导出 [REQ-09] [AC-11]（plan.md#3.3 POST /reports；plan.md#3.7 下载一致性）', () => {
  const saver = vi.fn();

  beforeEach(() => {
    fetchMock.mockReset();
    saver.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    setFileSaver(saver);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-11 报告导出 docx：POST /api/reports（filter、format=docx 文件流），完整 200 才保存文件', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        blobBytes: 8,
      }),
    );

    const blob = await exportReport('docx', { from: '2026-01-01', to: '2026-12-31' });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/reports');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({
      filter: { from: '2026-01-01', to: '2026-12-31' },
      format: 'docx',
    });
    expect(blob.size).toBe(8);
    expect(saver).toHaveBeenCalledTimes(1);
    expect(saver.mock.calls[0][0]).toBeInstanceOf(Blob);
    expect(saver.mock.calls[0][1]).toBe('分析报告.docx');
  });

  it('AC-11 报告导出 pdf：format=pdf 双格式，完整 200 才保存文件', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, contentType: 'application/pdf', blobBytes: 4 }),
    );

    await exportReport('pdf');

    expect(JSON.parse(fetchMock.mock.calls[0][1].body as string)).toEqual({ format: 'pdf' });
    expect(saver).toHaveBeenCalledTimes(1);
    expect(saver.mock.calls[0][1]).toBe('分析报告.pdf');
  });

  it('AC-11 导出失败不得报告成功：非完整 200（500）读取 ApiError，不保存半成品', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 500,
        jsonBody: { error: '报告导出失败：渲染故障' },
        contentType: 'application/json',
      }),
    );

    const error = await captureError(exportReport('docx'));

    expect(error.status).toBe(500);
    expect(error.category).toBe('SERVER_ERROR');
    expect(saver).not.toHaveBeenCalled();
  });

  it('plan.md#3.7 非完整 200 不落文件：响应体截断/读取中断显式上抛，不保存', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        contentType: 'application/pdf',
        blobReadError: new Error('network interrupted'),
      }),
    );

    const error = await captureError(exportReport('pdf'));

    expect(error).toMatchObject({ code: 'NETWORK_ERROR', category: 'NETWORK_ERROR' });
    expect(saver).not.toHaveBeenCalled();
  });

  it('plan.md#3.7 校验响应类型：200 非文档流（JSON 业务体）不落文件，显式上抛', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { error: '导出失败' }, contentType: 'application/json' }),
    );

    const error = await captureError(exportReport('docx'));

    expect(error.category).toBe('DOWNLOAD_ERROR');
    expect(saver).not.toHaveBeenCalled();
  });
});

describe('类型契约 [plan.md#3.7]（contracts/*.sample.json 字段形态断言）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AnalysisQueryView 与 contracts/analysis-query-view.sample.json 字段形态一致', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: querySample, contentType: 'application/json' }));

    const view = await queryAnalysis({ dimension: 'jobName' });

    assertSameShape(querySample, view);
    expect(typeof view.items[0].key).toBe('string');
    expect(typeof view.items[0].count).toBe('number');
    expect(typeof view.totalCount).toBe('number');
  });

  it('JobDemandView 与 contracts/job-demand-view.sample.json 字段形态一致（ID/时间戳 String 序列化）', () => {
    const contractSample: JobDemandView = jobDemandSample;
    expect(typeof contractSample.jobs[0].name).toBe('string');
    expect(typeof contractSample.jobs[0].latest).toBe('string');
    expect(typeof contractSample.jobs[0].yearOnYear.rate).toBe('string');
    expect(typeof contractSample.jobs[0].yearOnYear.comparisonAvailable).toBe('boolean');
  });
});
