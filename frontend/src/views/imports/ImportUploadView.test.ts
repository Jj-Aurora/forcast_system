// Implements: [REQ-04] [REQ-05] [REQ-08] [AC-05] [AC-06] [AC-40] [AC-45] [AC-47] [AC-48] [AC-49]
// SCR-04 数据导入页（上传/排队/状态跟踪）组件测试（tasks.md T303，测试先行）
// 来源：spec.md#AC-05（分片上传生成任务编码与可见状态）、spec.md#AC-06（超限/坏格式显式拒绝，STATE-04）、
// spec.md#AC-47（中断后仅补传缺失/失败分片的交互反馈，STATE-05）、spec.md#AC-48（大文件切割分批，STATE-16）、
// spec.md#AC-49（单任务串行其余排队中，STATE-06）、spec.md#AC-40（超时清理提示重新发起导入，STATE-08）、
// spec.md#REQ-08/AC-45（失败重试入口，FLOW-05 幂等重试）、spec.md#REQ-04（任务状态六态全程可见）、
// plan.md#3.1（每个异步区块独立 loading/error/empty）、prototype-plan.md §7（错误提示含原因与恢复）。
// 组件测试 mock Client 层（uploadClient/importClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import { ApiError } from '../../types/api';
import type { ImportTaskView, ImportUploadSessionView, TaggingTaskView } from '../../types/import';
import { listImportTasks, retryImportAnalysis } from '../../services/importClient';
import { createUploadSession, getUploadSession, putChunk, uploadFile } from '../../services/uploadClient';
import { useImportStore } from '../../stores/importStore';
import { useToast } from '../../composables/useToast';
import ImportUploadView from './ImportUploadView.vue';

const { pushMock } = vi.hoisted(() => ({ pushMock: vi.fn() }));
vi.mock('vue-router', () => ({ useRouter: () => ({ push: pushMock }) }));

vi.mock('../../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/importClient')>();
  return { ...actual, listImportTasks: vi.fn(), retryImportAnalysis: vi.fn() };
});

vi.mock('../../services/uploadClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/uploadClient')>();
  return {
    ...actual,
    uploadFile: vi.fn(),
    getUploadSession: vi.fn(),
    createUploadSession: vi.fn(),
    putChunk: vi.fn(),
  };
});

const listImportTasksMock = vi.mocked(listImportTasks);
const retryImportAnalysisMock = vi.mocked(retryImportAnalysis);
const uploadFileMock = vi.mocked(uploadFile);
const getUploadSessionMock = vi.mocked(getUploadSession);
const createUploadSessionMock = vi.mocked(createUploadSession);
const putChunkMock = vi.mocked(putChunk);

function taskView(overrides: Partial<ImportTaskView> = {}): ImportTaskView {
  return {
    id: '10086',
    taskCode: 'IMP20261201000000001',
    fileName: '2026届软件工程岗位.csv',
    importerName: '数据分析员张三',
    createdAt: '2026-12-04T10:00:00',
    pendingAt: null,
    completedAt: null,
    importStatus: 'QUEUED',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: null,
    version: 1,
    ...overrides,
  };
}

function sessionView(overrides: Partial<ImportUploadSessionView> = {}): ImportUploadSessionView {
  return {
    uploadId: 'UP000000000000000001',
    fileName: '2026届软件工程岗位.csv',
    fileSize: 10,
    chunkSize: 2,
    totalChunks: 5,
    uploadedChunkIndexes: [0, 1],
    taskId: null,
    ...overrides,
  };
}

function emptyPage<T>(): { items: T[]; page: number; size: number; total: number } {
  return { items: [], page: 1, size: 10, total: 0 };
}

function attachFile(wrapper: VueWrapper, fileName = '2026届软件工程岗位.csv'): File {
  const file = new File(['x'], fileName, { type: 'text/csv' });
  const input = wrapper.get('[data-test="file-input"]').element as HTMLInputElement;
  Object.defineProperty(input, 'files', { value: [file], configurable: true });
  return file;
}

let pinia: Pinia;

/** router-link 入口（裁决⑤ 目标企业清单）：测试内以同名桩组件渲染为可断言的 <a> */
const RouterLinkStub = { props: ['to'], template: '<a :href="to"><slot /></a>' };

