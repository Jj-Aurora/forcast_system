// Implements: [REQ-03] [REQ-31] [AC-51] 系统管理 Client 测试（tasks.md T220）
// 来源：spec.md#REQ-03（用户角色、参数、备份恢复；失败显式提示并保留诊断信息）、
// spec.md#REQ-31/AC-51（模型用量实时透传、仅系统管理员、失败显式提示不展示空值或伪造数值）、
// plan.md#3.3 /admin/users、/admin/configs/{key}、/admin/backups、/model-usage（路由原文无 v1）。
// 类型契约唯一事实来源：contracts/model-usage.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import schoolCitySample from '../../../contracts/internal-configs-school-city.sample.json';
import modelUsageSample from '../../../contracts/model-usage.sample.json';
import { ApiError } from '../types/api';
import * as adminClient from './adminClient';
import {
  canViewModelUsage,
  createModel,
  createUser,
  getBackupSummary,
  getModelUsage,
  getSystemConfig,
  listModels,
  listUsers,
  MODEL_USAGE_LABELS,
  restoreBackup,
  runBackup,
  toRole,
  updateModel,
  updateModelStatus,
  updateSystemConfig,
  updateUser,
  type ModelUsage,
} from './adminClient';

interface FakeResponseOptions {
  status: number;
  jsonBody?: unknown;
}

function fakeResponse(options: FakeResponseOptions): Response {
  return {
    status: options.status,
    headers: { get: (): string | null => null },
    json: async (): Promise<unknown> => {
      if (options.jsonBody !== undefined) return options.jsonBody;
      return JSON.parse('<html>not json</html>');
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

describe('用户/角色维护 [REQ-03]（plan.md#3.3 /admin/users；固定六类角色）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('REQ-03 固定六类角色词表转换：SYSTEM_ADMIN/SUPER_ADMIN/TEACHER/DATA_ANALYST/PROGRAM_DIRECTOR/AUDITOR，词表外显式抛错', () => {
    const sixRoles = ['SYSTEM_ADMIN', 'SUPER_ADMIN', 'TEACHER', 'DATA_ANALYST', 'PROGRAM_DIRECTOR', 'AUDITOR'];
    for (const role of sixRoles) {
      expect(toRole(role)).toBe(role);
    }
    // 固定权限矩阵（plan.md#2.1）：角色词表外取值显式抛错，禁静默归类
    expect(() => toRole('ADMIN')).toThrow(/词表外取值/);
    expect(() => toRole('admin')).toThrow(/词表外取值/);
  });

  it('REQ-03 用户查询：GET /api/admin/users（分页）返回用户页', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          items: [{ id: '7', username: '数据分析员张三', roles: ['DATA_ANALYST'], version: 1 }],
          total: 1,
          page: 1,
          size: 20,
        },
      }),
    );

    const page = await listUsers({ page: 1, size: 20 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    const parsed = new URL(url as string, 'http://localhost');
    expect(parsed.pathname).toBe('/api/admin/users');
    expect(parsed.searchParams.get('page')).toBe('1');
    expect(parsed.searchParams.get('size')).toBe('20');
    expect(page.total).toBe(1);
    expect(page.items[0].roles).toEqual(['DATA_ANALYST']);
  });

  it('REQ-03 新建用户：POST /api/admin/users（用户资料、固定角色分配）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: { id: '8', username: '新教师', roles: ['TEACHER'], version: 1 },
      }),
    );

    const user = await createUser({ username: '新教师', roles: ['TEACHER'] });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/users');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ username: '新教师', roles: ['TEACHER'] });
    // ID String 序列化（plan.md#3.7）
    expect(user.id).toBe('8');
    expect(typeof user.id).toBe('string');
  });

  it('REQ-03 新建用户角色词表外：显式抛错且不发请求（固定六类角色）', () => {
    expect(() => createUser({ username: '临时账号', roles: ['ADMIN' as never] })).toThrow(/词表外取值/);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('REQ-03 修改用户及角色分配：PUT /api/admin/users/{id}（用户资料、角色、版本）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: { id: '7', username: '数据分析员张三', roles: ['DATA_ANALYST', 'AUDITOR'], version: 2 },
      }),
    );

    await updateUser('7', { username: '数据分析员张三', roles: ['DATA_ANALYST', 'AUDITOR'], version: 1 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/users/7');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual({
      username: '数据分析员张三',
      roles: ['DATA_ANALYST', 'AUDITOR'],
      version: 1,
    });
  });

  it('REQ-03 版本冲突 409：显式提示不覆盖（CONFLICT 语义分类）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配，用户资料已被他人修改' } }));

    const error = await captureError(updateUser('7', { username: '数据分析员张三', roles: ['AUDITOR'], version: 99 }));

    expect(error).toMatchObject({ status: 409, code: 'CONFLICT', category: 'CONFLICT' });
  });
});

