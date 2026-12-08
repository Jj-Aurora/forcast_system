// Implements: [REQ-09] [AC-11] 报告与成果页组件测试（差异裁决⑥ 整页新增，测试先行）
// 来源：spec.md#REQ-09（固定分析报告模板导出 Word/PDF）、AC-11（导出失败不得报告成功，须显式提供成功/失败状态）、
// 差异裁决⑥（整页复刻墨刀原型 reports.html <main> 内容区：年度报告卡、年度报告库、
// 外部评审访问码、年度建设成果台账、归档演示、在线阅读弹窗）、plan.md#3.7（下载一致性、失败显式）。
// 组件测试 mock Client 层（analysisClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
// 归档中心/访问码无 Mock 端点：按原型静态演示数据 + useToast 反馈呈现，不伪造网络请求。
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { mount, type VueWrapper, RouterLinkStub } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import ReportsView from './ReportsView.vue';
import DemoFailureToggle from '../../components/DemoFailureToggle.vue';
import { useToast } from '../../composables/useToast';
import { demoFailures } from '../../mocks';
import { ApiError } from '../../types/api';
import type { ReportFormat } from '../../services/analysisClient';

const { exportReportMock } = vi.hoisted(() => ({
  exportReportMock: vi.fn<(format: ReportFormat, filter?: unknown) => Promise<Blob>>(),
}));

vi.mock('../../services/analysisClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/analysisClient')>();
  return { ...actual, exportReport: exportReportMock };
});

vi.mock('../../mocks', async () => {
  const { reactive } = await import('vue');
  return { demoFailures: reactive({ 'report-export': false }) };
});

const writeTextMock = vi.fn<(text: string) => Promise<void>>();

function mountView(): VueWrapper {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/reports', component: { template: '<div />' } },
      { path: '/analysis/jobs', component: { template: '<div />' } },
      { path: '/adjustments', component: { template: '<div />' } },
    ],
  });
  return mount(ReportsView, {
    global: {
      plugins: [createPinia(), router],
      stubs: { 'router-link': RouterLinkStub },
    },
  });
}