function mountView(): VueWrapper {
  pinia = createPinia();
  setActivePinia(pinia);
  return mount(ImportUploadView, { global: { plugins: [pinia], components: { RouterLink: RouterLinkStub } } });
}

describe('数据导入页-上传与排队 [REQ-04] [REQ-05] [AC-05] [AC-47]（tasks.md T303/T304）', () => {
  beforeEach(() => {
    listImportTasksMock.mockReset();
    retryImportAnalysisMock.mockReset();
    uploadFileMock.mockReset();
    getUploadSessionMock.mockReset();
    createUploadSessionMock.mockReset();
    putChunkMock.mockReset();
    pushMock.mockReset();
    listImportTasksMock.mockResolvedValue(emptyPage<ImportTaskView>());
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-05 [REQ-04] 分片上传创建导入任务：生成任务编码与可见状态，记录跨步骤共享导入任务 ID（spec.md#AC-05）', async () => {
    uploadFileMock.mockResolvedValue(taskView());
    const wrapper = mountView();
    await flushPromises();
    const file = attachFile(wrapper);
    await wrapper.get('[data-test="file-input"]').trigger('change');

    await wrapper.get('[data-test="upload-button"]').trigger('click');
    await flushPromises();

    // 分片上传入口走 uploadClient（分片/续传由 Client 层保证），携带文件名与内容类型
    expect(uploadFileMock).toHaveBeenCalledWith(
      { file, fileName: '2026届软件工程岗位.csv', contentType: 'text/csv' },
      expect.objectContaining({ onProgress: expect.any(Function), onSession: expect.any(Function) }),
    );
    // AC-05：系统生成具有任务编码和可见状态的任务
    const uploadSection = wrapper.get('[data-test="upload-section"]').text();
    expect(uploadSection).toContain('IMP20261201000000001');
    expect(uploadSection).toContain('排队中');
    // 上传完成记录导入任务 ID，供人工确认步骤复用（plan.md#3.1 跨步骤共享导入任务 ID）
    expect(useImportStore().currentTaskId).toBe('10086');
  });

  it('AC-47 [REQ-04] 分片上传进度按分片可见：上传过程展示已上传分片数/总分片数（spec.md#AC-47）', async () => {
    let resolveUpload!: (value: ImportTaskView) => void;
    uploadFileMock.mockImplementation((_input, options) => {
      options?.onProgress?.({ uploadedChunks: 1, totalChunks: 5 });
      options?.onProgress?.({ uploadedChunks: 2, totalChunks: 5 });
      return new Promise<ImportTaskView>((resolve) => {
        resolveUpload = resolve;
      });
    });
    const wrapper = mountView();
    attachFile(wrapper);
    await wrapper.get('[data-test="file-input"]').trigger('change');
    await wrapper.get('[data-test="upload-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="upload-progress"]').text()).toContain('2/5');

    resolveUpload(taskView());
    await flushPromises();
    expect(wrapper.get('[data-test="upload-section"]').text()).toContain('IMP20261201000000001');
  });

  it('AC-47 [REQ-04] 上传中断后断点续传：仅补传缺失/失败分片的交互反馈，不重传完整文件（spec.md#AC-47）', async () => {
    // 第一轮：连接中断（会话已留存 uploadId 与已接收分片）
    uploadFileMock.mockImplementationOnce((_input, options) => {
      options?.onSession?.(sessionView({ uploadedChunkIndexes: [0, 1], totalChunks: 5 }));
      options?.onProgress?.({ uploadedChunks: 2, totalChunks: 5 });
      return Promise.reject(
        new ApiError(
          { code: 'NETWORK_ERROR', message: '上传连接中断', requestId: 'req-net', service: 'data-service' },
          0,
          'NETWORK_ERROR',
        ),
      );
    });
    const wrapper = mountView();
    attachFile(wrapper);
    await wrapper.get('[data-test="file-input"]').trigger('change');
    await wrapper.get('[data-test="upload-button"]').trigger('click');
    await flushPromises();

    // 失败显式（禁吞错）：中断原因直接暴露并给出恢复方式（prototype-plan.md §7 错误识别与帮助）
    expect(wrapper.get('[data-test="upload-error"]').text()).toContain('上传连接中断');
    expect(wrapper.get('[data-test="upload-error"]').text()).toContain('恢复方式');
    // AC-47 交互反馈：已上传分片进度保留 + 明确仅补传缺失/失败分片
    const resumeSection = wrapper.get('[data-test="resume-section"]');
    expect(resumeSection.text()).toContain('已上传分片：2/5');
    expect(resumeSection.text()).toContain('仅补传缺失/失败分片');

    // 第二轮：断点续传——先查询已接收分片，再以既有上传会话续传
    getUploadSessionMock.mockResolvedValue(sessionView({ uploadedChunkIndexes: [0, 1, 2], totalChunks: 5 }));
    uploadFileMock.mockResolvedValueOnce(taskView());

    await wrapper.get('[data-test="resume-button"]').trigger('click');
    await flushPromises();

    expect(getUploadSessionMock).toHaveBeenCalledWith('UP000000000000000001');
    expect(uploadFileMock).toHaveBeenLastCalledWith(
      expect.objectContaining({ fileName: '2026届软件工程岗位.csv' }),
      expect.objectContaining({ uploadId: 'UP000000000000000001' }),
    );
    // 续传完成后创建任务，断点续传面板收敛
    expect(wrapper.get('[data-test="upload-section"]').text()).toContain('IMP20261201000000001');
    expect(wrapper.find('[data-test="resume-section"]').exists()).toBe(false);
  });

  it('AC-05 [REQ-04] 上传失败显式拒绝并提示：如超限 413 不伪装成功（spec.md#REQ-04 超限上传显式拒绝）', async () => {
    uploadFileMock.mockRejectedValue(
      new ApiError(
        { code: 'PAYLOAD_TOO_LARGE', message: '文件超过单文件上限（默认 3GB）', requestId: 'req-413', service: 'data-service' },
        413,
        'CLIENT_ERROR',
      ),
    );
    const wrapper = mountView();
    attachFile(wrapper);
    await wrapper.get('[data-test="file-input"]').trigger('change');
    await wrapper.get('[data-test="upload-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="upload-error"]').text()).toContain('文件超过单文件上限（默认 3GB）');
    expect(wrapper.find('[data-test="upload-task"]').exists()).toBe(false);
  });

  it('AC-05 [REQ-04] 任务状态六态可见：排队中/待处理/已处理/分析中/已完成/失败（tasks.md T304 完成判据）', async () => {
    listImportTasksMock.mockResolvedValue({
      items: [
        taskView({ id: '1', taskCode: 'IMP-1', importStatus: 'QUEUED' }),
        taskView({ id: '2', taskCode: 'IMP-2', importStatus: 'PENDING' }),
        taskView({ id: '3', taskCode: 'IMP-3', importStatus: 'PROCESSED' }),
        taskView({ id: '4', taskCode: 'IMP-4', importStatus: 'ANALYZING' }),
        taskView({ id: '5', taskCode: 'IMP-5', importStatus: 'COMPLETED' }),
        taskView({ id: '6', taskCode: 'IMP-6', importStatus: 'FAILED', exceptionReason: '文件解析失败' }),
      ],
      page: 1,
      size: 10,
      total: 6,
    });
    const wrapper = mountView();
    await flushPromises();

    const rows = wrapper.findAll('[data-test="task-row"]');
    expect(rows).toHaveLength(6);
    const tasksSection = wrapper.get('[data-test="tasks-section"]').text();
    // 导入任务对外状态词表（spec.md 术语表“导入任务”六态）
    for (const label of ['排队中', '待处理', '已处理', '分析中', '已完成', '失败']) {
      expect(tasksSection).toContain(label);
    }
    // 失败任务异常原因显式透出（失败显式）
    expect(tasksSection).toContain('文件解析失败');
  });

  it('REQ-04 任务列表独立 loading：未返回时显示加载中，上传区不受影响', async () => {
    let resolveList!: (value: { items: ImportTaskView[]; page: number; size: number; total: number }) => void;
    listImportTasksMock.mockReturnValue(
      new Promise((resolve) => {
        resolveList = resolve;
      }),
    );
    const wrapper = mountView();

    expect(wrapper.get('[data-test="tasks-section"]').text()).toContain('加载中');

    resolveList(emptyPage<ImportTaskView>());
    await flushPromises();
    expect(wrapper.get('[data-test="tasks-section"]').text()).toContain('暂无导入任务');
  });

  it('REQ-04 任务列表独立 error：加载失败显式暴露原因与恢复方式，不影响上传区（plan.md#3.1 独立 error）', async () => {
    listImportTasksMock.mockRejectedValue(
      new ApiError(
        { code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-1', service: 'data-service' },
        503,
        'SERVICE_UNAVAILABLE',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="tasks-error"]').text()).toContain('数据服务暂不可用');
    expect(wrapper.get('[data-test="tasks-error"]').text()).toContain('恢复方式');
    expect(wrapper.find('[data-test="upload-button"]').exists()).toBe(true);
  });

  it('REQ-04 任务列表独立 empty：无导入任务明确空态，不伪造数据（plan.md#3.1 独立 empty）', async () => {
    listImportTasksMock.mockResolvedValue(emptyPage<ImportTaskView>());
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="tasks-section"]').text()).toContain('暂无导入任务');
    expect(wrapper.findAll('[data-test="task-row"]')).toHaveLength(0);
  });
});

