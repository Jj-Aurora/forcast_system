// Implements: [REQ-05] [REQ-08] [AC-05] [AC-07] [AC-08] [AC-40] [AC-41] [AC-44]
// SCR-05 字段映射与人工确认（PD-07 向导步骤条）组件测试（tasks.md T303，测试先行）
// 来源：spec.md#AC-07（缓存优先展示、人工选择系统字段并保存、五匹配方式/三处理状态词表、未匹配字段不被静默忽略）、
// spec.md#AC-44（无可用映射缓存且 AI 预映射失败→显式暴露诊断、允许转人工全量映射）、
// spec.md#AC-40（待处理 2 小时未确认超时删除→提示重新导入）、spec.md#AC-05（解析完成后任务进入待处理并返回人工确认所需数据）、
// spec.md#AC-08/AC-41（提交确认后同步校验+判重：废弃/缺失/重复标记，STATE-11/12）、
// spec.md#REQ-05（人工确认后转为已处理）、prototype-plan.md PD-07（向导步骤条 表头映射→记录确认→校验结果、提交前二次确认）、
// plan.md#3.1（每个异步区块独立 loading/error/empty）。
// 组件测试 mock Client 层（importClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import { createMemoryHistory, createRouter, type Router } from 'vue-router';
import taskSampleJson from '../../../../contracts/import-task-view.sample.json';
import { ApiError, type RatioValue } from '../../types/api';
import type { ImportMappingItem, ImportResultView, ImportTaskView, TaggingTaskView } from '../../types/import';
import { confirmImportTask, getImportResult, getImportTask, listTaggingTasks, retryImportAnalysis } from '../../services/importClient';
import { useImportStore } from '../../stores/importStore';
import ImportConfirmView from './ImportConfirmView.vue';

vi.mock('../../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/importClient')>();
  return {
    ...actual,
    getImportTask: vi.fn(),
    confirmImportTask: vi.fn(),
    getImportResult: vi.fn(),
    listTaggingTasks: vi.fn(),
    retryImportAnalysis: vi.fn(),
  };
});

const getImportTaskMock = vi.mocked(getImportTask);
const confirmImportTaskMock = vi.mocked(confirmImportTask);
const getImportResultMock = vi.mocked(getImportResult);
const listTaggingTasksMock = vi.mocked(listTaggingTasks);
const retryImportAnalysisMock = vi.mocked(retryImportAnalysis);

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

const taskSample = taskSampleJson as unknown as ImportTaskView;

function taskFixture(mutate?: (task: ImportTaskView) => void): ImportTaskView {
  const task = clone(taskSample);
  mutate?.(task);
  return task;
}

function mappingItem(overrides: Partial<ImportMappingItem> & Pick<ImportMappingItem, 'sourceHeader'>): ImportMappingItem {
  return {
    sourceSample: null,
    systemField: null,
    matchMethod: null,
    status: 'UNMAPPED',
    diagnostic: null,
    ...overrides,
  };
}

function ratio(numerator: number, denominator: number): RatioValue {
  return { numerator, denominator, value: `${((numerator / denominator) * 100).toFixed(2)}%`, available: true };
}

/** 校验结果（STATE-11/12）：废弃（公司缺失/薪资为负）、缺失标记（薪资）、判重重复标记；skills=AI 抽取原文标签 */
function validationResult(): ImportResultView {
  return {
    task: taskFixture(),
    counts: { raw: 5, valid: 2, duplicate: 1, discarded: 2, softwareRelated: 1 },
    rates: {
      valid: ratio(2, 5),
      duplicate: ratio(1, 5),
      discarded: ratio(2, 5),
      softwareImport: ratio(1, 2),
      aiTaggingSuccess: { numerator: 0, denominator: 0, value: null, available: false },
    },
    publishRange: { min: '2026-03-12', max: '2026-05-02' },
    analysisCompanies: ['星桥科技有限公司', '云帆数据有限公司'],
    jobs: {
      items: [
        { rawRecordId: '9001', enterpriseName: '星桥科技有限公司', jobName: 'Java开发工程师', status: 'VALID', diagnostic: null, skills: ['java', 'springboot'] },
        { rawRecordId: '9003', enterpriseName: '云帆数据有限公司', jobName: '数据分析工程师', status: 'VALID', diagnostic: '薪资', skills: [] },
        {
          rawRecordId: '9006',
          enterpriseName: '星桥科技有限公司',
          jobName: 'Java开发工程师',
          status: 'DUPLICATE',
          diagnostic: '判重命中：与记录 9001 公司名称与岗位名称清洗后一致、发布时间相同；后出现者标记重复，原始记录保留，不进入统计与 AI 分析',
          skills: ['java'],
        },
        { rawRecordId: '9008', enterpriseName: '', jobName: '数据分析师', status: 'DISCARDED', diagnostic: '公司名称缺失', skills: [] },
        { rawRecordId: '9010', enterpriseName: '恒晟物流有限公司', jobName: '运维工程师', status: 'DISCARDED', diagnostic: '薪资为负', skills: ['linux'] },
      ],
      page: 1,
      size: 50,
      total: 5,
    },
  };
}

/** 技能标签尚未抽取（AI 异步抽取进行中）：skills 全为空数组、任务分析中 */
function validationResultExtracting(): ImportResultView {
  const view = validationResult();
  view.task.importStatus = 'ANALYZING';
  view.jobs.items = view.jobs.items.map((item) => ({ ...item, skills: [] }));
  return view;
}