describe('系统参数维护 [REQ-03]（plan.md#3.3 /admin/configs/{key}）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('REQ-03 参数查询：GET /api/admin/configs/{key} 返回参数详情（参数值、版本）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: schoolCitySample }));

    const config = await getSystemConfig('school-city');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/configs/school-city');
    expect(init.method).toBe('GET');
    assertSameShape(schoolCitySample, config);
    expect(config.value).toBe('上海');
    expect(config.version).toBe(2);
  });

  it('REQ-03 参数更新：PUT /api/admin/configs/{key}（参数值、版本防并发）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...schoolCitySample, value: '北京', version: 3 } }),
    );

    const config = await updateSystemConfig('school-city', { value: '北京', version: 2 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/configs/school-city');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual({ value: '北京', version: 2 });
    expect(config.value).toBe('北京');
  });

  it('REQ-03 参数版本冲突 409：显式提示不覆盖', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配，参数已被他人修改' } }));

    const error = await captureError(updateSystemConfig('school-city', { value: '北京', version: 99 }));

    expect(error).toMatchObject({ status: 409, code: 'CONFLICT', category: 'CONFLICT' });
  });
});

describe('备份任务 [REQ-03]（plan.md#3.3 /admin/backups、/admin/backups/{id}/restore；逐服务显式）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('REQ-03 备份汇总：GET /api/admin/backups 逐服务显式，未执行显示 NOT_RUN', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          results: [
            { service: 'data-service', status: 'NOT_RUN', message: null },
            { service: 'course-service', status: 'NOT_RUN', message: null },
          ],
        },
      }),
    );

    const summary = await getBackupSummary();

    expect(fetchMock.mock.calls[0][0]).toBe('/api/admin/backups');
    expect(summary.results).toHaveLength(2);
    expect(summary.results[0]).toEqual({ service: 'data-service', status: 'NOT_RUN', message: null });
  });

  it('REQ-03 发起备份：POST /api/admin/backups（触发原因）→ 202 备份任务，逐服务回执显式', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 202,
        jsonBody: {
          type: 'BACKUP',
          backupId: 5,
          overallStatus: 'TRIGGERED',
          results: [
            { service: 'data-service', status: 'SUCCEEDED', message: '备份完成' },
            { service: 'course-service', status: 'SUCCEEDED', message: '备份完成' },
          ],
        },
      }),
    );

    const task = await runBackup('每日备份');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/backups');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ reason: '每日备份' });
    expect(task.type).toBe('BACKUP');
    // ID String 序列化（plan.md#3.7）
    expect(task.backupId).toBe('5');
    expect(typeof task.backupId).toBe('string');
    expect(task.results).toHaveLength(2);
  });

  it('REQ-03 恢复：POST /api/admin/backups/{id}/restore，恢复结果逐服务显式展示', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 202,
        jsonBody: {
          type: 'RESTORE',
          backupId: 5,
          overallStatus: 'TRIGGERED',
          results: [
            { service: 'data-service', status: 'SUCCEEDED', message: '恢复完成' },
            { service: 'course-service', status: 'FAILED', message: '恢复失败：存储不可用' },
          ],
        },
      }),
    );

    const task = await restoreBackup('5', '恢复演练');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/backups/5/restore');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ reason: '恢复演练' });
    expect(task.type).toBe('RESTORE');
    // 逐服务显式（T320 完成判据：备份恢复结果逐服务显式展示），失败服务诊断不吞
    expect(task.results[0]).toEqual({ service: 'data-service', status: 'SUCCEEDED', message: '恢复完成' });
    expect(task.results[1]).toEqual({ service: 'course-service', status: 'FAILED', message: '恢复失败：存储不可用' });
  });

  it('REQ-03 备份失败 500：显式提示并保留诊断信息，不吞错（spec 异常场景）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 500, jsonBody: { error: '备份协调整体失败：data-service（存储不可用）' } }),
    );

    const error = await captureError(runBackup('每日备份'));

    expect(error.status).toBe(500);
    expect(error.category).toBe('SERVER_ERROR');
  });
});

