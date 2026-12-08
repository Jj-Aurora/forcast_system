// Implements: [REQ-26] [AC-32] [AC-33] [AC-34] 课程更新建议域 Mock 路由测试（prototype-plan.md DD-08、§6.2「审批/采纳生效」）
// 来源：spec.md#AC-32（未审批系统阻止生效、仅最终审批完成后生效）、spec.md#AC-33（驳回后原正式课程保持不变，
//   教师可修改后重新提交或放弃）、spec.md#AC-34（审批生效后新增内容显示新增标记、既有内容不显示“已更新”）、
// plan.md#2.3（状态机）、plan.md#2.7（乐观锁 409）、STATE-03（越权 403）。
import { beforeEach, describe, expect, it } from 'vitest';
import type { CourseUpdateSuggestionView } from '../../services/courseUpdateClient';
import type { CourseView, KnowledgePointView } from '../../services/curriculumClient';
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

async function getCourse(): Promise<CourseView> {
  const result = await call(curriculumMockRoutes, 'GET', 'courses/:courseId', {
    username: 'teacher',
    path: 'courses/1',
  });
  return result.json as CourseView;
}

describe('课程更新建议域 Mock 路由 [AC-32] [AC-33] [AC-34]（FLOW-12 状态机）', () => {
  beforeEach(() => {
    resetCurriculumMockState();
    resetCourseUpdateMockState();
  });

  it('AC-32 未审批不生效：待审批建议审批前原正式课程保持不变，通过后才单事务生效（spec.md#AC-32）', async () => {
    const create = await call(courseUpdateMockRoutes, 'POST', 'course-updates', {
      username: 'teacher',
      body: {
        items: [{ changeType: 'UPDATE', targetType: 'COURSE', targetId: '1', changePayload: { credit: '9' } }],
      },
    });
    const created = create.json as CourseUpdateSuggestionView;
    expect(created.status).toBe('PENDING');

    // 未审批系统阻止生效：原正式课程保持不变
    expect((await getCourse()).credit).toBe('3');

    const approve = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/approval', {
      username: 'director',
      path: `course-updates/${created.id}/approval`,
      body: { decision: '通过', comment: '同意调整', version: created.version },
    });
    expect((approve.json as CourseUpdateSuggestionView).status).toBe('EFFECTIVE');
    // 最终审批完成后才生效
    expect((await getCourse()).credit).toBe('9');
  });

  it('AC-32 审批闸门与角色：仅待审批可审批、审批仅专业负责人，越权/状态非法 403/409（STATE-03、plan.md#2.3）', async () => {
    // 教师越权审批 → 403
    const denied = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/approval', {
      username: 'teacher',
      path: 'course-updates/12/approval',
      body: { decision: '通过', comment: null, version: 1 },
    });
    expect(denied.status).toBe(403);

    // 专业负责人越权提交/重提 → 403
    const deniedSubmit = await call(courseUpdateMockRoutes, 'POST', 'course-updates', {
      username: 'director',
      body: { items: [{ changeType: 'UPDATE', targetType: 'COURSE', targetId: '1', changePayload: { credit: '9' } }] },
    });
    expect(deniedSubmit.status).toBe(403);

    // 已驳回（非待审批）不可审批 → 409 状态非法显式可辨
    const illegal = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/approval', {
      username: 'director',
      path: 'course-updates/14/approval',
      body: { decision: '通过', comment: null, version: 2 },
    });
    expect(illegal.status).toBe(409);
    expect((illegal.json as { message: string }).message).toContain('仅待审批可最终审批');
  });

  it('AC-32 乐观锁版本失配 409 显式防覆盖：审批不生效、建议状态不变（plan.md#2.7）', async () => {
    const result = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/approval', {
      username: 'director',
      path: 'course-updates/12/approval',
      body: { decision: '通过', comment: null, version: 99 },
    });

    expect(result.status).toBe(409);
    expect((result.json as { code: string }).code).toBe('CONFLICT');
    const view = await call(courseUpdateMockRoutes, 'GET', 'course-updates/:id', {
      username: 'teacher',
      path: 'course-updates/12',
    });
    const suggestion = view.json as CourseUpdateSuggestionView;
    expect(suggestion.status).toBe('PENDING');
    expect(suggestion.version).toBe(1);
  });

  it('AC-33 驳回保留原正式课程：驳回留痕后教师可修改后重新提交或放弃（spec.md#AC-33、FLOW-12）', async () => {
    // 驳回建议 CUS-13（修改课程学分）
    const reject = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/approval', {
      username: 'director',
      path: 'course-updates/13/approval',
      body: { decision: '驳回', comment: '调整依据不足', version: 1 },
    });
    const rejected = reject.json as CourseUpdateSuggestionView;
    expect(rejected.status).toBe('REJECTED');
    expect(rejected.reviewComment).toBe('调整依据不足');
    expect(rejected.reviewedBy).toBe('demo-director');
    // 原正式课程保持不变
    expect((await getCourse()).credit).toBe('3');

    // 教师修改重提（REJECTED→PENDING，版本递增）
    const resubmit = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/submission', {
      username: 'teacher',
      path: 'course-updates/13/submission',
      body: { version: rejected.version },
    });
    const resubmitted = resubmit.json as CourseUpdateSuggestionView;
    expect(resubmitted.status).toBe('PENDING');
    expect(resubmitted.version).toBe(rejected.version + 1);

    // 教师放弃另一条已驳回建议（REJECTED→ABANDONED）
    const abandon = await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/abandonment', {
      username: 'teacher',
      path: 'course-updates/14/abandonment',
      body: { version: 2 },
    });
    expect((abandon.json as CourseUpdateSuggestionView).status).toBe('ABANDONED');
    // 放弃后正式内容仍不变
    expect((await getCourse()).credit).toBe('3');
  });

  it('AC-34 审批生效后新增内容带新增标记、既有内容不显示“已更新”（spec.md#AC-34、STATE-28）', async () => {
    const create = await call(courseUpdateMockRoutes, 'POST', 'course-updates', {
      username: 'teacher',
      body: {
        items: [
          {
            changeType: 'INSERT',
            targetType: 'SKILL_KNOWLEDGE_POINT',
            targetId: null,
            changePayload: {
              moduleId: '12',
              skillPointCode: 'SKP-TDD-010',
              name: '测试用例优先级设计',
              abilityGoal: '能设计测试用例优先级',
              tagIds: ['9001'],
            },
          },
        ],
      },
    });
    const created = create.json as CourseUpdateSuggestionView;
    await call(courseUpdateMockRoutes, 'POST', 'course-updates/:id/approval', {
      username: 'director',
      path: `course-updates/${created.id}/approval`,
      body: { decision: '通过', comment: null, version: created.version },
    });

    const list = await call(curriculumMockRoutes, 'GET', 'courses/:courseId/knowledge-points', {
      username: 'teacher',
      path: 'courses/1/knowledge-points',
    });
    const points = list.json as KnowledgePointView[];
    const inserted = points.find((point) => point.skillPointCode === 'SKP-TDD-010');
    // 生效后新增内容显示新增标记（isNew 保留）
    expect(inserted?.isNew).toBe(true);
    // 既有内容不显示“已更新”：既有知识点不带新增标记
    expect(points.find((point) => point.id === '31')?.isNew).toBe(false);
  });

  it('AC-32 演示数据覆盖状态机全枚举：可编辑草稿/待审批/驳回/已生效/已放弃均可见（STATE-28）', async () => {
    const result = await call(courseUpdateMockRoutes, 'GET', 'course-updates', { username: 'teacher' });
    const suggestions = result.json as CourseUpdateSuggestionView[];

    expect(new Set(suggestions.map((item) => item.status))).toEqual(new Set(['PENDING', 'EFFECTIVE', 'REJECTED', 'ABANDONED']));
    // 可编辑草稿与待审批（PENDING 可修改未生效稿）至少两条
    expect(suggestions.filter((item) => item.status === 'PENDING').length).toBeGreaterThanOrEqual(2);
    // 驳回稿保留审批留痕可追溯（AC-33）
    const rejected = suggestions.find((item) => item.status === 'REJECTED');
    expect(rejected?.reviewedBy).toBe('demo-director');
    expect(rejected?.reviewComment).not.toBeNull();
  });
});