/** 打标子任务五环节（plan.md#3.5 TaggingTaskView）：技能抽取→标准标签映射→岗位族归类→AI 协同→软数智云企业 */
function taggingFixture(overrides?: Partial<Record<TaggingTaskView['type'], Partial<TaggingTaskView>>>): TaggingTaskView[] {
  const rows: Array<{ type: TaggingTaskView['type']; total: number }> = [
    { type: 'SKILL_EXTRACTION', total: 100 },
    { type: 'TAG_MAPPING', total: 80 },
    { type: 'JOB_CLASSIFICATION', total: 100 },
    { type: 'AI_COLLABORATION', total: 100 },
    { type: 'ENTERPRISE_MARKING', total: 20 },
  ];
  return rows.map((row) => ({
    id: `tag-${row.type}`,
    type: row.type,
    status: 'SUCCEEDED',
    total: row.total,
    succeeded: row.total,
    failed: 0,
    diagnostic: null,
    ...(overrides?.[row.type] ?? {}),
  }));
}

let pinia: Pinia;
let router: Router;

function mountView(): VueWrapper {
  pinia = createPinia();
  setActivePinia(pinia);
  useImportStore().setCurrentTaskId('10086');
  // 完成步「前往看板」跳转目标（用户要求 2026-12-11）：注册目标路由断言真实导航
  router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/dashboard', component: { template: '<div />' } },
    ],
  });
  return mount(ImportConfirmView, { global: { plugins: [pinia, router] } });
}

/** 走到步骤三（数据校验/提交）：打开即步骤二「字段映射」，一步进入校验 */
async function gotoSubmitStep(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('[data-test="next-step"]').trigger('click');
}

