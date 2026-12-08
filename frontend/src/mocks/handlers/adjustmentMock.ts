// DD-07 专业调整建议演示数据（prototype-plan.md §6.1）：本轮 12 条建议（10~14 内，AC-30）、
// 覆盖三类建议范围（专业方向/课程内容/知识技能点）与三级优先级（高/中/低），全虚构，内存态刷新即重置（PD-05）。
// Mock 边界（§6.2「建议生成」）：预置建议 + 模拟 AI 延迟（MOCK_AI_DELAY_MS），不调用真实 LLM 与依据计算；
// 生成条数校验 10~14，不足/超范围显式暴露不掩盖（STATE-27 / AC-30）。
// 状态机（plan.md#2.3）：待更新 PENDING_UPDATE → 采纳直接生效 EFFECTIVE（「新增」标记）/
//   不采纳 NOT_ADOPTED（「待更新」后关闭）（STATE-28 / AC-34）；终态不可再评审，version 乐观并发 409 防丢失更新。
// 依据可追溯（INV-11）：依据快照 snapshot + 来源导入批次；依据不足 basisSufficient=false 显式标注，
//   不得以已具备完整依据的状态展示（REQ-25 异常场景）。
import type {
  MajorSuggestionPriority,
  MajorSuggestionSnapshot,
  MajorSuggestionView,
  SuggestionRange,
  SuggestionRangeCode,
} from '../../services/adjustmentClient';
import { SUGGESTION_RANGES } from '../../services/adjustmentClient';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { DEMO_ACCOUNTS, MOCK_AI_DELAY_MS, currentRoles, errorResult, jsonResult, requireRoles } from '../mockApi';

/** 建议预置条目（DD-07 虚构演示数据；字段形态对齐 contracts/major-suggestion-view.sample.json） */
interface SuggestionPreset {
  recommendedType: SuggestionRangeCode;
  priority: MajorSuggestionPriority;
  title: string;
  description: string;
  basisSummary: string;
  basisSource: string;
  responsibleUnit: string;
  targetGrade: string;
  affectedDesc: string;
  aiConfidence: string;
  basisSufficient: boolean;
  basisInsufficientReason: string | null;
}

