// Implements: [REQ-26] [AC-32] [AC-33] [AC-34] 课程更新审批页组件测试（tasks.md T317，测试先行）
// 来源：spec.md#REQ-26（教师提交 → 专业负责人审批 → 生效；未采纳、未审批或审批不通过不得生效；
//   驳回后退回教师，可修改后重新提交或放弃，原正式课程保持不变）、
// spec.md#AC-32（课程更新建议只有最终审批完成后才生效，未审批系统阻止生效）、
// spec.md#AC-33（驳回后原正式课程保持不变，教师可修改后重新提交或放弃；审批通过前更新不生效）、
// spec.md#AC-34（审批生效后新增内容显示新增标记，既有课程内容不显示“已更新”）、
// plan.md#2.3（状态机：待审批 PENDING→已生效 EFFECTIVE/已驳回 REJECTED；已驳回→重提/已放弃 ABANDONED；
//   仅待审批可审批、仅已驳回可重提或放弃，终态无操作入口）、
// plan.md#3.7（409 版本冲突显式分类，禁吞错）。
// 组件测试 mock Client 层（courseUpdateClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia, type Pinia } from 'pinia';
import suggestionSampleJson from '../../../../contracts/course-update-suggestion-view.sample.json';
import { ApiError } from '../../types/api';
import type { Role } from '../../services/authClient';
import { useAuthStore } from '../../stores/authStore';
import type {
  CourseUpdateItemView,
  CourseUpdateSuggestionView,
} from '../../services/courseUpdateClient';
import {
  abandonCourseUpdate,
  approveCourseUpdate,
  createCourseUpdate,
  listCourseUpdates,
  resubmitCourseUpdate,
  updateCourseUpdate,
} from '../../services/courseUpdateClient';
import CourseUpdateView from './CourseUpdateView.vue';

// Mock 数据层装配入口（含其他并行域 handler 依赖）：路由链路经 DemoFailureToggle 引用，组件测试不装配 Mock 层
vi.mock('../../mocks', () => ({ demoFailures: {} }));

vi.mock('../../services/courseUpdateClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/courseUpdateClient')>();
  return {
    ...actual,
    listCourseUpdates: vi.fn(),
    createCourseUpdate: vi.fn(),
    updateCourseUpdate: vi.fn(),
    resubmitCourseUpdate: vi.fn(),
    abandonCourseUpdate: vi.fn(),
    approveCourseUpdate: vi.fn(),
  };
});

const listMock = vi.mocked(listCourseUpdates);
const createMock = vi.mocked(createCourseUpdate);
const updateMock = vi.mocked(updateCourseUpdate);
const resubmitMock = vi.mocked(resubmitCourseUpdate);
const abandonMock = vi.mocked(abandonCourseUpdate);
const approveMock = vi.mocked(approveCourseUpdate);

// 类型契约唯一事实来源：contracts/course-update-suggestion-view.sample.json（CourseUpdateSuggestionView）
const suggestionSample = suggestionSampleJson as unknown as CourseUpdateSuggestionView;

/** 既有内容修改变更项（UPDATE：既有课程内容不显示“已更新”，AC-34） */
const updateItem: CourseUpdateItemView = {
  id: '35',
  changeType: 'UPDATE',
  targetType: 'COURSE',
  targetId: '101',
  changePayload: { credits: 4 },
};

function suggestion(overrides: Partial<CourseUpdateSuggestionView> & Pick<CourseUpdateSuggestionView, 'id'>): CourseUpdateSuggestionView {
  return { ...suggestionSample, ...overrides };
}

let pinia: Pinia;

/** SCR-15/16 同页按角色呈现：教师=提交/修改/重提/放弃，专业负责人=通过/驳回 */
function setRoles(...roles: Role[]): void {
  useAuthStore().roles = roles;
}

function mountView(): VueWrapper {
  return mount(CourseUpdateView, { global: { plugins: [pinia] } });
}

/** 审批经 PD-07 二次确认：点「最终审批」→ 确认面板 → 确认（可键盘完成） */
async function approveWithConfirm(wrapper: VueWrapper): Promise<void> {
  await wrapper.get('[data-test="approve-button"]').trigger('click');
  await flushPromises();
  await wrapper.get('[data-test="approve-confirm-yes"]').trigger('click');
  await flushPromises();
}