describe('原型演示样例（模拟文件）[REQ-04] [AC-06] [AC-47] [AC-48]（STATE-04/05/16）', () => {
  beforeEach(() => {
    listImportTasksMock.mockReset();
    retryImportAnalysisMock.mockReset();
    uploadFileMock.mockReset();
    getUploadSessionMock.mockReset();
    createUploadSessionMock.mockReset();
    putChunkMock.mockReset();
    pushMock.mockReset();
    listImportTasksMock.mockResolvedValue(emptyPage<ImportTaskView>());
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-06 [REQ-04] 超限样例 3.2GB 显式拒绝：STATE-04 明确拒绝不产生空导入（spec.md#AC-06）', async () => {
    uploadFileMock.mockRejectedValue(
      new ApiError(
        { code: 'PAYLOAD_TOO_LARGE', message: '文件超过单文件上限（默认 3GB）：请重新选择不超过 3GB 的 .xlsx 或 .csv 文件', requestId: 'req-413', service: 'prototype-mock' },
        413,
        'CLIENT_ERROR',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="demo-oversize"]').trigger('click');
    await flushPromises();

    expect(uploadFileMock).toHaveBeenCalledWith(
      expect.objectContaining({ fileName: '演示样例-超限3.2GB.xlsx' }),
      expect.anything(),
    );
    const error = wrapper.get('[data-test="upload-error"]').text();
    expect(error).toContain('文件超过单文件上限（默认 3GB）');
    expect(error).toContain('恢复方式');
    expect(wrapper.find('[data-test="upload-task"]').exists()).toBe(false);
  });

  it('AC-06 [REQ-04] 坏格式样例 .txt 显式拒绝：STATE-04 提示重新选择文件（spec.md#AC-06）', async () => {
    uploadFileMock.mockRejectedValue(
      new ApiError(
        { code: 'UNSUPPORTED_MEDIA_TYPE', message: '文件格式不支持：「演示样例-坏格式.txt」不是 .xlsx 或 .csv。请重新选择文件', requestId: 'req-415', service: 'prototype-mock' },
        415,
        'CLIENT_ERROR',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="demo-badformat"]').trigger('click');
    await flushPromises();

    expect(uploadFileMock).toHaveBeenCalledWith(
      expect.objectContaining({ fileName: '演示样例-坏格式.txt' }),
      expect.anything(),
    );
    expect(wrapper.get('[data-test="upload-error"]').text()).toContain('请重新选择文件');
    expect(wrapper.find('[data-test="upload-task"]').exists()).toBe(false);
  });

  it('AC-48 [REQ-04] 大文件样例 800MB 切割分批解析入库：分批口径与状态可见（STATE-16）', async () => {
    uploadFileMock.mockImplementation((_input, options) => {
      options?.onSession?.(
        sessionView({ fileName: '演示样例-大文件800MB.csv', fileSize: 800 * 1024 * 1024, chunkSize: 8 * 1024 * 1024, totalChunks: 100, uploadedChunkIndexes: [] }),
      );
      options?.onProgress?.({ uploadedChunks: 40, totalChunks: 100 });
      return Promise.resolve(taskView({ fileName: '演示样例-大文件800MB.csv' }));
    });
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="demo-large"]').trigger('click');
    await flushPromises();

    // AC-48：超 500MB 阈值切割分批，totalChunks 即分批口径，状态可见
    const notice = wrapper.get('[data-test="large-file-notice"]').text();
    expect(notice).toContain('500MB');
    expect(notice).toContain('100 批');
    expect(wrapper.get('[data-test="upload-progress"]').text()).toContain('40/100');
  });

  it('AC-47 [REQ-04] 中断续传会话样例：保留部分分片并提示仅补传缺失/失败分片（STATE-05）', async () => {
    createUploadSessionMock.mockResolvedValue(
      sessionView({ fileName: '演示样例-中断续传.csv', fileSize: 40 * 1024 * 1024, totalChunks: 5, uploadedChunkIndexes: [] }),
    );
    putChunkMock.mockResolvedValue(sessionView({ totalChunks: 5, uploadedChunkIndexes: [] }));
    getUploadSessionMock.mockResolvedValue(
      sessionView({ fileName: '演示样例-中断续传.csv', totalChunks: 5, uploadedChunkIndexes: [0, 1, 2] }),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="demo-interrupted"]').trigger('click');
    await flushPromises();

    expect(createUploadSessionMock).toHaveBeenCalledWith(
      expect.objectContaining({ fileName: '演示样例-中断续传.csv' }),
    );
    expect(putChunkMock).toHaveBeenCalledTimes(3);
    const resumeSection = wrapper.get('[data-test="resume-section"]');
    expect(resumeSection.text()).toContain('已上传分片：3/5');
    expect(resumeSection.text()).toContain('仅补传缺失/失败分片');
    expect(wrapper.get('[data-test="upload-error"]').text()).toContain('上传连接中断');
  });
});

describe('任务列表状态跟踪 [REQ-05] [REQ-08] [AC-40] [AC-45] [AC-49]（STATE-06/08/14）', () => {
  beforeEach(() => {
    listImportTasksMock.mockReset();
    retryImportAnalysisMock.mockReset();
    uploadFileMock.mockReset();
    getUploadSessionMock.mockReset();
    createUploadSessionMock.mockReset();
    putChunkMock.mockReset();
    pushMock.mockReset();
    listImportTasksMock.mockResolvedValue(emptyPage<ImportTaskView>());
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-49 [REQ-04] 排队中提示可见：同一时刻仅处理 1 个导入任务，其余排队中（STATE-06）', async () => {
    listImportTasksMock.mockResolvedValue({
      items: [taskView({ id: '1', importStatus: 'QUEUED' }), taskView({ id: '2', importStatus: 'QUEUED' })],
      page: 1,
      size: 10,
      total: 2,
    });
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="queue-notice"]').text()).toContain('同一时刻仅处理 1 个导入任务');
  });

  it('AC-40 [REQ-05] 超时清理提示与重新发起导入入口：任务/临时文件/暂存记录已删除（STATE-08）', async () => {
    listImportTasksMock.mockResolvedValue({
      items: [
        taskView({
          id: '1004',
          importStatus: 'PENDING',
          exceptionReason: '待处理超过 2 小时未人工确认，任务、对应临时文件及未发布暂存记录已被删除，请重新发起导入',
        }),
      ],
      page: 1,
      size: 10,
      total: 1,
    });
    const wrapper = mountView();
    await flushPromises();

    const notice = wrapper.get('[data-test="timeout-row-notice"]').text();
    expect(notice).toContain('已被删除');
    expect(notice).toContain('重新发起导入');

    await wrapper.get('[data-test="reimport-row-button"]').trigger('click');
    await flushPromises();

    // 重新发起导入入口：清空已删除任务上下文并指向新建导入
    expect(useImportStore().currentTaskId).toBeNull();
    expect(wrapper.get('[data-test="reimport-notice"]').text()).toContain('新建导入');
  });

  it('AC-45 [REQ-08] 失败重试入口：仅重试失败环节并刷新状态（FLOW-05 幂等重试）', async () => {
    listImportTasksMock.mockResolvedValue({
      items: [taskView({ id: '1009', importStatus: 'FAILED', version: 2, exceptionReason: 'AI 协同岗位打标失败' })],
      page: 1,
      size: 10,
      total: 1,
    });
    retryImportAnalysisMock.mockResolvedValue([] as TaggingTaskView[]);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="retry-row-button"]').trigger('click');
    await flushPromises();

    expect(retryImportAnalysisMock).toHaveBeenCalledWith('1009', 2);
    // 重试后重新读取真实状态（最终按实际执行结果更新状态）
    expect(listImportTasksMock).toHaveBeenCalledTimes(2);
  });

  it('AC-45 [REQ-08] 重试失败显式暴露原因与恢复方式（禁吞错）', async () => {
    listImportTasksMock.mockResolvedValue({
      items: [taskView({ id: '1009', importStatus: 'FAILED', version: 2 })],
      page: 1,
      size: 10,
      total: 1,
    });
    retryImportAnalysisMock.mockRejectedValue(
      new ApiError(
        { code: 'SERVICE_UNAVAILABLE', message: 'AI 服务暂不可用', requestId: 'req-503', service: 'ai-service' },
        503,
        'SERVICE_UNAVAILABLE',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="retry-row-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="retry-error"]').text();
    expect(error).toContain('AI 服务暂不可用');
    expect(error).toContain('恢复方式');
  });

  it('AC-05 [REQ-05] 任务状态入口：待处理进入人工确认，已完成查看结果（NAV-03/NAV-05）', async () => {
    listImportTasksMock.mockResolvedValue({
      items: [
        taskView({ id: '1003', importStatus: 'PENDING' }),
        taskView({ id: '1008', importStatus: 'COMPLETED' }),
      ],
      page: 1,
      size: 10,
      total: 2,
    });
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="open-confirm"]').trigger('click');
    expect(pushMock).toHaveBeenCalledWith('/imports/1003');
    expect(useImportStore().currentTaskId).toBe('1003');

    await wrapper.get('[data-test="open-result"]').trigger('click');
    expect(pushMock).toHaveBeenLastCalledWith('/imports/1008');
  });
});

