// Implements: [REQ-05] [REQ-07] [AC-07] [AC-42] [AC-43] importStore 测试（tasks.md T208）
// 来源：plan.md#3.1（Store 仅保留确需跨步骤共享的导入任务 ID）、spec.md#REQ-05/REQ-07、plan.md#3.3 导入 API。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import taskSample from '../../../contracts/import-task-view.sample.json';
import resultSample from '../../../contracts/import-result-view.sample.json';
import taggingSample from '../../../contracts/tagging-task-view.sample.json';
import type { ImportMappingItem } from '../types/import';
import { useImportStore } from './importStore';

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

describe('importStore 导入任务 ID 跨步骤共享 [REQ-05] [REQ-07]（plan.md#3.1）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-07/AC-43 上传完成→人工确认→打标跟踪→结果面板跨步骤复用同一导入任务 ID（Mock 交互）', async () => {
    const store = useImportStore();
    // 步骤 1：上传完成（uploadClient completion 返回排队中任务）后记录导入任务 ID
    store.setCurrentTaskId('10086');
    expect(store.currentTaskId).toBe('10086');

    // 步骤 2：详情与确认数据（REQ-05）
    fetchMock.mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: taskSample }));
    const task = await store.loadTask();
    expect(fetchMock.mock.calls[0][0]).toBe('/api/imports/10086');
    expect(task.confirmation?.mappings).toHaveLength(5);

    // 步骤 3：确认数据提交（映射项、版本）
    fetchMock.mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: { importStatus: 'PROCESSED' } }));
    const confirmed = await store.confirmMappings({ mappings: [manualMapping()], version: 1 });
    expect(fetchMock.mock.calls[1][0]).toBe('/api/imports/10086/confirmation');
    expect(JSON.parse(fetchMock.mock.calls[1][1].body as string)).toEqual({ mappings: [manualMapping()], version: 1 });
    expect(confirmed.importStatus).toBe('PROCESSED');

    // 步骤 4：打标子任务独立查询（AC-42，与导入任务分开跟踪）
    fetchMock.mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: taggingSample }));
    const taggingTasks = await store.loadTaggingTasks();
    expect(fetchMock.mock.calls[2][0]).toBe('/api/imports/10086/tagging-tasks');
    expect(taggingTasks).toHaveLength(5);

    // 步骤 5：结果面板（AC-43）
    fetchMock.mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: resultSample }));
    const result = await store.loadResult(2, 10);
    expect(fetchMock.mock.calls[3][0]).toBe('/api/imports/10086/results?page=2&size=10');
    expect(result.counts.raw).toBe(5);

    // 全程共享同一 ID，未生成/切换新 ID
    expect(store.currentTaskId).toBe('10086');
  });

  it('未选择导入任务即进入后续步骤：显式失败，不发请求不静默返回空数据', async () => {
    const store = useImportStore();

    await expect(store.loadTask()).rejects.toMatchObject({ code: 'IMPORT_TASK_NOT_SELECTED' });
    await expect(store.loadTaggingTasks()).rejects.toMatchObject({ code: 'IMPORT_TASK_NOT_SELECTED' });
    await expect(store.loadResult()).rejects.toMatchObject({ code: 'IMPORT_TASK_NOT_SELECTED' });
    await expect(store.confirmMappings({ mappings: [], version: 1 })).rejects.toMatchObject({
      code: 'IMPORT_TASK_NOT_SELECTED',
    });

    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('失败诊断显式透出 [REQ-08] [AC-42]：打标子任务失败诊断经 Store 达到页面展示数据', async () => {
    const store = useImportStore();
    store.setCurrentTaskId('10086');
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: taggingSample }));

    const tasks = await store.loadTaggingTasks();

    const failed = tasks.filter((task) => task.status === 'FAILED');
    expect(failed).toHaveLength(1);
    expect(failed[0].diagnostic).toBe('AI 服务调用超时（ai-service，requestId=abc123，read timeout 120s）');
  });

  it('远程失败显式上抛（禁吞错）并可清理跨步骤共享 ID', async () => {
    const store = useImportStore();
    store.setCurrentTaskId('10086');
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 503,
        jsonBody: { code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-503', service: 'data-service' },
      }),
    );

    await expect(store.loadResult()).rejects.toMatchObject({ code: 'SERVICE_UNAVAILABLE', category: 'SERVICE_UNAVAILABLE' });

    store.clearCurrentTaskId();
    expect(store.currentTaskId).toBeNull();
    await expect(store.loadTask()).rejects.toMatchObject({ code: 'IMPORT_TASK_NOT_SELECTED' });
  });
});