describe('数据导入页-人工确认 [REQ-05] [AC-07] [AC-44] [AC-40]（tasks.md T303/T304）', () => {
  beforeEach(() => {
    getImportTaskMock.mockReset();
    confirmImportTaskMock.mockReset();
    getImportResultMock.mockReset();
    listTaggingTasksMock.mockReset();
    listTaggingTasksMock.mockResolvedValue([]);
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-05 [REQ-05] AI 先映射时序：排队中显式等待，预映射就绪后呈现 AI 匹配结果、未匹配字段转人工映射（spec.md#AC-05/AC-07）', async () => {
    // 排队中：解析与预映射未落库（无映射行），不得渲染空映射表冒充结果
    const queued = taskFixture((task) => {
      task.importStatus = 'QUEUED';
      task.confirmation = {
        sourceHeaders: [],
        firstRow: { 公司名称: '示例科技有限公司', 岗位名称: 'Java开发工程师' },
        rawRecordCount: 0,
        mappings: [],
        diagnostic: null,
      };
    });
    // 预映射就绪：AI 匹配结果 + 未匹配行（AI 先映射，未成功的转人工）
    const mapped = taskFixture((task) => {
      task.importStatus = 'PENDING';
      task.confirmation = {
        sourceHeaders: ['公司名称', '城市备注'],
        firstRow: { 公司名称: '示例科技有限公司', 城市备注: '北京' },
        rawRecordCount: 100,
        mappings: [
          mappingItem({ sourceHeader: '公司名称', sourceSample: '示例科技有限公司', systemField: 'company_name', matchMethod: 'AI_SEMANTIC', status: 'PENDING_CONFIRMATION' }),
          mappingItem({ sourceHeader: '城市备注', sourceSample: '北京', diagnostic: '标准字段未覆盖，待人工确认' }),
        ],
        diagnostic: null,
      };
    });
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValueOnce(queued).mockResolvedValueOnce(mapped);
      const wrapper = mountView();
      await flushPromises();

      // 排队中：AI 预映射进行中显式可见，映射表不渲染假数据
      expect(wrapper.get('[data-test="pre-map-pending"]').text()).toContain('AI 字段预映射进行中');
      expect(wrapper.findAll('[data-test="mapping-row"]')).toHaveLength(0);
      // 无后端接口的「自动匹配剩余字段」假按钮不得存在（2026-12-10 用户裁决删除）
      expect(wrapper.find('[data-test="auto-match-button"]').exists()).toBe(false);

      // 解析+预映射完成（后台队列转待处理）→ AI 先映射结果自动呈现
      vi.advanceTimersByTime(2000);
      await flushPromises();
      expect(wrapper.find('[data-test="pre-map-pending"]').exists()).toBe(false);
      const rows = wrapper.findAll('[data-test="mapping-row"]');
      expect(rows).toHaveLength(2);
      expect(rows[0].text()).toContain('AI 语义匹配');
      expect((rows[0].get('[data-test="mapping-select"]').element as HTMLSelectElement).value).toBe('company_name');
      // 未匹配字段不被静默忽略：保留在表内并可人工映射
      expect(rows[1].text()).toContain('未映射');
      expect((rows[1].get('[data-test="mapping-select"]').element as HTMLSelectElement).value).toBe('');
      await rows[1].get('[data-test="mapping-select"]').setValue('city');
      expect(rows[1].text()).toContain('人工匹配');
    } finally {
      vi.useRealTimers();
    }
  });

  it('AC-06 [REQ-05] 解析失败显式：失败诊断暴露并提供重新导入入口（spec.md#AC-06）', async () => {
    getImportTaskMock.mockResolvedValue(
      taskFixture((task) => {
        task.importStatus = 'FAILED';
        task.exceptionReason = '解析失败：文件格式不支持（.txt）';
        task.confirmation = null;
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const notice = wrapper.get('[data-test="task-failed-notice"]').text();
    // 失败显式（禁静默空表）：原因与恢复方式可见
    expect(notice).toContain('解析失败：文件格式不支持（.txt）');
    expect(notice).toContain('恢复方式');
    expect(wrapper.findAll('[data-test="mapping-row"]')).toHaveLength(0);

    await wrapper.get('[data-test="reimport-button"]').trigger('click');
    await flushPromises();
    expect(useImportStore().currentTaskId).toBeNull();
  });

  it('AC-05 [REQ-05] 预映射轮询上限：超时显式提示并可手动刷新继续等待（spec.md#AC-05）', async () => {
    const queued = taskFixture((task) => {
      task.importStatus = 'QUEUED';
      task.confirmation = {
        sourceHeaders: [],
        firstRow: null,
        rawRecordCount: 0,
        mappings: [],
        diagnostic: null,
      };
    });
    const mapped = taskFixture((task) => {
      task.importStatus = 'PENDING';
      task.confirmation = {
        sourceHeaders: ['公司名称'],
        firstRow: null,
        rawRecordCount: 10,
        mappings: [
          mappingItem({ sourceHeader: '公司名称', systemField: 'company_name', matchMethod: 'EXACT', status: 'PENDING_CONFIRMATION' }),
        ],
        diagnostic: null,
      };
    });
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValue(queued);
      const wrapper = mountView();
      await flushPromises();
      expect(wrapper.find('[data-test="pre-map-pending"]').exists()).toBe(true);

      // 轮询预算（90 次 × 2s）耗尽：显式超时提示 + 手动刷新入口，禁无限轮询
      for (let i = 0; i < 90; i += 1) {
        await vi.advanceTimersByTimeAsync(2000);
        await flushPromises();
      }
      await flushPromises();
      expect(wrapper.get('[data-test="pre-map-timeout"]').text()).toContain('恢复方式');
      expect(wrapper.find('[data-test="pre-map-pending"]').exists()).toBe(false);

      // 手动刷新后继续等待并最终呈现结果
      getImportTaskMock.mockResolvedValue(mapped);
      await wrapper.get('[data-test="pre-map-refresh"]').trigger('click');
      await flushPromises();
      expect(wrapper.findAll('[data-test="mapping-row"]')).toHaveLength(1);
      expect(wrapper.find('[data-test="pre-map-timeout"]').exists()).toBe(false);
    } finally {
      vi.useRealTimers();
    }
  });

  it('AC-07 [REQ-05] 人工确认数据展示：任务编码、表头、预匹配结果与待确认记录摘要（spec.md#AC-07）', async () => {
    getImportTaskMock.mockResolvedValue(
      taskFixture((task) => {
        // 预匹配结果覆盖五匹配方式与三处理状态词表（spec.md 术语表“导入字段映射”）
        task.confirmation?.mappings.push(
          mappingItem({ sourceHeader: '备注', sourceSample: '示例备注', systemField: 'company_intro', matchMethod: 'MANUAL', status: 'PENDING_CONFIRMATION' }),
        );
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="confirm-section"]').text();
    // 人工确认所需数据（spec.md#AC-05/SCN-02 步骤 3：任务编码、文件表头、首行、待确认记录摘要、预匹配结果）
    expect(section).toContain('任务编码：IMP20261201000000001');
    expect(section).toContain('文件名：2026届软件工程岗位.csv');
    expect(section).toContain('导入状态：待处理');
    expect(wrapper.findAll('[data-test="header-item"]')).toHaveLength(5);
    expect(wrapper.findAll('[data-test="mapping-row"]')).toHaveLength(6);
    // 五匹配方式词表（缓存匹配/完全匹配/字典匹配/AI 语义匹配/人工匹配）与三处理状态词表（待确认/已确认/未映射）
    for (const label of ['缓存匹配', '完全匹配', '字典匹配', 'AI 语义匹配', '人工匹配']) {
      expect(section).toContain(label);
    }
    expect(section).toContain('待确认');
    expect(section).toContain('未映射');

    // 记录确认并入字段映射步骤（STATE-07：首行、摘要可见）
    const records = wrapper.get('[data-test="step-records"]').text();
    expect(records).toContain('待确认记录摘要：共 3421 条原始招聘记录');
    expect(records).toContain('示例科技有限公司');
    expect(records).toContain('Java开发工程师');
  });

  it('AC-07 [REQ-05] 缓存优先展示：缓存匹配结果优先呈现并保留缓存匹配标注（spec.md#AC-07）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = mountView();
    await flushPromises();

    // 缓存匹配结果优先呈现（同格式文件优先使用映射缓存，REQ-05）
    expect(wrapper.get('[data-test="cache-notice"]').text()).toContain('缓存匹配');
    const rows = wrapper.findAll('[data-test="mapping-row"]');
    const cachedRow = rows.find((row) => row.text().startsWith('发布日期'));
    expect(cachedRow).toBeDefined();
    expect(cachedRow!.text()).toContain('缓存匹配');
    // 缓存匹配结果即预匹配默认值（预填充系统字段）
    expect((cachedRow!.get('[data-test="mapping-select"]').element as HTMLSelectElement).value).toBe('publish_time');
  });

  it('AC-07 [REQ-05] 未匹配字段不被静默忽略：未映射行保留且诊断显式透出（spec.md#AC-07）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = mountView();
    await flushPromises();

    const rows = wrapper.findAll('[data-test="mapping-row"]');
    const unmappedRow = rows.find((row) => row.text().startsWith('城市备注'));
    expect(unmappedRow).toBeDefined();
    expect(unmappedRow!.text()).toContain('未映射');
    // 失败诊断字段显式透出不隐藏
    expect(unmappedRow!.text()).toContain('标准字段未覆盖，待人工确认');
    expect((unmappedRow!.get('[data-test="mapping-select"]').element as HTMLSelectElement).value).toBe('');
  });

  it('AC-07 [REQ-05] 人工选择系统字段并保存：逐项确认/修正按人工匹配提交，未映射行保留提交（spec.md#AC-07）', async () => {
    getImportTaskMock.mockResolvedValue(
      taskFixture((task) => {
        task.confirmation = {
          sourceHeaders: ['公司名称', '发布日期', '城市备注', '备注'],
          firstRow: null,
          rawRecordCount: 100,
          mappings: [
            mappingItem({ sourceHeader: '公司名称', sourceSample: '示例科技', systemField: 'company_name', matchMethod: 'EXACT', status: 'PENDING_CONFIRMATION' }),
            mappingItem({ sourceHeader: '发布日期', sourceSample: '2026-11-28', systemField: 'publish_time', matchMethod: 'CACHE', status: 'PENDING_CONFIRMATION' }),
            mappingItem({ sourceHeader: '城市备注', sourceSample: '北京', diagnostic: '标准字段未覆盖，待人工确认' }),
            mappingItem({ sourceHeader: '备注', sourceSample: '示例备注' }),
          ],
          diagnostic: null,
        };
      }),
    );
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();

    const rows = wrapper.findAll('[data-test="mapping-row"]');
    // 修正既有映射（人工选择系统字段）→ 人工匹配/已确认实时可见
    await rows[0].get('[data-test="mapping-select"]').setValue('industry');
    expect(rows[0].get('[data-test="mapping-method"]').text()).toContain('人工匹配');
    expect(rows[0].get('[data-test="mapping-status"]').text()).toContain('已确认');
    // 为未映射字段人工选择系统字段并保存
    await rows[2].get('[data-test="mapping-select"]').setValue('city');

    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    expect(confirmImportTaskMock).toHaveBeenCalledWith('10086', {
      version: 1,
      mappings: [
        // 人工修正 → 人工匹配
        { sourceHeader: '公司名称', sourceSample: '示例科技', systemField: 'industry', matchMethod: 'MANUAL', status: 'CONFIRMED', diagnostic: null },
        // 未修正行保留原匹配方式（缓存匹配优先保留），确认后为已确认
        { sourceHeader: '发布日期', sourceSample: '2026-11-28', systemField: 'publish_time', matchMethod: 'CACHE', status: 'CONFIRMED', diagnostic: null },
        // 人工选择 → 人工匹配
        { sourceHeader: '城市备注', sourceSample: '北京', systemField: 'city', matchMethod: 'MANUAL', status: 'CONFIRMED', diagnostic: '标准字段未覆盖，待人工确认' },
        // 未匹配字段不被静默忽略：以未映射随确认提交
        { sourceHeader: '备注', sourceSample: '示例备注', systemField: null, matchMethod: null, status: 'UNMAPPED', diagnostic: null },
      ],
    });
    // 人工确认成功后任务转为“已处理”（spec.md#REQ-05）
    expect(wrapper.get('[data-test="confirm-success"]').text()).toContain('已处理');
  });

  it('AC-07 [REQ-05] 逐项确认：行内确认按钮把待确认变为已确认，接受 AI 建议保留原匹配方式（spec.md#AC-07）', async () => {
    getImportTaskMock.mockResolvedValue(
      taskFixture((task) => {
        task.confirmation = {
          sourceHeaders: ['公司名称', '发布日期', '城市备注'],
          firstRow: null,
          rawRecordCount: 100,
          mappings: [
            mappingItem({ sourceHeader: '公司名称', sourceSample: '示例科技', systemField: 'company_name', matchMethod: 'AI_SEMANTIC', status: 'PENDING_CONFIRMATION' }),
            mappingItem({ sourceHeader: '发布日期', sourceSample: '2026-11-28', systemField: 'publish_time', matchMethod: 'CACHE', status: 'PENDING_CONFIRMATION' }),
            mappingItem({ sourceHeader: '城市备注', sourceSample: '北京', diagnostic: '标准字段未覆盖，待人工确认' }),
          ],
          diagnostic: null,
        };
      }),
    );
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();

    const rows = wrapper.findAll('[data-test="mapping-row"]');
    // 待确认行行尾有确认按钮；点击后待确认 → 已确认
    expect(rows[0].get('[data-test="mapping-status"]').text()).toContain('待确认');
    await rows[0].get('[data-test="row-confirm"]').trigger('click');
    expect(rows[0].get('[data-test="mapping-status"]').text()).toContain('已确认');
    // 确认后按钮消失（已是已确认态）；未映射行无映射可确认，不给按钮
    expect(rows[0].find('[data-test="row-confirm"]').exists()).toBe(false);
    expect(rows[2].find('[data-test="row-confirm"]').exists()).toBe(false);

    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    // 接受 AI/缓存建议不算人工修正：匹配方式保留原值，状态以已确认提交
    expect(confirmImportTaskMock).toHaveBeenCalledWith('10086', {
      version: 1,
      mappings: [
        { sourceHeader: '公司名称', sourceSample: '示例科技', systemField: 'company_name', matchMethod: 'AI_SEMANTIC', status: 'CONFIRMED', diagnostic: null },
        { sourceHeader: '发布日期', sourceSample: '2026-11-28', systemField: 'publish_time', matchMethod: 'CACHE', status: 'CONFIRMED', diagnostic: null },
        { sourceHeader: '城市备注', sourceSample: '北京', systemField: null, matchMethod: null, status: 'UNMAPPED', diagnostic: '标准字段未覆盖，待人工确认' },
      ],
    });
  });

  it('AC-44 [REQ-05] [REQ-08] 无缓存且 AI 预映射失败：显式暴露诊断并允许转人工全量映射（spec.md#AC-44）', async () => {
    getImportTaskMock.mockResolvedValue(
      taskFixture((task) => {
        task.confirmation = {
          sourceHeaders: ['公司名称', '岗位名称'],
          firstRow: null,
          rawRecordCount: 50,
          mappings: [
            mappingItem({ sourceHeader: '公司名称', sourceSample: '示例科技', systemField: 'company_name', matchMethod: 'AI_SEMANTIC', status: 'PENDING_CONFIRMATION' }),
            mappingItem({ sourceHeader: '岗位名称', sourceSample: 'Java开发工程师' }),
          ],
          diagnostic: 'AI 预映射失败：ai-service 不可用（requestId=req-44）',
        };
      }),
    );
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();

    // 失败与诊断信息显式暴露（禁隐藏、禁静默降级）
    expect(wrapper.get('[data-test="mapping-diagnostic"]').text()).toContain('AI 预映射失败：ai-service 不可用');
    expect(wrapper.find('[data-test="manual-full-mapping-button"]').exists()).toBe(true);

    await wrapper.get('[data-test="manual-full-mapping-button"]').trigger('click');

    // 转人工全量映射：预匹配结果清空，由数据分析员逐项人工选择
    expect(wrapper.get('[data-test="manual-mode-notice"]').text()).toContain('人工全量映射');
    expect(wrapper.get('[data-test="mapping-diagnostic"]').text()).toContain('AI 预映射失败');
    const rows = wrapper.findAll('[data-test="mapping-row"]');
    for (const row of rows) {
      expect((row.get('[data-test="mapping-select"]').element as HTMLSelectElement).value).toBe('');
    }
    await rows[0].get('[data-test="mapping-select"]').setValue('company_name');
    await rows[1].get('[data-test="mapping-select"]').setValue('position_name');

    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    // 人工全量映射结果以人工匹配保存（spec.md 术语表“导入字段映射”）
    const submitted = confirmImportTaskMock.mock.calls[0][1];
    expect(submitted.mappings.map((item) => item.matchMethod)).toEqual(['MANUAL', 'MANUAL']);
    expect(submitted.mappings.map((item) => item.status)).toEqual(['CONFIRMED', 'CONFIRMED']);
  });

  it('AC-40 [REQ-05] 待处理超时删除提示重新导入：2 小时未人工确认任务被删除后明确提示重新发起导入（spec.md#AC-40）', async () => {
    getImportTaskMock.mockRejectedValue(
      new ApiError({ code: 'NOT_FOUND', message: '导入任务不存在或已被删除', requestId: 'req-404', service: 'data-service' }, 404, 'CLIENT_ERROR'),
    );
    const wrapper = mountView();
    await flushPromises();

    const notice = wrapper.get('[data-test="timeout-notice"]').text();
    // 超时规则与重新导入提示明确可见（tasks.md T304 完成判据）
    expect(notice).toContain('2 小时');
    expect(notice).toContain('重新发起导入');
    expect(wrapper.get('[data-test="confirm-section"]').text()).not.toContain('加载中');

    await wrapper.get('[data-test="reimport-button"]').trigger('click');
    await flushPromises();

    // 重新导入：清空已删除任务上下文，回到重新发起导入引导
    expect(useImportStore().currentTaskId).toBeNull();
    expect(wrapper.get('[data-test="confirm-section"]').text()).toContain('重新发起导入');
  });

  it('AC-40 非超时删除错误不误报：加载失败显式展示错误而非超时提示', async () => {
    getImportTaskMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-503', service: 'data-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="task-error"]').text()).toBe('数据服务暂不可用');
    expect(wrapper.find('[data-test="timeout-notice"]').exists()).toBe(false);
  });

  it('AC-05 [REQ-05] 提交人工确认成功：任务转为已处理并提示自动进入分析（spec.md#REQ-05）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();

    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    expect(confirmImportTaskMock).toHaveBeenCalledWith('10086', expect.objectContaining({ version: 1 }));
    expect(wrapper.get('[data-test="confirm-success"]').text()).toContain('已处理');
  });

  it('AC-05 [REQ-05] 提交失败显式暴露原因与恢复方式（禁吞错）：版本冲突 409 不伪装成功', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    confirmImportTaskMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '导入任务已被其他操作更新，请刷新后重试', requestId: 'req-409', service: 'data-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView();
    await flushPromises();

    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="confirm-error"]').text()).toContain('导入任务已被其他操作更新');
    expect(wrapper.get('[data-test="confirm-error"]').text()).toContain('恢复方式');
    expect(wrapper.find('[data-test="confirm-success"]').exists()).toBe(false);
  });

  it('REQ-05 独立 loading/error/empty：加载中、暂无待确认数据分别展示（plan.md#3.1）', async () => {
    let resolveTask!: (value: ImportTaskView) => void;
    getImportTaskMock.mockReturnValue(
      new Promise<ImportTaskView>((resolve) => {
        resolveTask = resolve;
      }),
    );
    const wrapper = mountView();
    expect(wrapper.get('[data-test="confirm-section"]').text()).toContain('加载中');

    resolveTask(
      taskFixture((task) => {
        task.confirmation = null;
      }),
    );
    await flushPromises();
    expect(wrapper.get('[data-test="confirm-empty"]').text()).toContain('暂无待确认数据');
    expect(wrapper.findAll('[data-test="mapping-row"]')).toHaveLength(0);
  });
});

