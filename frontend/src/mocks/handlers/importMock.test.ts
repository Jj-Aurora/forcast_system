// Implements: [REQ-04] [REQ-05] [REQ-07] [REQ-08] 导入域 Mock 端点测试（原型演示数据 DD-02/03/04）
// 来源：prototype-plan.md §4.3 FLOW-02~05、§5 STATE-03~16、§6.1 DD-02/03/04；
// spec.md#AC-05/06/07/08/10/40/41/42/43/44/45/47/48/49/50。
// 端点 path 与 services/uploadClient.ts / services/importClient.ts 一致（plan.md#3.3）。
import { describe, expect, it } from 'vitest';
import type { Page, RatioValue } from '../../types/api';
import type {
  ImportResultView,
  ImportTaskView,
  ImportUploadSessionView,
  TaggingTaskView,
} from '../../types/import';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { issueMockToken } from '../mockApi';
import { importMockRoutes } from './importMock';

function request(
  method: string,
  path: string,
  options: { body?: unknown; query?: Record<string, string>; username?: string | null } = {},
): MockRequest {
  const headers = new Headers();
  if (options.username !== null) headers.set('authorization', `Bearer ${issueMockToken(options.username ?? 'analyst')}`);
  return {
    method,
    path,
    segments: path.split('/').filter((part) => part !== ''),
    query: new URLSearchParams(options.query ?? {}),
    body: options.body,
    headers,
  };
}

function handler(method: MockRoute['method'], pattern: string) {
  const route = importMockRoutes.find((item) => item.method === method && item.pattern === pattern);
  if (route === undefined) throw new Error(`未注册 Mock 路由：${method} ${pattern}`);
  // 导入域 Mock 处理器为同步实现（内存态，不发网络请求），收窄类型便于断言
  return route.handler as (req: MockRequest, params: Record<string, string>) => MockResult;
}

function jsonOf<T>(result: MockResult): T {
  return result.json as T;
}

function errorCode(result: MockResult): string {
  return (result.json as { code?: string }).code ?? '';
}

describe('导入域 Mock 越权拦截 [AC-03]（STATE-03，prototype-plan.md §5）', () => {
  it('AC-03 非数据分析员访问导入端点被显式拒绝，不泄露业务数据', () => {
    const denied = handler('GET', 'imports')(request('GET', 'imports', { username: 'auditor' }), {});
    expect(denied.status).toBe(403);
    expect(errorCode(denied)).toBe('FORBIDDEN');
  });

  it('AC-03 未登录访问导入端点显式 401', () => {
    const denied = handler('GET', 'imports/:id')(request('GET', 'imports/1003', { username: null }), { id: '1003' });
    expect(denied.status).toBe(401);
  });
});

