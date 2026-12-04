// Implements: [REQ-01] [AC-02] API Client 错误拦截测试（tasks.md T202）
// 逐条对应 plan.md#3.7「异常拦截 / 错误反馈 / 下载一致性」；契约断言数据源为 contracts/api-error.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import apiErrorSample from '../../../contracts/api-error.sample.json';
import { ApiError, type ApiErrorBody } from '../types/api';
import {
  AUTH_TOKEN_KEY,
  downloadFile,
  request,
  setAuthFailureActions,
  setFileSaver,
} from './httpClient';

// 类型契约 [plan.md#3.7]：TS 类型与公共 DTO 一致（编译期断言，sample 可赋给 ApiErrorBody）
const contractSample: ApiErrorBody = apiErrorSample;

interface FakeResponseOptions {
  status: number;
  jsonBody?: unknown;
  textBody?: string;
  contentType?: string;
  requestId?: string;
  blobBytes?: number;
  blobReadError?: Error;
}

function fakeResponse(options: FakeResponseOptions): Response {
  const headerMap: Record<string, string> = {};
  if (options.contentType !== undefined) headerMap['content-type'] = options.contentType;
  if (options.requestId !== undefined) headerMap['x-request-id'] = options.requestId;
  return {
    status: options.status,
    headers: {
      get: (name: string): string | null => headerMap[name.toLowerCase()] ?? null,
    },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      // 非 JSON 错误体（如网关 HTML 错误页）：与真实 res.json() 一样抛 SyntaxError
      return JSON.parse(options.textBody ?? '<html>bad gateway</html>');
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

describe('统一 API Client 错误拦截 [REQ-01] [AC-02]（plan.md#3.7 异常拦截/错误反馈/下载一致性）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('§3.7 环境与配置：baseURL 取 VITE_API_BASE_URL（/api），请求仅发往网关路径', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { id: '1' }, contentType: 'application/json' }));

    await request({ path: '/imports', query: { page: '1' } });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/imports?page=1');
  });

  it('§3.5/§3.7：成功响应直接返回业务 DTO，不套通用 Result<T>', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { id: '1', importStatus: 'QUEUED' }, contentType: 'application/json' }));

    const result = await request<{ id: string; importStatus: string }>({ path: '/imports/1' });

    expect(result).toEqual({ id: '1', importStatus: 'QUEUED' });
  });

  it('§3.7 异常拦截：4xx 转 ApiError（契约字段 code/message/requestId/service/details）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 422, jsonBody: apiErrorSample, contentType: 'application/json' }));

    const error = await captureError(request({ path: '/analysis/jobs', method: 'POST', body: {} }));

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      code: 'UNPROCESSABLE',
      message: apiErrorSample.message,
      requestId: apiErrorSample.requestId,
      service: apiErrorSample.service,
      details: apiErrorSample.details,
      status: 422,
      category: 'CLIENT_ERROR',
    });
  });

  it('§3.7 异常拦截：5xx 转 ApiError 并保留诊断（requestId/service）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 500,
        jsonBody: { code: 'INTERNAL_ERROR', message: '内部错误', requestId: 'req-500', service: 'user-service' },
        contentType: 'application/json',
      }),
    );

    const error = await captureError(request({ path: '/admin/users' }));

    expect(error).toMatchObject({
      code: 'INTERNAL_ERROR',
      requestId: 'req-500',
      service: 'user-service',
      status: 500,
      category: 'SERVER_ERROR',
    });
  });

  it('§3.7 异常拦截：禁止未处理 Promise —— 失败一律以 ApiError 显式上抛（不吞错、不返回 null）', async () => {
    fetchMock.mockRejectedValueOnce(new Error('ECONNREFUSED'));
    const jsonError = await captureError(request({ path: '/dashboard' }));
    expect(jsonError.category).toBe('NETWORK_ERROR');
    expect(jsonError.status).toBe(0);

    fetchMock.mockRejectedValueOnce(new Error('ECONNREFUSED'));
    const downloadError = await captureError(downloadFile({ path: '/reports/1/export', fileName: 'report.pdf' }));
    expect(downloadError.category).toBe('NETWORK_ERROR');
  });

  it('§3.7 错误反馈：401 清理认证态并跳登录 [REQ-01][AC-02]', async () => {
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'expired-token');
    const navigateToLogin = vi.fn();
    setAuthFailureActions({ navigateToLogin });

    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 401,
        jsonBody: { code: 'UNAUTHENTICATED', message: '令牌无效', requestId: 'req-401', service: 'user-service' },
        contentType: 'application/json',
      }),
    );

    const error = await captureError(request({ path: '/imports' }));

    expect(error).toMatchObject({ code: 'UNAUTHENTICATED', status: 401, category: 'UNAUTHORIZED' });
    // 清理认证态
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBeNull();
    // 跳登录
    expect(navigateToLogin).toHaveBeenCalledTimes(1);
    expect(navigateToLogin).toHaveBeenCalledWith('/login');
  });

  it('§3.7 错误反馈：403/409/503 分类处理，语义可区分不混为一谈', async () => {
    const navigateToLogin = vi.fn();
    const clearAuthState = vi.fn();
    setAuthFailureActions({ navigateToLogin, clearAuthState });
    window.localStorage.setItem(AUTH_TOKEN_KEY, 'valid-token');

    const cases = [
      { status: 403, code: 'FORBIDDEN', category: 'FORBIDDEN' },
      { status: 409, code: 'CONFLICT', category: 'CONFLICT' },
      { status: 503, code: 'SERVICE_UNAVAILABLE', category: 'SERVICE_UNAVAILABLE' },
    ];
    const categories: string[] = [];
    for (const item of cases) {
      fetchMock.mockResolvedValueOnce(
        fakeResponse({
          status: item.status,
          jsonBody: { code: item.code, message: `HTTP ${item.status}`, requestId: 'req-cls', service: 'data-service' },
          contentType: 'application/json',
        }),
      );
      const error = await captureError(request({ path: '/imports' }));
      expect(error.status).toBe(item.status);
      expect(error.category).toBe(item.category);
      categories.push(error.category);
    }

    // 语义可区分，不混为一谈
    expect(new Set(categories).size).toBe(3);
    // 非 401 不触发认证清理与跳登录
    expect(clearAuthState).not.toHaveBeenCalled();
    expect(navigateToLogin).not.toHaveBeenCalled();
    expect(window.localStorage.getItem(AUTH_TOKEN_KEY)).toBe('valid-token');
  });

  it('§3.7 错误反馈：429 限流单独分类', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 429,
        jsonBody: { code: 'RATE_LIMITED', message: '请求过于频繁', requestId: 'req-429', service: 'gateway' },
        contentType: 'application/json',
      }),
    );

    const error = await captureError(request({ path: '/dashboard' }));

    expect(error).toMatchObject({ status: 429, category: 'RATE_LIMITED' });
  });

  it('§3.7 类型契约：ApiError 与 contracts/api-error.sample.json 字段形态一致（assertSameShape）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 422, jsonBody: apiErrorSample, contentType: 'application/json' }));

    const error = await captureError(request({ path: '/analysis/jobs', method: 'POST', body: {} }));

    assertSameShape(apiErrorSample, error);
  });

  it('§3.7 类型契约：ID/时间戳字段一律 String 序列化', async () => {
    expect(typeof contractSample.requestId).toBe('string');

    // 网关未返回 X-Request-Id 时生成的客户端关联 ID 同样保持 String
    fetchMock.mockRejectedValueOnce(new Error('offline'));
    const error = await captureError(request({ path: '/dashboard' }));
    expect(typeof error.requestId).toBe('string');
    expect(error.requestId.length).toBeGreaterThan(0);
  });

  it('§3.7 下载一致性：仅完整成功响应才保存文件', async () => {
    const fileSaver = vi.fn();
    setFileSaver(fileSaver);
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, contentType: 'application/pdf', blobBytes: 1024 }));

    const blob = await downloadFile({ path: '/reports/1/export', fileName: 'report.pdf', expectedContentType: 'application/pdf' });

    expect(blob.size).toBe(1024);
    expect(fileSaver).toHaveBeenCalledTimes(1);
    expect(fileSaver.mock.calls[0][0].size).toBe(1024);
    expect(fileSaver.mock.calls[0][1]).toBe('report.pdf');
  });

  it('§3.7 下载一致性：失败读取 ApiError，不保存半截文件', async () => {
    const fileSaver = vi.fn();
    setFileSaver(fileSaver);
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 503,
        contentType: 'application/json',
        jsonBody: { code: 'SERVICE_UNAVAILABLE', message: '导出服务不可用', requestId: 'req-dl', service: 'data-service' },
      }),
    );

    const error = await captureError(downloadFile({ path: '/reports/1/export', fileName: 'report.pdf', expectedContentType: 'application/pdf' }));

    expect(error).toMatchObject({ code: 'SERVICE_UNAVAILABLE', status: 503, category: 'SERVICE_UNAVAILABLE' });
    expect(fileSaver).not.toHaveBeenCalled();
  });

  it('§3.7 下载一致性：响应体读取中断/截断不落文件，显式上抛 ApiError', async () => {
    const fileSaver = vi.fn();
    setFileSaver(fileSaver);
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, contentType: 'application/pdf', blobReadError: new Error('network reset') }));

    const error = await captureError(downloadFile({ path: '/reports/1/export', fileName: 'report.pdf', expectedContentType: 'application/pdf' }));

    expect(error.category).toBe('NETWORK_ERROR');
    expect(fileSaver).not.toHaveBeenCalled();
  });

  it('§3.7 下载一致性：校验响应类型，与期望内容类型不符不落文件', async () => {
    const fileSaver = vi.fn();
    setFileSaver(fileSaver);
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        contentType: 'application/json',
        jsonBody: { code: 'INTERNAL_ERROR', message: '导出失败', requestId: 'req-ct', service: 'data-service' },
      }),
    );

    const error = await captureError(downloadFile({ path: '/reports/1/export', fileName: 'report.pdf', expectedContentType: 'application/pdf' }));

    expect(error).toMatchObject({ code: 'UNSUPPORTED_MEDIA_TYPE', category: 'DOWNLOAD_ERROR' });
    expect(fileSaver).not.toHaveBeenCalled();
  });
});
