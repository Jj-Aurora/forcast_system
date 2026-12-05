// Implements: [REQ-05] [REQ-07] [REQ-08] [AC-07] [AC-42] [AC-43] 导入任务 Client 测试（tasks.md T208，Mock 交互断言）
// 来源：spec.md#REQ-05/REQ-07/REQ-08、spec.md#AC-07/AC-42/AC-43、plan.md#3.3 导入 API、plan.md#3.5。
// 契约唯一事实来源：contracts/import-task-view.sample.json、import-result-view.sample.json、tagging-task-view.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import taskSample from '../../../contracts/import-task-view.sample.json';
import resultSample from '../../../contracts/import-result-view.sample.json';
import taggingSample from '../../../contracts/tagging-task-view.sample.json';
import { ApiError } from '../types/api';
import type {
  ImportMappingItem,
  ImportResultView,
  ImportTaskView,
  MatchMethod,
  MappingStatus,
  TaggingTaskView,
} from '../types/import';
import {
  confirmImportTask,
  getImportResult,
  getImportTask,
  listImportTasks,
  listTaggingTasks,
  retryImportAnalysis,
  MATCH_METHOD_LABELS,
  MAPPING_STATUS_LABELS,
  matchMethodFromLabel,
  matchMethodLabel,
  mappingStatusFromLabel,
  mappingStatusLabel,
} from './importClient';

function fakeResponse(options: { status: number; jsonBody?: unknown }): Response {
  return {
    status: options.status,
    headers: { get: (): string | null => null },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      throw new SyntaxError('Unexpected end of JSON input');
    },
  } as unknown as Response;
}

async function captureError(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw new Error(`期望上抛 ApiError，实际为 ${String(error)}`);
  }
  throw new Error('期望上抛 ApiError，但调用成功返回');
}

// 字段形态断言（plan.md#3.7 类型契约）：typed 实际值与契约样例逐字段形态一致（httpClient.test.ts 同款）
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

/** 人工确认映射项（AC-07 人工匹配、已确认） */
function manualMapping(): ImportMappingItem {
  return {
    sourceHeader: '城市备注',
    sourceSample: '北京·海淀区',
    systemField: 'city',
    matchMethod: 'MANUAL',
    status: 'CONFIRMED',
    diagnostic: null,
  };
}

const fetchMock = vi.fn();