describe('分片上传会话 [REQ-04] [AC-06] [AC-47] [AC-48]（STATE-04/05/16）', () => {
  it('AC-06 [REQ-04] 坏格式文件显式拒绝 415：不产生空导入并提示重新选择（STATE-04）', () => {
    const result = handler('POST', 'imports/upload-sessions')(
      request('POST', 'imports/upload-sessions', {
        body: { fileName: '演示样例-坏格式.txt', fileSize: 1024, totalChunks: 1, contentType: 'text/plain' },
      }),
      {},
    );
    expect(result.status).toBe(415);
    expect(errorCode(result)).toBe('UNSUPPORTED_MEDIA_TYPE');
    expect((result.json as { message: string }).message).toContain('重新选择');
  });

  it('AC-06 [REQ-04] 超限文件（3.2GB > 默认上限 3GB）显式拒绝 413（STATE-04）', () => {
    const size = Math.round(3.2 * 1024 * 1024 * 1024);
    const result = handler('POST', 'imports/upload-sessions')(
      request('POST', 'imports/upload-sessions', {
        body: { fileName: '演示样例-超限3.2GB.xlsx', fileSize: size, totalChunks: 410, contentType: '' },
      }),
      {},
    );
    expect(result.status).toBe(413);
    expect(errorCode(result)).toBe('PAYLOAD_TOO_LARGE');
    expect((result.json as { message: string }).message).toContain('3GB');
  });

  it('AC-48 [REQ-04] 大文件（800MB > 500MB 阈值）totalChunks 呈切割分批口径（STATE-16）', () => {
    const size = 800 * 1024 * 1024;
    const result = handler('POST', 'imports/upload-sessions')(
      request('POST', 'imports/upload-sessions', {
        body: { fileName: '演示样例-大文件800MB.csv', fileSize: size, totalChunks: 100, contentType: 'text/csv' },
      }),
      {},
    );
    const session = jsonOf<ImportUploadSessionView>(result);
    expect(session.chunkSize).toBe(8 * 1024 * 1024);
    // 800MB 按 8MB 切割为 100 批，分批口径可观察
    expect(session.totalChunks).toBe(100);
    expect(session.uploadedChunkIndexes).toEqual([]);
  });

  it('AC-47 [REQ-04] 断点续传：会话返回已接收分片部分完成态，分片 PUT 幂等接受（STATE-05）', () => {
    const created = jsonOf<ImportUploadSessionView>(
      handler('POST', 'imports/upload-sessions')(
        request('POST', 'imports/upload-sessions', {
          body: { fileName: '演示样例-中断续传.csv', fileSize: 40 * 1024 * 1024, totalChunks: 5, contentType: 'text/csv' },
        }),
        {},
      ),
    );
    const put = (chunkIndex: number): MockResult =>
      handler('PUT', 'imports/upload-sessions/:uploadId/chunks/:chunkIndex')(
        request('PUT', `imports/upload-sessions/${created.uploadId}/chunks/${chunkIndex}`),
        { uploadId: created.uploadId, chunkIndex: String(chunkIndex) },
      );
    put(0);
    put(1);
    // 幂等：重复上传同一分片不重复累计
    put(1);
    const resumed = jsonOf<ImportUploadSessionView>(
      handler('GET', 'imports/upload-sessions/:uploadId')(
        request('GET', `imports/upload-sessions/${created.uploadId}`),
        { uploadId: created.uploadId },
      ),
    );
    expect(resumed.uploadedChunkIndexes).toEqual([0, 1]);
    expect(resumed.totalChunks).toBe(5);

    // 分片序号越界显式失败
    expect(put(9).status).toBe(422);
  });

  it('AC-45 [REQ-04] completion 幂等：分片不全显式 409，完成后重复提交返回同一任务', () => {
    const created = jsonOf<ImportUploadSessionView>(
      handler('POST', 'imports/upload-sessions')(
        request('POST', 'imports/upload-sessions', {
          body: { fileName: '2026届演示岗位.csv', fileSize: 1024, totalChunks: 1, contentType: 'text/csv' },
        }),
        {},
      ),
    );
    const incomplete = handler('POST', 'imports/upload-sessions/:uploadId/completion')(
      request('POST', `imports/upload-sessions/${created.uploadId}/completion`),
      { uploadId: created.uploadId },
    );
    expect(incomplete.status).toBe(409);
    expect(errorCode(incomplete)).toBe('UPLOAD_INCOMPLETE');

    handler('PUT', 'imports/upload-sessions/:uploadId/chunks/:chunkIndex')(
      request('PUT', `imports/upload-sessions/${created.uploadId}/chunks/0`),
      { uploadId: created.uploadId, chunkIndex: '0' },
    );
    const done1 = jsonOf<ImportTaskView>(
      handler('POST', 'imports/upload-sessions/:uploadId/completion')(
        request('POST', `imports/upload-sessions/${created.uploadId}/completion`),
        { uploadId: created.uploadId },
      ),
    );
    // AC-05：生成具有任务编码和可见状态的导入任务（排队中）
    expect(done1.taskCode).toMatch(/^IMP/);
    expect(done1.importStatus).toBe('QUEUED');

    const done2 = jsonOf<ImportTaskView>(
      handler('POST', 'imports/upload-sessions/:uploadId/completion')(
        request('POST', `imports/upload-sessions/${created.uploadId}/completion`),
        { uploadId: created.uploadId },
      ),
    );
    // 幂等：不重复创建任务
    expect(done2.id).toBe(done1.id);
  });
});

describe('导入任务六态与排队 [REQ-04] [AC-49]（STATE-06）', () => {
  it('AC-49 [REQ-04] 同时多个待执行任务仅 1 个执行其余排队：演示数据含排队中×2', () => {
    const page = jsonOf<Page<ImportTaskView>>(handler('GET', 'imports')(request('GET', 'imports'), {}));
    const queued = page.items.filter((item) => item.importStatus === 'QUEUED');
    expect(queued.length).toBeGreaterThanOrEqual(2);
  });

  it('AC-05 [REQ-04] 任务列表支持状态过滤查询', () => {
    const page = jsonOf<Page<ImportTaskView>>(
      handler('GET', 'imports')(request('GET', 'imports', { query: { importStatus: 'FAILED' } }), {}),
    );
    expect(page.items.length).toBeGreaterThan(0);
    expect(page.items.every((item) => item.importStatus === 'FAILED')).toBe(true);
  });
});

