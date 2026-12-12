// Implements: [REQ-19] [AC-24] [AC-46] 标签治理页组件测试（tasks.md T311，测试先行）
// 来源：spec.md#REQ-19/AC-25（标准标签归入五类已定义标签分类，映射自动生效、原始标签可追溯、
// 待映射显式不以默认标签掩盖）、spec.md#AC-46（合并后岗位映射和课程关联迁移到保留标签，源标签停用，
// 原始技能标签文本和合并审计记录保留）、plan.md#5.3（标签合并跨服务步骤失败：可重试失败，不报告完成）、
// INV-18（全部完成后才停用源标签并报告成功，失败可重试且保留审计）、plan.md#3.1（各区块独立 loading/error/empty）、
// plan.md#3.7（409 版本冲突显式提示不覆盖）、prototype-plan.md §5 STATE-24/25、§8 PD-07（合并二次确认）。
// 组件测试 mock Client 层（tagAdminClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import mergeSampleJson from '../../../../contracts/tag-merge-result.sample.json';
import { ApiError } from '../../types/api';
import type {
  RawSkillTagMappingView,
  SkillTagView,
  TagAuditRecordView,
  TagMergeResult,
} from '../../services/tagAdminClient';
import {
  createSkillTag,
  createTagMerge,
  getTagMerge,
  listSkillTags,
  listTagAuditRecords,
  listTagMappings,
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
    listTagMappings: vi.fn(),
    listTagAuditRecords: vi.fn(),
  };
});

const listSkillTagsMock = vi.mocked(listSkillTags);
const createSkillTagMock = vi.mocked(createSkillTag);
const createTagMergeMock = vi.mocked(createTagMerge);
const getTagMergeMock = vi.mocked(getTagMerge);
const retryTagMergeMock = vi.mocked(retryTagMerge);
const listTagMappingsMock = vi.mocked(listTagMappings);
const listTagAuditRecordsMock = vi.mocked(listTagAuditRecords);

const mergeSample = mergeSampleJson as unknown as TagMergeResult;

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

// 映射追溯 fixture（plan.md#3.3 行契约：rawTagId/rawTagText/status/standardTagName/mappedBy）
function mappingFixture(): RawSkillTagMappingView[] {
  return [
    { rawTagId: 'RT-1001', rawTagText: '大模型应用开发', status: '已映射', standardTagName: '大模型应用开发', mappedBy: 'AI' },
    { rawTagId: 'RT-1002', rawTagText: '大模型应用', status: '已映射', standardTagName: '大模型应用', mappedBy: 'AI' },
    { rawTagId: 'RT-1003', rawTagText: 'rag工程实践', status: '已映射', standardTagName: 'RAG 工程', mappedBy: 'MANUAL' },
    // STATE-25 合并迁移痕迹：原映射「数据治理工具」已迁移到保留标签「数据治理」，原始文本保留可追溯
    { rawTagId: 'RT-1004', rawTagText: '数据治理工具', status: '已映射', standardTagName: '数据治理', mappedBy: 'AI' },
    // STATE-24 待映射显式：无合适标准标签，不以默认标签掩盖
    { rawTagId: 'RT-1006', rawTagText: 'AI Agent 工程化', status: '待映射', standardTagName: null, mappedBy: null },
    { rawTagId: 'RT-1007', rawTagText: '多模态检索增强', status: '待映射', standardTagName: null, mappedBy: null },
  ];
}

// 审计留痕 fixture（plan.md#3.3 行契约：auditId/createdAt/operator/action/target/detail/mergeId）
function auditFixture(): TagAuditRecordView[] {
  return [
    {
      auditId: '101',
      createdAt: '2026-12-02T14:20:00',
      operator: '66',
      action: '标准标签新增',
      target: '云原生架构（基础架构与云服务）',
      detail: '{"tagName":"云原生架构","categoryName":"基础架构与云服务"}',
      mergeId: null,
    },
    {
      auditId: '102',
      createdAt: '2026-12-03T18:00:05',
      operator: '66',
      action: '标签合并',
      target: '数据治理工具 → 数据治理',
      detail: '{"mergeId":"M202612030000000001","sourceTagIds":["25"],"targetTagId":"24"}',
      mergeId: 'M202612030000000001',
    },
    {
      auditId: '103',
      createdAt: '2026-12-05T09:31:00',
      operator: '66',
      action: '标签合并',
      target: '检索增强生成 → RAG 工程',
      detail: '{"mergeId":"M202612050000000002","sourceTagIds":["27"],"targetTagId":"23"}',
      mergeId: 'M202612050000000002',
    },
  ];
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
  // 合并为破坏性操作（PD-07）：二次确认后才发起合并
  await wrapper.get('[data-test="merge-confirm-button"]').trigger('click');
}