describe('人工确认向导 [PD-07]（设计稿 5 步：上传文件→字段映射→数据校验→自动分析→完成）', () => {
  beforeEach(() => {
    getImportTaskMock.mockReset();
    confirmImportTaskMock.mockReset();
    getImportResultMock.mockReset();
    listTaggingTasksMock.mockReset();
    retryImportAnalysisMock.mockReset();
    listTaggingTasksMock.mockResolvedValue([]);
    retryImportAnalysisMock.mockResolvedValue([]);
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('PD-07 向导步骤条可键盘完成：五步可前后切换，当前步骤 aria-current 标注', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = mountView();
    await flushPromises();

    // 五个步骤按钮（原生 button，可键盘触发）；打开即步骤二「字段映射」（步骤一上传文件已完成、无面板）
    expect(wrapper.findAll('[data-test^="step-button-"]')).toHaveLength(5);
    expect(wrapper.get('[data-test="step-button-2"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-mapping"]').exists()).toBe(true);
    expect(wrapper.find('[data-test="prev-step"]').exists()).toBe(false);

    await wrapper.get('[data-test="next-step"]').trigger('click');
    expect(wrapper.get('[data-test="step-button-3"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-validation"]').exists()).toBe(true);

    await wrapper.get('[data-test="next-step"]').trigger('click');
    expect(wrapper.get('[data-test="step-button-4"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-analysis"]').exists()).toBe(true);

    await wrapper.get('[data-test="prev-step"]').trigger('click');
    expect(wrapper.get('[data-test="step-button-3"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-validation"]').exists()).toBe(true);

    // 步骤按钮直达
    await wrapper.get('[data-test="step-button-2"]').trigger('click');
    expect(wrapper.find('[data-test="step-mapping"]').exists()).toBe(true);
    expect(wrapper.get('[data-test="step-button-2"]').attributes('aria-current')).toBe('step');
  });

  it('PD-07 提交前二次确认：可取消不生效，确认后才提交', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();
    await gotoSubmitStep(wrapper);

    // 二次确认（PD-07：生效类操作二次确认，可取消）
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    expect(wrapper.get('[data-test="submit-confirm-text"]').text()).toContain('确认提交人工确认');
    await wrapper.get('[data-test="submit-confirm-no"]').trigger('click');
    expect(confirmImportTaskMock).not.toHaveBeenCalled();

    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();
    expect(confirmImportTaskMock).toHaveBeenCalledTimes(1);
  });

  it('AC-08/AC-41 [REQ-05] 校验结果：废弃/缺失/重复标记与保留说明可见（STATE-11/12）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();
    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    // 提交后按页读取校验结果（同步校验+判重）
    expect(getImportResultMock).toHaveBeenCalledWith('10086', { page: 1, size: 50 });

    // 标题与「校验通过」徽章（设计稿数据质量校验结果）
    const header = wrapper.get('[data-test="validation-header"]').text();
    expect(header).toContain('数据质量校验结果');
    expect(header).toContain('校验通过');

    const counts = wrapper.get('[data-test="validation-counts"]').text();
    expect(counts).toContain('总记录数：5');
    expect(counts).toContain('有效记录：2');
    expect(counts).toContain('重复记录：1');
    expect(counts).toContain('废弃记录数：2');

    // STATE-11 / AC-41：废弃标记（公司/岗位缺失、格式错误、薪资异常）+ 保留 90 天
    const discarded = wrapper.get('[data-test="discarded-detail"]').text();
    expect(discarded).toContain('保留 90 天');
    expect(discarded).toContain('公司名称缺失');
    expect(discarded).toContain('薪资为负');

    // STATE-11：缺失标记（薪资/发布时间缺失）等待异步分析
    const missing = wrapper.get('[data-test="missing-detail"]').text();
    expect(missing).toContain('缺失标记：薪资');

    // STATE-12 / AC-08：后出现者标重复、原始保留、不入统计与分析
    const duplicate = wrapper.get('[data-test="duplicate-detail"]').text();
    expect(duplicate).toContain('后出现者标记重复');
    expect(duplicate).toContain('不进入统计和 AI 分析');
  });

  it('AC-10 [REQ-08][用户裁决 2026-12-10] 数据校验步展示 AI 抽取技能标签：岗位名称/技能/校验三列，原文标签、未抽取显示 —', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();
    await gotoSubmitStep(wrapper);
    await wrapper.get('[data-test="confirm-submit"]').trigger('click');
    await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
    await flushPromises();

    const skillTable = wrapper.get('[data-test="skill-tags-table"]').text();
    // 表头三列（设计稿校验步技能表）
    expect(skillTable).toContain('岗位名称');
    expect(skillTable).toContain('技能');
    expect(skillTable).toContain('校验');
    // 技能原文标签（INV-03 不改写）以 / 连接展示；未抽取显示 —，不伪造标签
    expect(skillTable).toContain('java / springboot');
    expect(skillTable).toContain('—');
    // 校验列：VALID 无标记→通过、VALID 缺失标记→待复核、DUPLICATE→重复、DISCARDED→废弃
    expect(skillTable).toContain('通过');
    expect(skillTable).toContain('待复核');
    expect(skillTable).toContain('重复');
    expect(skillTable).toContain('废弃');
  });

  it('AC-10 [REQ-08] 技能标签 AI 异步抽取：确认后轮询自动填充，完成后停止轮询', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValue(taskFixture());
      confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
      const done = validationResult();
      done.task.importStatus = 'COMPLETED';
      getImportResultMock.mockResolvedValueOnce(validationResultExtracting()).mockResolvedValue(done);
      const wrapper = mountView();
      await flushPromises();
      await gotoSubmitStep(wrapper);
      await wrapper.get('[data-test="confirm-submit"]').trigger('click');
      await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
      await flushPromises();

      // 首查技能未抽取（AI 分析中）：显示 — 而非伪造标签
      expect(wrapper.get('[data-test="skill-tags-table"]').text()).toContain('—');
      expect(wrapper.get('[data-test="skill-tags-table"]').text()).not.toContain('java / springboot');

      // 轮询（2s）后技能回填
      await vi.advanceTimersByTimeAsync(2000);
      await flushPromises();
      expect(wrapper.get('[data-test="skill-tags-table"]').text()).toContain('java / springboot');

      // COMPLETED 后停止轮询：不再触发结果查询
      const calls = getImportResultMock.mock.calls.length;
      await vi.advanceTimersByTimeAsync(6000);
      await flushPromises();
      expect(getImportResultMock.mock.calls.length).toBe(calls);
    } finally {
      vi.useRealTimers();
    }
  });

  it('AC-10 [REQ-08] 技能标签轮询上限：超时显式提示并可手动刷新继续等待', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValue(taskFixture());
      confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
      getImportResultMock.mockResolvedValue(validationResultExtracting());
      const wrapper = mountView();
      await flushPromises();
      await gotoSubmitStep(wrapper);
      await wrapper.get('[data-test="confirm-submit"]').trigger('click');
      await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
      await flushPromises();

      // 轮询预算（90 次 × 2s）耗尽：显式超时提示 + 手动刷新入口，禁无限轮询
      for (let i = 0; i < 90; i += 1) {
        await vi.advanceTimersByTimeAsync(2000);
        await flushPromises();
      }
      expect(wrapper.find('[data-test="validation-poll-timeout"]').exists()).toBe(true);

      // 手动刷新恢复：重置轮询预算并回填技能
      const done = validationResult();
      done.task.importStatus = 'COMPLETED';
      getImportResultMock.mockResolvedValue(done);
      await wrapper.get('[data-test="validation-refresh-button"]').trigger('click');
      await flushPromises();
      expect(wrapper.find('[data-test="validation-poll-timeout"]').exists()).toBe(false);
      expect(wrapper.get('[data-test="skill-tags-table"]').text()).toContain('java / springboot');
    } finally {
      vi.useRealTimers();
    }
  });

  it('AC-10 [REQ-08][用户裁决 2026-12-10] 自动分析步：五环节打标进度与指标卡按真实数据渲染，无后端元素不出现', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture({
      SKILL_EXTRACTION: { status: 'SUCCEEDED', total: 100, succeeded: 100 },
      TAG_MAPPING: { status: 'RUNNING', total: 80, succeeded: 40 },
      JOB_CLASSIFICATION: { status: 'PENDING', total: 100, succeeded: 0 },
      AI_COLLABORATION: { status: 'PENDING', total: 100, succeeded: 0 },
      ENTERPRISE_MARKING: { status: 'PENDING', total: 20, succeeded: 0 },
    }));
    const wrapper = mountView();
    await flushPromises();
    await wrapper.get('[data-test="step-button-4"]').trigger('click');
    await flushPromises();

    // 阶段条：技能抽取→标准标签映射→岗位族归类→AI 协同岗位打标→软数智云企业打标（均 AI 自动）
    const stages = wrapper.get('[data-test="analysis-stages"]').text();
    expect(stages).toContain('技能抽取');
    expect(stages).toContain('标准标签映射');
    expect(stages).toContain('岗位族归类');
    expect(stages).toContain('AI 协同岗位打标');
    expect(stages).toContain('软数智云企业打标');
    expect(stages).toContain('进度：40/80');

    // 指标卡：真实打标计数
    const metrics = wrapper.get('[data-test="analysis-metrics"]').text();
    expect(metrics).toContain('识别技能标签');
    expect(metrics).toContain('岗位族归类');
    expect(metrics).toContain('AI 协同岗位');
    expect(metrics).toContain('软数智云企业');

    // 无后端支撑的演示元素（热度计算/趋势预测/置信度/新兴技能预警）不得出现
    const all = wrapper.text();
    expect(all).not.toContain('热度计算');
    expect(all).not.toContain('趋势预测');
    expect(all).not.toContain('置信度');
    expect(all).not.toContain('新兴技能');
  });

  it('AC-10 [REQ-08] 自动分析轮询：执行中自动刷新，全部成功后显示分析完成并解锁确认完成导入', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValue(taskFixture());
      listTaggingTasksMock.mockResolvedValueOnce(taggingFixture({ TAG_MAPPING: { status: 'RUNNING', total: 80, succeeded: 40 } }))
        .mockResolvedValue(taggingFixture());
      const wrapper = mountView();
      await flushPromises();
      await wrapper.get('[data-test="step-button-4"]').trigger('click');
      await flushPromises();

      // 执行中：未完成不放行「确认并完成导入」，不冒充分析完成
      expect(wrapper.find('[data-test="analysis-done-badge"]').exists()).toBe(false);
      expect((wrapper.get('[data-test="next-step"]').element as HTMLButtonElement).disabled).toBe(true);

      await vi.advanceTimersByTimeAsync(2000);
      await flushPromises();
      expect(wrapper.find('[data-test="analysis-done-badge"]').exists()).toBe(true);
      expect((wrapper.get('[data-test="next-step"]').element as HTMLButtonElement).disabled).toBe(false);

      // 全部成功后停止轮询
      const calls = listTaggingTasksMock.mock.calls.length;
      await vi.advanceTimersByTimeAsync(6000);
      await flushPromises();
      expect(listTaggingTasksMock.mock.calls.length).toBe(calls);
    } finally {
      vi.useRealTimers();
    }
  });

  it('AC-10 [REQ-08] 打标失败显式：诊断展示并可重试失败环节', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture({
      TAG_MAPPING: { status: 'FAILED', total: 80, succeeded: 40, failed: 40, diagnostic: 'AI 打标环节失败：TAG_MAPPING 调用失败：service=ai-service' },
    }));
    retryImportAnalysisMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();
    await wrapper.get('[data-test="step-button-4"]').trigger('click');
    await flushPromises();

    const failure = wrapper.get('[data-test="analysis-failure"]').text();
    expect(failure).toContain('AI 打标环节失败：TAG_MAPPING 调用失败');
    expect(wrapper.find('[data-test="analysis-retry-button"]').exists()).toBe(true);

    await wrapper.get('[data-test="analysis-retry-button"]').trigger('click');
    await flushPromises();
    expect(retryImportAnalysisMock).toHaveBeenCalledWith('10086', 1);
  });

  it('AC-10 [REQ-08][用户要求 2026-12-10] 分析进行中：打标未结束显式「分析进行中」，全部成功后转「分析完成」', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValue(taskFixture());
      listTaggingTasksMock.mockResolvedValueOnce(taggingFixture({ TAG_MAPPING: { status: 'RUNNING', total: 80, succeeded: 40 } }))
        .mockResolvedValue(taggingFixture());
      getImportResultMock.mockResolvedValue(validationResult());
      const wrapper = mountView();
      await flushPromises();
      await wrapper.get('[data-test="step-button-4"]').trigger('click');
      await flushPromises();

      // 执行中：显式「分析进行中」，不冒充分析完成
      expect(wrapper.get('[data-test="analysis-running-badge"]').text()).toContain('分析进行中');
      expect(wrapper.find('[data-test="analysis-done-badge"]').exists()).toBe(false);

      await vi.advanceTimersByTimeAsync(2000);
      await flushPromises();
      // 全部成功：进行中徽章消失，转「分析完成」
      expect(wrapper.find('[data-test="analysis-running-badge"]').exists()).toBe(false);
      expect(wrapper.find('[data-test="analysis-done-badge"]').text()).toContain('分析完成');
    } finally {
      vi.useRealTimers();
    }
  });

  it('AC-10 [REQ-08][用户要求 2026-12-10] 完成结果显示分析：分析完成后展示岗位与技能标签真实分析结果', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture());
    getImportResultMock.mockResolvedValue(validationResult());
    const wrapper = mountView();
    await flushPromises();
    await wrapper.get('[data-test="step-button-4"]').trigger('click');
    await flushPromises();

    // 完成后展示真实分析结果（AI 抽取技能标签、岗位、计数），不空置
    const result = wrapper.get('[data-test="analysis-result"]').text();
    expect(result).toContain('Java开发工程师');
    expect(result).toContain('java / springboot');
    expect(result).toContain('有效记录：2');
  });

  it('AC-10 [REQ-08][用户要求 2026-12-10] 零有效记录显式：分析完成但有效记录为 0 时明示原因，不伪造结果', async () => {
    const emptyResult = validationResult();
    emptyResult.counts = { raw: 16, valid: 0, duplicate: 0, discarded: 16, softwareRelated: 0 };
    emptyResult.jobs = { items: [], page: 1, size: 50, total: 0 };
    getImportTaskMock.mockResolvedValue(taskFixture());
    listTaggingTasksMock.mockResolvedValue(taggingFixture({
      SKILL_EXTRACTION: { status: 'SUCCEEDED', total: 0, succeeded: 0 },
      TAG_MAPPING: { status: 'SUCCEEDED', total: 0, succeeded: 0 },
      JOB_CLASSIFICATION: { status: 'SUCCEEDED', total: 0, succeeded: 0 },
      AI_COLLABORATION: { status: 'SUCCEEDED', total: 0, succeeded: 0 },
      ENTERPRISE_MARKING: { status: 'SUCCEEDED', total: 0, succeeded: 0 },
    }));
    getImportResultMock.mockResolvedValue(emptyResult);
    const wrapper = mountView();
    await flushPromises();
    await wrapper.get('[data-test="step-button-4"]').trigger('click');
    await flushPromises();

    // 空跑成功不冒充有结果：有效记录 0 明示原因（全部被判重或废弃）
    const result = wrapper.get('[data-test="analysis-result"]').text();
    expect(result).toContain('有效记录：0');
    expect(result).toContain('全部被判重或废弃');
    expect(wrapper.find('[data-test="analysis-done-badge"]').exists()).toBe(true);
  });

  it('AC-10 [REQ-08][用户要求 2026-12-11] 技能标签抽取进行中：数据校验步显示真实进度条 x/y，抽取完成后隐藏', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      getImportTaskMock.mockResolvedValue(taskFixture());
      confirmImportTaskMock.mockResolvedValue({ importStatus: 'PROCESSED' });
      // 抽取进行中：SKILL_EXTRACTION 执行中，真实进度 = succeeded/total（plan.md#3.5 TaggingTaskView）
      getImportResultMock.mockResolvedValue(validationResultExtracting());
      listTaggingTasksMock.mockResolvedValue(
        taggingFixture({ SKILL_EXTRACTION: { status: 'RUNNING', total: 5, succeeded: 2 } }),
      );
      const wrapper = mountView();
      await flushPromises();
      await gotoSubmitStep(wrapper);
      await wrapper.get('[data-test="confirm-submit"]').trigger('click');
      await wrapper.get('[data-test="submit-confirm-yes"]').trigger('click');
      await flushPromises();

      // 真实进度条：2 / 5 且条宽按真实比例 40%，禁伪造进度
      const progress = wrapper.get('[data-test="skill-extraction-progress"]');
      expect(progress.text()).toContain('2 / 5');
      expect(wrapper.get('[data-test="skill-extraction-progress-bar"]').attributes('style')).toContain('width: 40%');

      // 抽取完成（SKILL_EXTRACTION SUCCEEDED）：进度条消失、技能标签回填
      const analyzed = validationResult();
      analyzed.task.importStatus = 'ANALYZING';
      getImportResultMock.mockResolvedValue(analyzed);
      listTaggingTasksMock.mockResolvedValue(taggingFixture({ SKILL_EXTRACTION: { status: 'SUCCEEDED', total: 5, succeeded: 5 } }));
      await vi.advanceTimersByTimeAsync(2000);
      await flushPromises();
      expect(wrapper.find('[data-test="skill-extraction-progress"]').exists()).toBe(false);
      expect(wrapper.get('[data-test="skill-tags-table"]').text()).toContain('java / springboot');
    } finally {
      vi.useRealTimers();
    }
  });

  it('PD-20 [用户要求 2026-12-11] 完成步「前往看板」：点击真实跳转看板页（/dashboard）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = mountView();
    await flushPromises();
    await wrapper.get('[data-test="step-button-5"]').trigger('click');
    await flushPromises();

    // 完成步文案（设计稿：导入完成/数据已成功导入并完成分析，可前往看板查看结果）
    const done = wrapper.get('[data-test="step-done"]').text();
    expect(done).toContain('导入完成');
    expect(done).toContain('可前往看板查看结果');

    // 点击真实跳转看板路由（非 toast 演示反馈）
    await wrapper.get('[data-test="go-dashboard-button"]').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.path).toBe('/dashboard');
  });
});
