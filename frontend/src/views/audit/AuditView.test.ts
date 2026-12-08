// Implements: [REQ-29] [REQ-30] [AC-37] [AC-38] [AC-39] 审计页组件测试（tasks.md T319，测试先行）
// 来源：spec.md#REQ-29（查询登录及关键操作记录；审计范围为本校及长三角区域数据；审计员只读；
//   日志不可用必须显式提示，不得展示伪造空审计结果）、
// spec.md#REQ-30（xlsx 报表必须包含查询字段、筛选条件和导出时间；导出失败明确提示，
//   不生成不完整却标记成功的文件）、
// spec.md#AC-37（审计员查询授权范围日志能检索对应登录或操作记录）、
// spec.md#AC-38（审计员只读：系统拒绝修改，但仍允许查看授权数据；服务端 403 为最终权限边界，
//   前端隐藏入口不是权限依据）、
// spec.md#AC-39（导出 xlsx 与查询范围一致，并包含查询字段、筛选条件和导出时间；失败时不得报告成功）、
// plan.md#3.1（审计页：登录/操作日志查询和 xlsx 导出）、plan.md#3.7（503/403 显式分类，禁吞错）。
// 组件测试 mock Client 层（auditClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import auditSampleJson from '../../../../contracts/internal-audit-logs.sample.json';
import { ApiError, type Page } from '../../types/api';
import type { AuditLogView } from '../../services/auditClient';
import { exportAuditReport, queryAuditLogs } from '../../services/auditClient';
import AuditView from './AuditView.vue';

vi.mock('../../services/auditClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/auditClient')>();
  return {
    ...actual,
    queryAuditLogs: vi.fn(),
    exportAuditReport: vi.fn(),
  };
});

// DemoFailureToggle 依赖 Mock 数据层装配（../mocks 含其他域 handler），组件测试以替身断言失败态开关放置
vi.mock('../../components/DemoFailureToggle.vue', async () => {
  const { defineComponent, h } = await import('vue');
  return {
    default: defineComponent({
      props: { feature: { type: String, required: true }, label: { type: String, default: '' } },
      setup(props: { feature: string; label: string }) {
        return () =>
          h('p', { 'data-test': 'demo-failure-toggle', 'data-feature': props.feature, 'data-label': props.label });
      },
    }),
  };
});

const queryMock = vi.mocked(queryAuditLogs);
const exportMock = vi.mocked(exportAuditReport);

// 类型契约唯一事实来源：contracts/internal-audit-logs.sample.json（与用户服务消费同形，ID String 序列化）
type AuditLogRow = Omit<AuditLogView, 'id' | 'user_id' | 'target_id'> & {
  id: number;
  user_id: number;
  target_id: number;
};

function toView(row: AuditLogRow): AuditLogView {
  return { ...row, id: String(row.id), user_id: String(row.user_id), target_id: String(row.target_id) };
}

const sampleLogs: AuditLogView[] = (auditSampleJson as unknown as AuditLogRow[]).map(toView);

function logPage(items: AuditLogView[]): Page<AuditLogView> {
  return { items, page: 1, size: 20, total: items.length };
}

function mountView(): VueWrapper {
  return mount(AuditView);
}

