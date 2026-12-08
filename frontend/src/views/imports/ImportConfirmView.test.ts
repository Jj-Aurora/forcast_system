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
import taskSampleJson from '../../../../contracts/import-task-view.sample.json';
import { ApiError, type RatioValue } from '../../types/api';
import type { ImportMappingItem, ImportResultView, ImportTaskView } from '../../types/import';
import { confirmImportTask, getImportResult, getImportTask } from '../../services/importClient';
import { useImportStore } from '../../stores/importStore';
import ImportConfirmView from './ImportConfirmView.vue';

vi.mock('../../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/importClient')>();
  return { ...actual, getImportTask: vi.fn(), confirmImportTask: vi.fn(), getImportResult: vi.fn() };
});

const getImportTaskMock = vi.mocked(getImportTask);
const confirmImportTaskMock = vi.mocked(confirmImportTask);
const getImportResultMock = vi.mocked(getImportResult);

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

/** 校验结果（STATE-11/12）：废弃（公司缺失/薪资为负）、缺失标记（薪资）、判重重复标记 */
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
    jobs: {
      items: [
        { rawRecordId: '9001', enterpriseName: '星桥科技有限公司', jobName: 'Java开发工程师', status: 'VALID', diagnostic: null },
        { rawRecordId: '9003', enterpriseName: '云帆数据有限公司', jobName: '数据分析工程师', status: 'VALID', diagnostic: '薪资' },
        {
          rawRecordId: '9006',
          enterpriseName: '星桥科技有限公司',
          jobName: 'Java开发工程师',
          status: 'DUPLICATE',
          diagnostic: '判重命中：与记录 9001 公司名称与岗位名称清洗后一致、发布时间相同；后出现者标记重复，原始记录保留，不进入统计与 AI 分析',
        },
        { rawRecordId: '9008', enterpriseName: '', jobName: '数据分析师', status: 'DISCARDED', diagnostic: '公司名称缺失' },
        { rawRecordId: '9010', enterpriseName: '恒晟物流有限公司', jobName: '运维工程师', status: 'DISCARDED', diagnostic: '薪资为负' },
      ],
      page: 1,
      size: 50,
      total: 5,
    },
  };
}

let pinia: Pinia;

function mountView(): VueWrapper {
  pinia = createPinia();
  setActivePinia(pinia);
  useImportStore().setCurrentTaskId('10086');
  return mount(ImportConfirmView, { global: { plugins: [pinia] } });
}

/** 走完向导到步骤三（校验结果/提交） */
async function gotoSubmitStep(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('[data-test="next-step"]').trigger('click');
  await wrapper.get('[data-test="next-step"]').trigger('click');
}

describe('数据导入页-人工确认 [REQ-05] [AC-07] [AC-44] [AC-40]（tasks.md T303/T304）', () => {
  beforeEach(() => {
    getImportTaskMock.mockReset();
    confirmImportTaskMock.mockReset();
    getImportResultMock.mockReset();
    window.localStorage.clear();
    setActivePinia(createPinia());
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

    // 步骤二：记录确认（首行、摘要可见）
    await wrapper.get('[data-test="next-step"]').trigger('click');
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

describe('人工确认向导 [PD-07]（表头映射→记录确认→校验结果）', () => {
  beforeEach(() => {
    getImportTaskMock.mockReset();
    confirmImportTaskMock.mockReset();
    getImportResultMock.mockReset();
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('PD-07 向导步骤条可键盘完成：三步可前后切换，当前步骤 aria-current 标注', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = mountView();
    await flushPromises();

    // 三个步骤按钮（原生 button，可键盘触发）
    expect(wrapper.findAll('[data-test^="step-button-"]')).toHaveLength(3);
    expect(wrapper.get('[data-test="step-button-1"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-mapping"]').exists()).toBe(true);
    expect(wrapper.get('[data-test="prev-step"]').attributes('disabled')).toBeDefined();

    await wrapper.get('[data-test="next-step"]').trigger('click');
    expect(wrapper.get('[data-test="step-button-2"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-records"]').exists()).toBe(true);

    await wrapper.get('[data-test="next-step"]').trigger('click');
    expect(wrapper.get('[data-test="step-button-3"]').attributes('aria-current')).toBe('step');
    expect(wrapper.find('[data-test="step-validation"]').exists()).toBe(true);
    expect(wrapper.get('[data-test="next-step"]').attributes('disabled')).toBeDefined();

    await wrapper.get('[data-test="prev-step"]').trigger('click');
    expect(wrapper.find('[data-test="step-records"]').exists()).toBe(true);

    // 步骤按钮直达
    await wrapper.get('[data-test="step-button-1"]').trigger('click');
    expect(wrapper.find('[data-test="step-mapping"]').exists()).toBe(true);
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

    const counts = wrapper.get('[data-test="validation-counts"]').text();
    expect(counts).toContain('原始记录数：5');
    expect(counts).toContain('重复记录数：1');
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
});
