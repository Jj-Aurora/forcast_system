<!-- Implements: [REQ-27] [AC-35] 课程匹配分析面板（SCR-12，tasks.md T308 钻取目标；来源 spec.md#REQ-27/AC-35、
     prototype-plan.md §4.1 SCR-12/NAV-06、§5 STATE-19、PD-02 覆盖/缺口视图切换中保真）
     差异裁决③：课程匹配并入「岗位与技能分析」页为第 4 个 Tab（REQ-27/AC-35），功能与 service 调用不变，
     视觉套用 analysis.html Tab 面板的卡片/表格/徽标风格。
     按相同标准技能标签匹配岗位需求与课程技能知识点关联，展示覆盖与缺口；数据不足时明确提示
     「数据不足，无法形成完整匹配结论」（AC-35），空结果「无匹配数据」不伪造；技能知识点与技能标签是不同对象。 -->
<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ApiError, type AnalysisFilter } from '../../types/api';
import {
  getCourseMatching,
  type CourseMatchingItem,
  type CourseMatchingView,
} from '../../services/analysisClient';
import { listCurricula, type CurriculumView } from '../../services/curriculumClient';

function toUserMessage(error: unknown): string {
  return error instanceof ApiError ? error.message : `加载失败：${(error as Error).message}`;
}

// —— 筛选（plan.md#3.1 统一筛选：时间/企业/区域/岗位/技能；课程体系为本页专属筛选 curriculumId）——
const filterForm = reactive({
  curriculumId: '',
  from: '',
  to: '',
  enterpriseNames: '',
  cities: '',
  jobNames: '',
  standardTagIds: '',
});
const applied = ref<{ filter: AnalysisFilter | undefined; curriculumId: string | undefined }>({
  filter: undefined,
  curriculumId: undefined,
});

function listValue(raw: string): string[] | undefined {
  const items = raw
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '');
  return items.length > 0 ? items : undefined;
}

function buildFilter(): AnalysisFilter | undefined {
  const filter: AnalysisFilter = {
    from: filterForm.from || undefined,
    to: filterForm.to || undefined,
    enterpriseNames: listValue(filterForm.enterpriseNames),
    cities: listValue(filterForm.cities),
    jobNames: listValue(filterForm.jobNames),
    standardTagIds: listValue(filterForm.standardTagIds),
  };
  return Object.values(filter).some((value) => value !== undefined) ? filter : undefined;
}

// —— 课程体系列表（独立 loading/error，失败显式不吞错）——
const curriculaLoading = ref(true);
const curriculaError = ref('');
const curriculaList = ref<CurriculumView[]>([]);

// —— 匹配结论区块（独立 loading/error/empty，plan.md#3.1）——
const loading = ref(true);
const error = ref('');
const result = ref<CourseMatchingView | null>(null);

// —— 覆盖/缺口视图切换（PD-02 中保真）——
const viewMode = ref<'covered' | 'gap'>('covered');

async function loadCurricula(): Promise<void> {
  curriculaLoading.value = true;
  curriculaError.value = '';
  try {
    curriculaList.value = await listCurricula();
  } catch (loadError) {
    curriculaError.value = `${toUserMessage(loadError)}；恢复方式：可稍后重试，或直接使用筛选条件查询`;
  } finally {
    curriculaLoading.value = false;
  }
}

async function loadMatching(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    result.value = await getCourseMatching(applied.value.filter, applied.value.curriculumId);
  } catch (loadError) {
    // 失败显式（禁吞错）：加载失败不得伪装为无匹配数据
    result.value = null;
    error.value = `${toUserMessage(loadError)}；恢复方式：请调整筛选条件后重新查询，或稍后重试`;
  } finally {
    loading.value = false;
  }
}

async function onSearch(): Promise<void> {
  applied.value = { filter: buildFilter(), curriculumId: filterForm.curriculumId || undefined };
  await loadMatching();
}

onMounted(() => {
  void Promise.all([loadCurricula(), loadMatching()]);
});

function itemsOf(view: CourseMatchingView): CourseMatchingItem[] {
  return viewMode.value === 'covered' ? view.coveredTags : view.gapTags;
}
</script>

