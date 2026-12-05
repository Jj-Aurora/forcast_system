// Implements: [REQ-19] [AC-24] [AC-46] 标签治理页组件测试（tasks.md T311，测试先行）
// 来源：spec.md#REQ-19/AC-25（标准标签归入五类已定义标签分类，映射失败不得以默认标签掩盖）、
// spec.md#AC-46（合并后岗位映射和课程关联迁移到保留标签，源标签停用，原始文本与合并审计记录保留）、
// plan.md#5.3（标签合并跨服务步骤失败：可重试失败，不报告完成）、INV-18（全部完成后才停用源标签并报告成功，失败可重试且保留审计）、
// plan.md#3.1（各区块独立 loading/error/empty）、plan.md#3.7（409 版本冲突显式提示不覆盖）。
// 组件测试 mock Client 层（tagAdminClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import mergeSampleJson from '../../../../contracts/tag-merge-result.sample.json';
import { ApiError } from '../../types/api';
import type { SkillTagView, TagMergeResult } from '../../services/tagAdminClient';
import {
  createSkillTag,
  createTagMerge,
  listSkillTags,
  retryTagMerge,
  TAG_CATEGORIES,
} from '../../services/tagAdminClient';
import TagAdminView from './TagAdminView.vue';

vi.mock('../../services/tagAdminClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/tagAdminClient')>();
  return {
    ...actual,
    listSkillTags: vi.fn(),
    createSkillTag: vi.fn(),
    updateSkillTag: vi.fn(),
    createTagMerge: vi.fn(),
    getTagMerge: vi.fn(),
    retryTagMerge: vi.fn(),
  };
});

const listSkillTagsMock = vi.mocked(listSkillTags);
const createSkillTagMock = vi.mocked(createSkillTag);
const createTagMergeMock = vi.mocked(createTagMerge);
const retryTagMergeMock = vi.mocked(retryTagMerge);

const mergeSample = mergeSampleJson as unknown as TagMergeResult;

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function tag(overrides: Partial<SkillTagView> & Pick<SkillTagView, 'id' | 'tagName'>): SkillTagView {
  return {
    categoryName: '数据工程',
    status: 'ACTIVE',
    version: 'v1',
    createdAt: '2026-12-01T10:00:00',
    updatedAt: '2026-12-01T10:00:00',
    ...overrides,
  };
}

function tagFixture(): SkillTagView[] {
  return [
    tag({ id: '21', tagName: 'Java' }),
    tag({ id: '22', tagName: 'MySQL', categoryName: '基础架构与云服务' }),
    tag({ id: '23', tagName: 'Kubernetes', categoryName: '基础架构与云服务' }),
    tag({ id: '20', tagName: '旧标签', status: 'DISABLED' }),
  ];
}

function mergeFixture(mutate?: (result: TagMergeResult) => void): TagMergeResult {
  const result = clone(mergeSample);
  mutate?.(result);
  return result;
}

function mountView(): VueWrapper {
  return mount(TagAdminView);
}

async function selectSourcesAndTarget(wrapper: VueWrapper): Promise<void> {
  const boxes = wrapper.findAll('[data-test="source-checkbox"]');
  await boxes[0].setValue(true);
  await boxes[1].setValue(true);
  await wrapper.get('[data-test="target-select"]').setValue('23');
  await wrapper.get('[data-test="merge-button"]').trigger('click');
}