const SUGGESTION_PRESETS: readonly SuggestionPreset[] = [
  {
    recommendedType: 'MAJOR_DIRECTION',
    priority: 'HIGH',
    title: '增设大模型应用专业方向',
    description: '软数智云企业大模型应用岗位需求快速增长，建议增设大模型应用专业方向，组建课程组并纳入下一轮人才培养方案。',
    basisSummary: '软数智云企业岗位需求同比增长 32%',
    basisSource: '对应岗位数量 12；现有课程体系对目标岗位的技能覆盖率 40.00%',
    responsibleUnit: '软件工程系',
    targetGrade: '2027',
    affectedDesc: '影响 2027 级 2 个教学班共 80 名学生',
    aiConfidence: '87.50',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'COURSE_CONTENT',
    priority: 'MEDIUM',
    title: '更新 Java 程序设计课程大纲',
    description: '课程大纲仍以 Spring MVC 为主，调整为 Spring Boot 与微服务基础，并补充实战项目。',
    basisSummary: '课程内容陈旧度高（大纲 3 年未更新）',
    basisSource: '岗位技能匹配缺口：Spring Boot；对应岗位数量 18',
    responsibleUnit: '软件工程系',
    targetGrade: '2026',
    affectedDesc: '影响 2026 级 3 个教学班共 120 名学生',
    aiConfidence: '82.30',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'SKILL_POINT',
    priority: 'LOW',
    title: '新增 Kubernetes 技能点',
    description: '在云计算课程模块新增 Kubernetes 技能点并设置能力目标，作为加分技能选修增补。',
    basisSummary: '岗位技能缺口：Kubernetes',
    basisSource: '建议新增技能点清单：Kubernetes；对应岗位数量 7',
    responsibleUnit: '云计算课程组',
    targetGrade: '2026',
    affectedDesc: '影响云计算课程模块 1 个，选修学生约 60 人',
    aiConfidence: '76.40',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'MAJOR_DIRECTION',
    priority: 'MEDIUM',
    title: '增设数据工程专业方向',
    description: '数据治理与数据平台岗位需求上升，建议增设数据工程专业方向，复用现有数据库课程模块平滑过渡。',
    basisSummary: '数据工程类岗位需求数量较上期增加 21%',
    basisSource: '对应岗位数量 9；现有课程体系对目标岗位的技能覆盖率 55.00%',
    responsibleUnit: '软件工程系',
    targetGrade: '2027',
    affectedDesc: '影响 2027 级 1 个教学班共 45 名学生',
    aiConfidence: '80.10',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'COURSE_CONTENT',
    priority: 'LOW',
    title: '更新软件测试课程实践内容',
    description: '实践环节仍以手工测试为主，补充自动化测试框架与持续集成实践案例。',
    basisSummary: '自动化测试技能出现在 62% 的测试岗位要求中',
    basisSource: '岗位技能匹配缺口：Selenium、CI；对应岗位数量 11',
    responsibleUnit: '软件工程系',
    targetGrade: '2026',
    affectedDesc: '影响 2026 级 2 个教学班共 90 名学生',
    aiConfidence: '74.80',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'SKILL_POINT',
    priority: 'HIGH',
    title: '新增大模型提示工程技能点',
    description: '在大模型应用课程模块新增提示工程技能点并设置能力目标，支撑大模型应用专业方向落地。',
    basisSummary: '提示工程出现在 78% 的大模型应用岗位要求中',
    basisSource: '建议新增技能点清单：提示工程；对应岗位数量 15',
    responsibleUnit: '大模型应用课程组',
    targetGrade: '2027',
    affectedDesc: '影响大模型应用课程模块 2 个，学生约 80 人',
    aiConfidence: '88.20',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'MAJOR_DIRECTION',
    priority: 'LOW',
    title: '整合软件工程专业方向选修模块',
    description: '部分选修模块内容重叠且选课率低，建议整合作为方向备选调整，减少冗余课程。',
    basisSummary: '3 个选修模块内容重叠度高且近两期选课率低于 30%',
    basisSource: '课程选课统计与岗位技能对照分析；对应岗位数量 5',
    responsibleUnit: '软件工程系',
    targetGrade: '2026',
    affectedDesc: '影响 2026 级选修课安排，学生约 110 人',
    aiConfidence: '71.50',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'COURSE_CONTENT',
    priority: 'HIGH',
    title: '更新数据库原理与应用课程内容',
    description: '课程仍以关系型数据库为主，补充分布式数据库与 SQL 调优实战内容。',
    basisSummary: '分布式数据库技能出现在 58% 的后端岗位要求中',
    basisSource: '岗位技能匹配缺口：分布式数据库、SQL 调优；对应岗位数量 14',
    responsibleUnit: '软件工程系',
    targetGrade: '2026',
    affectedDesc: '影响 2026 级 3 个教学班共 120 名学生',
    aiConfidence: '85.60',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'SKILL_POINT',
    priority: 'MEDIUM',
    title: '新增 Docker 容器化技能点',
    description: '在云计算课程模块新增 Docker 容器化技能点并设置能力目标，与 Kubernetes 技能点衔接。',
    basisSummary: 'Docker 出现在 66% 的运维与后端岗位要求中',
    basisSource: '建议新增技能点清单：Docker；对应岗位数量 10',
    responsibleUnit: '云计算课程组',
    targetGrade: '2026',
    affectedDesc: '影响云计算课程模块 1 个，学生约 60 人',
    aiConfidence: '79.30',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'MAJOR_DIRECTION',
    priority: 'MEDIUM',
    title: '增设云计算运维专业方向',
    description: '云计算运维岗位需求呈上升趋势，建议作为专业方向备选进一步论证。',
    basisSummary: '云计算运维岗位需求数量较少但持续出现',
    basisSource: '对应岗位数量 3，样本量不足；课程体系对照分析未完成',
    responsibleUnit: '软件工程系',
    targetGrade: '2027',
    affectedDesc: '影响范围待评估（依据不足，暂无法量化）',
    aiConfidence: '58.00',
    basisSufficient: false,
    basisInsufficientReason: '来源导入批次岗位需求样本仅 3 条且课程对照分析未完成，不足以形成完整依据（REQ-25：不得以完整依据状态展示）',
  },
  {
    recommendedType: 'COURSE_CONTENT',
    priority: 'HIGH',
    title: '更新前端开发课程框架内容',
    description: '课程框架仍以 jQuery 为主，调整为 Vue 3 生态并补充工程化实践。',
    basisSummary: 'Vue/React 技能出现在 71% 的前端岗位要求中',
    basisSource: '岗位技能匹配缺口：Vue、工程化；对应岗位数量 13',
    responsibleUnit: '软件工程系',
    targetGrade: '2026',
    affectedDesc: '影响 2026 级 2 个教学班共 95 名学生',
    aiConfidence: '83.40',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
  {
    recommendedType: 'SKILL_POINT',
    priority: 'LOW',
    title: '新增 Redis 缓存技能点',
    description: '在后端开发课程模块新增 Redis 缓存技能点并设置能力目标，作为选修增补。',
    basisSummary: 'Redis 出现在 49% 的后端岗位要求中',
    basisSource: '建议新增技能点清单：Redis；对应岗位数量 8',
    responsibleUnit: '软件工程系',
    targetGrade: '2026',
    affectedDesc: '影响后端开发课程模块 1 个，学生约 70 人',
    aiConfidence: '73.10',
    basisSufficient: true,
    basisInsufficientReason: null,
  },
];

/** 本轮（本批次）建议状态（内存态，刷新即重置；PD-05） */
interface AdjustmentBatch {
  batchId: string;
  batchCode: string;
  items: MajorSuggestionView[];
}

let batchSeq = 0;
let suggestionSeq = 0;
let currentBatch: AdjustmentBatch | null = null;

function nowIso(): string {
  return new Date().toISOString();
}

function reviewerName(req: MockRequest): string {
  const roles = currentRoles(req);
  return DEMO_ACCOUNTS.find((account) => roles.includes(account.role))?.displayName ?? '未知用户';
}

/** 建议范围组码 → 三类词表（spec.md 术语表“专业调整建议”）；与 adjustmentClient.RANGE_LABELS 同口径 */
const RANGE_CODE_BY_INPUT: Record<SuggestionRange, SuggestionRangeCode> = {
  专业方向: 'MAJOR_DIRECTION',
  课程内容: 'COURSE_CONTENT',
  知识技能点: 'SKILL_POINT',
};

interface GenerationBody {
  curriculumId?: unknown;
  importId?: unknown;
  analysisPeriod?: unknown;
  recommendedTypes?: unknown;
  notes?: unknown;
}

// Implements: [REQ-24] [AC-30] 建议生成（202 模拟 AI 任务，MOCK_AI_DELAY_MS）：
// 按入参生成 12 条建议（三范围三优先级），条数校验 10~14，不足/超范围显式暴露（STATE-27）
function generationHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as GenerationBody;
  const curriculumId = typeof body.curriculumId === 'string' ? body.curriculumId.trim() : '';
  const importId = typeof body.importId === 'string' ? body.importId.trim() : '';
  const analysisPeriod = typeof body.analysisPeriod === 'string' ? body.analysisPeriod.trim() : '';
  const notes = typeof body.notes === 'string' ? body.notes.trim() : '';
  const inputs = Array.isArray(body.recommendedTypes) ? (body.recommendedTypes as unknown[]) : [];
  const recommendedTypes = inputs.filter((value): value is SuggestionRange =>
    typeof value === 'string' && (SUGGESTION_RANGES as readonly string[]).includes(value),
  );
  // 生成参数显式校验（AC-30 三类固定词表外禁静默归类；REQ-24 必填不完整不静默提交）
  if (curriculumId === '' || importId === '' || analysisPeriod === '') {
    return errorResult(422, 'UNPROCESSABLE', '生成参数必填不完整（目标课程体系、来源导入批次、分析依据周期），不静默提交');
  }
  if (inputs.length === 0) {
    return errorResult(422, 'UNPROCESSABLE', '建议范围必填（专业方向/课程内容/知识技能点，可多选），不静默提交');
  }
  if (recommendedTypes.length !== inputs.length) {
    return errorResult(422, 'UNPROCESSABLE', '建议范围词表外取值（spec.md 术语表“专业调整建议”三类固定），禁静默归类');
  }

  const timestamp = nowIso();
  const snapshotBase: Omit<MajorSuggestionSnapshot, 'dataSufficient'> = {
    jobDemandTotal: 1280,
    sourceImportBatches: [{ taskId: importId, taskCode: `IMP-2026-${importId}` }],
  };
  // 按入参生成：范围限定为所选建议范围，依据周期/来源批次/补充说明写入依据与描述（INV-11 可追溯）
  const scope = new Set(recommendedTypes.map((range) => RANGE_CODE_BY_INPUT[range]));
  const items = SUGGESTION_PRESETS.filter((preset) => scope.has(preset.recommendedType)).map((preset) => {
    suggestionSeq += 1;
    const item: MajorSuggestionView = {
      id: String(suggestionSeq),
      suggestionCode: `ADJ-${suggestionSeq}`,
      batchId: String(batchSeq + 1),
      batchCode: `MSB-${batchSeq + 1}`,
      recommendedType: preset.recommendedType,
      priority: preset.priority,
      title: preset.title,
      description: notes === '' ? preset.description : `${preset.description}（补充说明：${notes}）`,
      basisSummary: preset.basisSummary,
      basisSource: `${preset.basisSource}；分析依据周期 ${analysisPeriod}`,
      responsibleUnit: preset.responsibleUnit,
      targetGrade: preset.targetGrade,
      affectedDesc: preset.affectedDesc,
      aiConfidence: preset.aiConfidence,
      sourceImportId: importId,
      status: 'PENDING_UPDATE',
      snapshot: { ...snapshotBase, dataSufficient: preset.basisSufficient },
      aiDiagnostic: null,
      basisSufficient: preset.basisSufficient,
      basisInsufficientReason: preset.basisInsufficientReason,
      version: 1,
      reviewComment: null,
      reviewedBy: null,
      reviewedAt: null,
      createdAt: timestamp,
      updatedAt: timestamp,
    };
    return item;
  });

  // AC-30 条数校验 10~14：不足/超范围显式暴露，不返回越界结果冒充正常生成（STATE-27）
  if (items.length < 10 || items.length > 14) {
    return errorResult(
      500,
      'SUGGESTION_COUNT_OUT_OF_RANGE',
      `本轮生成建议 ${items.length} 条，未落在每次生成 10~14 条范围（AC-30），已显式暴露不掩盖`,
    );
  }

  batchSeq += 1;
  currentBatch = { batchId: String(batchSeq), batchCode: `MSB-${batchSeq}`, items };
  return jsonResult(
    { batchId: currentBatch.batchId, batchCode: currentBatch.batchCode, taskStatus: 'SUCCEEDED', suggestionCount: items.length },
    202,
    MOCK_AI_DELAY_MS,
  );
}