describe('待处理确认数据与超时清理 [REQ-05] [AC-05] [AC-07] [AC-40]（STATE-07/08/09）', () => {
  it('AC-05 [REQ-05] 待处理任务含人工确认所需数据：任务编码、表头、首行、摘要、预匹配（STATE-07）', () => {
    const task = jsonOf<ImportTaskView>(
      handler('GET', 'imports/:id')(request('GET', 'imports/1003'), { id: '1003' }),
    );
    expect(task.importStatus).toBe('PENDING');
    const confirmation = task.confirmation;
    expect(confirmation?.sourceHeaders.length).toBeGreaterThan(0);
    expect(confirmation?.firstRow).not.toBeNull();
    expect(confirmation?.rawRecordCount).toBe(3421);
  });

  it('AC-07 [REQ-05] 预匹配覆盖五匹配方式与三处理状态全枚举，未匹配字段不被静默忽略（STATE-09）', () => {
    const task = jsonOf<ImportTaskView>(
      handler('GET', 'imports/:id')(request('GET', 'imports/1003'), { id: '1003' }),
    );
    const mappings = task.confirmation?.mappings ?? [];
    expect(new Set(mappings.map((item) => item.matchMethod))).toEqual(
      new Set(['CACHE', 'EXACT', 'DICTIONARY', 'AI_SEMANTIC', 'MANUAL', null]),
    );
    expect(new Set(mappings.map((item) => item.status))).toEqual(
      new Set(['PENDING_CONFIRMATION', 'CONFIRMED', 'UNMAPPED']),
    );
    const unmapped = mappings.filter((item) => item.status === 'UNMAPPED');
    expect(unmapped.length).toBeGreaterThan(0);
    expect(unmapped[0].diagnostic).not.toBeNull();
  });

  it('AC-44 [REQ-05] 无缓存且 AI 预映射失败：显式诊断可转人工全量映射（STATE-10）', () => {
    const task = jsonOf<ImportTaskView>(
      handler('GET', 'imports/:id')(request('GET', 'imports/1005'), { id: '1005' }),
    );
    expect(task.confirmation?.diagnostic).toContain('AI 预映射失败');
    expect(task.confirmation?.mappings.every((item) => item.status === 'UNMAPPED')).toBe(true);
  });

  it('AC-40 [REQ-05] 待处理滞留超 2 小时：任务/临时文件/暂存记录已删除并提示重新发起导入（STATE-08）', () => {
    const removed = handler('GET', 'imports/:id')(request('GET', 'imports/1004'), { id: '1004' });
    expect(removed.status).toBe(404);
    expect(errorCode(removed)).toBe('IMPORT_TASK_TIMEOUT_REMOVED');
    const message = (removed.json as { message: string }).message;
    expect(message).toContain('2 小时');
    expect(message).toContain('重新发起导入');

    // 列表保留超时清理提示行（任务/临时文件/暂存记录已删除提示）
    const page = jsonOf<Page<ImportTaskView>>(handler('GET', 'imports')(request('GET', 'imports'), {}));
    const row = page.items.find((item) => item.id === '1004');
    expect(row?.exceptionReason).toContain('已被删除');
  });
});

describe('人工确认提交：同步校验+判重 [REQ-05] [AC-08] [AC-41]（STATE-11/12）', () => {
  it('AC-41 [REQ-05] 版本冲突显式 409，不静默覆盖', () => {
    const conflict = handler('POST', 'imports/:id/confirmation')(
      request('POST', 'imports/1003/confirmation', { body: { mappings: [], version: 99 } }),
      { id: '1003' },
    );
    expect(conflict.status).toBe(409);
  });

  it('AC-08/AC-41 [REQ-05] 确认后转已处理，校验结果含废弃/缺失/重复标记（STATE-11/12）', () => {
    const confirmed = jsonOf<{ importStatus: string }>(
      handler('POST', 'imports/:id/confirmation')(
        request('POST', 'imports/1003/confirmation', { body: { mappings: [], version: 1 } }),
        { id: '1003' },
      ),
    );
    expect(confirmed.importStatus).toBe('PROCESSED');

    const task = jsonOf<ImportTaskView>(
      handler('GET', 'imports/:id')(request('GET', 'imports/1003'), { id: '1003' }),
    );
    expect(task.importStatus).toBe('PROCESSED');
    expect(task.confirmation).toBeNull();

    const result = jsonOf<ImportResultView>(
      handler('GET', 'imports/:id/results')(
        request('GET', 'imports/1003/results', { query: { size: '20' } }),
        { id: '1003' },
      ),
    );
    const statuses = new Set(result.jobs.items.map((item) => item.status));
    expect(statuses).toEqual(new Set(['VALID', 'DUPLICATE', 'DISCARDED']));
    // DD-04 废弃样例：公司/岗位缺失、格式错误、薪资为负、下限>上限
    const discarded = result.jobs.items.filter((item) => item.status === 'DISCARDED').map((item) => item.diagnostic);
    expect(discarded).toEqual(
      expect.arrayContaining(['公司名称缺失', '岗位名称缺失', '薪资为负', '薪资下限高于上限', '公司名称格式错误']),
    );
    // DD-04 缺失标记：薪资/发布时间缺失（STATE-11）
    const missing = result.jobs.items.filter((item) => item.status === 'VALID' && item.diagnostic != null);
    expect(missing.map((item) => item.diagnostic)).toEqual(expect.arrayContaining(['薪资', '发布日期']));
    // DD-04 重复标记：后出现者标重复、原始保留、不入统计（STATE-12）
    const duplicate = result.jobs.items.filter((item) => item.status === 'DUPLICATE');
    expect(duplicate.length).toBeGreaterThan(0);
    expect(duplicate[0].diagnostic).toContain('后出现者标记重复');
    expect(result.counts.duplicate).toBe(duplicate.length);
    // 重复项不进入有效统计：raw = valid + duplicate + discarded
    expect(result.counts.raw).toBe(result.counts.valid + result.counts.duplicate + result.counts.discarded);
  });
});

