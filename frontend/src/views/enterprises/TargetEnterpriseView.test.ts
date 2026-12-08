// Implements: [REQ-19] [AC-24] [AC-46] 目标企业清单页组件测试（tasks.md T311，测试先行）
// 来源：spec.md#REQ-10/AC-15（目标企业清单手工或 Excel 维护，保存生效并保留审计记录；清单为空显式空态）、
// spec.md#AC-24/INV-04（软数智云标记自动生效，系统不提供人工修正入口——负向断言：查询/展示之外无修改归属的交互入口）、
// spec.md#REQ-20（软数智云标记是/否判定，未判定不置值）、plan.md#3.3（/enterprises/targets/imports 保存结果与逐行失败明细显式返回）、
// plan.md#3.1（各区块独立 loading/error/empty）、plan.md#3.7（409 版本冲突显式提示不覆盖）、
// prototype-plan.md §5 STATE-20（清单为空明示）、§8 PD-07（删除为破坏性操作二次确认）。
// 组件测试 mock Client 层（targetEnterpriseClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { ApiError } from '../../types/api';
import type {
  TargetEnterpriseImportResult,
  TargetEnterpriseView,
} from '../../services/targetEnterpriseClient';
import {
  createTargetEnterprise,
  deleteTargetEnterprise,
  importTargetEnterprises,
  listTargetEnterprises,
} from '../../services/targetEnterpriseClient';
import TargetEnterpriseViewComponent from './TargetEnterpriseView.vue';

vi.mock('../../services/targetEnterpriseClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/targetEnterpriseClient')>();
  return {
    ...actual,
    listTargetEnterprises: vi.fn(),
    createTargetEnterprise: vi.fn(),
    deleteTargetEnterprise: vi.fn(),
    importTargetEnterprises: vi.fn(),
  };
});

const listTargetEnterprisesMock = vi.mocked(listTargetEnterprises);
const createTargetEnterpriseMock = vi.mocked(createTargetEnterprise);
const deleteTargetEnterpriseMock = vi.mocked(deleteTargetEnterprise);
const importTargetEnterprisesMock = vi.mocked(importTargetEnterprises);

function target(
  overrides: Partial<TargetEnterpriseView> & Pick<TargetEnterpriseView, 'id' | 'enterpriseName'>,
): TargetEnterpriseView {
  return {
    source: 'MANUAL',
    status: 'ACTIVE',
    createdBy: '数据分析员张三',
    softDataIntelCloud: null,
    version: 'v1',
    createdAt: '2026-12-01T10:00:00',
    updatedAt: '2026-12-01T10:00:00',
    ...overrides,
  };
}

function targetFixture(): TargetEnterpriseView[] {
  return [
    target({ id: '1', enterpriseName: '甲公司', softDataIntelCloud: 1 }),
    target({ id: '2', enterpriseName: '乙公司', softDataIntelCloud: 0, source: 'IMPORT' }),
    target({ id: '3', enterpriseName: '丙公司', softDataIntelCloud: null }),
  ];
}

function importResult(mutate?: (result: TargetEnterpriseImportResult) => void): TargetEnterpriseImportResult {
  const result: TargetEnterpriseImportResult = {
    total: 3,
    successCount: 2,
    failureCount: 1,
    successes: [
      target({ id: '4', enterpriseName: '丁公司', source: 'IMPORT' }),
      target({ id: '5', enterpriseName: '戊公司', source: 'IMPORT' }),
    ],
    failures: [{ row: 3, enterpriseName: '坏数据', reason: '企业名称缺失' }],
  };
  mutate?.(result);
  return result;
}

function mountView(): VueWrapper {
  return mount(TargetEnterpriseViewComponent);
}

function attachFile(wrapper: VueWrapper, fileName = '目标企业清单.xlsx'): File {
  const file = new File(['x'], fileName, {
    type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  });
  const input = wrapper.get('[data-test="import-file"]').element as HTMLInputElement;
  Object.defineProperty(input, 'files', { value: [file], configurable: true });
  return file;
}