function reviewProgress(items: readonly MajorSuggestionView[]): {
  pendingUpdate: number;
  effective: number;
  notAdopted: number;
} {
  return {
    pendingUpdate: items.filter((item) => item.status === 'PENDING_UPDATE').length,
    effective: items.filter((item) => item.status === 'EFFECTIVE').length,
    notAdopted: items.filter((item) => item.status === 'NOT_ADOPTED').length,
  };
}

// Implements: [REQ-25] [AC-31] 建议列表 + 本轮评审进度（批次/状态/范围筛选）
function listHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const all = currentBatch?.items ?? [];
  const batchId = req.query.get('batchId');
  const status = req.query.get('status');
  const recommendedType = req.query.get('recommendedType');
  const items = all.filter(
    (item) =>
      (batchId === null || item.batchId === batchId) &&
      (status === null || item.status === status) &&
      (recommendedType === null || item.recommendedType === recommendedType),
  );
  return jsonResult({ items, reviewProgress: reviewProgress(all) });
}

// Implements: [REQ-25] [AC-31] [INV-11] 建议详情：依据快照与依据充分性显式返回，依据不足不伪装完整
function detailHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const item = currentBatch?.items.find((candidate) => candidate.id === params.id);
  if (item === undefined) return errorResult(404, 'NOT_FOUND', `专业调整建议不存在：${params.id}`);
  return jsonResult(item);
}