describe('异步 AI 打标进度 [REQ-07] [AC-42] [AC-50]（STATE-13/26）', () => {
  it('AC-42/AC-50 [REQ-07] 每次查询推进模拟进度：PENDING→RUNNING→SUCCEEDED，子任务独立状态', async () => {
    const first = jsonOf<TaggingTaskView[]>(
      handler('GET', 'imports/:id/tagging-tasks')(request('GET', 'imports/1007/tagging-tasks'), { id: '1007' }),
    );
    expect(first.some((item) => item.status === 'SUCCEEDED')).toBe(true);
    expect(first.some((item) => item.status === 'RUNNING' || item.status === 'PENDING')).toBe(true);

    // 持续查询推进至全部成功 → 自动正式导入，任务「已完成」（AC-09）
    let latest = first;
    for (let i = 0; i < 20 && latest.some((item) => item.status !== 'SUCCEEDED'); i += 1) {
      latest = jsonOf<TaggingTaskView[]>(
        handler('GET', 'imports/:id/tagging-tasks')(request('GET', 'imports/1007/tagging-tasks'), { id: '1007' }),
      );
    }
    expect(latest.every((item) => item.status === 'SUCCEEDED')).toBe(true);
    const task = jsonOf<ImportTaskView>(
      handler('GET', 'imports/:id')(request('GET', 'imports/1007'), { id: '1007' }),
    );
    expect(task.importStatus).toBe('COMPLETED');
  });
});

