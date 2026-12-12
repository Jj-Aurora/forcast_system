// Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程 Client 测试（tasks.md T216）
// 来源：spec.md#REQ-21/REQ-22、spec.md#AC-27/AC-28、plan.md#3.1、plan.md#3.3（/curricula、/curricula/{id}/courses、
//   /courses/{id}、/courses/{id}/modules、/courses/{id}/knowledge-points、/knowledge-points/{id}）、plan.md#3.6。
// 契约唯一事实来源：contracts/knowledge-point.sample.json。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import knowledgePointSample from '../../../contracts/knowledge-point.sample.json';
import { ApiError } from '../types/api';
import {
  createCourse,
  createCourseModule,
  createCurriculum,
  createKnowledgePoint,
  deleteCurriculum,
  getCourse,
  listCourses,
  listCurricula,
  listKnowledgePoints,
  updateCourse,
  updateKnowledgePoint,
  type KnowledgePointView,
} from './curriculumClient';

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

// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改返回实体视图（不再返回建议受理回执）
const curriculumFixture = {
  id: '88',
  majorName: '软件工程',
  academicYear: '2026-2027',
  versionNo: 'V1',
  remark: '新增 2026 版',
  createdAt: '2026-12-11T10:00:00',
  updatedAt: '2026-12-11T10:00:00',
};

const courseFixture = {
  id: '5',
  curriculumId: '3',
  courseName: '软件测试',
  courseCode: 'SE-201',
  catalog: '专业核心',
  semester: '2026-2027-1',
  credit: '3',
  hours: 48,
  ownerUserId: '7',
  objective: '掌握测试设计与执行',
  syllabus: '单元测试、集成测试、系统测试',
  isNew: true,
  version: '0123456789abcdef',
  createdAt: '2026-12-11T10:00:00',
  updatedAt: '2026-12-11T10:00:00',
};

const courseModuleFixture = {
  id: '9',
  courseId: '5',
  moduleName: '测试验证',
  sortNo: 1,
  isNew: true,
  createdAt: '2026-12-11T10:00:00',
  updatedAt: '2026-12-11T10:00:00',
};

const knowledgePointFixture = {
  id: '31',
  moduleId: '12',
  skillPointCode: 'SKP-TDD-001',
  name: '单元测试用例设计',
  abilityGoal: '能设计并执行单元测试用例',
  tagIds: ['9001', '9002'],
  isNew: true,
  version: '0123456789abcdef',
  createdAt: '2026-12-11T10:00:00',
  updatedAt: '2026-12-11T10:00:00',
};

