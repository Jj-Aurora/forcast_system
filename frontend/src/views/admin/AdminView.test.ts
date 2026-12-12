// Implements: [REQ-03] [REQ-31] [AC-38] [AC-51] 系统管理页组件测试（tasks.md T319，测试先行）
// 来源：spec.md#REQ-03（用户角色、参数、任务调度、备份恢复；操作、备份或恢复失败必须显式提示并保留诊断信息）、
// spec.md#REQ-31 / 术语表“模型用量”（套餐标识、计费周期、周期积分总额度/已用/剩余、是否自动续费、
//   是否启用 MiMo Claw；不落库不缓存，仅供系统管理员查看；获取失败时显式提示，不展示空值或伪造数值）、
// spec.md#AC-38（审计员只读：无写操作入口；服务端 403 为最终权限边界，前端隐藏入口不是权限依据）、
// spec.md#AC-51（模型用量实时展示且展示值与接口返回一致；非系统管理员访问被拒绝；接口失败显式提示）、
// plan.md#2.6（系统备份：任一服务失败整体失败，恢复结果逐服务显式）、
// plan.md#3.1（系统管理：用户角色、参数、调度、备份恢复、模型用量展示）、plan.md#3.7（409/403 显式分类，禁吞错）。
// 组件测试 mock Client 层（adminClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import modelUsageSampleJson from '../../../../contracts/model-usage.sample.json';
import { ApiError } from '../../types/api';
import type { Role } from '../../services/authClient';
import type {
  BackupServiceResult,
  BackupSummary,
  BackupTask,
  ModelAccessView,
  ModelUsage,
  SystemConfigView,
  UserView,
} from '../../services/adminClient';
import {
  createModel,
  createUser,
  getBackupSummary,
  getModelUsage,
  getSystemConfig,
  listModels,
  listUsers,
  restoreBackup,
  runBackup,
  updateModel,
  updateModelStatus,
  updateUser,
  updateSystemConfig,
} from '../../services/adminClient';
import { useAuthStore } from '../../stores/authStore';
import { useRoute } from 'vue-router';
import AdminView from './AdminView.vue';

vi.mock('../../services/adminClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/adminClient')>();
  return {
    ...actual,
    listUsers: vi.fn(),
    createUser: vi.fn(),
    updateUser: vi.fn(),
    getSystemConfig: vi.fn(),
    updateSystemConfig: vi.fn(),
    getBackupSummary: vi.fn(),
    runBackup: vi.fn(),
    restoreBackup: vi.fn(),
    getModelUsage: vi.fn(),
    listModels: vi.fn(),
    createModel: vi.fn(),
    updateModel: vi.fn(),
    updateModelStatus: vi.fn(),
  };
});

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-router')>()),
  useRoute: vi.fn(),
}));

const listUsersMock = vi.mocked(listUsers);
const createUserMock = vi.mocked(createUser);
const updateUserMock = vi.mocked(updateUser);
const getSystemConfigMock = vi.mocked(getSystemConfig);
const updateSystemConfigMock = vi.mocked(updateSystemConfig);
const getBackupSummaryMock = vi.mocked(getBackupSummary);
const runBackupMock = vi.mocked(runBackup);
const restoreBackupMock = vi.mocked(restoreBackup);
const getModelUsageMock = vi.mocked(getModelUsage);
const listModelsMock = vi.mocked(listModels);
const createModelMock = vi.mocked(createModel);
const updateModelMock = vi.mocked(updateModel);
const updateModelStatusMock = vi.mocked(updateModelStatus);
const useRouteMock = vi.mocked(useRoute);

// 类型契约唯一事实来源：contracts/model-usage.sample.json（ModelUsage）
const modelUsageSample = modelUsageSampleJson as unknown as ModelUsage;

const users: UserView[] = [
  { id: '7', username: '数据分析员张三', roles: ['DATA_ANALYST'], version: 1 },
  { id: '8', username: '系统管理员李四', roles: ['SYSTEM_ADMIN'], version: 2 },
];

