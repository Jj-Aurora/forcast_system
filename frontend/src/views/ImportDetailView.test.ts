// Implements: [REQ-05] [REQ-07] [AC-05] [AC-40] [AC-43] 导入任务详情容器（NAV-03/NAV-05 按任务状态路由）
// 来源：prototype-plan.md §4.1 NAV-03（SCR-04 待处理 → SCR-05 人工确认）、NAV-05（SCR-04 已完成 → SCR-06 结果面板）、
// §5 STATE-08（待处理超时删除提示重新发起导入）、plan.md#3.1（每个异步区块独立 loading/error/empty）、
// prototype-plan.md §7（唯一 h1、错误提示含原因与恢复）。
// 组件测试 mock Client 层（importClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import { createMemoryHistory, createRouter, type Router } from 'vue-router';
import resultSampleJson from '../../../contracts/import-result-view.sample.json';
import taggingSampleJson from '../../../contracts/tagging-task-view.sample.json';
import taskSampleJson from '../../../contracts/import-task-view.sample.json';
import { ApiError } from '../types/api';
import type { ImportResultView, ImportTaskView, TaggingTaskView } from '../types/import';
import { getImportResult, getImportTask, listTaggingTasks } from '../services/importClient';
import { useImportStore } from '../stores/importStore';
import ImportDetailView from './ImportDetailView.vue';

vi.mock('../services/importClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../services/importClient')>();
  return { ...actual, getImportTask: vi.fn(), getImportResult: vi.fn(), listTaggingTasks: vi.fn() };
});

const getImportTaskMock = vi.mocked(getImportTask);
const getImportResultMock = vi.mocked(getImportResult);
const listTaggingTasksMock = vi.mocked(listTaggingTasks);

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function taskFixture(mutate?: (task: ImportTaskView) => void): ImportTaskView {
  const task = clone(taskSampleJson as unknown as ImportTaskView);
  mutate?.(task);
  return task;
}

let pinia: Pinia;
let router: Router;

async function mountView(taskId = '10086'): Promise<VueWrapper> {
  pinia = createPinia();
  setActivePinia(pinia);
  router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/imports/:id', component: { template: '<div />' } },
      { path: '/imports', component: { template: '<div />' } },
      // 完成步跳转入口（原型 step5 查看产业看板/进入岗位分析）：注册目标路由避免无匹配告警
      { path: '/dashboard', component: { template: '<div />' } },
      { path: '/analysis/jobs', component: { template: '<div />' } },
    ],
  });
  await router.push(`/imports/${taskId}`);
  await router.isReady();
  return mount(ImportDetailView, { global: { plugins: [pinia, router] } });
}

describe('导入任务详情按状态路由 [REQ-05] [REQ-07]（NAV-03/NAV-05）', () => {
  beforeEach(() => {
    getImportTaskMock.mockReset();
    getImportResultMock.mockReset();
    listTaggingTasksMock.mockReset();
    window.localStorage.clear();
    setActivePinia(createPinia());
  });

  it('AC-05 [REQ-05] 待处理任务路由到人工确认视图（NAV-03：SCR-04 待处理 → SCR-05）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = await mountView();
    await flushPromises();

    expect(wrapper.find('[data-test="confirm-section"]').exists()).toBe(true);
    expect(wrapper.find('[data-test="result-section"]').exists()).toBe(false);
    // 唯一 h1（prototype-plan.md §7）：详情容器为页面 h1，确认视图为子区块
    expect(wrapper.findAll('h1')).toHaveLength(1);
  });

  it('AC-43 [REQ-07] 已完成任务路由到结果面板（NAV-05：SCR-04 已完成 → SCR-06）', async () => {
    getImportTaskMock.mockResolvedValue(
      taskFixture((task) => {
        task.importStatus = 'COMPLETED';
        task.confirmation = null;
      }),
    );
    getImportResultMock.mockResolvedValue(resultSampleJson as unknown as ImportResultView);
    listTaggingTasksMock.mockResolvedValue(taggingSampleJson as unknown as TaggingTaskView[]);
    const wrapper = await mountView();
    await flushPromises();

    expect(wrapper.find('[data-test="result-section"]').exists()).toBe(true);
    expect(wrapper.find('[data-test="confirm-section"]').exists()).toBe(false);
  });

  it('AC-05 [REQ-05] 直接访问按路由参数补全导入任务上下文，加载失败显式暴露原因与恢复方式', async () => {
    getImportTaskMock.mockRejectedValue(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '数据服务暂不可用', requestId: 'req-503', service: 'data-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    const wrapper = await mountView();
    await flushPromises();

    // 以路由参数 :id 补全任务上下文后加载（与列表进入路径一致）
    expect(getImportTaskMock).toHaveBeenCalledWith('10086');
    const error = wrapper.get('[data-test="detail-error"]').text();
    expect(error).toContain('数据服务暂不可用');
    expect(error).toContain('恢复方式');
    expect(wrapper.find('[data-test="detail-loading"]').exists()).toBe(false);
  });

  it('AC-40 [REQ-05] 待处理超时删除提示重新发起导入（STATE-08）', async () => {
    getImportTaskMock.mockRejectedValue(
      new ApiError({ code: 'NOT_FOUND', message: '导入任务不存在或已被删除', requestId: 'req-404', service: 'data-service' }, 404, 'CLIENT_ERROR'),
    );
    const wrapper = await mountView();
    await flushPromises();

    const notice = wrapper.get('[data-test="detail-timeout-notice"]').text();
    expect(notice).toContain('2 小时');
    expect(notice).toContain('重新发起导入');

    await wrapper.get('[data-test="detail-reimport-button"]').trigger('click');
    await flushPromises();

    // 重新发起导入：清空已删除任务上下文并返回导入任务列表
    expect(useImportStore().currentTaskId).toBeNull();
    expect(router.currentRoute.value.path).toBe('/imports');
  });

  it('原型 5 步向导：步骤条随任务状态高亮，确认向导上一步/下一步联动步骤条（import.html updateStepper）', async () => {
    getImportTaskMock.mockResolvedValue(taskFixture());
    const wrapper = await mountView();
    await flushPromises();

    // 待处理 → 步骤 1 已完成、步骤 2 字段映射进行中
    expect(wrapper.get('[data-test="wizard-step-node-1"]').text()).toContain('已完成');
    expect(wrapper.get('[data-test="wizard-step-node-2"]').text()).toContain('进行中');
    expect(wrapper.get('[data-test="wizard-step-node-3"]').text()).toContain('待开始');

    // 下一步/上一步切换面板时联动步骤条高亮
    await wrapper.get('[data-test="next-step"]').trigger('click');
    expect(wrapper.get('[data-test="wizard-step-node-3"]').text()).toContain('进行中');
    await wrapper.get('[data-test="prev-step"]').trigger('click');
    expect(wrapper.get('[data-test="wizard-step-node-2"]').text()).toContain('进行中');
  });
});