describe('模型用量只读展示 [REQ-31] [AC-51]（plan.md#3.3 GET /model-usage，实时透传不落库不缓存）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-51 模型用量 8 字段映射：套餐标识、计费周期起、计费周期止、周期积分总额度、已用积分、剩余积分、是否自动续费、是否启用 MiMo Claw', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: modelUsageSample }));

    const usage = await getModelUsage();

    expect(fetchMock.mock.calls[0][0]).toBe('/api/model-usage');
    // 展示值与接口返回一致，不重算（AC-51）
    expect(usage).toEqual({
      planCode: 'pro',
      periodStart: '2026-09-21 23:59:59',
      periodEnd: '2027-09-21 23:59:59',
      totalCredits: 10000000,
      usedCredits: 1500000,
      remainingCredits: 8500000,
      autoRenew: false,
      clawEnabled: true,
    });
    // 8 字段展示映射（spec.md 术语表“模型用量”）
    expect(Object.keys(MODEL_USAGE_LABELS)).toHaveLength(8);
    expect(MODEL_USAGE_LABELS).toEqual({
      planCode: '套餐标识',
      periodStart: '计费周期起',
      periodEnd: '计费周期止',
      totalCredits: '周期积分总额度',
      usedCredits: '已用积分',
      remainingCredits: '剩余积分',
      autoRenew: '是否自动续费',
      clawEnabled: '是否启用 MiMo Claw',
    });
  });

  it('AC-51 获取失败显式提示、不展示空值或伪造数值：503 显式上抛，不返回 0/空值对象', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 503, jsonBody: { error: '大模型套餐余量接口不可用' } }),
    );

    const error = await captureError(getModelUsage());

    expect(error.status).toBe(503);
    expect(error.category).toBe('SERVICE_UNAVAILABLE');
    // 失败不落展示数据：调用以拒绝结束，不得解析出空值/伪造数值
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('AC-51 响应结构非法：8 字段缺字段/类型非法显式失败，不以 0/空值冒充', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...modelUsageSample, remainingCredits: undefined } }),
    );

    await expect(getModelUsage()).rejects.toThrow(/结构非法/);
  });

  it('AC-51 非系统管理员被拒绝：按角色禁用入口（仅 SYSTEM_ADMIN），403 显式无权限', async () => {
    // 入口门（前端禁用入口；网关与后端为最终权限边界）
    expect(canViewModelUsage(['SYSTEM_ADMIN'])).toBe(true);
    expect(canViewModelUsage(['TEACHER'])).toBe(false);
    expect(canViewModelUsage(['DATA_ANALYST'])).toBe(false);
    expect(canViewModelUsage(['PROGRAM_DIRECTOR'])).toBe(false);
    expect(canViewModelUsage(['AUDITOR'])).toBe(false);
    expect(canViewModelUsage([])).toBe(false);

    fetchMock.mockResolvedValue(
      fakeResponse({ status: 403, jsonBody: { error: '越权查看模型用量：仅系统管理员可查看' } }),
    );

    const error = await captureError(getModelUsage());

    expect(error).toMatchObject({ status: 403, category: 'FORBIDDEN' });
  });

  it('AC-51 不落库不缓存：每次查询实时透传（两次调用两次请求，无缓存复用）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: modelUsageSample }));

    await getModelUsage();
    await getModelUsage();

    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});

describe('类型契约 [plan.md#3.7]（contracts/model-usage.sample.json 字段形态断言）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('ModelUsage 与 contracts/model-usage.sample.json 字段形态一致（8 字段）', async () => {
    // 类型断言：ModelUsage 与契约样例同形（唯一事实来源 contracts/model-usage.sample.json）
    const contractSample: ModelUsage = modelUsageSample;
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: modelUsageSample }));

    const usage = await getModelUsage();

    assertSameShape(contractSample, usage);
    expect(Object.keys(usage).sort()).toEqual(Object.keys(modelUsageSample).sort());
    expect(typeof contractSample.planCode).toBe('string');
    expect(typeof contractSample.totalCredits).toBe('number');
    expect(typeof contractSample.autoRenew).toBe('boolean');
    expect(typeof contractSample.clawEnabled).toBe('boolean');
  });
});

