// Implements: [REQ-19] [AC-25] [AC-46] 标签治理 Mock 数据层测试（prototype-plan.md §6.1 DD-06、§6.2 Mock 边界）
// 来源：spec.md#AC-25（待映射显式不以默认标签掩盖、映射保存自动生效、原始标签可追溯、五类词表固定）、
// spec.md#AC-46/INV-18（合并迁移岗位映射与课程关联、源标签停用、原始技能标签文本与合并审计记录保留）、
// plan.md#5.3（合并失败显式可重试、幂等重试未完成步骤）、plan.md#3.6（409/422 显式语义）、
// prototype-plan.md §5 STATE-03（越权 403）/STATE-24/25、§4.3 FLOW-08。
// 直接调用 MockRoute handler（不发真实请求），DD-06 内存态逐例还原。
import { beforeEach, describe, expect, it } from 'vitest';
import { canRetryTagMerge, type SkillTagView, type TagMergeResult } from '../../services/tagAdminClient';
import { issueMockToken } from '../mockApi';
import type { MockRequest, MockResult, MockRoute } from '../types';
import {
  rawSkillTagMappings,
  skillTags,
  tagAuditRecords,
  tagMerges,
} from '../data/tagAdminState';
import { tagMockRoutes } from './tagMock';

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

const seedTags = clone(skillTags);
const seedMappings = clone(rawSkillTagMappings);
const seedMerges = clone(tagMerges);
const seedAudits = clone(tagAuditRecords);

function restore(): void {
  skillTags.splice(0, skillTags.length, ...clone(seedTags));
  rawSkillTagMappings.splice(0, rawSkillTagMappings.length, ...clone(seedMappings));
  tagMerges.splice(0, tagMerges.length, ...clone(seedMerges));
  tagAuditRecords.splice(0, tagAuditRecords.length, ...clone(seedAudits));
}

function routeOf(method: MockRoute['method'], pattern: string): MockRoute {
  const found = tagMockRoutes.find((item) => item.method === method && item.pattern === pattern);
  if (found === undefined) throw new Error(`未注册 Mock 路由：${method} ${pattern}`);
  return found;
}

function makeRequest(
  method: string,
  path: string,
  options: { username?: string; body?: unknown; query?: Record<string, string> } = {},
): MockRequest {
  const headers = new Headers();
  if (options.username !== undefined) {
    headers.set('authorization', `Bearer ${issueMockToken(options.username)}`);
  }
  return {
    method,
    path,
    segments: path.split('/').filter((part) => part !== ''),
    query: new URLSearchParams(options.query ?? {}),
    body: options.body,
    headers,
  };
}

function call(route: MockRoute, req: MockRequest, params: Record<string, string> = {}): Promise<MockResult> {
  return Promise.resolve(route.handler(req, params));
}