<template>
  <!-- 筛选条件（课程体系 curriculumId + 统一筛选；spec.md#SCN-03 时间/企业/区域/岗位/技能条件） -->
  <section
    class="mt-4 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-md border border-[#243749] bg-[#101c30e6] px-4 py-3 shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
    data-test="filter-section"
  >
    <div class="flex items-center gap-1.5 text-[11px] font-medium text-[#aab7c4]">
      <iconify-icon class="text-[15px] text-[#9cbfd9]" icon="solar:filter-bold-duotone"></iconify-icon>筛选条件
    </div>
    <span class="h-4 w-px bg-[#1d2a37]"></span>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      课程体系
      <select
        v-model="filterForm.curriculumId"
        class="h-7 min-w-[160px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="curriculum-select"
      >
        <option value="">全部课程体系</option>
        <option v-for="curriculum in curriculaList" :key="curriculum.id" :value="curriculum.id">
          {{ curriculum.majorName }}（{{ curriculum.academicYear }} 版本 {{ curriculum.versionNo }}）
        </option>
      </select>
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      时间从
      <input
        v-model="filterForm.from"
        type="text"
        class="h-7 w-[110px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="filter-from"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      时间到
      <input
        v-model="filterForm.to"
        type="text"
        class="h-7 w-[110px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="filter-to"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      企业名称
      <input
        v-model="filterForm.enterpriseNames"
        type="text"
        class="h-7 w-[130px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="filter-enterprises"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      城市
      <input
        v-model="filterForm.cities"
        type="text"
        class="h-7 w-[100px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="filter-cities"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      岗位名称
      <input
        v-model="filterForm.jobNames"
        type="text"
        class="h-7 w-[110px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="filter-jobs"
      />
    </label>
    <label class="flex items-center gap-1.5 text-[11px] text-[#97a2ae]">
      技能标签 ID
      <input
        v-model="filterForm.standardTagIds"
        type="text"
        class="h-7 w-[110px] rounded border border-[#243849] bg-[#0f2234] px-2 text-[11px] text-[#b4c7d8] outline-none"
        data-test="filter-tags"
      />
    </label>
    <button
      type="button"
      class="h-7 rounded bg-[#427fad] px-3 text-[11px] font-medium text-white hover:bg-[#528dbc]"
      data-test="filter-apply"
      @click="onSearch"
    >
      查询
    </button>
    <p v-if="curriculaLoading" class="text-[10px] text-[#9da9b5]" role="status">课程体系加载中</p>
    <p v-if="curriculaError !== ''" class="text-[10px] text-[#d49b8d]" role="alert" data-test="curricula-error">
      {{ curriculaError }}
    </p>
  </section>

  <!-- REQ-27/AC-35 匹配结论：覆盖与缺口按相同标准技能标签展示；数据不足明确提示不伪造结论 -->
  <section
    class="mt-4 overflow-hidden rounded-md border border-[#243749] bg-[#101c30e6] shadow-[0_12px_28px_rgba(2,8,23,0.45)]"
    data-test="matching-section"
  >
    <div class="border-b border-[#243749] px-4 py-3.5">
      <h3 class="text-[13px] font-semibold text-[#bbd1e5]">匹配结论</h3>
      <p class="mt-0.5 text-[10px] text-[#8d9ba8]">
        按相同标准技能标签匹配岗位需求与课程技能知识点关联，展示覆盖与缺口
      </p>
    </div>
    <div class="px-4 py-3.5">
      <p v-if="loading" class="text-[11px] text-[#9da9b5]" role="status">加载中</p>
      <p v-if="error !== ''" class="text-[11px] text-[#d49b8d]" role="alert" data-test="matching-error">{{ error }}</p>
      <template v-if="result !== null">
        <!-- 覆盖/缺口视图切换（PD-02 中保真） -->
        <div class="flex items-center gap-0 border-b border-[#243749]">
          <button
            type="button"
            class="relative h-8 border-b-2 px-3 text-[10px]"
            data-test="view-covered"
            :aria-pressed="viewMode === 'covered'"
            :class="viewMode === 'covered'
              ? 'border-[#243949] font-semibold text-[#a4c4dc]'
              : 'border-transparent text-[#9faab4] hover:text-[#aac8df]'"
            @click="viewMode = 'covered'"
          >
            覆盖视图
          </button>
          <button
            type="button"
            class="relative h-8 border-b-2 px-3 text-[10px]"
            data-test="view-gap"
            :aria-pressed="viewMode === 'gap'"
            :class="viewMode === 'gap'
              ? 'border-[#243949] font-semibold text-[#a4c4dc]'
              : 'border-transparent text-[#9faab4] hover:text-[#aac8df]'"
            @click="viewMode = 'gap'"
          >
            缺口视图
          </button>
        </div>
        <p class="mt-3 flex items-center gap-6 rounded bg-[#1b2a39] px-4 py-2.5 text-[10px] text-[#9aa5b3]" data-test="matching-summary">
          课程已覆盖技能标签：{{ result.coveredTags.length }} 个；课程缺口技能标签：{{ result.gapTags.length }} 个
        </p>
        <p class="mt-2 text-[10px] text-[#9aa5b3]">
          数据充分性：<span
            class="rounded-sm border px-2 py-0.5 text-[9px]"
            :class="result.dataSufficient
              ? 'border-[#244937] bg-[#103525] text-[#a9decb]'
              : 'border-[#493d24] bg-[#362910] text-[#dac29e]'"
            >{{ result.dataSufficient ? '充分' : '不足' }}</span>
        </p>
        <p v-if="!result.dataSufficient" class="mt-2 text-[10px] text-[#dac29e]" role="status" data-test="matching-insufficient">
          数据不足，无法形成完整匹配结论{{ result.dataSufficiencyNote === '' ? '' : `：${result.dataSufficiencyNote}` }}
        </p>

        <p v-if="result.coveredTags.length === 0 && result.gapTags.length === 0" class="mt-3 text-[11px] text-[#9da9b5]" data-test="matching-empty">
          无匹配数据
        </p>
        <template v-else>
          <h4 class="mt-4 text-[11px] font-semibold text-[#bbd1e5]">
            {{ viewMode === 'covered' ? '课程已覆盖技能标签' : '课程缺口技能标签' }}
          </h4>
          <p v-if="itemsOf(result).length === 0" class="mt-2 text-[11px] text-[#9da9b5]" data-test="view-empty">无匹配数据</p>
          <ul v-else class="mt-2 space-y-1.5">
            <li
              v-for="item in itemsOf(result)"
              :key="item.standardTagId"
              class="flex items-center justify-between rounded-sm border border-[#243749] bg-[#0f2234] px-3 py-2 text-[11px] text-[#afbdcb]"
              :data-test="viewMode === 'covered' ? 'covered-row' : 'gap-row'"
            >
              <span class="flex items-center gap-2">
                <span class="h-1.5 w-1.5 rounded-sm bg-[#182e3f]"></span>
                <span class="font-medium text-[#b8ccdd]">{{ item.tagName }}</span>
              </span>
              <span class="num text-[10px] text-[#a2afbb]">（需求数量：{{ item.demandCount }}）</span>
            </li>
          </ul>
        </template>
      </template>
    </div>
  </section>
</template>
