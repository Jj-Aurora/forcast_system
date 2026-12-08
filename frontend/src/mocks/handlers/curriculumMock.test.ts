// Implements: [REQ-21] [REQ-22] [AC-27] [AC-28] 课程域 Mock 路由测试（prototype-plan.md DD-08、§6.2「审批/采纳生效」）
// 来源：spec.md#AC-27（必填不完整不保存、新建/修改经专业负责人审批后才成为正式内容）、
// spec.md#AC-28（技能知识点与技能标签分对象、关联可追溯、关联标签不存在显式提示）、
// plan.md#2.7/3.3（版本令牌 409 防覆盖）、STATE-03（越权 403）。
import { beforeEach, describe, expect, it } from 'vitest';
import type { CourseUpdateSuggestionReceipt, KnowledgePointView } from '../../services/curriculumClient';
import type { CourseUpdateSuggestionView } from '../../services/courseUpdateClient';
import { issueMockToken } from '../mockApi';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { curriculumMockRoutes, resetCurriculumMockState } from './curriculumMock';
import { courseUpdateMockRoutes, resetCourseUpdateMockState } from './courseUpdateMock';

interface CallOptions {
  username?: string;
  body?: unknown;
  query?: Record<string, string>;
  path?: string;
}

function makeReq(method: string, options: CallOptions & { path: string }): MockRequest {
  const headers = new Headers();
  if (options.username !== undefined) headers.set('authorization', `Bearer ${issueMockToken(options.username)}`);
  return {
    method,
    path: options.path,
    segments: options.path.split('/').filter((part) => part !== ''),
    query: new URLSearchParams(options.query ?? {}),
    body: options.body,
    headers,
  };
}

function paramsFor(pattern: string, path: string): Record<string, string> {
  const params: Record<string, string> = {};
  const pathSegments = path.split('/').filter((part) => part !== '');
  pattern
    .split('/')
    .filter((part) => part !== '')
    .forEach((segment, index) => {
      if (segment.startsWith(':')) params[segment.slice(1)] = decodeURIComponent(pathSegments[index] ?? '');
    });
  return params;
}

async function call(routes: MockRoute[], method: string, pattern: string, options: CallOptions = {}): Promise<MockResult> {
  const route = routes.find((item) => item.method === method && item.pattern === pattern);
  if (route === undefined) throw new Error(`未注册的 Mock 路由：${method} ${pattern}`);
  const req = makeReq(method, { ...options, path: options.path ?? pattern });
  return route.handler(req, paramsFor(pattern, req.path));
}

