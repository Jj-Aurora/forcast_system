// Implements: [REQ-04] [AC-05] [AC-47] 分片上传 Client 测试（tasks.md T206，Mock 交互断言）
// 来源：spec.md#AC-05/AC-47、plan.md#3.3 上传 API 四端点、plan.md#5.3 分片上传表格驱动、
// 契约唯一事实来源：contracts/import-upload-session.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import sessionSample from '../../../contracts/import-upload-session.sample.json';
import taskSample from '../../../contracts/import-task-view.sample.json';
import { ApiError } from '../types/api';
import type { ImportTaskView, ImportUploadSessionView } from '../types/import';
import {
  completeUpload,
  createUploadSession,
  putChunk,
  uploadFile,
  type UploadProgress,
} from './uploadClient';

// 类型契约 [plan.md#3.7]：TS 类型与公共 DTO 一致（编译期断言，sample 可赋给 ImportUploadSessionView）
const sessionContractSample: ImportUploadSessionView = sessionSample;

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

/** 测试替身：确定性 SHA-256（stub crypto.subtle），与实现侧 hex 规则一致 */
function fakeSha256(bytes: Uint8Array): ArrayBuffer {
  const out = new Uint8Array(32);
  for (let i = 0; i < bytes.length; i += 1) out[i % 32] = (out[i % 32] + bytes[i] + 1) % 256;
  return out.buffer;
}

function fakeSha256Hex(bytes: Uint8Array): string {
  return Array.from(new Uint8Array(fakeSha256(bytes)))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

function sessionView(overrides: Partial<ImportUploadSessionView> = {}): ImportUploadSessionView {
  return {
    uploadId: 'UP000000000000000001',
    fileName: 'data.csv',
    fileSize: 10,
    chunkSize: 2,
    totalChunks: 5,
    uploadedChunkIndexes: [],
    taskId: null,
    ...overrides,
  };
}

/** completion 返回排队中导入任务（AC-05；plan.md#3.3 ImportTaskView（排队中）） */
function queuedTaskView(): ImportTaskView {
  return {
    id: '10086',
    taskCode: 'IMP20261201000000001',
    fileName: 'data.csv',
    importerName: '数据分析员张三',
    createdAt: '2026-12-04T10:00:00',
    pendingAt: null,
    completedAt: null,
    importStatus: 'QUEUED',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: null,
    version: 1,
  };
}

/** 5 分片文件：每分片 2 字节（0..9） */
function testFile(): File {
  return new File([new Uint8Array([0, 1, 2, 3, 4, 5, 6, 7, 8, 9])], 'data.csv', { type: 'text/csv' });
}

/** 已发生的分片 PUT 的 chunkIndex 序列（Mock 交互断言） */
function putChunkIndexes(): number[] {
  return fetchMock.mock.calls
    .map((call: unknown[]) => String(call[0]))
    .filter((url: string) => url.includes('/chunks/'))
    .map((url: string) => Number(url.split('/chunks/')[1]));
}

const fetchMock = vi.fn();

describe('分片上传 Client [REQ-04] [AC-05]（plan.md#3.3 上传 API 契约）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    vi.stubGlobal('crypto', {
      subtle: { digest: vi.fn(async (_algorithm: string, data: Uint8Array) => fakeSha256(data)) },
    });
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-05 创建上传会话：POST /api/imports/upload-sessions（fileName、fileSize、totalChunks、contentType）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: sessionView() }));

    const session = await createUploadSession({ fileName: 'data.csv', fileSize: 10, totalChunks: 5, contentType: 'text/csv' });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/upload-sessions');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({
      fileName: 'data.csv',
      fileSize: 10,
      totalChunks: 5,
      contentType: 'text/csv',
    });
    expect(session.uploadId).toBe('UP000000000000000001');
  });

  it('AC-47 分片 PUT：二进制分片 + X-Chunk-Checksum（SHA-256）+ application/octet-stream', async () => {
    const chunkBytes = new Uint8Array([0, 1]);
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0] }) }));

    const session = await putChunk('UP000000000000000001', 0, chunkBytes);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/upload-sessions/UP000000000000000001/chunks/0');
    expect(init.method).toBe('PUT');
    expect(init.body).toEqual(chunkBytes);
    expect(init.headers['Content-Type']).toBe('application/octet-stream');
    // 校验和头与 UploadController 契约一致：X-Chunk-Checksum，SHA-256 十六进制
    expect(init.headers['X-Chunk-Checksum']).toBe(fakeSha256Hex(chunkBytes));
    expect(init.headers['X-Chunk-Checksum']).toMatch(/^[0-9a-f]{64}$/);
    expect(session.uploadedChunkIndexes).toEqual([0]);
  });

  it('AC-05 completion：POST /imports/upload-sessions/{uploadId}/completion 幂等创建排队中任务', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: queuedTaskView() }));

    const task = await completeUpload('UP000000000000000001');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/imports/upload-sessions/UP000000000000000001/completion');
    expect(init.method).toBe('POST');
    // 完成仅创建“排队中”任务（plan.md#3.3）
    expect(task.importStatus).toBe('QUEUED');
  });

  it('类型契约：ImportUploadSessionView 与 contracts/import-upload-session.sample.json 一致（ID String 序列化）', () => {
    expect(typeof sessionContractSample.uploadId).toBe('string');
    expect(typeof sessionContractSample.fileName).toBe('string');
    expect(typeof sessionContractSample.fileSize).toBe('number');
    expect(typeof sessionContractSample.chunkSize).toBe('number');
    expect(typeof sessionContractSample.totalChunks).toBe('number');
    expect(Array.isArray(sessionContractSample.uploadedChunkIndexes)).toBe(true);
    expect(typeof taskSample.id).toBe('string');
    expect(typeof taskSample.version).toBe('number');
  });
});