describe('失败重试幂等 [REQ-08] [AC-10] [AC-45]（STATE-14/FLOW-05）', () => {
  it('AC-45 [REQ-08] 仅失败/未完成子任务复转，成功环节复用已有结果不重复执行', () => {
    const retried = jsonOf<TaggingTaskView[]>(
      handler('POST', 'imports/:id/analysis')(
        request('POST', 'imports/1009/analysis', { body: { version: 2 } }),
        { id: '1009' },
      ),
    );
    // STATE-24：企业打标已正常生成并保留，成功环节不重复执行
    const succeeded = retried.filter((item) => item.status === 'SUCCEEDED');
    expect(succeeded.map((item) => item.type)).toEqual(['SKILL_EXTRACTION', 'TAG_MAPPING', 'ENTERPRISE_MARKING']);
    // 仅失败/未完成环节复转（AC-45）：AI 协同（失败）+ 岗位归类（未完成）
    const restarted = retried.filter((item) => item.status === 'PENDING');
    expect(restarted.map((item) => item.type)).toEqual(['JOB_CLASSIFICATION', 'AI_COLLABORATION']);

    const task = jsonOf<ImportTaskView>(handler('GET', 'imports/:id')(request('GET', 'imports/1009'), { id: '1009' }));
    expect(task.importStatus).toBe('ANALYZING');
  });

  it('AC-45 [REQ-08] 全部环节已成功时重试为幂等空转：不重复执行不重复正式导入', () => {
    const before = jsonOf<ImportTaskView>(handler('GET', 'imports/:id')(request('GET', 'imports/1008'), { id: '1008' }));
    const retried = jsonOf<TaggingTaskView[]>(
      handler('POST', 'imports/:id/analysis')(
        request('POST', 'imports/1008/analysis', { body: { version: 2 } }),
        { id: '1008' },
      ),
    );
    expect(retried.every((item) => item.status === 'SUCCEEDED')).toBe(true);
    const task = jsonOf<ImportTaskView>(handler('GET', 'imports/:id')(request('GET', 'imports/1008'), { id: '1008' }));
    expect(task.importStatus).toBe('COMPLETED');
    // 幂等：不重复正式导入，完成时间不被重置
    expect(task.completedAt).toBe(before.completedAt);
  });

  it('AC-45 [REQ-08] 版本冲突显式 409', () => {
    const conflict = handler('POST', 'imports/:id/analysis')(
      request('POST', 'imports/1009/analysis', { body: { version: 99 } }),
      { id: '1009' },
    );
    expect(conflict.status).toBe(409);
  });

  it('AC-10 [REQ-08] 重试后再失败继续显式暴露诊断，再次重试后按实际执行结果更新状态（FLOW-05）', () => {
    const advance = (): TaggingTaskView[] => {
      let rows: TaggingTaskView[] = [];
      for (let i = 0; i < 20; i += 1) {
        rows = jsonOf<TaggingTaskView[]>(
          handler('GET', 'imports/:id/tagging-tasks')(request('GET', 'imports/1009/tagging-tasks'), { id: '1009' }),
        );
        if (!rows.some((item) => item.status === 'RUNNING' || item.status === 'PENDING')) break;
      }
      return rows;
    };

    // 幂等重置失败/未完成环节（与用例执行顺序解耦：成功环节始终保留）
    handler('POST', 'imports/:id/analysis')(
      request('POST', 'imports/1009/analysis', { body: { version: 2 } }),
      { id: '1009' },
    );

    // 首轮重试后推进：AI 协同环节再次失败，诊断继续显式暴露（禁静默降级）
    let rows = advance();
    const failed = rows.find((item) => item.type === 'AI_COLLABORATION');
    expect(failed?.status).toBe('FAILED');
    expect(failed?.diagnostic).toContain('重试后再次失败');
    // 成功环节（含企业打标）不被回退（STATE-24：已生成标记保留）
    expect(rows.find((item) => item.type === 'ENTERPRISE_MARKING')?.status).toBe('SUCCEEDED');

    // 再次重试后成功：任务按实际执行结果更新为已完成（自动正式导入）
    handler('POST', 'imports/:id/analysis')(
      request('POST', 'imports/1009/analysis', { body: { version: 2 } }),
      { id: '1009' },
    );
    rows = advance();
    expect(rows.every((item) => item.status === 'SUCCEEDED')).toBe(true);
    const task = jsonOf<ImportTaskView>(handler('GET', 'imports/:id')(request('GET', 'imports/1009'), { id: '1009' }));
    expect(task.importStatus).toBe('COMPLETED');
    expect(task.completedAt).not.toBeNull();
  });
});

describe('导入结果面板 [REQ-07] [AC-43] [REQ-16]（STATE-15）', () => {
  it('AC-43 [REQ-07] 已完成任务结果面板：计数/比率/岗位分页全字段', () => {
    const result = jsonOf<ImportResultView>(
      handler('GET', 'imports/:id/results')(request('GET', 'imports/1008/results'), { id: '1008' }),
    );
    expect(result.counts).toEqual({ raw: 12, valid: 5, duplicate: 2, discarded: 5, softwareRelated: 2 });
    expect(result.rates.valid.value).toBe('41.67%');
    // 软件岗位导入占比：分母为有效记录数
    expect(result.rates.softwareImport).toMatchObject({ numerator: 2, denominator: 5, value: '40.00%', available: true });
    expect(result.task.taskCode).toBe('IMP20261203000000008');
    expect(result.jobs.total).toBe(12);
    expect(result.jobs.items).toHaveLength(10);

    const page2 = jsonOf<ImportResultView>(
      handler('GET', 'imports/:id/results')(request('GET', 'imports/1008/results', { query: { page: '2', size: '10' } }), {
        id: '1008',
      }),
    );
    expect(page2.jobs.page).toBe(2);
    expect(page2.jobs.items).toHaveLength(2);
  });

  it('REQ-16 比率分母为零：available=false、value=null，不伪造 0%', () => {
    const result = jsonOf<ImportResultView>(
      handler('GET', 'imports/:id/results')(request('GET', 'imports/1006/results'), { id: '1006' }),
    );
    const ai: RatioValue = result.rates.aiTaggingSuccess;
    expect(ai.available).toBe(false);
    expect(ai.value).toBeNull();
  });
});