describe('标签治理页 [REQ-19] [AC-24] [AC-46]（tasks.md T311/T312）', () => {
  beforeEach(() => {
    listSkillTagsMock.mockReset();
    createSkillTagMock.mockReset();
    createTagMergeMock.mockReset();
    getTagMergeMock.mockReset();
    retryTagMergeMock.mockReset();
    listTagMappingsMock.mockReset();
    listTagAuditRecordsMock.mockReset();
    listSkillTagsMock.mockResolvedValue(tagFixture());
    listTagMappingsMock.mockResolvedValue(mappingFixture());
    listTagAuditRecordsMock.mockResolvedValue(auditFixture());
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
    // 状态消息以 aria-live 通告（prototype-plan.md §7.2 PD-04）
    expect(wrapper.get('[data-test="create-success"]').attributes('aria-live')).toBe('polite');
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

    const error = wrapper.get('[data-test="create-error"]').text();
    expect(error).toContain('标签分类词表外取值');
    // 错误含原因与恢复方式（prototype-plan.md §7.2 PD-04）
    expect(error).toContain('恢复');
    expect(wrapper.find('[data-test="create-success"]').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('已新增');
  });

  it('AC-25 待映射显式且不以默认标签掩盖（STATE-24）：原始标签文本保留可追溯（spec.md#AC-25）', async () => {
    const wrapper = mountView();
    await flushPromises();

    // 唯一 h1（prototype-plan.md §7.2 PD-04）
    expect(wrapper.findAll('h1')).toHaveLength(1);

    const rows = wrapper.findAll('[data-test="mapping-row"]');
    expect(rows.length).toBeGreaterThan(0);
    const pendingRows = rows.filter((row) => row.get('[data-test="mapping-status"]').text() === '待映射');
    // 待映射显式标注，不以默认标签掩盖（AC-25）
    expect(pendingRows.length).toBeGreaterThan(0);
    for (const row of pendingRows) {
      expect(row.get('[data-test="mapping-target"]').text()).toContain('未绑定默认标签');
      expect(row.find('[data-test="map-again-button"]').exists()).toBe(true);
    }
    // 原始标签文本保留可追溯、未被覆盖（INV-03/INV-18）：合并样例源文本仍在
    const rawTexts = wrapper.findAll('[data-test="mapping-raw-text"]').map((cell) => cell.text());
    expect(rawTexts).toContain('数据治理工具');
  });

  it('AC-25 待映射处理—新增标签再映射：映射自动生效且原始标签仍可追溯（STATE-24，spec.md#AC-25）', async () => {
    // 模拟后端行为（2026-12-08 裁决）：新增标准标签后，说法一致（忽略大小写与首尾空格）的
    // 待映射原始标签自动建立 MANUAL 映射（SkillTagAdminService.createTag 同语义）
    const mappings = mappingFixture();
    listTagMappingsMock.mockImplementation(async () => clone(mappings));
    createSkillTagMock.mockImplementation(async (input) => {
      for (const row of mappings) {
        if (
          row.rawTagText.trim().toLowerCase() === input.tagName.trim().toLowerCase() &&
          row.status === '待映射'
        ) {
          row.status = '已映射';
          row.standardTagName = input.tagName;
          row.mappedBy = 'MANUAL';
        }
      }
      return tag({ id: '99', tagName: input.tagName });
    });
    const wrapper = mountView();
    await flushPromises();

    const pendingRow = wrapper
      .findAll('[data-test="mapping-row"]')
      .find((row) => row.get('[data-test="mapping-raw-text"]').text() === 'AI Agent 工程化');
    expect(pendingRow).toBeDefined();
    await pendingRow!.get('[data-test="map-again-button"]').trigger('click');
    // 待映射处理入口带入原始标签文本（恢复路径：新增标签再映射）
    expect((wrapper.get('[data-test="new-tag-name"]').element as HTMLInputElement).value).toBe('AI Agent 工程化');

    await wrapper.get('[data-test="create-button"]').trigger('click');
    await flushPromises();

    expect(createSkillTagMock).toHaveBeenCalledWith({ tagName: 'AI Agent 工程化', categoryName: TAG_CATEGORIES[0] });
    const mappedRow = wrapper
      .findAll('[data-test="mapping-row"]')
      .find((row) => row.get('[data-test="mapping-raw-text"]').text() === 'AI Agent 工程化');
    // 映射自动生效 + 原始标签文本仍可追溯（AC-25）
    expect(mappedRow!.get('[data-test="mapping-status"]').text()).toBe('已映射');
    expect(mappedRow!.get('[data-test="mapping-target"]').text()).toBe('AI Agent 工程化');
    expect(wrapper.get('[data-test="create-success"]').text()).toContain('映射自动生效');
    expect(wrapper.get('[data-test="create-success"]').text()).toContain('原始标签保留可追溯');
  });

  it('AC-46 合并迁移与审计留痕（STATE-25）：源标签停用、原始文本与合并审计记录保留（spec.md#AC-46、INV-18）', async () => {
    const wrapper = mountView();
    await flushPromises();

    // 审计留痕展示：合并审计记录保留（INV-18），对象「源标签 → 保留标签」可追溯
    const auditRows = wrapper.findAll('[data-test="audit-row"]');
    expect(auditRows.length).toBeGreaterThan(0);
    const mergeAudit = auditRows.find((row) => row.text().includes('数据治理工具 → 数据治理'));
    expect(mergeAudit).toBeDefined();
    expect(mergeAudit!.text()).toContain('标签合并');
    // 合并单可回查：mergeId 非空行有「查看合并进度」入口（plan.md#3.3 审计行 mergeId）
    expect(mergeAudit!.text()).toContain('M202612030000000001');
    expect(mergeAudit!.find('[data-test="view-merge-button"]').exists()).toBe(true);

    // 合并迁移痕迹可追溯：源标签「数据治理工具」的岗位映射已迁移到保留标签「数据治理」
    const migratedRow = wrapper
      .findAll('[data-test="mapping-row"]')
      .find((row) => row.get('[data-test="mapping-raw-text"]').text() === '数据治理工具');
    expect(migratedRow!.get('[data-test="mapping-target"]').text()).toBe('数据治理');
    // 源标签停用（INV-18）在标签列表可见
    expect(wrapper.get('[data-test="tags-section"]').text()).toContain('已停用');
  });

  it('AC-46 合并失败可重试（plan.md#5.3）：审计留痕回查合并进度、失败诊断显式、幂等重试未完成步骤（spec.md#AC-46）', async () => {
    getTagMergeMock.mockResolvedValue(
      mergeFixture((result) => {
        result.mergeId = 'M202612050000000002';
        result.status = 'FAILED';
        result.courseStep = 'SUCCEEDED';
        result.localStep = 'PENDING';
        result.diagnostic = '本地岗位映射迁移失败：数据服务暂不可用（data-service 503）';
      }),
    );
    retryTagMergeMock.mockResolvedValue(
      mergeFixture((result) => {
        result.mergeId = 'M202612050000000002';
        result.status = 'SUCCEEDED';
        result.courseStep = 'SUCCEEDED';
        result.localStep = 'SUCCEEDED';
        result.version = 2;
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    // 审计留痕中失败合并单可回查进度（合并失败显式、不报告完成）：mergeId 关联合并单
    const failedAudit = wrapper
      .findAll('[data-test="audit-row"]')
      .find((row) => row.text().includes('M202612050000000002'));
    expect(failedAudit).toBeDefined();
    await failedAudit!.get('[data-test="view-merge-button"]').trigger('click');
    await flushPromises();

    expect(getTagMergeMock).toHaveBeenCalledWith('M202612050000000002');
    const panel = wrapper.get('[data-test="merge-result"]').text();
    expect(panel).toContain('合并状态：失败');
    expect(panel).toContain('本地岗位映射迁移失败');
    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(true);

    await wrapper.get('[data-test="retry-button"]').trigger('click');
    await flushPromises();

    // 幂等重试未完成合并步骤（plan.md#3.3 POST /skills/tags/merges/{mergeId}/retry：版本）
    expect(retryTagMergeMock).toHaveBeenCalledWith('M202612050000000002', 1);
    expect(wrapper.get('[data-test="merge-result"]').text()).toContain('合并状态：已完成');
    expect(wrapper.find('[data-test="retry-button"]').exists()).toBe(false);
  });

  it('AC-46 合并为破坏性操作二次确认（PD-07）：确认前不发起合并、取消可键盘完成（spec.md#AC-46）', async () => {
    createTagMergeMock.mockResolvedValue(mergeFixture());
    const wrapper = mountView();
    await flushPromises();

    const boxes = wrapper.findAll('[data-test="source-checkbox"]');
    await boxes[0].setValue(true);
    await boxes[1].setValue(true);
    await wrapper.get('[data-test="target-select"]').setValue('23');
    await wrapper.get('[data-test="merge-button"]').trigger('click');
    await flushPromises();

    // 二次确认可见且提示破坏性影响；确认前不发起合并（PD-07）
    const confirm = wrapper.get('[data-test="merge-confirm"]');
    expect(confirm.text()).toContain('破坏性操作');
    expect(createTagMergeMock).not.toHaveBeenCalled();

    // 二次确认可键盘完成：原生 button[type=button] 可 Tab/Enter 触发（PD-04）
    for (const name of ['merge-confirm-button', 'merge-cancel-button']) {
      const button = wrapper.get(`[data-test="${name}"]`);
      expect(button.element.tagName).toBe('BUTTON');
      expect(button.attributes('type')).toBe('button');
    }

    // 取消不发起合并
    await wrapper.get('[data-test="merge-cancel-button"]').trigger('click');
    expect(wrapper.find('[data-test="merge-confirm"]').exists()).toBe(false);
    expect(createTagMergeMock).not.toHaveBeenCalled();

    // 重新发起并确认后才调用合并
    await wrapper.get('[data-test="merge-button"]').trigger('click');
    await wrapper.get('[data-test="merge-confirm-button"]').trigger('click');
    await flushPromises();
    expect(createTagMergeMock).toHaveBeenCalledTimes(1);
    expect(createTagMergeMock).toHaveBeenCalledWith({ sourceTagIds: ['21', '22'], targetTagId: '23' });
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
    expect(wrapper.find('[data-test="merge-confirm"]').exists()).toBe(false);
    expect(createTagMergeMock).not.toHaveBeenCalled();
  });
});