describe('标签治理页 [REQ-19] [AC-24] [AC-46]（tasks.md T311/T312）', () => {
  beforeEach(() => {
    listSkillTagsMock.mockReset();
    createSkillTagMock.mockReset();
    createTagMergeMock.mockReset();
    retryTagMergeMock.mockReset();
    listSkillTagsMock.mockResolvedValue(tagFixture());
  });

  it('AC-25 标准技能标签新增：标签分类限定五类词表，新增成功并刷新列表（spec.md#AC-25）', async () => {
    createSkillTagMock.mockResolvedValue(tag({ id: '24', tagName: 'Docker', categoryName: '基础架构与云服务' }));
    const wrapper = mountView();
    await flushPromises();

    // 标签列表展示（状态词表：可用/已停用，INV-18 合并后停用）
    const rows = wrapper.findAll('[data-test="tag-row"]');
    expect(rows).toHaveLength(4);
    expect(wrapper.get('[data-test="tags-section"]').text()).toContain('可用');
    expect(wrapper.get('[data-test="tags-section"]').text()).toContain('已停用');

    // 标签分类为五类已定义词表（spec.md#AC-25：五类固定，禁词表外取值）
    const options = wrapper.get('[data-test="new-tag-category"]').findAll('option');
    expect(options.map((option) => option.text())).toEqual([...TAG_CATEGORIES]);

    await wrapper.get('[data-test="new-tag-name"]').setValue('Docker');
    await wrapper.get('[data-test="new-tag-category"]').setValue('基础架构与云服务');
    await wrapper.get('[data-test="create-button"]').trigger('click');
    await flushPromises();

    expect(createSkillTagMock).toHaveBeenCalledWith({ tagName: 'Docker', categoryName: '基础架构与云服务' });
    expect(wrapper.find('[data-test="create-success"]').exists()).toBe(true);
    // 新增后刷新列表
    expect(listSkillTagsMock).toHaveBeenCalledTimes(2);
  });

  it('AC-25 新增失败显式反馈（禁吞错）：不报成功，不以默认标签掩盖失败', async () => {
    createSkillTagMock.mockRejectedValue(
      new ApiError({ code: 'UNPROCESSABLE', message: '标签分类词表外取值', requestId: 'req-422', service: 'data-service' }, 422, 'CLIENT_ERROR'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="new-tag-name"]').setValue('Docker');
    await wrapper.get('[data-test="new-tag-category"]').setValue('数据工程');
    await wrapper.get('[data-test="create-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="create-error"]').text()).toContain('标签分类词表外取值');
    expect(wrapper.find('[data-test="create-success"]').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('已新增');
  });

  it('AC-46 标签合并发起：合并单进度与跨服务步骤状态显式（spec.md#AC-46、INV-18）', async () => {
    createTagMergeMock.mockResolvedValue(
      mergeFixture((result) => {
        result.status = 'IN_PROGRESS';
        result.courseStep = 'SUCCEEDED';
        result.localStep = 'PENDING';
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    await selectSourcesAndTarget(wrapper);
    await flushPromises();

    // 岗位映射与课程关联迁移到保留标签（plan.md#3.3 POST /skills/tags/merges）
    expect(createTagMergeMock).toHaveBeenCalledWith({ sourceTagIds: ['21', '22'], targetTagId: '23' });
    const panel = wrapper.get('[data-test="merge-result"]').text();
    expect(panel).toContain('源标签：21、22');
    expect(panel).toContain('保留标签：23');
    expect(panel).toContain('合并状态：进行中');
    expect(panel).toContain('课程关联迁移：已完成');
    expect(panel).toContain('本地岗位映射迁移：待执行');
    // 未失败无重试入口
    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(false);
  });

  it('AC-46 合并失败可重试可见（tasks.md T312 完成判据）：失败状态与诊断显式、重试入口可见', async () => {
    createTagMergeMock.mockResolvedValue(
      mergeFixture((result) => {
        result.status = 'FAILED';
        result.courseStep = 'PENDING';
        result.localStep = 'PENDING';
        result.diagnostic = '课程服务迁移课程关联失败（course-service 503）';
      }),
    );
    retryTagMergeMock.mockResolvedValue(
      mergeFixture((result) => {
        result.status = 'SUCCEEDED';
        result.courseStep = 'SUCCEEDED';
        result.localStep = 'SUCCEEDED';
        result.version = 2;
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    await selectSourcesAndTarget(wrapper);
    await flushPromises();

    // 合并失败不报告完成：状态、诊断与重试入口显式（plan.md#5.3、INV-18）
    const panel = wrapper.get('[data-test="merge-result"]').text();
    expect(panel).toContain('合并状态：失败');
    expect(panel).toContain('课程服务迁移课程关联失败（course-service 503）');
    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(true);

    await wrapper.get('[data-test="retry-button"]').trigger('click');
    await flushPromises();

    // 幂等重试未完成合并步骤（plan.md#3.3 POST /skills/tags/merges/{mergeId}/retry：版本）
    expect(retryTagMergeMock).toHaveBeenCalledWith('M202612030000000001', 1);
    expect(wrapper.get('[data-test="merge-result"]').text()).toContain('合并状态：已完成');
    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(false);
  });

  it('AC-46 合并重试 409 版本冲突显式分类（禁吞错）：失败保持可重试不覆盖', async () => {
    createTagMergeMock.mockResolvedValue(
      mergeFixture((result) => {
        result.status = 'FAILED';
        result.diagnostic = '本地岗位映射迁移失败';
      }),
    );
    retryTagMergeMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '合并单版本不匹配', requestId: 'req-409', service: 'data-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView();
    await flushPromises();

    await selectSourcesAndTarget(wrapper);
    await flushPromises();
    await wrapper.get('[data-test="retry-button"]').trigger('click');
    await flushPromises();

    // 409 显式分类（plan.md#3.7 错误反馈），不吞错、不覆盖并发变更
    const error = wrapper.get('[data-test="merge-error"]').text();
    expect(error).toContain('版本冲突');
    expect(error).toContain('合并单版本不匹配');
    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(true);
  });

  it('AC-46 合并必填不完整不静默提交：缺源标签或保留标签显式提示，不发起合并', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="merge-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="merge-error"]').text()).toContain('请选择源标签与保留标签');
    expect(createTagMergeMock).not.toHaveBeenCalled();
  });
});