describe('标签治理 Mock 数据层 [REQ-19] [AC-25] [AC-46]（prototype-plan.md DD-06）', () => {
  beforeEach(() => {
    restore();
  });

  it('DD-06 演示数据自检（STATE-24/25）：待映射显式、合并样例迁移停用、失败可重试齐备', async () => {
    // STATE-24：待映射显式（不建映射行、不以默认标签掩盖）
    const pending = rawSkillTagMappings.filter((row) => row.status === '待映射');
    expect(pending.length).toBeGreaterThan(0);
    for (const row of pending) {
      expect(row.standardTagId).toBeNull();
      expect(row.matchType).toBe('待确认');
      expect(row.level).toBe('-');
    }
    // STATE-25：合并样例——源标签停用、岗位映射迁移、原始技能标签文本保留
    const disabled = skillTags.find((tag) => tag.tagName === '数据治理工具');
    expect(disabled?.status).toBe('DISABLED');
    const migrated = rawSkillTagMappings.find((row) => row.rawTagText === '数据治理工具');
    expect(migrated?.standardTagName).toBe('数据治理');
    expect(migrated?.rawTagText).toBe('数据治理工具');
    // 合并样例 + 合并失败可重试（canRetryTagMerge）
    const succeeded = tagMerges.find((merge) => merge.status === 'SUCCEEDED');
    expect(succeeded?.courseStep).toBe('SUCCEEDED');
    expect(succeeded?.localStep).toBe('SUCCEEDED');
    const failed = tagMerges.find((merge) => merge.status === 'FAILED');
    expect(failed?.diagnostic).not.toBeNull();
    expect(canRetryTagMerge(failed as TagMergeResult)).toBe(true);
    // INV-18：合并审计记录保留
    const mergeAudit = tagAuditRecords.find((row) => row.action === '标签合并');
    expect(mergeAudit?.mergeId).not.toBeNull();
    expect(mergeAudit?.detail).toContain('原始技能标签文本');
  });

  it('AC-25 新增标签映射自动生效且原始标签可追溯（STATE-24）：同名待映射自动映射，文本不被覆盖（spec.md#AC-25）', async () => {
    const result = await call(routeOf('POST', 'skills/tags'), makeRequest('POST', 'skills/tags', {
      username: 'analyst',
      body: { tagName: 'AI Agent 工程化', categoryName: 'AI 工程' },
    }));

    expect(result.status).toBe(200);
    const created = result.json as SkillTagView;
    expect(created.status).toBe('ACTIVE');
    const mapped = rawSkillTagMappings.find((row) => row.rawTagText === 'AI Agent 工程化');
    // 映射自动生效（完全匹配/100%），原始标签文本保留可追溯（AC-25）
    expect(mapped?.status).toBe('已映射');
    expect(mapped?.standardTagName).toBe('AI Agent 工程化');
    expect(mapped?.matchType).toBe('完全匹配');
    expect(mapped?.level).toBe('100%');
    expect(mapped?.rawTagText).toBe('AI Agent 工程化');
    // 操作留审计记录（REQ-19）
    const audit = tagAuditRecords[tagAuditRecords.length - 1];
    expect(audit.action).toBe('新增标准技能标签');
    expect(audit.detail).toContain('映射自动生效');
  });

  it('AC-25 词表外分类 422 与重名 409 显式（五类固定，禁静默归类）', async () => {
    const invalid = await call(routeOf('POST', 'skills/tags'), makeRequest('POST', 'skills/tags', {
      username: 'analyst',
      body: { tagName: '低代码平台', categoryName: '其他' },
    }));
    expect(invalid.status).toBe(422);
    expect((invalid.json as { message: string }).message).toContain('词表外取值');

    const duplicate = await call(routeOf('POST', 'skills/tags'), makeRequest('POST', 'skills/tags', {
      username: 'analyst',
      body: { tagName: '数据治理', categoryName: '数据工程' },
    }));
    expect(duplicate.status).toBe(409);
  });

  it('AC-46 合并迁移（STATE-25）：岗位映射迁移到保留标签、源标签停用、原始文本与审计保留（spec.md#AC-46、INV-18）', async () => {
    const result = await call(routeOf('POST', 'skills/tags/merges'), makeRequest('POST', 'skills/tags/merges', {
      username: 'analyst',
      body: { sourceTagIds: ['22'], targetTagId: '21' },
    }));

    expect(result.status).toBe(200);
    const merge = result.json as TagMergeResult;
    expect(merge.status).toBe('SUCCEEDED');
    expect(merge.courseStep).toBe('SUCCEEDED');
    expect(merge.localStep).toBe('SUCCEEDED');
    // 源标签停用（INV-18）
    expect(skillTags.find((tag) => tag.id === '22')?.status).toBe('DISABLED');
    // 岗位映射迁移到保留标签，原始标签文本保留
    const migrated = rawSkillTagMappings.find((row) => row.rawTagText === '大模型应用');
    expect(migrated?.standardTagId).toBe('21');
    expect(migrated?.rawTagText).toBe('大模型应用');
    // 合并审计记录保留（INV-18）
    const audit = tagAuditRecords[tagAuditRecords.length - 1];
    expect(audit.action).toBe('标签合并');
    expect(audit.mergeId).toBe(merge.mergeId);
    expect(audit.detail).toContain('原始技能标签文本和合并审计记录保留');
  });

  it('AC-46 合并失败重试幂等（plan.md#5.3）：仅重试未完成步骤、版本 409 防并发（spec.md#AC-46）', async () => {
    const shown = await call(
      routeOf('GET', 'skills/tags/merges/:mergeId'),
      makeRequest('GET', 'skills/tags/merges/M202612050000000002', { username: 'analyst' }),
      { mergeId: 'M202612050000000002' },
    );
    const failed = shown.json as TagMergeResult;
    expect(failed.status).toBe('FAILED');
    expect(failed.diagnostic).not.toBeNull();
    expect(canRetryTagMerge(failed)).toBe(true);

    // 版本不匹配 → 409 显式不覆盖（防并发重复重试）
    const conflict = await call(
      routeOf('POST', 'skills/tags/merges/:mergeId/retry'),
      makeRequest('POST', 'skills/tags/merges/M202612050000000002/retry', { username: 'analyst', body: { version: 99 } }),
      { mergeId: 'M202612050000000002' },
    );
    expect(conflict.status).toBe(409);

    const auditCountBefore = tagAuditRecords.length;
    const retried = await call(
      routeOf('POST', 'skills/tags/merges/:mergeId/retry'),
      makeRequest('POST', 'skills/tags/merges/M202612050000000002/retry', { username: 'analyst', body: { version: failed.version } }),
      { mergeId: 'M202612050000000002' },
    );
    expect(retried.status).toBe(202);
    const done = retried.json as TagMergeResult;
    expect(done.status).toBe('SUCCEEDED');
    expect(done.courseStep).toBe('SUCCEEDED');
    expect(done.localStep).toBe('SUCCEEDED');
    // 仅重试未完成步骤的成果：源标签停用、映射迁移到保留标签「RAG 工程」
    expect(skillTags.find((tag) => tag.id === '27')?.status).toBe('DISABLED');
    expect(rawSkillTagMappings.find((row) => row.rawTagText === '检索增强生成')?.standardTagName).toBe('RAG 工程');
    expect(tagAuditRecords.length).toBe(auditCountBefore + 1);

    // 幂等：再次重试不重复迁移、不重复留痕
    const again = await call(
      routeOf('POST', 'skills/tags/merges/:mergeId/retry'),
      makeRequest('POST', 'skills/tags/merges/M202612050000000002/retry', { username: 'analyst', body: { version: done.version } }),
      { mergeId: 'M202612050000000002' },
    );
    expect((again.json as TagMergeResult).status).toBe('SUCCEEDED');
    expect(tagAuditRecords.length).toBe(auditCountBefore + 1);
  });

  it('AC-46 合并校验显式（失败显式原则）：缺源标签/保留标签、同标签合并被显式拒绝', async () => {
    const missing = await call(routeOf('POST', 'skills/tags/merges'), makeRequest('POST', 'skills/tags/merges', {
      username: 'analyst',
      body: { sourceTagIds: [], targetTagId: '21' },
    }));
    expect(missing.status).toBe(400);

    const same = await call(routeOf('POST', 'skills/tags/merges'), makeRequest('POST', 'skills/tags/merges', {
      username: 'analyst',
      body: { sourceTagIds: ['21'], targetTagId: '21' },
    }));
    expect(same.status).toBe(422);

    const disabled = await call(routeOf('POST', 'skills/tags/merges'), makeRequest('POST', 'skills/tags/merges', {
      username: 'analyst',
      body: { sourceTagIds: ['25'], targetTagId: '21' },
    }));
    expect(disabled.status).toBe(422);
  });

  it('STATE-03 越权 403：标签治理类（新增/合并/修改）仅数据分析员可操作，未认证 401', async () => {
    const forbidden = await call(routeOf('POST', 'skills/tags'), makeRequest('POST', 'skills/tags', {
      username: 'teacher',
      body: { tagName: 'AI Agent 工程化', categoryName: 'AI 工程' },
    }));
    expect(forbidden.status).toBe(403);
    expect((forbidden.json as { code: string }).code).toBe('FORBIDDEN');

    const unauthenticated = await call(routeOf('GET', 'skills/tags'), makeRequest('GET', 'skills/tags'));
    expect(unauthenticated.status).toBe(401);
  });

  it('标准技能标签词表只读放行三业务角色（用户裁决 2026-12-07 选项 A；AC-28 教师关联技能标签须读取词表）', async () => {
    const teacher = await call(routeOf('GET', 'skills/tags'), makeRequest('GET', 'skills/tags', { username: 'teacher' }));
    expect(teacher.status).toBe(200);
    expect((teacher.json as SkillTagView[]).length).toBeGreaterThan(0);

    const director = await call(routeOf('GET', 'skills/tags'), makeRequest('GET', 'skills/tags', { username: 'director' }));
    expect(director.status).toBe(200);

    // 超级管理员不受角色功能划分限制（spec.md#用户与角色）
    const superadmin = await call(routeOf('GET', 'skills/tags'), makeRequest('GET', 'skills/tags', { username: 'superadmin' }));
    expect(superadmin.status).toBe(200);
  });
});