describe('plan.md#3.1 系统管理边界（本任务仅 Client 层）', () => {
  it('adminClient 不提供课程维护入口、不提供 AI 标记修改入口', () => {
    const exported = Object.keys(adminClient).join(',');
    expect(exported).not.toMatch(/course|curriculum|knowledge|skillTag|aiFlag|marking/i);
  });
});

describe('模型接入登记 [REQ-32] [AC-53]（plan.md#3.3 /admin/models；API Key 不入库不回传）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  const modelRow = {
    id: 1,
    model_name: 'mimo-v2.6-pro',
    provider: '小米 MiMo',
    access_mode: 'API',
    base_url: 'https://token-plan-cn.xiaomimimo.com/v1/chat/completions',
    status: 1,
    remark: '当前实际接入模型',
    version: 1,
  };

  it('REQ-32 模型接入台账查询：GET /api/admin/models，id String 序列化且无 API Key 字段（AC-53）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { items: [modelRow] } }));

    const models = await listModels();

    const [url, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe('GET');
    expect(new URL(url as string, 'http://localhost').pathname).toBe('/api/admin/models');
    expect(models).toHaveLength(1);
    expect(models[0].id).toBe('1');
    expect(typeof models[0].id).toBe('string');
    expect(models[0].model_name).toBe('mimo-v2.6-pro');
    // AC-53：API Key 任何接口不得回传
    expect(models[0]).not.toHaveProperty('api_key');
    expect(models[0]).not.toHaveProperty('apiKey');
  });

  it('REQ-32 新增登记：POST /api/admin/models 请求体只含元数据，禁止携带 API Key（AC-53 不入库）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...modelRow, id: 9, model_name: 'qwen-plus', provider: '阿里云百炼' } }),
    );

    const view = await createModel({
      modelName: 'qwen-plus',
      provider: '阿里云百炼',
      accessMode: 'API',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      remark: '计费按 token',
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/models');
    expect(init.method).toBe('POST');
    const body = JSON.parse(init.body as string) as Record<string, unknown>;
    expect(body).toEqual({
      modelName: 'qwen-plus',
      provider: '阿里云百炼',
      accessMode: 'API',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      remark: '计费按 token',
    });
    expect(body).not.toHaveProperty('apiKey');
    expect(body).not.toHaveProperty('api_key');
    expect(view.id).toBe('9');
  });

  it('REQ-32 编辑登记：PUT /api/admin/models/{id} 携带 version（版本防并发覆盖）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { ...modelRow, version: 2 } }));

    await updateModel('1', {
      modelName: 'mimo-v2.6-pro',
      provider: '小米 MiMo',
      accessMode: 'API',
      baseUrl: null,
      remark: null,
      version: 1,
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/models/1');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual({
      modelName: 'mimo-v2.6-pro',
      provider: '小米 MiMo',
      accessMode: 'API',
      baseUrl: null,
      remark: null,
      version: 1,
    });
  });

  it('REQ-32 启停用：PUT /api/admin/models/{id}/status 携带 status、version（软状态不物理删除）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: { ...modelRow, status: 0, version: 2 } }));

    await updateModelStatus('1', 0, 1);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/admin/models/1/status');
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body as string)).toEqual({ status: 0, version: 1 });
  });

  it('REQ-32 名称重复 409：显式上抛 CONFLICT 不吞错（AC-53 名称重复显式报错）', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 409,
        jsonBody: { code: 'CONFLICT', message: '模型名称已存在：mimo-v2.6-pro', requestId: 'req-409', service: 'user-service' },
      }),
    );

    const error = await captureError(createModel({ modelName: 'mimo-v2.6-pro', provider: '小米 MiMo' }));

    expect(error).toMatchObject({ status: 409, category: 'CONFLICT' });
    expect(error.message).toContain('模型名称已存在');
  });
});