describe('课程更新审批页 [REQ-26] [AC-32] [AC-33] [AC-34]（tasks.md T317/T318）', () => {
  beforeEach(() => {
    listMock.mockReset();
    createMock.mockReset();
    updateMock.mockReset();
    resubmitMock.mockReset();
    abandonMock.mockReset();
    approveMock.mockReset();
    pinia = createPinia();
    setActivePinia(pinia);
    setRoles('TEACHER');
    listMock.mockResolvedValue([suggestion({ id: '12' })]);
  });

  it('AC-32 未审批不生效：待审批建议显式提示审批通过前更新不生效、原正式课程保持不变（spec.md#AC-32）', async () => {
    const wrapper = mountView();
    await flushPromises();

    const card = wrapper.get('[data-test="suggestion-card"]');
    expect(card.get('[data-test="suggestion-status"]').text()).toContain('待审批');
    // 未审批系统阻止生效：显式提示不生效且正式课程不变
    const note = card.get('[data-test="not-effective-note"]').text();
    expect(note).toContain('不生效');
    expect(note).toContain('正式课程保持不变');
    // 未生效新增内容显示待更新，不得显示新增标记（AC-34 生效前）
    expect(card.get('[data-test="item-marker"]').text()).toContain('待更新');
  });

  it('AC-32 教师提交课程更新建议：创建即提交→待审批，变更项与变更内容不静默提交（spec.md#REQ-26）', async () => {
    createMock.mockResolvedValue(suggestion({ id: '15', suggestionCode: 'CUS-15' }));
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="submit-change-type"]').setValue('INSERT');
    await wrapper.get('[data-test="submit-target-type"]').setValue('COURSE');
    await wrapper.get('[data-test="submit-payload"]').setValue('{"name":"Java 高级开发","credits":3}');
    await wrapper.get('[data-test="submit-button"]').trigger('click');
    await flushPromises();

    expect(createMock).toHaveBeenCalledWith({
      items: [{ changeType: 'INSERT', targetType: 'COURSE', targetId: null, changePayload: { name: 'Java 高级开发', credits: 3 } }],
    });
    // 创建即提交→待审批，列表刷新
    expect(listMock).toHaveBeenCalledTimes(2);
  });

  it('AC-33 提交变更内容非法显式失败：不静默提交、不发请求（plan.md#3.7 禁吞错）', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="submit-payload"]').setValue('{非法 JSON');
    await wrapper.get('[data-test="submit-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="submit-error"]').text()).toContain('变更内容');
    expect(createMock).not.toHaveBeenCalled();
  });

  it('AC-32 专业负责人审批通过→已生效：审批请求含决定/意见/版本令牌，终态无操作入口（spec.md#REQ-26、plan.md#2.3）', async () => {
    setRoles('PROGRAM_DIRECTOR');
    listMock.mockResolvedValue([suggestion({ id: '12', version: 3 })]);
    approveMock.mockResolvedValue(
      suggestion({ id: '12', status: 'EFFECTIVE', version: 4, reviewedBy: 'u-owner-1', reviewedAt: '2026-12-05T10:00:00', reviewComment: '同意更新' }),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="decision-select"]').setValue('通过');
    await wrapper.get('[data-test="approve-comment"]').setValue('同意更新');
    await approveWithConfirm(wrapper);

    expect(approveMock).toHaveBeenCalledWith('12', { decision: '通过', comment: '同意更新', version: 3 });
    const card = wrapper.get('[data-test="suggestion-card"]');
    expect(card.get('[data-test="suggestion-status"]').text()).toContain('已生效');
    // 终态无操作入口（状态机一致）
    expect(card.find('[data-test="approve-form"]').exists()).toBe(false);
    expect(card.find('[data-test="edit-button"]').exists()).toBe(false);
    expect(card.find('[data-test="resubmit-button"]').exists()).toBe(false);
    expect(card.find('[data-test="abandon-button"]').exists()).toBe(false);
  });

  it('AC-33 审批驳回→已驳回留痕：退回教师可修改后重新提交或放弃（spec.md#AC-33）', async () => {
    setRoles('PROGRAM_DIRECTOR');
    listMock.mockResolvedValue([suggestion({ id: '12', version: 3 })]);
    approveMock.mockResolvedValue(
      suggestion({
        id: '12',
        status: 'REJECTED',
        version: 4,
        reviewedBy: 'u-owner-1',
        reviewedAt: '2026-12-05T11:00:00',
        reviewComment: '目标对象定位不明确',
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="decision-select"]').setValue('驳回');
    await wrapper.get('[data-test="approve-comment"]').setValue('目标对象定位不明确');
    await approveWithConfirm(wrapper);

    expect(approveMock).toHaveBeenCalledWith('12', { decision: '驳回', comment: '目标对象定位不明确', version: 3 });
    const card = wrapper.get('[data-test="suggestion-card"]');
    expect(card.get('[data-test="suggestion-status"]').text()).toContain('已驳回');
    // 驳回留痕可追溯（AC-33）
    const trace = card.get('[data-test="review-trace"]').text();
    expect(trace).toContain('目标对象定位不明确');
    expect(trace).toContain('u-owner-1');
    // 驳回稿对教师可编辑、可重提或放弃（SCR-15/16 同页按角色呈现）
    setRoles('TEACHER');
    await flushPromises();
    expect(card.find('[data-test="edit-button"]').exists()).toBe(true);
    expect(card.find('[data-test="resubmit-button"]').exists()).toBe(true);
    expect(card.find('[data-test="abandon-button"]').exists()).toBe(true);
    expect(card.find('[data-test="approve-form"]').exists()).toBe(false);
  });

  it('AC-33 驳回稿可编辑：修改保存携带版本令牌（PUT 变更项+版本，plan.md#2.7 防丢失更新）', async () => {
    listMock.mockResolvedValue([
      suggestion({ id: '12', status: 'REJECTED', version: 3, items: [suggestionSample.items[0], updateItem] }),
    ]);
    updateMock.mockResolvedValue(
      suggestion({ id: '12', status: 'REJECTED', version: 4, items: [suggestionSample.items[0], updateItem] }),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="edit-button"]').trigger('click');
    await wrapper.get('[data-test="edit-items"]').setValue(
      JSON.stringify([
        { changeType: 'INSERT', targetType: 'COURSE', targetId: null, changePayload: { name: 'Java 高级开发' } },
        { changeType: 'UPDATE', targetType: 'COURSE', targetId: '101', changePayload: { credits: 4 } },
      ]),
    );
    await wrapper.get('[data-test="save-edit-button"]').trigger('click');
    await flushPromises();

    expect(updateMock).toHaveBeenCalledWith('12', {
      items: [
        { changeType: 'INSERT', targetType: 'COURSE', targetId: null, changePayload: { name: 'Java 高级开发' } },
        { changeType: 'UPDATE', targetType: 'COURSE', targetId: '101', changePayload: { credits: 4 } },
      ],
      version: 3,
    });
  });

  it('AC-33 驳回稿编辑非法变更项显式失败：不静默保存、不发请求（plan.md#3.7 禁吞错）', async () => {
    listMock.mockResolvedValue([suggestion({ id: '12', status: 'REJECTED', version: 3 })]);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="edit-button"]').trigger('click');
    await wrapper.get('[data-test="edit-items"]').setValue('{"不是":"变更项数组"}');
    await wrapper.get('[data-test="save-edit-button"]').trigger('click');
    await flushPromises();

    expect(wrapper.get('[data-test="edit-error"]').text()).toContain('变更项');
    expect(updateMock).not.toHaveBeenCalled();
  });

  it('AC-33 重新提交与放弃：已驳回→待审批重提、已驳回→已放弃放弃，均携带版本令牌（spec.md#AC-33、plan.md#2.3）', async () => {
    listMock.mockResolvedValue([
      suggestion({ id: '12', status: 'REJECTED', version: 3 }),
      suggestion({ id: '13', suggestionCode: 'CUS-13', status: 'REJECTED', version: 5 }),
    ]);
    resubmitMock.mockResolvedValue(suggestion({ id: '12', status: 'PENDING', version: 4 }));
    abandonMock.mockResolvedValue(suggestion({ id: '13', suggestionCode: 'CUS-13', status: 'ABANDONED', version: 6 }));
    const wrapper = mountView();
    await flushPromises();

    const cards = wrapper.findAll('[data-test="suggestion-card"]');
    await cards[0].get('[data-test="resubmit-button"]').trigger('click');
    await cards[1].get('[data-test="abandon-button"]').trigger('click');
    await flushPromises();

    expect(resubmitMock).toHaveBeenCalledWith('12', 3);
    expect(abandonMock).toHaveBeenCalledWith('13', 5);
    const refreshed = wrapper.findAll('[data-test="suggestion-card"]');
    expect(refreshed[0].get('[data-test="suggestion-status"]').text()).toContain('待审批');
    expect(refreshed[1].get('[data-test="suggestion-status"]').text()).toContain('已放弃');
  });

  it('AC-34 生效后新增内容显示新增标记、既有内容不显示“已更新”（spec.md#AC-34）', async () => {
    setRoles('PROGRAM_DIRECTOR');
    const items = [suggestionSample.items[0], updateItem];
    listMock.mockResolvedValue([suggestion({ id: '12', version: 1, items })]);
    approveMock.mockResolvedValue(
      suggestion({ id: '12', status: 'EFFECTIVE', version: 2, items, reviewedBy: 'u-owner-1', reviewedAt: '2026-12-05T10:00:00' }),
    );
    const wrapper = mountView();
    await flushPromises();

    // 审批生效前：新增内容显示待更新
    const before = wrapper.findAll('[data-test="item-marker"]');
    expect(before).toHaveLength(1);
    expect(before[0].text()).toContain('待更新');

    await wrapper.get('[data-test="decision-select"]').setValue('通过');
    await approveWithConfirm(wrapper);

    // 审批生效后：新增内容显示新增标记
    const after = wrapper.findAll('[data-test="item-marker"]');
    expect(after).toHaveLength(1);
    expect(after[0].text()).toContain('新增');
    // 既有课程内容（UPDATE 变更项）不显示“已更新”
    expect(wrapper.text()).not.toContain('已更新');
  });

  it('AC-32/AC-33 四态操作可用性（教师视角）与后端状态机一致：PENDING/REJECTED 仅教师动作、终态无入口（tasks.md T318 完成判据）', async () => {
    listMock.mockResolvedValue([
      suggestion({ id: '1', suggestionCode: 'CUS-1', status: 'PENDING' }),
      suggestion({ id: '2', suggestionCode: 'CUS-2', status: 'EFFECTIVE' }),
      suggestion({ id: '3', suggestionCode: 'CUS-3', status: 'REJECTED' }),
      suggestion({ id: '4', suggestionCode: 'CUS-4', status: 'ABANDONED' }),
    ]);
    const wrapper = mountView();
    await flushPromises();

    const cards = wrapper.findAll('[data-test="suggestion-card"]');
    expect(cards.map((card) => card.get('[data-test="suggestion-status"]').text())).toEqual([
      expect.stringContaining('待审批'),
      expect.stringContaining('已生效'),
      expect.stringContaining('已驳回'),
      expect.stringContaining('已放弃'),
    ]);

    // 教师可见提交表单（FLOW-12），无审批入口（审批仅专业负责人）
    expect(wrapper.find('[data-test="submit-form"]').exists()).toBe(true);
    // 待审批：教师可修改未生效稿
    expect(cards[0].find('[data-test="edit-button"]').exists()).toBe(true);
    expect(cards[0].find('[data-test="resubmit-button"]').exists()).toBe(false);
    expect(cards[0].find('[data-test="abandon-button"]').exists()).toBe(false);

    // 已生效：终态无操作入口（AC-32 审批完成后才生效，生效后不可再动）
    expect(cards[1].find('[data-test="edit-button"]').exists()).toBe(false);
    expect(cards[1].find('[data-test="resubmit-button"]').exists()).toBe(false);
    expect(cards[1].find('[data-test="abandon-button"]').exists()).toBe(false);

    // 已驳回：教师可修改/重提/放弃（AC-33）
    expect(cards[2].find('[data-test="edit-button"]').exists()).toBe(true);
    expect(cards[2].find('[data-test="resubmit-button"]').exists()).toBe(true);
    expect(cards[2].find('[data-test="abandon-button"]').exists()).toBe(true);

    // 已放弃：终态无操作入口
    expect(cards[3].find('[data-test="edit-button"]').exists()).toBe(false);
    expect(cards[3].find('[data-test="resubmit-button"]').exists()).toBe(false);
    expect(cards[3].find('[data-test="abandon-button"]').exists()).toBe(false);
  });

  it('AC-32/AC-33 四态操作可用性（专业负责人视角）：仅待审批可审批、无教师提交/重提/放弃入口（spec.md#AC-32、STATE-03）', async () => {
    setRoles('PROGRAM_DIRECTOR');
    listMock.mockResolvedValue([
      suggestion({ id: '1', suggestionCode: 'CUS-1', status: 'PENDING' }),
      suggestion({ id: '2', suggestionCode: 'CUS-2', status: 'EFFECTIVE' }),
      suggestion({ id: '3', suggestionCode: 'CUS-3', status: 'REJECTED' }),
      suggestion({ id: '4', suggestionCode: 'CUS-4', status: 'ABANDONED' }),
    ]);
    const wrapper = mountView();
    await flushPromises();

    // 专业负责人无教师提交表单与教师动作
    expect(wrapper.find('[data-test="submit-form"]').exists()).toBe(false);
    const cards = wrapper.findAll('[data-test="suggestion-card"]');
    // 仅待审批可审批（AC-32 审批闸门）
    expect(cards[0].find('[data-test="approve-form"]').exists()).toBe(true);
    expect(cards[1].find('[data-test="approve-form"]').exists()).toBe(false);
    expect(cards[2].find('[data-test="approve-form"]').exists()).toBe(false);
    expect(cards[3].find('[data-test="approve-form"]').exists()).toBe(false);
    for (const card of cards) {
      expect(card.find('[data-test="edit-button"]').exists()).toBe(false);
      expect(card.find('[data-test="resubmit-button"]').exists()).toBe(false);
      expect(card.find('[data-test="abandon-button"]').exists()).toBe(false);
    }
  });

  it('AC-32 PD-07 二次确认：审批为生效/破坏性操作，确认前不发起审批、Escape 可取消（spec.md#AC-32、PD-07）', async () => {
    setRoles('PROGRAM_DIRECTOR');
    listMock.mockResolvedValue([suggestion({ id: '12', version: 3 })]);
    approveMock.mockResolvedValue(suggestion({ id: '12', status: 'EFFECTIVE', version: 4 }));
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="decision-select"]').setValue('通过');
    await wrapper.get('[data-test="approve-button"]').trigger('click');
    await flushPromises();

    // 确认面板出现且未发起审批
    expect(wrapper.get('[data-test="approve-confirm"]').attributes('role')).toBe('alertdialog');
    expect(approveMock).not.toHaveBeenCalled();

    // Escape 取消（键盘可完成），仍不发起审批
    await wrapper.get('[data-test="approve-confirm"]').trigger('keydown.escape');
    await flushPromises();
    expect(wrapper.find('[data-test="approve-confirm"]').exists()).toBe(false);
    expect(approveMock).not.toHaveBeenCalled();

    // 重新发起并确认后才执行审批
    await wrapper.get('[data-test="approve-button"]').trigger('click');
    await flushPromises();
    await wrapper.get('[data-test="approve-confirm-yes"]').trigger('click');
    await flushPromises();
    expect(approveMock).toHaveBeenCalledWith('12', { decision: '通过', comment: null, version: 3 });
  });

  it('AC-33 驳回二次确认文案：显式说明原正式课程保持不变与恢复方式（spec.md#AC-33、PD-04）', async () => {
    setRoles('PROGRAM_DIRECTOR');
    listMock.mockResolvedValue([suggestion({ id: '12', version: 3 })]);
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="decision-select"]').setValue('驳回');
    await wrapper.get('[data-test="approve-button"]').trigger('click');
    await flushPromises();

    const text = wrapper.get('[data-test="approve-confirm-text"]').text();
    expect(text).toContain('原正式课程保持不变');
    expect(text).toContain('重新提交或放弃');
    expect(approveMock).not.toHaveBeenCalled();
  });

  it('AC-33 修改 409 版本冲突显式分类：失败不覆盖并发变更、驳回稿保持可编辑（plan.md#2.7、plan.md#3.7）', async () => {
    listMock.mockResolvedValue([suggestion({ id: '12', status: 'REJECTED', version: 3 })]);
    updateMock.mockRejectedValue(
      new ApiError({ code: 'CONFLICT', message: '建议版本不匹配', requestId: 'req-409', service: 'course-service' }, 409, 'CONFLICT'),
    );
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="edit-button"]').trigger('click');
    await wrapper.get('[data-test="save-edit-button"]').trigger('click');
    await flushPromises();

    const error = wrapper.get('[data-test="edit-error"]').text();
    expect(error).toContain('版本冲突');
    expect(error).toContain('建议版本不匹配');
    expect(wrapper.get('[data-test="suggestion-status"]').text()).toContain('已驳回');
    expect(wrapper.find('[data-test="resubmit-button"]').exists()).toBe(true);
  });
});
