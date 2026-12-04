// Implements: [REQ-01] [AC-02] ApiError 类型映射（tasks.md T203，来源 plan.md#3.5 核心 DTO 契约）
// 类型契约 [plan.md#3.7]：TS 类型与公共 DTO 一致；ID/时间戳字段一律 String 序列化（如 requestId）。
// 唯一事实来源：contracts/api-error.sample.json（测试以该样例做 assertSameShape 字段形态断言）。

/** 业务字段校验明细（plan.md#3.5） */
export interface ApiErrorDetail {
  field?: string;
  reason: string;
}

// —— 通用业务 DTO（plan.md#3.5；tasks.md T208/T210 导入与看板共用）——

/** 分页结果（plan.md#3.5 Page<T>） */
export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

/** 统一分析筛选（plan.md#3.5 AnalysisFilter；看板各板块共用） */
export interface AnalysisFilter {
  from?: string;
  to?: string;
  enterpriseNames?: string[];
  cities?: string[];
  jobNames?: string[];
  standardTagIds?: string[];
}

/** 期间对比值（plan.md#3.5 ComparisonValue）；rate 为后端已格式化字符串透传，前端不重算（INV-13/14） */
export interface ComparisonValue {
  current: string;
  baseline?: string | null;
  rate?: string | null;
  comparisonAvailable: boolean;
}

/** 比率值（plan.md#3.5 RatioValue）；value 为后端已格式化字符串透传，前端不重算（INV-13/14） */
export interface RatioValue {
  numerator: number;
  denominator: number;
  value?: string | null;
  available: boolean;
}

/** 统一错误响应体，字段与 contracts/api-error.sample.json 一致 */
export interface ApiErrorBody {
  code: string;
  message: string;
  requestId: string;
  service?: string;
  details?: ApiErrorDetail[];
}

/** 错误分类（plan.md#3.7 错误反馈：401/403/409/429/503 分别处理，语义可区分） */
export type ApiErrorCategory =
  | 'UNAUTHORIZED'
  | 'FORBIDDEN'
  | 'CONFLICT'
  | 'RATE_LIMITED'
  | 'SERVICE_UNAVAILABLE'
  | 'CLIENT_ERROR'
  | 'SERVER_ERROR'
  | 'NETWORK_ERROR'
  | 'DOWNLOAD_ERROR';

// 错误响应体非 ApiError 结构时按状态码回退 code，词汇与后端 GlobalExceptionHandler 一致（统一语言）
const FALLBACK_CODES: Record<number, string> = {
  400: 'INVALID_ARGUMENT',
  401: 'UNAUTHENTICATED',
  403: 'FORBIDDEN',
  404: 'NOT_FOUND',
  409: 'CONFLICT',
  413: 'PAYLOAD_TOO_LARGE',
  415: 'UNSUPPORTED_MEDIA_TYPE',
  422: 'UNPROCESSABLE',
  429: 'RATE_LIMITED',
  502: 'BAD_GATEWAY',
  503: 'SERVICE_UNAVAILABLE',
};

function categoryForStatus(status: number): ApiErrorCategory {
  if (status === 401) return 'UNAUTHORIZED';
  if (status === 403) return 'FORBIDDEN';
  if (status === 409) return 'CONFLICT';
  if (status === 429) return 'RATE_LIMITED';
  if (status === 503) return 'SERVICE_UNAVAILABLE';
  if (status >= 400 && status < 500) return 'CLIENT_ERROR';
  return 'SERVER_ERROR';
}

function newRequestId(): string {
  // 网关未返回 X-Request-Id 时生成客户端关联 ID，保持 String 序列化
  return globalThis.crypto?.randomUUID?.() ?? `local-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

function isApiErrorBody(value: unknown): value is ApiErrorBody {
  if (typeof value !== 'object' || value === null) return false;
  const candidate = value as Record<string, unknown>;
  if (
    typeof candidate.code !== 'string' ||
    typeof candidate.message !== 'string' ||
    typeof candidate.requestId !== 'string'
  ) {
    return false;
  }
  if (candidate.service !== undefined && typeof candidate.service !== 'string') return false;
  if (candidate.details !== undefined) {
    if (!Array.isArray(candidate.details)) return false;
    for (const item of candidate.details as Array<Record<string, unknown>>) {
      if (typeof item !== 'object' || item === null || typeof item.reason !== 'string') return false;
      if (item.field !== undefined && typeof item.field !== 'string') return false;
    }
  }
  return true;
}

/**
 * 统一 API 错误（plan.md#3.5 ApiError）。
 * 契约字段（与 contracts/api-error.sample.json 一致）：code/message/requestId/service/details；
 * status 与 category 为前端拦截层诊断/分类字段，不属于响应体契约。
 */
export class ApiError extends Error implements ApiErrorBody {
  readonly code: string;
  readonly requestId: string;
  readonly service: string | undefined;
  readonly details: ApiErrorDetail[] | undefined;
  readonly status: number;
  readonly category: ApiErrorCategory;

  constructor(body: ApiErrorBody, status: number, category: ApiErrorCategory) {
    super(body.message);
    this.name = 'ApiError';
    this.code = body.code;
    this.requestId = body.requestId;
    this.service = body.service;
    this.details = body.details;
    this.status = status;
    this.category = category;
  }

  /**
   * 4xx/5xx 响应转 ApiError（plan.md#3.7 异常拦截）。
   * 响应体为 ApiError 结构时按契约透传；否则按状态码回退 code（plan.md#3.6），仍显式上抛。
   */
  static fromResponse(status: number, body: unknown, requestIdHeader: string | null): ApiError {
    const category = categoryForStatus(status);
    if (isApiErrorBody(body)) {
      return new ApiError(body, status, category);
    }
    return new ApiError(
      {
        code: FALLBACK_CODES[status] ?? (status >= 500 ? 'INTERNAL_ERROR' : 'INVALID_ARGUMENT'),
        message: `请求失败：HTTP ${status}`,
        requestId: requestIdHeader ?? newRequestId(),
      },
      status,
      category,
    );
  }

  /** 前端拦截层失败（网络中断、响应体非法、响应类型不符）显式类型化上抛，禁止吞错 */
  static clientFailure(code: string, message: string, status: number, category: ApiErrorCategory): ApiError {
    return new ApiError({ code, message, requestId: newRequestId() }, status, category);
  }
}
