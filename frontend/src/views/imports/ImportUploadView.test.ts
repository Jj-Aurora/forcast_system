// Implements: [REQ-04] [REQ-05] [AC-05] [AC-47] [AC-40] 数据导入页（上传/排队）组件测试（tasks.md T303，测试先行）
// 来源：spec.md#AC-05（分片上传生成任务编码与可见状态）、spec.md#AC-47（中断后仅补传缺失/失败分片的交互反馈）、
// spec.md#REQ-04（任务状态六态：排队中/待处理/已处理/分析中/已完成/失败，全程状态可见；超限上传显式拒绝）、
// spec.md#REQ-05/AC-40（超时删除提示重新导入，见 ImportConfirmView.test.ts）、
// plan.md#3.1（每个异步区块独立 loading/error/empty）。
// 组件测试 mock Client 层（uploadClient/importClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import { ApiError } from '../../types/api';
import type { ImportTaskView, ImportUploadSessionView } from '../../types/import';
import { listImportTasks } from '../../services/importClient';
import { getUploadSession, uploadFile } from '../../services/uploadClient';
import { useImportStore } from '../../stores/importStore';
import ImportUploadView from './ImportUploadView.vue';

vi.mock('../../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/importClient')>();
  return { ...actual, listImportTasks: vi.fn() };
});

vi.mock('../../services/uploadClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/uploadClient')>();
  return { ...actual, uploadFile: vi.fn(), getUploadSession: vi.fn() };
});

const listImportTasksMock = vi.mocked(listImportTasks);
const uploadFileMock = vi.mocked(uploadFile);
const getUploadSessionMock = vi.mocked(getUploadSession);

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

function mountView(): VueWrapper {
  pinia = createPinia();
  setActivePinia(pinia);
  return mount(ImportUploadView, { global: { plugins: [pinia] } });
}

describe('数据导入页-上传与排队 [REQ-04] [REQ-05] [AC-05] [AC-47]（tasks.md T303/T304）', () => {
  beforeEach(() => {
    listImportTasksMock.mockReset();
    uploadFileMock.mockReset();
    getUploadSessionMock.mockReset();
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

    // 失败显式（禁吞错）：中断原因直接暴露
    expect(wrapper.get('[data-test="upload-error"]').text()).toContain('上传连接中断');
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

  it('REQ-04 任务列表独立 error：加载失败显式暴露，不影响上传区（plan.md#3.1 独立 error）', async () => {
    listImportTasksMock.mockRejectedValue(
      new ApiError(
        { code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-1', service: 'data-service' },
        503,
        'SERVICE_UNAVAILABLE',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="tasks-error"]').text()).toBe('数据服务暂不可用');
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