describe('课程体系/课程/模块维护 [REQ-21] [AC-27]（plan.md#3.3 /curricula、/courses）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-27 目标课程体系（学年+版本号）筛选数据获取：GET /api/curricula?academicYear&versionNo，ID/时间戳 String 序列化', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: [
          {
            id: '3',
            majorName: '软件工程',
            academicYear: '2026-2027',
            versionNo: 'V1',
            remark: '2026 版',
            createdAt: '2026-12-04T10:00:00',
            updatedAt: '2026-12-04T10:00:00',
          },
        ],
      }),
    );

    const curricula = await listCurricula('2026-2027', 'V1');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/curricula?academicYear=2026-2027&versionNo=V1');
    expect(init.method).toBe('GET');
    expect(curricula[0].id).toBe('3');
    expect(typeof curricula[0].academicYear).toBe('string');
    expect(typeof curricula[0].versionNo).toBe('string');
  });

  it('AC-27 新建课程体系保存即生效（返回实体视图，2026-12-11 裁决：课程更新免审批）：POST /api/curricula', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: curriculumFixture }),
    );

    const created = await createCurriculum({
      majorName: '软件工程',
      academicYear: '2026-2027',
      versionNo: 'V1',
      remark: '新增 2026 版',
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/curricula');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({
      majorName: '软件工程',
      academicYear: '2026-2027',
      versionNo: 'V1',
      remark: '新增 2026 版',
    });
    // 保存即生效：返回正式实体视图
    expect(created.id).toBe('88');
    expect(created.majorName).toBe('软件工程');
  });

  it('AC-52 删除课程体系（软删除，2026-12-11 用户裁决）：DELETE /api/curricula/{id}，204 无响应体', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 204 }));

    await expect(deleteCurriculum('88')).resolves.toBeUndefined();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/curricula/88');
    expect(init.method).toBe('DELETE');
  });

  it('AC-52 体系下仍有课程删除被拒（409 显式上抛，不静默删除课程内容）：DELETE /api/curricula/{id}', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 409,
        jsonBody: {
          code: 'CONFLICT',
          message: '课程体系下仍有课程，禁止删除（请先处理课程）：88',
          requestId: 'req-del-1',
          service: 'course-service',
        },
      }),
    );

    const conflict = await captureError(deleteCurriculum('88'));
    expect(conflict.status).toBe(409);
    expect(conflict.category).toBe('CONFLICT');
    expect(conflict.message).toContain('仍有课程');
  });

  it('AC-27 新建课程（名称、编码、目录、学期、学分、学时、负责人、目标、大纲）：POST /api/curricula/{id}/courses', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: courseFixture }),
    );

    const input = {
      courseName: '软件测试',
      courseCode: 'SE-201',
      catalog: '专业核心',
      semester: '2026-2027-1',
      credit: '3',
      hours: 48,
      ownerUserId: '7',
      objective: '掌握测试设计与执行',
      syllabus: '单元测试、集成测试、系统测试',
    };
    const created = await createCourse('3', input);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/curricula/3/courses');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual(input);
    expect(created.id).toBe('5');
    expect(created.courseCode).toBe('SE-201');
    expect(created.isNew).toBe(true);
  });

  it('AC-27 修改课程携带版本令牌（String），版本不匹配 409 显式可辨：PUT /api/courses/{id}', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...courseFixture, isNew: false } }),
    );

    const updated = await updateCourse('5', {
      courseName: '软件测试',
      courseCode: 'SE-201',
      catalog: '专业核心',
      semester: '2026-2027-1',
      credit: '3',
      hours: 48,
      ownerUserId: '7',
      objective: '掌握测试设计与执行',
      syllabus: '单元测试、集成测试、系统测试',
      version: '0123456789abcdef',
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/courses/5');
    expect(init.method).toBe('PUT');
    // 版本令牌参数（String 内容指纹）随修改提交，防覆盖（plan.md#3.3 409）
    expect(JSON.parse(init.body as string).version).toBe('0123456789abcdef');
    // 保存即生效：返回更新后的实体视图
    expect(updated.id).toBe('5');
    expect(updated.isNew).toBe(false);

    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配' } }));
    const conflict = await captureError(
      updateCourse('5', {
        courseName: '软件测试',
        courseCode: 'SE-201',
        catalog: '专业核心',
        semester: '2026-2027-1',
        credit: '3',
        hours: 48,
        ownerUserId: '7',
        objective: '掌握测试设计与执行',
        syllabus: '单元测试、集成测试、系统测试',
        version: 'stale',
      }),
    );
    expect(conflict.status).toBe(409);
    expect(conflict.category).toBe('CONFLICT');
  });

  it('AC-27 新建课程模块（课程内技能知识点分组）：POST /api/courses/{id}/modules', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: courseModuleFixture }),
    );

    const created = await createCourseModule('5', { moduleName: '测试验证', sortNo: 1 });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/courses/5/modules');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ moduleName: '测试验证', sortNo: 1 });
    expect(created.moduleName).toBe('测试验证');
    expect(created.isNew).toBe(true);
  });

  it('AC-27 课程详情获取（未生效内容标记 isNew + 版本令牌 String）：GET /api/courses/{id}', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        jsonBody: {
          id: '5',
          curriculumId: '3',
          courseName: '软件测试',
          courseCode: 'SE-201',
          catalog: '专业核心',
          semester: '2026-2027-1',
          credit: '3',
          hours: 48,
          ownerUserId: '7',
          objective: '掌握测试设计与执行',
          syllabus: '单元测试、集成测试、系统测试',
          isNew: false,
          version: '0123456789abcdef',
          createdAt: '2026-12-04T10:00:00',
          updatedAt: '2026-12-04T10:00:00',
        },
      }),
    );

    const course = await getCourse('5');

    const [url] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/courses/5');
    expect(course.isNew).toBe(false);
    expect(typeof course.version).toBe('string');

    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: [] }));
    const courses = await listCourses('3');
    expect(fetchMock.mock.calls[1][0]).toBe('/api/curricula/3/courses');
    expect(courses).toEqual([]);
  });
});