describe('导入任务 Client Mock 交互 [REQ-05] [REQ-07]（plan.md#3.3 导入 API）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-07 任务列表：GET /api/imports（六态、时间、分页）返回导入任务页', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { items: [taskSample], page: 1, size: 10, total: 1 } }),
    );

    const page = await listImportTasks({ importStatus: 'PENDING', from: '2026-12-01', to: '2026-12-04', page: 1, size: 10 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/imports');
    expect(parsed.searchParams.get('importStatus')).toBe('PENDING');
    expect(parsed.searchParams.get('from')).toBe('2026-12-01');
    expect(parsed.searchParams.get('to')).toBe('2026-12-04');
    expect(parsed.searchParams.get('page')).toBe('1');
    expect(parsed.searchParams.get('size')).toBe('10');
    expect(page.items[0].id).toBe('10086');
    expect(page.total).toBe(1);
  });

  it('AC-07 详情与确认数据：GET /api/imports/{id} 返回表头、首行、待确认记录摘要和预匹配结果（REQ-05）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taskSample }));

    const task = await getImportTask('10086');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/10086');
    expect(init.method).toBe('GET');
    expect(task.confirmation?.sourceHeaders).toEqual(taskSample.confirmation.sourceHeaders);
    expect(task.confirmation?.firstRow).toEqual(taskSample.confirmation.firstRow);
    expect(task.confirmation?.rawRecordCount).toBe(3421);
    expect(task.confirmation?.mappings).toHaveLength(5);
  });

  it('AC-07 确认数据提交：POST /api/imports/{id}/confirmation（映射项、版本）转为已处理（REQ-05）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { importStatus: 'PROCESSED' } }));

    const result = await confirmImportTask('10086', { mappings: [manualMapping()], version: 1 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/10086/confirmation');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ mappings: [manualMapping()], version: 1 });
    // 人工确认成功后任务状态先改为“已处理”（spec.md#REQ-05）
    expect(result.importStatus).toBe('PROCESSED');
  });

  it('AC-42 打标子任务独立查询：GET /api/imports/{id}/tagging-tasks，与导入任务分开跟踪（REQ-07）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taggingSample }));

    const tasks = await listTaggingTasks('10086');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/10086/tagging-tasks');
    expect(init.method).toBe('GET');
    expect(tasks).toHaveLength(5);
  });

  it('AC-10 失败重试：POST /api/imports/{id}/analysis（版本 → 202 打标任务集合），仅重试失败/未完成 AI 环节（REQ-08）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 202, jsonBody: taggingSample }));

    const tasks = await retryImportAnalysis('10086', 1);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/10086/analysis');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ version: 1 });
    expect(tasks).toHaveLength(5);
  });

  it('AC-43 结果面板：GET /api/imports/{id}/results（计数/比率/岗位分页），比率后端格式化字符串透传', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: resultSample }));

    const result = await getImportResult('10086', { page: 1, size: 10 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/10086/results?page=1&size=10');
    expect(init.method).toBe('GET');
    expect(result.counts).toEqual({ raw: 5, valid: 3, duplicate: 1, discarded: 1, softwareRelated: 2 });
    // INV-13/14 前端不重算：比率按后端已格式化字符串透传
    expect(result.rates.valid.value).toBe('60.00%');
    expect(result.rates.aiTaggingSuccess.value).toBe('100.00%');
    expect(result.jobs.items).toHaveLength(3);
    expect(result.jobs.total).toBe(5);
  });

  it('远程失败显式上抛 ApiError（禁吞错）：任务详情 404', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 404,
        jsonBody: { code: 'NOT_FOUND', message: '导入任务不存在：40404', requestId: 'req-404', service: 'data-service' },
      }),
    );

    const error = await captureError(getImportTask('40404'));

    expect(error).toMatchObject({ code: 'NOT_FOUND', status: 404 });
  });
});

describe('导入字段映射枚举转换 [REQ-05] [AC-07]（spec.md 术语表“导入字段映射”）', () => {
  const matchMethodCases: Array<[MatchMethod, string]> = [
    ['CACHE', '缓存匹配'],
    ['EXACT', '完全匹配'],
    ['DICTIONARY', '字典匹配'],
    ['AI_SEMANTIC', 'AI 语义匹配'],
    ['MANUAL', '人工匹配'],
  ];
  const mappingStatusCases: Array<[MappingStatus, string]> = [
    ['PENDING_CONFIRMATION', '待确认'],
    ['CONFIRMED', '已确认'],
    ['UNMAPPED', '未映射'],
  ];

  it('AC-07 五匹配方式 ↔ 后端枚举表驱动双向转换（缓存匹配/完全匹配/字典匹配/AI 语义匹配/人工匹配）', () => {
    expect(MATCH_METHOD_LABELS).toEqual(Object.fromEntries(matchMethodCases));
    for (const [method, label] of matchMethodCases) {
      expect(matchMethodLabel(method)).toBe(label);
      expect(matchMethodFromLabel(label)).toBe(method);
    }
  });

  it('AC-07 三处理状态 ↔ 后端枚举表驱动双向转换（待确认/已确认/未映射）', () => {
    expect(MAPPING_STATUS_LABELS).toEqual(Object.fromEntries(mappingStatusCases));
    for (const [status, label] of mappingStatusCases) {
      expect(mappingStatusLabel(status)).toBe(label);
      expect(mappingStatusFromLabel(label)).toBe(status);
    }
  });

  it('AC-07 契约样例枚举取值均在词表内，未映射行 matchMethod=null 且不被静默忽略', () => {
    const mappings = taskSample.confirmation.mappings;
    for (const item of mappings) {
      if (item.matchMethod !== null) {
        expect(Object.keys(MATCH_METHOD_LABELS), `匹配方式应在五方式词表内：${item.matchMethod}`).toContain(item.matchMethod);
      }
      expect(Object.keys(MAPPING_STATUS_LABELS), `处理状态应在三状态词表内：${item.status}`).toContain(item.status);
    }
    // 未匹配字段不被静默忽略：行保留且带诊断（AC-07）
    const unmappedRows = mappings.filter((item) => item.status === 'UNMAPPED');
    expect(unmappedRows).toHaveLength(1);
    expect(unmappedRows[0].matchMethod).toBeNull();
    expect(matchMethodLabel(null)).toBeNull();
    expect(unmappedRows[0].diagnostic).toBe('标准字段未覆盖，待人工确认');
  });

  it('AC-07 词表外取值显式抛错（失败显式，禁静默归类）', () => {
    expect(() => matchMethodFromLabel('模糊匹配')).toThrow(/词表外/);
    expect(() => mappingStatusFromLabel('已跳过')).toThrow(/词表外/);
  });
});