describe('报告与成果页（差异裁决⑥ 整页新增，REQ-09）', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    exportReportMock.mockReset();
    demoFailures['report-export'] = false;
    // 模拟既有 report-export Mock 的失败开关路径（analysisMock 同口径：开关开启 → 500 EXPORT_FAILED）
    exportReportMock.mockImplementation(async () => {
      if (demoFailures['report-export']) {
        throw new ApiError({ code: 'EXPORT_FAILED', message: '分析报告导出失败：演示模拟失败', requestId: 'req-demo' }, 500, 'SERVER_ERROR');
      }
      return new Blob(['report']);
    });
    writeTextMock.mockReset();
    writeTextMock.mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: writeTextMock }, configurable: true });
    useToast().message.value = '';
    useToast().visible.value = false;
  });

  it('页面主结构复刻原型 reports.html：年度报告卡、指标卡、关键结论、成效、评审与发布、成果台账、页脚（差异裁决⑥）', async () => {
    const wrapper = mountView();
    await Promise.resolve();
    const text = wrapper.text();
    expect(text).toContain('报告与成果');
    expect(text).toContain('2026 年度长三角软件产业人才需求与专业建设分析报告');
    expect(text).toContain('发布编号 RPT-2026-001');
    expect(text).toContain('年度关键结论');
    expect(text).toContain('调整建议执行率');
    expect(text).toContain('近三年专业建设成效');
    expect(text).toContain('评审与发布');
    expect(text).toContain('年度建设成果台账');
    expect(text).toContain('产业数据库与人才需求预测系统 · 报告与成果');
    expect(wrapper.find('[data-test="download-error"]').exists()).toBe(false);
  });

  it('AC-11 下载报告走 REQ-09 report-export Mock：下载 PDF 调用 exportReport 并成功反馈（spec.md#REQ-09）', async () => {
    const wrapper = mountView();
    await wrapper.get('[data-test="download-report-button"]').trigger('click');
    await Promise.resolve();
    await Promise.resolve();
    expect(exportReportMock).toHaveBeenCalledWith('pdf');
    expect(useToast().message.value).toBe('「2026 年度汇总报告」下载任务已创建');

    const libraryButtons = wrapper.findAll('[data-test="download-library-button"]');
    await libraryButtons[0]!.trigger('click');
    await Promise.resolve();
    await Promise.resolve();
    expect(exportReportMock).toHaveBeenCalledWith('pdf');
    expect(useToast().message.value).toBe('「年度汇总报告」下载任务已创建');
  });

  it('AC-11 失败开关路径错误提示：模拟失败开关开启后下载显式报错、不报成功（导出失败不得报告成功，STATE-23）', async () => {
    const wrapper = mountView();
    const toggle = wrapper.findComponent(DemoFailureToggle);
    expect(toggle.props('feature')).toBe('report-export');
    await wrapper.get('[data-test="demo-failure-toggle"] input').setValue(true);
    expect(demoFailures['report-export']).toBe(true);

    await wrapper.get('[data-test="download-report-button"]').trigger('click');
    await Promise.resolve();
    await Promise.resolve();
    expect(exportReportMock).toHaveBeenCalledWith('pdf');
    const errorText = wrapper.get('[data-test="download-error"]').text();
    expect(errorText).toContain('分析报告导出失败');
    expect(errorText).toContain('恢复方式');
    // 导出失败不得报告成功
    expect(useToast().message.value).not.toContain('下载任务已创建');
  });

  it('原型「复制访问码」：navigator.clipboard 复制 NJU-26-RV 并 toast 原型文案（原型 showToast）', async () => {
    const wrapper = mountView();
    await wrapper.get('[data-test="copy-access-code"]').trigger('click');
    await Promise.resolve();
    await Promise.resolve();
    expect(writeTextMock).toHaveBeenCalledWith('NJU-26-RV');
    expect(useToast().message.value).toBe('评审访问码已复制');
  });

  it('原型演示性操作（导出汇总报告/导出成果台账/归档中心）：useToast 原型文案反馈，不伪造导出（原型 showToast）', async () => {
    const wrapper = mountView();
    await wrapper.get('[data-test="export-summary-button"]').trigger('click');
    expect(useToast().message.value).toBe('年度汇总报告导出任务已创建');
    await wrapper.get('[data-test="export-ledger-button"]').trigger('click');
    expect(useToast().message.value).toBe('成果台账已导出 Excel');
    await wrapper.get('[data-test="archive-center-button"]').trigger('click');
    expect(useToast().message.value).toBe('报告归档中心已打开');
    // 演示性导出不走 report-export Mock、不伪造网络请求
    expect(exportReportMock).not.toHaveBeenCalled();
  });

  it('归档/访问码区块渲染：报告库已归档条目、归档中心入口、外部评审访问码芯片（差异裁决⑥ 静态演示数据）', async () => {
    const wrapper = mountView();
    const library = wrapper.get('[data-test="report-library"]');
    expect(library.text()).toContain('2026 年课程体系与知识技能点白皮书');
    expect(library.text()).toContain('已归档');
    expect(wrapper.get('[data-test="archive-center-button"]').text()).toBe('进入报告归档中心');
    const accessCode = wrapper.get('[data-test="access-code-section"]');
    expect(accessCode.text()).toContain('NJU-26-RV');
    expect(accessCode.text()).toContain('有效期至 2026-12-31');
    expect(wrapper.findAll('[data-test="copy-access-code"]').length).toBeGreaterThan(0);
  });

  it('原型 openReportModal/closeReportModal 在线阅读弹窗：打开呈现报告目录，关闭收起（原型 reportModal）', async () => {
    const wrapper = mountView();
    expect(wrapper.find('[data-test="reader-modal"]').exists()).toBe(false);
    await wrapper.get('[data-test="open-reader-button"]').trigger('click');
    expect(wrapper.get('[data-test="reader-modal"]').text()).toContain('报告目录');
    await wrapper.get('[data-test="close-reader-button"]').trigger('click');
    expect(wrapper.find('[data-test="reader-modal"]').exists()).toBe(false);
  });
});