describe('技能知识点与标签关联 [REQ-22] [AC-27] [AC-28]（plan.md#3.3 knowledge-points）', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('AC-28 技能知识点数据获取：tagIds 与知识点为不同对象可追溯（类型断言 contracts/knowledge-point.sample.json）', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 200, jsonBody: [knowledgePointSample] }));

    const knowledgePoints = await listKnowledgePoints('12');
    const knowledgePoint: KnowledgePointView = knowledgePoints[0];

    const [url] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/courses/12/knowledge-points');
    // 类型断言：KnowledgePointView 与契约样例同形（唯一事实来源 contracts/knowledge-point.sample.json）
    assertSameShape(knowledgePointSample, knowledgePoint);
    // AC-28/INV-06：技能知识点与技能标签为不同对象，tagIds 仅存 ID 映射可追溯，不并入名称
    expect(knowledgePoint.tagIds).toEqual(['9001', '9002']);
    expect(knowledgePoint.name).toBe('单元测试用例设计');
    expect(typeof knowledgePoint.version).toBe('string');
  });

  it('AC-27 [REQ-22] 新建技能知识点映射（技能点编码/所属模块/知识技能点名称/能力目标/关联技能标签，名称不拆分）：POST /api/courses/{id}/knowledge-points', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: knowledgePointFixture }),
    );

    const created = await createKnowledgePoint('12', {
      skillPointCode: 'SKP-TDD-001',
      moduleId: '12',
      name: '单元测试用例设计',
      abilityGoal: '能设计并执行单元测试用例',
      tagIds: ['9001', '9002'],
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/courses/12/knowledge-points');
    expect(init.method).toBe('POST');
    // 名称只使用一个字段（REQ-22）：name 单字段，不拆分为知识点名称/技能点名称
    expect(JSON.parse(init.body as string)).toEqual({
      skillPointCode: 'SKP-TDD-001',
      moduleId: '12',
      name: '单元测试用例设计',
      abilityGoal: '能设计并执行单元测试用例',
      tagIds: ['9001', '9002'],
    });
    // 保存即生效：返回实体视图（tagIds 独立 ID 映射）
    expect(created.name).toBe('单元测试用例设计');
    expect(created.tagIds).toEqual(['9001', '9002']);
  });

  it('AC-28 知识点修改参数：tagIds 映射与版本令牌参数分离提交（版本不匹配 409 显式可辨）：PUT /api/knowledge-points/{id}', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, jsonBody: { ...knowledgePointFixture, isNew: false } }),
    );

    await updateKnowledgePoint('31', {
      name: '单元测试用例设计',
      abilityGoal: '能设计并执行单元测试用例',
      tagIds: ['9001', '9002'],
      version: '0123456789abcdef',
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/knowledge-points/31');
    expect(init.method).toBe('PUT');
    const body = JSON.parse(init.body as string);
    // AC-28：tagIds（关联技能标签）与知识点资料为不同对象映射，版本令牌参数独立携带
    expect(body.tagIds).toEqual(['9001', '9002']);
    expect(body.name).toBe('单元测试用例设计');
    expect(body.version).toBe('0123456789abcdef');

    fetchMock.mockResolvedValue(fakeResponse({ status: 409, jsonBody: { error: '版本不匹配' } }));
    const conflict = await captureError(
      updateKnowledgePoint('31', {
        name: '单元测试用例设计',
        abilityGoal: '能设计并执行单元测试用例',
        tagIds: ['9001'],
        version: 'stale',
      }),
    );
    expect(conflict.status).toBe(409);
    expect(conflict.category).toBe('CONFLICT');
  });

  it('AC-27 [REQ-22] 标签存在性校验结果获取：关联标签不存在/已停用 → 422 点名无效 ID，显式上抛不静默保存', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 422, jsonBody: { error: '关联技能标签不存在或已停用：9999' } }),
    );

    const invalid = await captureError(
      createKnowledgePoint('12', {
        skillPointCode: 'SKP-TDD-001',
        moduleId: '12',
        name: '单元测试用例设计',
        abilityGoal: '能设计并执行单元测试用例',
        tagIds: ['9001', '9999'],
      }),
    );
    // 校验结果显式可辨（422 点名无效 ID，用户裁决 2026-12-04 选项 B）：不静默保存为正式内容
    expect(invalid.status).toBe(422);
    expect(invalid.code).toBe('UNPROCESSABLE');
    expect(invalid.category).toBe('CLIENT_ERROR');
  });

  it('AC-27 标签服务不可用 → 503 显式可辨（不静默保存）：关联标签校验结果显式获取', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 503, jsonBody: { error: '标签服务不可用' } }));

    const unavailable = await captureError(
      updateKnowledgePoint('31', {
        name: '单元测试用例设计',
        abilityGoal: '能设计并执行单元测试用例',
        tagIds: ['9001'],
        version: '0123456789abcdef',
      }),
    );
    expect(unavailable.status).toBe(503);
    expect(unavailable.code).toBe('SERVICE_UNAVAILABLE');
    expect(unavailable.category).toBe('SERVICE_UNAVAILABLE');
  });
});
