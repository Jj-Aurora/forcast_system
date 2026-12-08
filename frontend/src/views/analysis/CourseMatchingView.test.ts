// Implements: [REQ-27] [AC-35] 课程匹配分析视图组件测试（SCR-12，tasks.md T308 钻取目标，测试先行）
// 来源：spec.md#REQ-27（按相同标准技能标签匹配岗位需求与课程技能知识点关联→展示覆盖与缺口→为建议提供依据）、
// spec.md#AC-35（某岗位标准技能标签未被任何课程技能知识点关联时识别缺口并作为调整建议依据）、
// spec.md#REQ-27 异常场景（数据不足时明确提示无法形成完整匹配结论）、prototype-plan.md §5 STATE-19（空结果不伪造）、
// plan.md#3.1（统一筛选、独立 loading/error/empty）、PD-02（覆盖/缺口视图切换中保真）。
// 组件测试 mock Client 层（analysisClient/curriculumClient），不发真实请求（tasks.md §1.4 测试与被测文件同名）。
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import courseMatchingSampleJson from '../../../../contracts/course-matching-view.sample.json';
import { ApiError } from '../../types/api';
import type { CourseMatchingView } from '../../services/analysisClient';
import type { CurriculumView } from '../../services/curriculumClient';
import { getCourseMatching } from '../../services/analysisClient';
import { listCurricula } from '../../services/curriculumClient';
import CourseMatchingViewComponent from './CourseMatchingView.vue';

vi.mock('../../services/analysisClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/analysisClient')>();
  return { ...actual, getCourseMatching: vi.fn() };
});

vi.mock('../../services/curriculumClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../services/curriculumClient')>();
  return { ...actual, listCurricula: vi.fn() };
});

// 薄包装渲染 AnalysisView 并强制激活课程匹配 Tab（组件内读 route.name 推导初始 Tab）：以 vue-router 替身固定路由名
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('vue-router')>()),
  useRoute: () => ({ name: 'courseMatching' }),
  useRouter: () => ({ push: vi.fn() }),
}));

const getCourseMatchingMock = vi.mocked(getCourseMatching);
const listCurriculaMock = vi.mocked(listCurricula);

const courseSample = courseMatchingSampleJson as unknown as CourseMatchingView;

function clone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}

function courseFixture(mutate?: (view: CourseMatchingView) => void): CourseMatchingView {
  const view = clone(courseSample);
  mutate?.(view);
  return view;
}

const curriculaFixture: CurriculumView[] = [
  {
    id: 'cur-001',
    majorName: '计算机科学与技术',
    academicYear: '2026',
    versionNo: 'V1',
    remark: '',
    createdAt: '2026-09-01 09:00:00',
    updatedAt: '2026-09-01 09:00:00',
  },
  {
    id: 'cur-002',
    majorName: '数据科学与大数据技术',
    academicYear: '2026',
    versionNo: 'V2',
    remark: '',
    createdAt: '2026-09-02 09:00:00',
    updatedAt: '2026-09-02 09:00:00',
  },
];

function mountView(): VueWrapper {
  return mount(CourseMatchingViewComponent);
}