describe('审计页 [REQ-29] [REQ-30] [AC-37] [AC-38] [AC-39]（tasks.md T319/T320）', () => {
  beforeEach(() => {
    queryMock.mockReset();
    exportMock.mockReset();
    queryMock.mockResolvedValue(logPage(sampleLogs));
    exportMock.mockResolvedValue(new Blob(['xlsx'], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }));
  });

  it('AC-37 登录审计/操作日志条件查询：操作者/动作/对象/时间条件提交并展示审计记录（spec.md#REQ-29）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="filter-operator"]').setValue('数据分析员张三');
    await wrapper.get('[data-test="filter-action"]').setValue('标签合并');
    await wrapper.get('[data-test="filter-target-type"]').setValue('SKILL_TAG');
    await wrapper.get('[data-test="filter-from"]').setValue('2026-12-01');
    await wrapper.get('[data-test="filter-to"]').setValue('2026-12-03');
    await wrapper.get('[data-test="query-button"]').trigger('click');
    await flushPromises();

    expect(queryMock).toHaveBeenCalledWith({
      operator: '数据分析员张三',
      action: '标签合并',
      targetType: 'SKILL_TAG',
      from: '2026-12-01',
      to: '2026-12-03',
      page: 1,
      size: 20,
    });
    const rows = wrapper.findAll('[data-test="log-row"]');
    expect(rows).toHaveLength(2);
    expect(rows[0].text()).toContain('标签合并');
    expect(rows[0].text()).toContain('SKILL_TAG');
    expect(rows[1].text()).toContain('目标企业维护');
  });

  it('AC-37 无匹配审计记录明确显示：空结果与失败态分离，不伪造审计结果（spec.md#REQ-29）', async () => {
    queryMock.mockResolvedValue(logPage([]));
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="logs-empty"]').text()).toContain('暂无审计记录');
    expect(wrapper.find('[data-test="logs-error"]').exists()).toBe(false);
    expect(wrapper.findAll('[data-test="log-row"]')).toHaveLength(0);
  });

  it('REQ-29 日志不可用 503 显式提示：不展示伪造空审计结果（spec.md#REQ-29 异常场景）', async () => {
    queryMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '审计分片不可用', requestId: 'req-503', service: 'user-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = mountView();
    await flushPromises();

    const error = wrapper.get('[data-test="logs-error"]').text();
    expect(error).toContain('服务暂不可用');
    expect(error).toContain('审计分片不可用');
    // 失败态与空结果分离：不得以伪造空审计结果掩盖失败
    expect(wrapper.find('[data-test="logs-empty"]').exists()).toBe(false);
    expect(wrapper.findAll('[data-test="log-row"]')).toHaveLength(0);
  });

  it('AC-39 xlsx 导出一致性提示：导出与查询条件一致，报表包含查询字段、筛选条件和导出时间（spec.md#REQ-30）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="filter-operator"]').setValue('数据分析员张三');
    await wrapper.get('[data-test="filter-action"]').setValue('标签合并');
    await wrapper.get('[data-test="query-button"]').trigger('click');
    await flushPromises();
    await wrapper.get('[data-test="export-button"]').trigger('click');
    await flushPromises();

    // 导出与查询范围一致（同筛选条件）
    expect(exportMock).toHaveBeenCalledWith({ operator: '数据分析员张三', action: '标签合并' });
    // 一致性提示：查询字段、筛选条件和导出时间在 UI 提示中反映
    const hint = wrapper.get('[data-test="export-hint"]').text();
    expect(hint).toContain('查询字段');
    expect(hint).toContain('筛选条件');
    expect(hint).toContain('导出时间');
    expect(wrapper.get('[data-test="export-result"]').text()).toContain('导出成功');
  });

  it('AC-39 导出失败不得报告成功：不生成不完整却标记成功的文件（spec.md#REQ-30）', async () => {
    exportMock.mockRejectedValue(
      new ApiError({ code: 'INTERNAL_ERROR', message: '审计报表生成失败', requestId: 'req-500', service: 'user-service' }, 500, 'SERVER_ERROR'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="export-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="export-error"]').text();
    expect(error).toContain('导出失败');
    expect(error).toContain('审计报表生成失败');
    expect(wrapper.find('[data-test="export-result"]').exists()).toBe(false);
  });

  it('AC-38 审计员只读：仅查询/导出入口，无写操作入口（spec.md#AC-38）', async () => {
    const wrapper = mountView();
    await flushPromises();

    // 无写操作入口：页面按钮仅查询/重置/导出/翻页（只读操作）
    const buttonTests = wrapper.findAll('button').map((button) => button.attributes('data-test'));
    expect([...buttonTests].sort()).toEqual(['export-button', 'next-button', 'prev-button', 'query-button', 'reset-button']);
    expect(wrapper.get('[data-test="readonly-note"]').text()).toContain('只读');
  });

  it('AC-38 服务端 403 双保险：查询与导出越权被拒均显式提示无权限（隐藏入口不作为权限依据）', async () => {
    queryMock.mockRejectedValue(
      new ApiError({ code: 'FORBIDDEN', message: '审计范围外数据', requestId: 'req-403', service: 'user-service' }, 403, 'FORBIDDEN'),
    );
    exportMock.mockRejectedValue(
      new ApiError({ code: 'FORBIDDEN', message: '越权导出', requestId: 'req-403', service: 'user-service' }, 403, 'FORBIDDEN'),
    );
    const wrapper = mountView();
    await flushPromises();

    const queryError = wrapper.get('[data-test="logs-error"]').text();
    expect(queryError).toContain('无权限');
    expect(queryError).toContain('403');
    expect(queryError).toContain('审计范围外数据');

    await wrapper.get('[data-test="export-button"]').trigger('click');
    await flushPromises();

    const exportError = wrapper.get('[data-test="export-error"]').text();
    expect(exportError).toContain('无权限');
    expect(exportError).toContain('403');
    expect(exportError).toContain('越权导出');
  });

  it('AC-37 审计结果表含表头与操作人/动作/时间/对象列（PD-04 表格有表头）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const headers = wrapper
      .findAll('[data-test="logs-table"] thead th')
      .map((cell) => cell.text());
    expect(headers).toEqual(['操作人', '用户 ID', '动作', '对象类型', '对象 ID', '详情', '时间']);
    const rows = wrapper.findAll('[data-test="log-row"]');
    expect(rows[0].get('[data-test="log-username"]').text()).toContain('数据分析员张三');
    expect(rows[0].get('[data-test="log-action"]').text()).toContain('标签合并');
    expect(rows[0].get('[data-test="log-created-at"]').text()).toContain('2026-12-03');
  });

  it('STATE-23 失败态演示开关放置：查询区 audit-logs、导出区 audit-export（REQ-29、AC-39）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const toggles = wrapper.findAll('[data-test="demo-failure-toggle"]');
    expect(toggles.map((item) => item.attributes('data-feature'))).toEqual(['audit-logs', 'audit-export']);
    expect(toggles.map((item) => item.attributes('data-label'))).toEqual(['模拟日志不可用', '模拟导出失败']);
  });
});