describe('分片上传断点续传 [REQ-04] [AC-47]（spec.md#AC-47、plan.md#5.3）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    vi.stubGlobal('crypto', {
      subtle: { digest: vi.fn(async (_algorithm: string, data: Uint8Array) => fakeSha256(data)) },
    });
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-47 自动重试失败分片：同一 chunkIndex 幂等重试，校验和不变（plan.md#5.3 幂等成功）', async () => {
    fetchMock
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView() })) // 创建会话
      .mockRejectedValueOnce(new Error('ECONNRESET')) // 分片 0 首次失败
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0] }) })) // 分片 0 重试成功
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1] }) }))
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2] }) }))
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2, 3] }) }))
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2, 3, 4] }) }))
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: queuedTaskView() })); // completion

    const task = await uploadFile(
      { file: testFile(), fileName: 'data.csv', contentType: 'text/csv' },
      { chunkSize: 2, maxChunkRetries: 2 },
    );

    expect(task.importStatus).toBe('QUEUED');
    // 幂等重试：分片 0 两次 PUT，同 chunkIndex 同校验和
    expect(putChunkIndexes()).toEqual([0, 0, 1, 2, 3, 4]);
    const chunk0Calls = fetchMock.mock.calls.filter((call: unknown[]) => String(call[0]).endsWith('/chunks/0'));
    expect(chunk0Calls).toHaveLength(2);
    const firstChecksum = (chunk0Calls[0][1] as { headers: Record<string, string> }).headers['X-Chunk-Checksum'];
    const secondChecksum = (chunk0Calls[1][1] as { headers: Record<string, string> }).headers['X-Chunk-Checksum'];
    expect(secondChecksum).toBe(firstChecksum);
  });

  it('AC-47 校验和冲突 409：显式失败、不重试、不覆盖原分片（plan.md#5.3）', async () => {
    fetchMock
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView() })) // 创建会话
      .mockResolvedValueOnce(
        fakeResponse({
          status: 409,
          jsonBody: { code: 'CONFLICT', message: '同一分片已存在不同校验和，不覆盖：UP000000000000000001#0', requestId: 'req-409', service: 'data-service' },
        }),
      );

    const error = await captureError(
      uploadFile({ file: testFile(), fileName: 'data.csv', contentType: 'text/csv' }, { chunkSize: 2, maxChunkRetries: 2 }),
    );

    expect(error).toMatchObject({ code: 'CONFLICT', status: 409, category: 'CONFLICT' });
    // 409 不重试（同一分片不同校验和重试不会成功），completion 不执行
    expect(putChunkIndexes()).toEqual([0]);
    expect(fetchMock.mock.calls.some((call: unknown[]) => String(call[0]).includes('/completion'))).toBe(false);
  });

  it('AC-47 中断后仅补传缺失/失败分片：不重传完整文件与已成功分片，完成后进入后续处理', async () => {
    // —— 第一轮：上传中断（分片 1 网络失败，重试耗尽）——
    fetchMock
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView() })) // 创建会话
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0] }) })) // 分片 0 成功
      .mockRejectedValueOnce(new Error('ECONNRESET'))
      .mockRejectedValueOnce(new Error('ECONNRESET'))
      .mockRejectedValueOnce(new Error('ECONNRESET')); // 分片 1 失败（1 次 + 重试 2 次）

    const firstError = await captureError(
      uploadFile({ file: testFile(), fileName: 'data.csv', contentType: 'text/csv' }, { chunkSize: 2, maxChunkRetries: 2 }),
    );
    expect(firstError.category).toBe('NETWORK_ERROR');
    expect(putChunkIndexes()).toEqual([0, 1, 1, 1]);

    // —— 第二轮：断点续传（查询会话后仅补传缺失/失败分片）——
    fetchMock.mockClear();
    const progressEvents: UploadProgress[] = [];
    fetchMock
      .mockResolvedValueOnce(
        fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 2, 3] }) }), // 断点续传查询
      )
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2, 3] }) })) // 补传失败分片 1
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2, 3, 4] }) })) // 补传缺失分片 4
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: queuedTaskView() })); // completion

    const task = await uploadFile(
      { file: testFile(), fileName: 'data.csv', contentType: 'text/csv' },
      { uploadId: 'UP000000000000000001', chunkSize: 2, onProgress: (p) => progressEvents.push(p) },
    );

    expect(task.importStatus).toBe('QUEUED');
    // 断点续传查询（plan.md#3.3 GET /imports/upload-sessions/{uploadId}）
    expect(fetchMock.mock.calls[0][0]).toBe('/api/imports/upload-sessions/UP000000000000000001');
    // 仅补传缺失/失败分片 1、4：已成功分片 0、2、3 不重传，不重新上传完整文件
    expect(putChunkIndexes()).toEqual([1, 4]);
    // 不重传完整文件：续传不创建新会话
    expect(fetchMock.mock.calls.some((call: unknown[]) => String(call[0]) === '/api/imports/upload-sessions')).toBe(false);
    // completion 恰好一次，进入后续处理
    const completionCalls = fetchMock.mock.calls.filter((call: unknown[]) => String(call[0]).includes('/completion'));
    expect(completionCalls).toHaveLength(1);
    // 进度回调：从已接收分片推进到全部完成
    expect(progressEvents[0]).toEqual({ uploadedChunks: 3, totalChunks: 5 });
    expect(progressEvents[progressEvents.length - 1]).toEqual({ uploadedChunks: 5, totalChunks: 5 });
  });

  it('AC-47 断点续传：onSession 回调暴露上传会话（uploadId 与已接收分片），供页面中断后续传', async () => {
    fetchMock
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1] }) })) // 断点续传查询
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2] }) })) // 补传分片 2
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2, 3] }) }))
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: sessionView({ uploadedChunkIndexes: [0, 1, 2, 3, 4] }) }))
      .mockResolvedValueOnce(fakeResponse({ status: 200, jsonBody: queuedTaskView() })); // completion

    const sessions: ImportUploadSessionView[] = [];
    const task = await uploadFile(
      { file: testFile(), fileName: 'data.csv', contentType: 'text/csv' },
      { uploadId: 'UP000000000000000001', chunkSize: 2, onSession: (session) => sessions.push(session) },
    );

    expect(task.importStatus).toBe('QUEUED');
    // 会话回调一次性暴露 uploadId 与已接收分片（断点续传交互反馈数据来源）
    expect(sessions).toHaveLength(1);
    expect(sessions[0].uploadId).toBe('UP000000000000000001');
    expect(sessions[0].uploadedChunkIndexes).toEqual([0, 1]);
    // 仅补传缺失分片 2、3、4
    expect(putChunkIndexes()).toEqual([2, 3, 4]);
  });
});