describe('课程匹配分析 [REQ-27] [AC-35]（SCR-12 / NAV-06 钻取目标）', () => {
  beforeEach(() => {
    getCourseMatchingMock.mockReset();
    listCurriculaMock.mockReset();
    getCourseMatchingMock.mockResolvedValue(courseFixture());
    listCurriculaMock.mockResolvedValue(clone(curriculaFixture));
  });

  it('REQ-27/AC-35 覆盖与缺口呈现：按相同标准技能标签展示覆盖/缺口与数据充分性，加载态独立（spec.md#REQ-27）', async () => {
    const wrapper = mountView();
    // 差异裁决③：薄包装渲染岗位与技能分析页（原型 analysis.html 页面标题）并强制激活第 4 个 Tab「课程匹配分析」
    expect(wrapper.get('h1').text()).toBe('岗位需求与技能热度分析');
    const courseTab = wrapper.get('[data-test="tab-course"]');
    expect(courseTab.text()).toBe('课程匹配分析');
    expect(courseTab.attributes('aria-selected')).toBe('true');
    // 加载态（plan.md#3.1 独立 loading，状态消息 role="status"）
    expect(wrapper.get('[data-test="matching-section"]').text()).toContain('加载中');
    await flushPromises();

    const section = wrapper.get('[data-test="matching-section"]').text();
    expect(section).toContain('课程已覆盖技能标签：1 个');
    expect(section).toContain('课程缺口技能标签：1 个');
    expect(section).toContain('数据充分性：充分');
    // 缺口按相同标准技能标签识别，作为调整建议依据（AC-35）
    expect(wrapper.findAll('[data-test="covered-row"]')).toHaveLength(1);
    expect(section).toContain('MySQL');
    expect(section).not.toContain('数据不足，无法形成完整匹配结论');
  });

  it('覆盖/缺口视图切换 [REQ-27]（PD-02 中保真）：切换后展示缺口标签，不展示覆盖标签', async () => {
    const wrapper = mountView();
    await flushPromises();

    await wrapper.get('[data-test="view-gap"]').trigger('click');
    const gapRows = wrapper.findAll('[data-test="gap-row"]');
    expect(gapRows).toHaveLength(1);
    expect(gapRows[0].text()).toContain('Kubernetes');
    expect(wrapper.findAll('[data-test="covered-row"]')).toHaveLength(0);
    expect(wrapper.get('[data-test="view-gap"]').attributes('aria-pressed')).toBe('true');

    await wrapper.get('[data-test="view-covered"]').trigger('click');
    expect(wrapper.findAll('[data-test="covered-row"]')).toHaveLength(1);
    expect(wrapper.findAll('[data-test="gap-row"]')).toHaveLength(0);
  });

  it('课程体系选择筛选 curriculumId [REQ-27]：课程体系列表可选，按 curriculumId 与统一筛选查询', async () => {
    const wrapper = mountView();
    await flushPromises();

    const options = wrapper.get('[data-test="curriculum-select"]').findAll('option');
    expect(options).toHaveLength(3);
    expect(options[1].text()).toContain('计算机科学与技术');

    await wrapper.get('[data-test="curriculum-select"]').setValue('cur-001');
    await wrapper.get('[data-test="filter-cities"]').setValue('上海');
    await wrapper.get('[data-test="filter-jobs"]').setValue('Java开发');
    await wrapper.get('[data-test="filter-apply"]').trigger('click');
    await flushPromises();

    expect(getCourseMatchingMock).toHaveBeenLastCalledWith({ cities: ['上海'], jobNames: ['Java开发'] }, 'cur-001');
  });

  it('AC-35/REQ-27 数据不足：明确提示「数据不足，无法形成完整匹配结论」，不伪造完整匹配结论', async () => {
    getCourseMatchingMock.mockResolvedValue(
      courseFixture((view) => {
        view.dataSufficient = false;
        view.dataSufficiencyNote = '有效岗位样本不足';
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    const section = wrapper.get('[data-test="matching-section"]').text();
    expect(section).toContain('数据不足，无法形成完整匹配结论');
    expect(section).toContain('有效岗位样本不足');
    expect(section).toContain('数据充分性：不足');
  });

  it('AC-35/STATE-19 空结果「无匹配数据」：无匹配时不伪造覆盖/缺口行（spec.md#REQ-27 异常场景）', async () => {
    getCourseMatchingMock.mockResolvedValue(
      courseFixture((view) => {
        view.coveredTags = [];
        view.gapTags = [];
      }),
    );
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.get('[data-test="matching-empty"]').text()).toBe('无匹配数据');
    expect(wrapper.findAll('[data-test="covered-row"]')).toHaveLength(0);
    expect(wrapper.findAll('[data-test="gap-row"]')).toHaveLength(0);
  });

  it('错误显式 [REQ-27] [PD-04]：加载失败显示原因与恢复方式，不伪装为空结果', async () => {
    getCourseMatchingMock.mockRejectedValue(
      new ApiError(
        { code: 'SERVICE_UNAVAILABLE', message: '匹配分析服务暂不可用', requestId: 'req-503', service: 'data-service' },
        503,
        'SERVICE_UNAVAILABLE',
      ),
    );
    const wrapper = mountView();
    await flushPromises();

    const error = wrapper.get('[data-test="matching-error"]');
    expect(error.attributes('role')).toBe('alert');
    expect(error.text()).toContain('匹配分析服务暂不可用');
    expect(error.text()).toContain('恢复方式');
    expect(wrapper.find('[data-test="matching-empty"]').exists()).toBe(false);
  });
});