describe('失败诊断展示数据 [REQ-08] [AC-42]（诊断字段显式透出）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-42 打标子任务失败诊断显式透出：不置默认结果、不伪装成功', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taggingSample }));

    const tasks = await listTaggingTasks('10086');

    const failed = tasks.find((task: TaggingTaskView) => task.status === 'FAILED');
    expect(failed?.succeeded).toBe(1);
    expect(failed?.failed).toBe(2);
    // 诊断字段（含 requestId/超时信息）原样透出供页面展示
    expect(failed?.diagnostic).toBe('AI 服务调用超时（ai-service，requestId=abc123，read timeout 120s）');
  });

  it('AC-43 结果面板失败诊断显式透出：岗位诊断与任务异常原因字段保留', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: resultSample }));

    const result = await getImportResult('10086', {});

    // 岗位级诊断（薪资/发布日期缺失标记）显式透出，null 不吞字段
    expect(result.jobs.items.map((job) => job.diagnostic)).toEqual(['薪资', null, '发布日期']);
    expect(result.jobs.items[2].status).toBe('DISCARDED');
    // 任务异常原因字段保留（REQ-07 结果面板字段：异常原因）
    expect('exceptionReason' in result.task).toBe(true);
  });

  it('REQ-05 预映射诊断显式透出：确认数据诊断字段保留（禁吞错）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taskSample }));

    const task = await getImportTask('10086');

    expect('diagnostic' in (task.confirmation ?? {})).toBe(true);
    expect(task.confirmation?.mappings[4].diagnostic).toBe('标准字段未覆盖，待人工确认');
  });
});

describe('类型契约 [plan.md#3.7]（唯一事实来源 contracts/*.sample.json 字段形态断言）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('ImportTaskView 与 contracts/import-task-view.sample.json 字段形态一致（ID/时间戳 String 序列化）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taskSample }));

    const task: ImportTaskView = await getImportTask('10086');

    assertSameShape(taskSample, task);
    expect(typeof task.id).toBe('string');
    expect(typeof task.createdAt).toBe('string');
    expect(typeof task.version).toBe('number');
  });

  it('ImportResultView 与 contracts/import-result-view.sample.json 字段形态一致', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: resultSample }));

    const result: ImportResultView = await getImportResult('10086', {});

    assertSameShape(resultSample, result);
    expect(typeof result.jobs.items[0].rawRecordId).toBe('string');
  });

  it('TaggingTaskView 与 contracts/tagging-task-view.sample.json 字段形态一致', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taggingSample }));

    const tasks: TaggingTaskView[] = await listTaggingTasks('10086');

    assertSameShape(taggingSample, tasks);
    expect(typeof tasks[0].id).toBe('string');
  });
});