describe('目标企业清单页 [REQ-19] [AC-24] [AC-46]（tasks.md T311/T312）', () => {
  beforeEach(() => {
    listTargetEnterprisesMock.mockReset();
    createTargetEnterpriseMock.mockReset();
    deleteTargetEnterpriseMock.mockReset();
    importTargetEnterprisesMock.mockReset();
    listTargetEnterprisesMock.mockResolvedValue(targetFixture());
  });

  it('AC-15 手工新增与删除目标企业：保存生效并保留审计记录反馈（spec.md#AC-15）', async () => {
    createTargetEnterpriseMock.mockResolvedValue(target({ id: '4', enterpriseName: '丁公司' }));
    deleteTargetEnterpriseMock.mockResolvedValue(undefined);
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.findAll('[data-test="target-row"]')).toHaveLength(3);

    await wrapper.get('[data-test="new-enterprise-name"]').setValue('丁公司');
    await wrapper.get('[data-test="create-button"]').trigger('click');
    await flushPromises();

    expect(createTargetEnterpriseMock).toHaveBeenCalledWith({ enterpriseName: '丁公司' });
    // 保存生效并保留审计记录（spec.md#REQ-10/AC-15）；状态消息以 aria-live 通告（PD-04）
    expect(wrapper.get('[data-test="create-success"]').text()).toContain('审计');
    expect(wrapper.get('[data-test="create-success"]').attributes('aria-live')).toBe('polite');
    expect(listTargetEnterprisesMock).toHaveBeenCalledTimes(2);

    await wrapper.findAll('[data-test="delete-button"]')[0].trigger('click');
    await flushPromises();

    // 删除为破坏性操作 → PD-07 二次确认后才执行
    expect(wrapper.get('[data-test="delete-confirm"]').text()).toContain('破坏性操作');
    expect(deleteTargetEnterpriseMock).not.toHaveBeenCalled();
    await wrapper.get('[data-test="delete-confirm-button"]').trigger('click');
    await flushPromises();

    // 删除带版本防覆盖（plan.md#3.3 DELETE /enterprises/targets/{id}：版本），并留审计
    expect(deleteTargetEnterpriseMock).toHaveBeenCalledWith('1', 'v1');
    expect(wrapper.get('[data-test="delete-success"]').text()).toContain('审计');
  });

  it('AC-15 删除二次确认（PD-07）：确认前不删除、取消可键盘完成（spec.md#AC-15）', async () => {
    deleteTargetEnterpriseMock.mockResolvedValue(undefined);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.findAll('[data-test="delete-button"]')[0].trigger('click');
    await flushPromises();

    // 二次确认可键盘完成：原生 button[type=button]（PD-04）
    for (const name of ['delete-confirm-button', 'delete-cancel-button']) {
      const button = wrapper.get(`[data-test="${name}"]`);
      expect(button.element.tagName).toBe('BUTTON');
      expect(button.attributes('type')).toBe('button');
    }

    // 取消不删除
    await wrapper.get('[data-test="delete-cancel-button"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-test="delete-confirm"]').exists()).toBe(false);
    expect(deleteTargetEnterpriseMock).not.toHaveBeenCalled();
    expect(wrapper.findAll('[data-test="target-row"]')).toHaveLength(3);
  });

  it('AC-15 清单为空明示（STATE-20）：清单为空显示「暂无覆盖率」（spec.md#AC-15）', async () => {
    listTargetEnterprisesMock.mockResolvedValue([]);
    const wrapper = mountView();
    await flushPromises();

    const empty = wrapper.get('[data-test="targets-empty"]');
    expect(empty.text()).toContain('暂无目标企业');
    // FLOW-09：清单为空 → 看板覆盖率「暂无覆盖率」明示
    expect(empty.text()).toContain('暂无覆盖率');
    expect(wrapper.findAll('[data-test="target-row"]')).toHaveLength(0);
    // 唯一 h1（prototype-plan.md §7.2 PD-04）
    expect(wrapper.findAll('h1')).toHaveLength(1);
  });

  it('AC-15 Excel 导入结果显式展示（tasks.md T312 完成判据）：保存结果与逐行失败明细', async () => {
    importTargetEnterprisesMock.mockResolvedValue(importResult());
    const wrapper = mountView();
    await flushPromises();

    const file = attachFile(wrapper);
    await wrapper.get('[data-test="import-file"]').trigger('change');
    await wrapper.get('[data-test="import-button"]').trigger('click');
    await flushPromises();

    expect(importTargetEnterprisesMock).toHaveBeenCalledWith(file);
    const panel = wrapper.get('[data-test="import-result"]').text();
    // 保存结果显式（总数/成功/失败）
    expect(panel).toContain('总数：3');
    expect(panel).toContain('成功：2');
    expect(panel).toContain('失败：1');
    // 成功明细与逐行失败明细显式（plan.md#3.3：失败明细逐行给出原因，不吞错）
    const successRows = wrapper.findAll('[data-test="import-success-row"]');
    expect(successRows.map((row) => row.text())).toEqual(['丁公司', '戊公司']);
    const failureRows = wrapper.findAll('[data-test="import-failure-row"]');
    expect(failureRows).toHaveLength(1);
    expect(failureRows[0].text()).toContain('第 3 行');
    expect(failureRows[0].text()).toContain('坏数据');
    expect(failureRows[0].text()).toContain('企业名称缺失');
  });

  it('AC-24 软数智云归属无修正入口（负向断言，tasks.md T311 完成判据）：查询/展示之外无修改归属的交互入口', async () => {
    const wrapper = mountView();
    await flushPromises();

    // 归属由 AI 自动判定、不可人工修正（INV-04）明示
    expect(wrapper.get('[data-test="soft-notice"]').text()).toContain('不可人工修正');
    // 归属仅展示三态，无修改控件
    expect(wrapper.findAll('[data-test="soft-attr"]').map((node) => node.text())).toEqual(['是', '否', '未判定']);

    // 负向断言：所有交互元素（按钮/输入/选择/文本域）不得提供任何软数智云归属修改入口
    const interactive = wrapper.findAll('button, input, select, textarea');
    expect(interactive.length).toBeGreaterThan(0);
    for (const element of interactive) {
      const descriptor = [
        element.attributes('data-test') ?? '',
        element.attributes('name') ?? '',
        element.attributes('placeholder') ?? '',
        element.attributes('aria-label') ?? '',
        element.text(),
      ].join('|');
      expect(descriptor).not.toMatch(/softDataIntelCloud|soft-data|归属/i);
      expect(descriptor).not.toMatch(/修改|修正|设置|设定|编辑|标记/);
    }
  });

  it('AC-24 软数智云归属三态展示：未判定不以 0 冒充（spec.md#REQ-20/INV-04）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const attrs = wrapper.findAll('[data-test="soft-attr"]').map((node) => node.text());
    expect(attrs).toEqual(['是', '否', '未判定']);
    expect(wrapper.text()).not.toContain('未判定：否');
  });

  it('INV-04 软数智云归属契约违背显式失败：不静默归类', async () => {
    listTargetEnterprisesMock.mockResolvedValue([target({ id: '9', enterpriseName: '契约违背公司', softDataIntelCloud: 2 as unknown as number })]);
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="targets-error"]').text()).toContain('软数智云归属契约违背');
    expect(wrapper.findAll('[data-test="target-row"]')).toHaveLength(0);
  });

  it('AC-15 删除 409 版本冲突显式分类（禁吞错）：不覆盖并发变更', async () => {
    deleteTargetEnterpriseMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '目标企业版本不匹配', requestId: 'req-409', service: 'data-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.findAll('[data-test="delete-button"]')[0].trigger('click');
    await wrapper.get('[data-test="delete-confirm-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="delete-error"]').text();
    expect(error).toContain('版本冲突');
    expect(error).toContain('目标企业版本不匹配');
    expect(wrapper.find('[data-test="delete-success"]').exists()).toBe(false);
  });

  it('AC-15 Excel 导入失败显式：不伪造成功结果', async () => {
    importTargetEnterprisesMock.mockRejectedValue(
      new ApiError({ code: 'UNSUPPORTED_MEDIA_TYPE', message: '仅支持 xlsx 文件', requestId: 'req-415', service: 'data-service' }, 415, 'CLIENT_ERROR'),
    );
    const wrapper = mountView();
    await flushPromises();

    attachFile(wrapper);
    await wrapper.get('[data-test="import-file"]').trigger('change');
    await wrapper.get('[data-test="import-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="import-error"]').text()).toContain('仅支持 xlsx 文件');
    expect(wrapper.find('[data-test="import-result"]').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('成功：');
  });
});
