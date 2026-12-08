// 原型 Mock 数据层公共契约（prototype-plan.md PD-05/PD-06，§6.2 Mock 边界、§6.3 外部依赖替代）
// 演示数据集 DD-01~10 全部虚构（prototype-plan.md §6.1），刷新即重置；不发真实网络请求。
export interface MockRequest {
  method: string;
  /** /api 前缀之后的路径（不含查询串，无尾斜杠） */
  path: string;
  segments: string[];
  query: URLSearchParams;
  /** application/json 解析后的对象，或 multipart 的 FormData；其他请求体为 undefined */
  body: unknown;
  headers: Headers;
}

export interface MockResult {
  /** 缺省 200；json 为 undefined 且无 blob 时按 204 处理 */
  status?: number;
  json?: unknown;
  blob?: Blob | null;
  contentType?: string;
  headers?: Record<string, string>;
  /** 模拟延迟（PD-06 模拟行为）；缺省 MOCK_DELAY_MS */
  delayMs?: number;
}

export type MockHandler = (req: MockRequest, params: Record<string, string>) => MockResult | Promise<MockResult>;

export interface MockRoute {
  method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  /** 路径模式，支持 :param 段（如 imports/:taskId/confirmation） */
  pattern: string;
  handler: MockHandler;
}
