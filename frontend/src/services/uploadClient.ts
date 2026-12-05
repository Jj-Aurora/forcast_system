// Implements: [REQ-04] [AC-05] [AC-47] 分片上传 Client（tasks.md T206/T207）
// 类型契约唯一事实来源：contracts/import-upload-session.sample.json（plan.md#3.5 ImportUploadSessionView）。
// 后端路由：data-service UploadController 四端点 + plan.md#3.3（/imports/upload-sessions*，经网关 /api）。
import type { ImportTaskView, ImportUploadSessionView } from '../types/import';
import { ApiError } from '../types/api';
import { request } from './httpClient';

/** 默认分片大小 8MB（与 contracts/import-upload-session.sample.json chunkSize 一致） */
const DEFAULT_CHUNK_SIZE = 8 * 1024 * 1024;
/** 单分片自动重试上限（AC-47 自动重试失败分片） */
const DEFAULT_MAX_CHUNK_RETRIES = 2;

export interface CreateUploadSessionRequest {
  fileName: string;
  fileSize: number;
  totalChunks: number;
  contentType: string;
}

/** 上传进度（分片维度，plan.md#3.1 分片上传状态可见） */
export interface UploadProgress {
  uploadedChunks: number;
  totalChunks: number;
}

export interface UploadFileInput {
  file: Blob;
  fileName: string;
  contentType: string;
}

export interface UploadFileOptions {
  /** 断点续传：既有上传会话 ID（AC-47）；缺省创建新上传会话 */
  uploadId?: string;
  chunkSize?: number;
  /** 单分片自动重试上限（缺省 2，AC-47 自动重试失败分片） */
  maxChunkRetries?: number;
  onProgress?: (progress: UploadProgress) => void;
  /** 断点续传：上传会话解析后回调（含 uploadId 与已接收分片），供页面在上传中断后续传（AC-47） */
  onSession?: (session: ImportUploadSessionView) => void;
}

export function createUploadSession(input: CreateUploadSessionRequest): Promise<ImportUploadSessionView> {
  return request<ImportUploadSessionView>({ path: 'imports/upload-sessions', method: 'POST', body: input });
}

/** 断点续传查询：返回已接收分片（plan.md#3.3 GET /imports/upload-sessions/{uploadId}） */
export function getUploadSession(uploadId: string): Promise<ImportUploadSessionView> {
  return request<ImportUploadSessionView>({ path: `imports/upload-sessions/${uploadId}` });
}

/** 幂等上传单个分片（plan.md#3.3 PUT .../chunks/{chunkIndex}：二进制分片、SHA-256 校验和） */
export async function putChunk(uploadId: string, chunkIndex: number, content: Uint8Array): Promise<ImportUploadSessionView> {
  return request<ImportUploadSessionView>({
    path: `imports/upload-sessions/${uploadId}/chunks/${chunkIndex}`,
    method: 'PUT',
    rawBody: content,
    // UploadController 契约：分片 Content-Type 必须为 application/octet-stream，校验和走 X-Chunk-Checksum
    headers: { 'Content-Type': 'application/octet-stream', 'X-Chunk-Checksum': await sha256Hex(content) },
  });
}

/** 校验并合并全部分片，创建排队中导入任务（plan.md#3.3 POST .../completion，按 uploadId 幂等） */
export function completeUpload(uploadId: string): Promise<ImportTaskView> {
  return request<ImportTaskView>({ path: `imports/upload-sessions/${uploadId}/completion`, method: 'POST' });
}

// Implements: [REQ-04] [AC-47] 断点续传/自动重试：仅补传缺失或失败分片，不重传完整文件与已成功分片
export async function uploadFile(input: UploadFileInput, options: UploadFileOptions = {}): Promise<ImportTaskView> {
  const chunkSize = options.chunkSize ?? DEFAULT_CHUNK_SIZE;
  const session =
    options.uploadId !== undefined
      ? await getUploadSession(options.uploadId)
      : await createUploadSession({
          fileName: input.fileName,
          fileSize: input.file.size,
          totalChunks: Math.ceil(input.file.size / chunkSize),
          contentType: input.contentType,
        });

  const uploaded = new Set(session.uploadedChunkIndexes);
  const maxRetries = options.maxChunkRetries ?? DEFAULT_MAX_CHUNK_RETRIES;
  // Implements: [REQ-04] [AC-47] 暴露上传会话（uploadId/已接收分片），页面中断后据此断点续传
  options.onSession?.(session);
  options.onProgress?.({ uploadedChunks: uploaded.size, totalChunks: session.totalChunks });

  for (let chunkIndex = 0; chunkIndex < session.totalChunks; chunkIndex += 1) {
    // AC-47：已成功分片不重传
    if (uploaded.has(chunkIndex)) continue;
    const start = chunkIndex * session.chunkSize;
    const end = Math.min(start + session.chunkSize, session.fileSize);
    const content = await readChunkBytes(input.file, start, end);
    // Implements: [REQ-04] [AC-47] 自动重试失败分片（PUT 按 chunkIndex 幂等）；4xx（如校验和冲突 409）显式失败不重试
    for (let attempt = 0; ; attempt += 1) {
      try {
        await putChunk(session.uploadId, chunkIndex, content);
        break;
      } catch (error) {
        if (attempt >= maxRetries || !isRetryable(error)) throw error;
      }
    }
    uploaded.add(chunkIndex);
    options.onProgress?.({ uploadedChunks: uploaded.size, totalChunks: session.totalChunks });
  }

  return completeUpload(session.uploadId);
}

/** 仅传输层/服务端瞬时失败可幂等重试；业务失败（409/422 等）显式上抛 */
function isRetryable(error: unknown): boolean {
  if (!(error instanceof ApiError)) return false;
  return (
    error.category === 'NETWORK_ERROR' ||
    error.category === 'SERVER_ERROR' ||
    error.category === 'SERVICE_UNAVAILABLE'
  );
}

function readChunkBytes(file: Blob, start: number, end: number): Promise<Uint8Array> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(new Uint8Array(reader.result as ArrayBuffer));
    // 分片读取失败显式上抛（失败显式，禁吞错）
    reader.onerror = () =>
      reject(
        ApiError.clientFailure(
          'CHUNK_READ_ERROR',
          `分片字节读取失败 [${start}, ${end})：${reader.error?.message ?? '未知错误'}`,
          0,
          'CLIENT_ERROR',
        ),
      );
    reader.readAsArrayBuffer(file.slice(start, end));
  });
}

/** 分片校验和：SHA-256 十六进制小写（UploadController X-Chunk-Checksum 契约） */
async function sha256Hex(content: Uint8Array): Promise<string> {
  const subtle = globalThis.crypto?.subtle;
  if (subtle === undefined) {
    throw ApiError.clientFailure(
      'SHA256_UNAVAILABLE',
      '当前环境不支持 SHA-256（crypto.subtle），无法计算分片校验和',
      0,
      'CLIENT_ERROR',
    );
  }
  const digest = await subtle.digest('SHA-256', content);
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, '0'))
    .join('');
}