describe('课程域 Mock 路由 [AC-27] [AC-28]（DD-08 维护→建议→审批链路）', () => {
  beforeEach(() => {
    resetCurriculumMockState();
    resetCourseUpdateMockState();
  });

  it('AC-27 必填不完整不静默保存为正式内容：422 点名缺失字段且不受理建议（spec.md#AC-27）', async () => {
    const result = await call(curriculumMockRoutes, 'POST', 'curricula', {
      username: 'teacher',
      body: { majorName: '数据科学', academicYear: '2028', versionNo: '', remark: '' },
    });

    expect(result.status).toBe(422);
    expect((result.json as { code: string }).code).toBe('UNPROCESSABLE');
    expect((result.json as { message: string }).message).toContain('versionNo');
    expect((result.json as { message: string }).message).toContain('AC-27');
    // 未生效内容不落正式实体
    const list = await call(curriculumMockRoutes, 'GET', 'curricula', { username: 'teacher' });
    expect(list.json as unknown[]).toHaveLength(1);
  });

  it('AC-27 新建/修改进入审批链路：返回待审批受理回执（status=PENDING），审批前正式实体不变（spec.md#AC-27、AC-32）', async () => {
    const create = await call(curriculumMockRoutes, 'POST', 'curricula', {
      username: 'teacher',
      body: { majorName: '数据科学', academicYear: '2028', versionNo: 'V1.0', remark: '新增方向' },
    });

    const receipt = create.json as CourseUpdateSuggestionReceipt;
    expect(receipt.status).toBe('PENDING');
    expect(receipt.changeType).toBe('INSERT');
    expect(receipt.targetType).toBe('CURRICULUM');
    expect(receipt.targetId).toBeNull();

    // 受理结果进入课程更新建议（待审批，未生效）
    const updates = await call(courseUpdateMockRoutes, 'GET', 'course-updates', { username: 'teacher' });
    const created = (updates.json as CourseUpdateSuggestionView[]).find((item) => item.id === receipt.suggestionId);
    expect(created?.status).toBe('PENDING');
    expect(created?.items[0].changePayload).toMatchObject({ majorName: '数据科学' });

    // 审批前正式课程体系不变
    const list = await call(curriculumMockRoutes, 'GET', 'curricula', { username: 'teacher' });
    expect(list.json as unknown[]).toHaveLength(1);
  });

  it('AC-27 修改课程版本令牌不匹配 409 显式防覆盖：不受理建议（plan.md#2.7、plan.md#3.7）', async () => {
    const result = await call(curriculumMockRoutes, 'PUT', 'courses/:courseId', {
      username: 'teacher',
      path: 'courses/1',
      body: {
        courseName: '单元测试设计（修订）',
        courseCode: 'SE-301',
        catalog: '专业核心',
        semester: '2026-2027-1',
        credit: '3',
        hours: 48,
        ownerUserId: 'demo-teacher',
        objective: '能设计并执行单元测试用例',
        syllabus: '测试用例设计、断言与覆盖率',
        version: 'stale-fingerprint',
      },
    });

    expect(result.status).toBe(409);
    expect((result.json as { code: string }).code).toBe('CONFLICT');
    const updates = await call(courseUpdateMockRoutes, 'GET', 'course-updates', { username: 'teacher' });
    expect(updates.json as CourseUpdateSuggestionView[]).toHaveLength(5);
  });

  it('AC-28 关联标签不存在/已停用 422 点名无效 ID：显式拒绝不静默保存（spec.md#AC-28、用户裁决 2026-12-04 选项 B）', async () => {
    const result = await call(curriculumMockRoutes, 'POST', 'courses/:courseId/knowledge-points', {
      username: 'teacher',
      path: 'courses/1/knowledge-points',
      body: {
        skillPointCode: 'SKP-TDD-009',
        moduleId: '12',
        name: '测试用例管理',
        abilityGoal: '能管理测试用例资产',
        tagIds: ['9001', '9999', '9005'],
      },
    });

    expect(result.status).toBe(422);
    const message = (result.json as { message: string }).message;
    expect(message).toContain('关联技能标签不存在或不可用');
    expect(message).toContain('9999');
    expect(message).toContain('9005');
  });

  it('AC-28 知识点样例含「关联标签不存在」场景：演示数据显式可辨（tagIds 含不存在标签，AC-28 显式提示依据）', async () => {
    const result = await call(curriculumMockRoutes, 'GET', 'courses/:courseId/knowledge-points', {
      username: 'teacher',
      path: 'courses/1/knowledge-points',
    });

    const points = result.json as KnowledgePointView[];
    const sample = points.find((point) => point.id === '33');
    expect(sample?.tagIds).toContain('9999');
    // 技能知识点与技能标签分对象：仅存 ID 映射（AC-28 两对象分离）
    expect(Array.isArray(sample?.tagIds)).toBe(true);
  });

  it('AC-27 课程维护类仅教师可操作：director 新建课程体系 403 不泄露业务数据（STATE-03、NAV-13）', async () => {
    const denied = await call(curriculumMockRoutes, 'POST', 'curricula', {
      username: 'director',
      body: { majorName: '数据科学', academicYear: '2028', versionNo: 'V1.0', remark: '' },
    });
    expect(denied.status).toBe(403);
    expect((denied.json as { code: string }).code).toBe('FORBIDDEN');

    const anonymous = await call(curriculumMockRoutes, 'GET', 'curricula');
    expect(anonymous.status).toBe(401);
  });

  it('课程域只读端点放行三业务角色（用户裁决 2026-12-07 选项 A；spec.md#用户与角色 专业负责人=全校业务数据）：director/analyst 可读课程体系与技能知识点', async () => {
    // 专业负责人生成调整建议（REQ-24 目标课程体系）、课程匹配分析（REQ-27）均需读取课程体系列表
    const director = await call(curriculumMockRoutes, 'GET', 'curricula', { username: 'director' });
    expect(director.status).toBe(200);
    expect(director.json as unknown[]).toHaveLength(1);

    const analyst = await call(curriculumMockRoutes, 'GET', 'curricula', { username: 'analyst' });
    expect(analyst.status).toBe(200);

    const points = await call(curriculumMockRoutes, 'GET', 'courses/:courseId/knowledge-points', {
      username: 'director',
      path: 'courses/1/knowledge-points',
    });
    expect(points.status).toBe(200);

    // 超级管理员不受角色功能划分限制（spec.md#用户与角色）
    const superadmin = await call(curriculumMockRoutes, 'GET', 'curricula', { username: 'superadmin' });
    expect(superadmin.status).toBe(200);
  });
});