// Implements: [REQ-25] [AC-34] 评审：采纳 → 直接生效 EFFECTIVE（「新增」标记）；
// 不采纳 → NOT_ADOPTED 关闭（「待更新」后关闭）；version 乐观并发失配/重复评审 409 显式防丢失更新
function reviewHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['PROGRAM_DIRECTOR']);
  if (denied !== null) return denied;
  const item = currentBatch?.items.find((candidate) => candidate.id === params.id);
  if (item === undefined) return errorResult(404, 'NOT_FOUND', `专业调整建议不存在：${params.id}`);
  if (item.status !== 'PENDING_UPDATE') {
    return errorResult(409, 'CONFLICT', '建议已评审（终态不可再评审），请刷新后查看最新状态');
  }
  const body = (req.body ?? {}) as { decision?: unknown; comment?: unknown; version?: unknown };
  const decision = body.decision;
  if (decision !== '采纳' && decision !== '不采纳') {
    return errorResult(422, 'UNPROCESSABLE', `评审决定词表外取值（spec.md#REQ-25：采纳/不采纳）：${String(decision)}`);
  }
  if (typeof body.version !== 'number' || body.version !== item.version) {
    return errorResult(409, 'CONFLICT', '建议版本不匹配（乐观锁校验未通过），请刷新后重试');
  }
  item.status = decision === '采纳' ? 'EFFECTIVE' : 'NOT_ADOPTED';
  item.version += 1;
  item.reviewComment = typeof body.comment === 'string' && body.comment.trim() !== '' ? body.comment.trim() : null;
  item.reviewedBy = reviewerName(req);
  item.reviewedAt = nowIso();
  item.updatedAt = item.reviewedAt;
  return jsonResult(item);
}

export const adjustmentMockRoutes: MockRoute[] = [
  { method: 'POST', pattern: 'adjustments/suggestions/generation', handler: generationHandler },
  { method: 'GET', pattern: 'adjustments/suggestions', handler: listHandler },
  { method: 'GET', pattern: 'adjustments/suggestions/:id', handler: detailHandler },
  { method: 'POST', pattern: 'adjustments/suggestions/:id/review', handler: reviewHandler },
];