const systemConfig: SystemConfigView = { key: 'school-city', configured: true, value: '南京', version: 2 };

const backupResults: BackupServiceResult[] = [
  { service: 'user-service', status: 'SUCCEEDED', message: null },
  { service: 'data-service', status: 'NOT_RUN', message: null },
  { service: 'course-service', status: 'FAILED', message: '磁盘空间不足' },
];

const backupSummary: BackupSummary = { results: backupResults };

function backupTask(type: BackupTask['type'], overallStatus: string): BackupTask {
  return { type, backupId: '77', overallStatus, results: backupResults };
}

function mountView(roles: Role[], options: { attachToBody?: boolean } = {}): VueWrapper {
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().roles = [...roles];
  return mount(AdminView, {
    // RouterLink 仅在标签体系 Tab 用于跳转独立治理页，组件测试以桩替身避免依赖真实路由实例
    global: { plugins: [pinia], stubs: { RouterLink: true } },
    ...(options.attachToBody === true ? { attachTo: document.body } : {}),
  });
}

describe('系统管理页 [REQ-03] [REQ-31] [AC-38] [AC-51]（tasks.md T319/T320）', () => {
  beforeEach(() => {
    window.localStorage.clear();
    useRouteMock.mockReturnValue({ path: '/admin' } as ReturnType<typeof useRoute>);
    listUsersMock.mockReset();
    createUserMock.mockReset();
    updateUserMock.mockReset();
    getSystemConfigMock.mockReset();
    updateSystemConfigMock.mockReset();
    getBackupSummaryMock.mockReset();
    runBackupMock.mockReset();
    restoreBackupMock.mockReset();
    getModelUsageMock.mockReset();
    listModelsMock.mockReset();
    createModelMock.mockReset();
    updateModelMock.mockReset();
    updateModelStatusMock.mockReset();
    listUsersMock.mockResolvedValue({ items: users, page: 1, size: 20, total: 2 });
    getBackupSummaryMock.mockResolvedValue(backupSummary);
    listModelsMock.mockResolvedValue([]);
  });

  it('REQ-03 用户/角色维护：用户列表展示与新建用户（固定五类角色分配）（spec.md#REQ-03）', async () => {
    createUserMock.mockResolvedValue({ id: '9', username: '专业负责人王五', roles: ['PROGRAM_DIRECTOR'], version: 1 });
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    const rows = wrapper.findAll('[data-test="user-row"]');
    expect(rows).toHaveLength(2);
    expect(rows[0].text()).toContain('数据分析员张三');
    expect(rows[0].text()).toContain('数据分析员');
    expect(rows[1].text()).toContain('系统管理员');

    // 新增账号：页头按钮打开模态弹窗创建（姓名/工号必填 + 角色单选）
    await wrapper.get('[data-test="open-create-user-button"]').trigger('click');
    await wrapper.get('[data-test="form-name"]').setValue('王五');
    await wrapper.get('[data-test="form-employee-id"]').setValue('专业负责人王五');
    await wrapper.get('[data-test="form-role"]').setValue('PROGRAM_DIRECTOR');
    await wrapper.get('[data-test="confirm-create-user"]').trigger('click');
    await flushPromises();

    expect(createUserMock).toHaveBeenCalledWith({ username: '专业负责人王五', roles: ['PROGRAM_DIRECTOR'] });
    // 新建后刷新用户列表
    expect(listUsersMock).toHaveBeenCalledTimes(2);
  });

  it('REQ-03 修改用户角色携带版本令牌：409 版本冲突显式不覆盖（plan.md#2.7、plan.md#3.7）', async () => {
    updateUserMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '用户版本不匹配', requestId: 'req-409', service: 'user-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    const rows = wrapper.findAll('[data-test="user-row"]');
    const roleChecks = rows[0].findAll('[data-test="user-role-check"]');
    await roleChecks.find((check) => (check.element as HTMLInputElement).value === 'TEACHER')?.setValue(true);
    await rows[0].get('[data-test="save-user-button"]').trigger('click');
    await flushPromises();

    expect(updateUserMock).toHaveBeenCalledWith('7', { username: '数据分析员张三', roles: ['DATA_ANALYST', 'TEACHER'], version: 1 });
    const error = wrapper.get('[data-test="user-error"]').text();
    expect(error).toContain('版本冲突');
    expect(error).toContain('用户版本不匹配');
  });

  it('REQ-03 系统参数维护：查询/更新参数（参数值、版本防并发）与失败显式（spec.md#REQ-03）', async () => {
    getSystemConfigMock.mockResolvedValue(systemConfig);
    updateSystemConfigMock
      .mockResolvedValueOnce({ key: 'school-city', configured: true, value: '苏州', version: 3 })
      .mockRejectedValueOnce(new ApiError({ code: 'UNPROCESSABLE', message: '参数值非法', requestId: 'req-422', service: 'user-service' }, 422, 'CLIENT_ERROR'));
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    await wrapper.get('[data-test="config-key"]').setValue('school-city');
    await wrapper.get('[data-test="config-query-button"]').trigger('click');
    await flushPromises();

    expect(getSystemConfigMock).toHaveBeenCalledWith('school-city');
    const view = wrapper.get('[data-test="config-view"]').text();
    expect(view).toContain('南京');
    expect(view).toContain('2');

    await wrapper.get('[data-test="config-value"]').setValue('苏州');
    await wrapper.get('[data-test="config-save-button"]').trigger('click');
    await flushPromises();

    expect(updateSystemConfigMock).toHaveBeenCalledWith('school-city', { value: '苏州', version: 2 });
    expect(wrapper.get('[data-test="config-view"]').text()).toContain('苏州');

    // 失败显式：校验失败保留诊断，不吞错
    await wrapper.get('[data-test="config-save-button"]').trigger('click');
    await flushPromises();
    expect(wrapper.get('[data-test="config-error"]').text()).toContain('参数值非法');
  });

  it('REQ-03 备份恢复结果逐服务显式展示：汇总/备份/恢复逐服务回执含失败诊断（tasks.md T320 完成判据、plan.md#2.6）', async () => {
    runBackupMock.mockResolvedValue(backupTask('BACKUP', 'FAILED'));
    restoreBackupMock.mockResolvedValue(backupTask('RESTORE', 'SUCCEEDED'));
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    // 备份汇总逐服务显式（未执行 NOT_RUN、失败保留诊断）
    const summaryRows = wrapper.findAll('[data-test="backup-service-row"]');
    expect(summaryRows).toHaveLength(3);
    expect(summaryRows[1].text()).toContain('NOT_RUN');
    expect(summaryRows[2].text()).toContain('course-service');
    expect(summaryRows[2].text()).toContain('FAILED');
    expect(summaryRows[2].text()).toContain('磁盘空间不足');

    // 手工触发备份：PD-07 二次确认后执行；结果逐服务显式展示，任一服务失败整体失败
    await wrapper.get('[data-test="run-backup-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-backup-button"]').trigger('click');
    await flushPromises();

    expect(runBackupMock).toHaveBeenCalledTimes(1);
    expect(wrapper.get('[data-test="task-overall-status"]').text()).toContain('FAILED');
    const backupRows = wrapper.findAll('[data-test="task-result-row"]');
    expect(backupRows).toHaveLength(3);
    expect(backupRows[2].text()).toContain('磁盘空间不足');

    // 按备份号恢复：PD-07 二次确认后执行；结果逐服务显式
    await wrapper.get('[data-test="restore-backup-id"]').setValue('77');
    await wrapper.get('[data-test="restore-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-restore-button"]').trigger('click');
    await flushPromises();

    expect(restoreBackupMock).toHaveBeenCalledWith('77');
    expect(wrapper.get('[data-test="task-overall-status"]').text()).toContain('SUCCEEDED');
    expect(wrapper.findAll('[data-test="task-result-row"]')).toHaveLength(3);
  });

  it('REQ-03 备份/恢复失败显式反馈：不吞错、保留诊断信息（spec.md#REQ-03 异常场景）', async () => {
    runBackupMock.mockRejectedValue(
      new ApiError({ code: 'INTERNAL_ERROR', message: '备份协调失败：course-service 超时', requestId: 'req-500', service: 'user-service' }, 500, 'SERVER_ERROR'),
    );
    restoreBackupMock.mockRejectedValue(
      new ApiError({ code: 'NOT_FOUND', message: '备份号不存在', requestId: 'req-404', service: 'user-service' }, 404, 'CLIENT_ERROR'),
    );
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    await wrapper.get('[data-test="run-backup-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-backup-button"]').trigger('click');
    await flushPromises();

    let error = wrapper.get('[data-test="task-error"]').text();
    expect(error).toContain('备份协调失败：course-service 超时');
    // 失败不得伪装成功
    expect(wrapper.find('[data-test="task-overall-status"]').exists()).toBe(false);

    await wrapper.get('[data-test="restore-backup-id"]').setValue('77');
    await wrapper.get('[data-test="restore-button"]').trigger('click');
    await wrapper.get('[data-test="confirm-restore-button"]').trigger('click');
    await flushPromises();

    error = wrapper.get('[data-test="task-error"]').text();
    expect(error).toContain('备份号不存在');
  });

  it('AC-51 模型用量展示：套餐标识、计费周期起止、周期积分总额度/已用/剩余、自动续费、MiMo Claw 与接口返回一致（spec.md#AC-51）', async () => {
    getModelUsageMock.mockResolvedValue(modelUsageSample);
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    await wrapper.get('[data-test="model-usage-refresh-button"]').trigger('click');
    await flushPromises();

    const fields = wrapper.get('[data-test="model-usage-fields"]').text();
    expect(fields).toContain('套餐标识');
    expect(fields).toContain('pro');
    expect(fields).toContain('计费周期起');
    expect(fields).toContain('2026-09-21 23:59:59');
    expect(fields).toContain('计费周期止');
    expect(fields).toContain('2027-09-21 23:59:59');
    expect(fields).toContain('周期积分总额度');
    expect(fields).toContain('10000000');
    expect(fields).toContain('已用积分');
    expect(fields).toContain('1500000');
    expect(fields).toContain('剩余积分');
    expect(fields).toContain('8500000');
    expect(fields).toContain('是否自动续费');
    expect(fields).toContain('否');
    expect(fields).toContain('是否启用 MiMo Claw');
    expect(fields).toContain('是');

    // 实时透传不落库不缓存：每次查看独立请求
    await wrapper.get('[data-test="model-usage-refresh-button"]').trigger('click');
    await flushPromises();
    expect(getModelUsageMock).toHaveBeenCalledTimes(2);
  });

  it('AC-51 模型用量加载/失败显式：获取失败提示错误，不展示空值或伪造数值（spec.md#AC-51）', async () => {
    let rejectUsage: (reason: unknown) => void = () => {};
    getModelUsageMock.mockReturnValue(new Promise<ModelUsage>((_resolve, reject) => (rejectUsage = reject)));
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    await wrapper.get('[data-test="model-usage-refresh-button"]').trigger('click');
    await flushPromises();
    // 加载态显式
    expect(wrapper.get('[data-test="model-usage-loading"]').text()).toContain('加载中');

    rejectUsage(
      new ApiError({ code: 'SERVICE_UNAVAILABLE', message: '大模型套餐余量接口不可用', requestId: 'req-503', service: 'ai-service' }, 503, 'SERVICE_UNAVAILABLE'),
    );
    await flushPromises();

    const error = wrapper.get('[data-test="model-usage-error"]').text();
    expect(error).toContain('服务暂不可用');
    expect(error).toContain('大模型套餐余量接口不可用');
    // 失败不展示空值或伪造数值
    expect(wrapper.find('[data-test="model-usage-fields"]').exists()).toBe(false);
    expect(wrapper.find('[data-test="model-usage-chart"]').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('10000000');
    expect(wrapper.text()).not.toContain('pro');
  });

  it('AC-51 用量环形图：已用/剩余积分两段与接口返回一致，未查询不渲染（spec.md#AC-51 不伪造数值；用户裁决 2026-12-12 环形图）', async () => {
    getModelUsageMock.mockResolvedValue(modelUsageSample);
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    // 未查询不渲染环形图（不伪造数值）
    expect(wrapper.find('[data-test="model-usage-chart"]').exists()).toBe(false);

    await wrapper.get('[data-test="model-usage-refresh-button"]').trigger('click');
    await flushPromises();

    const chart = wrapper.get('[data-test="model-usage-chart"]');
    // 两段口径与 contracts/model-usage.sample.json 一致：已用 150 万 / 剩余 850 万
    expect(chart.text()).toContain('已用');
    expect(chart.text()).toContain('剩余');
    expect(chart.text()).toContain('150.0 万积分');
    expect(chart.text()).toContain('850.0 万积分');
    // 已用占比 = 1500000 / (1500000 + 8500000) = 15.0%
    expect(chart.text()).toContain('15.0%');
    // 已用弧长与占比一致（r=46 → 周长 2πr，15% 弧长 ≈ 43.35）
    const dash = wrapper.get('[data-test="usage-donut-used-arc"]').attributes('stroke-dasharray') ?? '';
    expect(Number.parseFloat(dash.split(' ')[0] ?? 'NaN')).toBeCloseTo(0.15 * 2 * Math.PI * 46, 1);
  });

  it('AC-51 模型用量入口仅 SYSTEM_ADMIN：非系统管理员不展示入口且不发起查询（spec.md#AC-51）', async () => {
    const wrapper = mountView(['AUDITOR']);
    await flushPromises();

    expect(wrapper.find('[data-test="model-usage-refresh-button"]').exists()).toBe(false);
    expect(wrapper.find('[data-test="model-usage-fields"]').exists()).toBe(false);
    expect(wrapper.get('[data-test="model-usage-denied"]').text()).toContain('系统管理员');
    expect(getModelUsageMock).not.toHaveBeenCalled();
  });

  it('AC-38 审计员只读：无写操作入口 + 服务端 403 双保险提示（tasks.md T319 完成判据）', async () => {
    // ① 无写操作入口：审计员不展示任何系统管理写操作（前端隐藏仅改善体验）
    const auditorWrapper = mountView(['AUDITOR']);
    await flushPromises();

    expect(auditorWrapper.findAll('button')).toHaveLength(0);
    expect(auditorWrapper.find('[data-test="create-user-form"]').exists()).toBe(false);
    expect(auditorWrapper.find('[data-test="save-user-button"]').exists()).toBe(false);
    expect(auditorWrapper.find('[data-test="config-save-button"]').exists()).toBe(false);
    expect(auditorWrapper.find('[data-test="run-backup-button"]').exists()).toBe(false);
    expect(auditorWrapper.find('[data-test="restore-button"]').exists()).toBe(false);
    expect(auditorWrapper.get('[data-test="admin-readonly-note"]').text()).toContain('只读');
    expect(listUsersMock).not.toHaveBeenCalled();

    // ② 服务端 403 双保险：入口被绕过时服务端拒绝仍显式暴露（隐藏按钮不作为权限依据）
    updateUserMock.mockRejectedValue(
      new ApiError({ code: 'FORBIDDEN', message: '审计员只读，禁止写操作', requestId: 'req-403', service: 'user-service' }, 403, 'FORBIDDEN'),
    );
    const adminWrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    const rows = adminWrapper.findAll('[data-test="user-row"]');
    await rows[0].get('[data-test="save-user-button"]').trigger('click');
    await flushPromises();

    const error = adminWrapper.get('[data-test="user-error"]').text();
    expect(error).toContain('无权限');
    expect(error).toContain('403');
    expect(error).toContain('审计员只读，禁止写操作');
  });

  it('PD-07 备份/恢复生效操作二次确认：说明后果、可键盘完成、可取消不落变更（AC-04）', async () => {
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    await wrapper.get('[data-test="run-backup-button"]').trigger('click');
    expect(wrapper.get('[data-test="backup-confirm-text"]').text()).toContain('确认执行备份');
    expect(runBackupMock).not.toHaveBeenCalled();
    // 二次确认可键盘完成：确认/取消均为原生按钮
    expect(wrapper.get('[data-test="confirm-backup-button"]').element.tagName).toBe('BUTTON');
    expect(wrapper.get('[data-test="cancel-action-button"]').element.tagName).toBe('BUTTON');

    await wrapper.get('[data-test="cancel-action-button"]').trigger('click');
    expect(runBackupMock).not.toHaveBeenCalled();
    expect(wrapper.find('[data-test="backup-confirm-text"]').exists()).toBe(false);

    // 恢复：备份号必填显式校验后再二次确认
    await wrapper.get('[data-test="restore-button"]').trigger('click');
    expect(wrapper.get('[data-test="task-error"]').text()).toContain('备份号必填');
    await wrapper.get('[data-test="restore-backup-id"]').setValue('77');
    await wrapper.get('[data-test="restore-button"]').trigger('click');
    expect(wrapper.get('[data-test="restore-confirm-text"]').text()).toContain('77');
    await wrapper.get('[data-test="cancel-action-button"]').trigger('click');
    expect(restoreBackupMock).not.toHaveBeenCalled();
  });

  it('AC-51 模型用量区块自动滚动/聚焦：路由含 model-usage 时定位到模型用量区（spec.md#AC-51、SCR-18）', async () => {
    const scrollSpy = vi.fn();
    Element.prototype.scrollIntoView = scrollSpy;
    useRouteMock.mockReturnValue({ path: '/admin/model-usage' } as ReturnType<typeof useRoute>);
    const wrapper = mountView(['SYSTEM_ADMIN'], { attachToBody: true });
    await flushPromises();

    expect(scrollSpy).toHaveBeenCalled();
    expect(document.activeElement).toBe(wrapper.get('[data-test="model-usage-section"]').element);
    wrapper.unmount();
  });

  it('AC-51 非 model-usage 路由不抢占焦点：仅模型用量入口定位到模型用量区（SCR-17）', async () => {
    const wrapper = mountView(['SYSTEM_ADMIN'], { attachToBody: true });
    await flushPromises();

    expect(document.activeElement).not.toBe(wrapper.get('[data-test="model-usage-section"]').element);
    wrapper.unmount();
  });

  it('超级管理员不受角色功能划分限制：可访问系统管理写操作与模型用量（spec.md#用户与角色）', async () => {
    getModelUsageMock.mockResolvedValue(modelUsageSample);
    const wrapper = mountView(['SUPER_ADMIN']);
    await flushPromises();

    // 不再被前端隐藏为只读：写操作入口与 Tab 栏均可见，且发起了列表加载
    expect(wrapper.find('[data-test="admin-readonly-note"]').exists()).toBe(false);
    expect(wrapper.find('[data-test="users-section"]').exists()).toBe(true);
    expect(wrapper.find('[data-test="admin-tab-bar"]').exists()).toBe(true);
    expect(listUsersMock).toHaveBeenCalled();
    // 模型用量入口可见且可查询（AC-51 对超级管理员同样放行）
    expect(wrapper.find('[data-test="model-usage-refresh-button"]').exists()).toBe(true);
    await wrapper.get('[data-test="model-usage-refresh-button"]').trigger('click');
    await flushPromises();
    expect(getModelUsageMock).toHaveBeenCalled();
  });

  it('原型 4 Tab 切换：点击 Tab 切换可见面板，非激活面板的功能锚点仍在 DOM 中（admin.html switchAdminTab）', async () => {
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();
    // v-show 通过内联 style display:none 切换可见性；直接断言 style 属性比 isVisible() 更确定
    const hiddenStyle = (el: ReturnType<VueWrapper['get']>): string => el.attributes('style') || '';

    // 默认激活「账号与角色」
    expect(hiddenStyle(wrapper.get('[data-test="panel-accounts"]'))).not.toContain('display: none');
    expect(hiddenStyle(wrapper.get('[data-test="panel-sources"]'))).toContain('display: none');
    // 非激活面板内的功能锚点仍在 DOM（v-show 仅切换可见性），可被测试/深链访问
    expect(wrapper.find('[data-test="configs-section"]').exists()).toBe(true);
    expect(wrapper.find('[data-test="backup-section"]').exists()).toBe(true);

    // 切换到「数据源配置」
    await wrapper.get('[data-test="admin-tab-sources"]').trigger('click');
    await flushPromises();
    expect(hiddenStyle(wrapper.get('[data-test="panel-sources"]'))).not.toContain('display: none');
    expect(hiddenStyle(wrapper.get('[data-test="panel-accounts"]'))).toContain('display: none');

    // 切换到「AI 大模型配置」：模型用量区块可见
    await wrapper.get('[data-test="admin-tab-models"]').trigger('click');
    await flushPromises();
    expect(hiddenStyle(wrapper.get('[data-test="panel-models"]'))).not.toContain('display: none');
    expect(hiddenStyle(wrapper.get('[data-test="model-usage-section"]'))).not.toContain('display: none');
  });

  // ===== REQ-32 模型接入登记 [AC-53]（tasks.md T514，用户裁决 2026-12-12：元数据 CRUD+密钥托管环境变量、砍掉出租策略） =====

  const modelRows: ModelAccessView[] = [
    {
      id: '1',
      model_name: 'mimo-v2.6-pro',
      provider: '小米 MiMo',
      access_mode: 'API',
      base_url: 'https://token-plan-cn.xiaomimimo.com/v1/chat/completions',
      status: 1,
      remark: '当前实际接入模型',
      version: 1,
    },
    {
      id: '2',
      model_name: 'qwen-plus',
      provider: '阿里云百炼',
      access_mode: 'API',
      base_url: null,
      status: 0,
      remark: null,
      version: 3,
    },
  ];

  it('AC-53 模型接入台账展示：模型名称、服务商、本月调用（套餐周期已用积分）、状态；无出租策略按钮（spec.md#AC-53）', async () => {
    listModelsMock.mockResolvedValue(modelRows);
    getModelUsageMock.mockResolvedValue(modelUsageSample);
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    const rows = wrapper.findAll('[data-test="model-row"]');
    expect(rows).toHaveLength(2);
    expect(rows[0].text()).toContain('mimo-v2.6-pro');
    expect(rows[0].text()).toContain('小米 MiMo');
    expect(rows[1].text()).toContain('qwen-plus');
    expect(rows[1].text()).toContain('阿里云百炼');
    const statusCells = wrapper.findAll('[data-test="model-status"]');
    expect(statusCells[0].text()).toBe('启用');
    expect(statusCells[1].text()).toBe('停用');

    // 「本月调用」=套餐周期已用积分（AC-53，取自模型用量接口），未查询前显式占位不伪造数值
    const usageCells = wrapper.findAll('[data-test="model-monthly-usage"]');
    expect(usageCells[0].text()).toBe('—');
    await wrapper.get('[data-test="model-usage-refresh-button"]').trigger('click');
    await flushPromises();
    expect(wrapper.findAll('[data-test="model-monthly-usage"]')[0].text()).toContain('150.0 万积分');

    // 新增模型入口存在；出租策略按钮砍掉（用户裁决 2026-12-12）
    expect(wrapper.find('[data-test="open-create-model-button"]').exists()).toBe(true);
    expect(wrapper.text()).not.toContain('出租策略');
  });

  it('AC-53 新增模型弹窗：API Key 仅提示环境变量托管且不随请求提交（spec.md#AC-53 不入库不回传）', async () => {
    listModelsMock.mockResolvedValue(modelRows);
    createModelMock.mockResolvedValue(modelRows[0]);
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    await wrapper.get('[data-test="open-create-model-button"]').trigger('click');
    const modal = wrapper.get('[data-test="model-modal"]');
    // 弹窗字段：模型名称/服务商/接入方式/API Base URL/API Key/初始状态/备注
    expect(modal.find('[data-test="model-form-name"]').exists()).toBe(true);
    expect(modal.find('[data-test="model-form-provider"]').exists()).toBe(true);
    expect(modal.find('[data-test="model-form-access-mode"]').exists()).toBe(true);
    expect(modal.find('[data-test="model-form-base-url"]').exists()).toBe(true);
    expect(modal.find('[data-test="model-form-status"]').exists()).toBe(true);
    expect(modal.find('[data-test="model-form-remark"]').exists()).toBe(true);
    // 密钥框：仅提示由 AI 服务环境变量持有，不可输入、不随请求提交
    const apiKeyInput = modal.find('[data-test="model-form-api-key"]');
    expect(apiKeyInput.exists()).toBe(true);
    expect((apiKeyInput.element as HTMLInputElement).disabled).toBe(true);
    expect(modal.text()).toContain('环境变量');

    await wrapper.get('[data-test="model-form-name"]').setValue('qwen-plus');
    await wrapper.get('[data-test="model-form-provider"]').setValue('阿里云百炼');
    await wrapper.get('[data-test="confirm-model-button"]').trigger('click');
    await flushPromises();

    expect(createModelMock).toHaveBeenCalledTimes(1);
    const input = createModelMock.mock.calls[0][0];
    expect(input.modelName).toBe('qwen-plus');
    expect(input.provider).toBe('阿里云百炼');
    expect(input).not.toHaveProperty('apiKey');
    expect(input).not.toHaveProperty('api_key');
    expect(wrapper.find('[data-test="model-modal"]').exists()).toBe(false);
  });

  it('AC-53 编辑登记携带版本防并发覆盖（spec.md#AC-53、plan.md#3.3 修改携带版本）', async () => {
    listModelsMock.mockResolvedValue(modelRows);
    updateModelMock.mockResolvedValue({ ...modelRows[0], version: 2 });
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    const rows = wrapper.findAll('[data-test="model-row"]');
    await rows[0].get('[data-test="edit-model-button"]').trigger('click');
    expect((wrapper.get('[data-test="model-form-name"]').element as HTMLInputElement).value).toBe('mimo-v2.6-pro');
    expect((wrapper.get('[data-test="model-form-provider"]').element as HTMLInputElement).value).toBe('小米 MiMo');

    await wrapper.get('[data-test="confirm-model-button"]').trigger('click');
    await flushPromises();

    expect(updateModelMock).toHaveBeenCalledWith('1', expect.objectContaining({ modelName: 'mimo-v2.6-pro', version: 1 }));
    expect(wrapper.find('[data-test="model-modal"]').exists()).toBe(false);
  });

  it('AC-53 启停用软状态切换：停用请求携带 status 与版本（spec.md#AC-53 停用为软状态）', async () => {
    listModelsMock.mockResolvedValue(modelRows);
    updateModelStatusMock.mockResolvedValue({ ...modelRows[0], status: 0, version: 2 });
    const wrapper = mountView(['SYSTEM_ADMIN']);
    await flushPromises();

    const rows = wrapper.findAll('[data-test="model-row"]');
    await rows[0].get('[data-test="toggle-model-button"]').trigger('click');
    await flushPromises();

    expect(updateModelStatusMock).toHaveBeenCalledWith('1', 0, 1);
  });
});