describe('原型 5 步向导操作复刻 [REQ-04]（import.html handleFileSelect/拖拽上传、showToast、裁决⑤）', () => {
  beforeEach(() => {
    listImportTasksMock.mockReset();
    retryImportAnalysisMock.mockReset();
    uploadFileMock.mockReset();
    getUploadSessionMock.mockReset();
    createUploadSessionMock.mockReset();
    putChunkMock.mockReset();
    pushMock.mockReset();
    listImportTasksMock.mockResolvedValue(emptyPage<ImportTaskView>());
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('原型操作 拖拽上传：拖拽文件到上传区即走既有分片上传创建导入任务（spec.md#AC-05）', async () => {
    uploadFileMock.mockResolvedValue(taskView());
    const wrapper = mountView();
    await flushPromises();
    const file = new File(['x'], '2026届软件工程岗位.csv', { type: 'text/csv' });

    await wrapper.get('[data-test="dropzone"]').trigger('drop', { dataTransfer: { files: [file] } });
    await flushPromises();

    expect(uploadFileMock).toHaveBeenCalledWith(
      { file, fileName: '2026届软件工程岗位.csv', contentType: 'text/csv' },
      expect.objectContaining({ onProgress: expect.any(Function), onSession: expect.any(Function) }),
    );
    expect(wrapper.get('[data-test="upload-section"]').text()).toContain('IMP20261201000000001');
  });

  it('裁决⑤ 目标企业清单入口并入本页：router-link 跳转 /enterprises/targets', async () => {
    const wrapper = mountView();
    await flushPromises();

    const link = wrapper.get('[data-test="targets-link"]');
    expect(link.attributes('href')).toBe('/enterprises/targets');
  });

  it('原型演示操作 toast 反馈：下载导入模板提示原型文案', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="download-template"]').trigger('click');
    expect(useToast().message.value).toBe('标准导入模板已开始下载');
  });
});
