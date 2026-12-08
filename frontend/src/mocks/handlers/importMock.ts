// DD-02/03/04 导入域演示数据与 Mock 路由（prototype-plan.md §6.1/§6.2、§4.3 FLOW-02~05）
// 模拟边界（PD-05/06）：文件上传/解析、AI 字段预映射、异步 AI 打标均为内存 Mock，全虚构，刷新即重置；
// 端点 path 与 services/uploadClient.ts、services/importClient.ts 完全一致（plan.md#3.3 /imports/**，经网关 /api）。
// 越权拦截：全部端点 requireRoles(req, ['DATA_ANALYST'])（STATE-03 / AC-03）。
import type { Page, RatioValue } from '../../types/api';
import type {
  ImportConfirmationData,
  ImportResultJobItem,
  ImportResultView,
  ImportTaskStatus,
  ImportTaskView,
  ImportUploadSessionView,
  TaggingTaskStatus,
  TaggingTaskView,
} from '../../types/import';
import type { MockRequest, MockResult, MockRoute } from '../types';
import { errorResult, jsonResult, requireRoles } from '../mockApi';

// —— 上传约束（spec.md#AC-05/AC-06/AC-48）——
/** 单文件上限（默认 3GB，AC-05/AC-06） */
const MAX_FILE_SIZE = 3 * 1024 * 1024 * 1024;
/** 分片大小 8MB（contracts/import-upload-session.sample.json chunkSize）；大文件（>500MB 阈值）按此切割分批（AC-48） */
const CHUNK_SIZE = 8 * 1024 * 1024;

interface SessionState {
  uploadId: string;
  fileName: string;
  fileSize: number;
  chunkSize: number;
  totalChunks: number;
  uploaded: Set<number>;
  taskId: string | null;
}

interface TaggingState {
  id: string;
  type: TaggingTaskView['type'];
  status: TaggingTaskStatus;
  total: number;
  succeeded: number;
  failed: number;
  diagnostic: string | null;
  /** 演示「重试后再失败」分支（FLOW-05：再失败继续显式暴露）；0 = 重试后可成功 */
  failuresLeft: number;
}

interface ResultState {
  jobItems: ImportResultJobItem[];
  softwareRelated: number;
}

interface TaskState {
  view: ImportTaskView;
  /** STATE-08 演示样例：待处理滞留超 2 小时已被超时清理（AC-40：任务/临时文件/暂存记录已删除） */
  timedOut: boolean;
  tagging: TaggingState[];
  /** 预计算校验结果（DD-04）；null = 尚未执行同步校验+判重（待处理） */
  results: ResultState | null;
}

// —— 结果构造 ——

function ratio(numerator: number, denominator: number): RatioValue {
  // 分母为零不可计算：available=false、value=null（REQ-16，不伪造 0%）
  if (denominator === 0) return { numerator, denominator: 0, value: null, available: false };
  return { numerator, denominator, value: `${((numerator / denominator) * 100).toFixed(2)}%`, available: true };
}

function aggregateTaggingStatus(tagging: readonly TaggingState[]): ImportTaskView['taggingStatus'] {
  if (tagging.length === 0) return 'NOT_STARTED';
  if (tagging.some((item) => item.status === 'FAILED')) return 'FAILED';
  if (tagging.every((item) => item.status === 'SUCCEEDED')) return 'SUCCEEDED';
  if (tagging.some((item) => item.status === 'RUNNING')) return 'RUNNING';
  return 'PENDING';
}

function toSessionView(state: SessionState): ImportUploadSessionView {
  return {
    uploadId: state.uploadId,
    fileName: state.fileName,
    fileSize: state.fileSize,
    chunkSize: state.chunkSize,
    totalChunks: state.totalChunks,
    uploadedChunkIndexes: [...state.uploaded].sort((a, b) => a - b),
    taskId: state.taskId,
  };
}

function toTaggingView(state: TaggingState): TaggingTaskView {
  return {
    id: state.id,
    type: state.type,
    status: state.status,
    total: state.total,
    succeeded: state.succeeded,
    failed: state.failed,
    diagnostic: state.diagnostic,
  };
}

function toResultView(state: TaskState, page: number, size: number): ImportResultView {
  const items = state.results?.jobItems ?? [];
  const valid = items.filter((item) => item.status === 'VALID').length;
  const duplicate = items.filter((item) => item.status === 'DUPLICATE').length;
  const discarded = items.filter((item) => item.status === 'DISCARDED').length;
  // AI 打标成功率口径：已出结果单元（成功+失败）为分母；尚未出结果 → 分母为零不可计算
  const taggingSucceeded = state.tagging.reduce((sum, item) => sum + item.succeeded, 0);
  const taggingFinished = state.tagging.reduce((sum, item) => sum + item.succeeded + item.failed, 0);
  const start = (page - 1) * size;
  return {
    task: state.view,
    counts: {
      raw: items.length,
      valid,
      duplicate,
      discarded,
      softwareRelated: state.results?.softwareRelated ?? 0,
    },
    rates: {
      valid: ratio(valid, items.length),
      duplicate: ratio(duplicate, items.length),
      discarded: ratio(discarded, items.length),
      softwareImport: ratio(state.results?.softwareRelated ?? 0, valid),
      aiTaggingSuccess: ratio(taggingSucceeded, taggingFinished),
    },
    jobs: {
      items: items.slice(start, start + size),
      page,
      size,
      total: items.length,
    },
  };
}

// —— DD-03 导入字段映射（spec.md 术语表“导入字段映射”：五匹配方式/三处理状态全枚举，STATE-09）——

function fullEnumConfirmation(): ImportConfirmationData {
  return {
    sourceHeaders: ['公司名称', '岗位名称', '薪资待遇', '发布日期', '城市备注', '职位描述', '福利待遇', '工作地点'],
    firstRow: {
      公司名称: '星桥科技有限公司',
      岗位名称: 'Java开发工程师',
      薪资待遇: '15-25K·13薪',
      发布日期: '2026-11-28',
      城市备注: '北京·海淀区',
      职位描述: '负责后端服务开发与维护',
      福利待遇: '五险一金、年度体检',
      工作地点: '北京',
    },
    rawRecordCount: 3421,
    mappings: [
      { sourceHeader: '公司名称', sourceSample: '星桥科技有限公司', systemField: 'company_name', matchMethod: 'EXACT', status: 'PENDING_CONFIRMATION', diagnostic: null },
      // 缓存匹配优先呈现（AC-07：同格式文件优先使用字段映射缓存）
      { sourceHeader: '岗位名称', sourceSample: 'Java开发工程师', systemField: 'position_name', matchMethod: 'CACHE', status: 'PENDING_CONFIRMATION', diagnostic: null },
      { sourceHeader: '薪资待遇', sourceSample: '15-25K·13薪', systemField: 'salary_text', matchMethod: 'DICTIONARY', status: 'PENDING_CONFIRMATION', diagnostic: null },
      { sourceHeader: '发布日期', sourceSample: '2026-11-28', systemField: 'publish_time', matchMethod: 'AI_SEMANTIC', status: 'PENDING_CONFIRMATION', diagnostic: null },
      // 未匹配字段不被静默忽略（AC-07）：保留未映射行 + 诊断
      { sourceHeader: '城市备注', sourceSample: '北京·海淀区', systemField: null, matchMethod: null, status: 'UNMAPPED', diagnostic: '标准字段未覆盖，待人工确认' },
      { sourceHeader: '职位描述', sourceSample: '负责后端服务开发与维护', systemField: 'jd_text', matchMethod: 'MANUAL', status: 'CONFIRMED', diagnostic: null },
      { sourceHeader: '福利待遇', sourceSample: '五险一金、年度体检', systemField: 'welfare', matchMethod: 'DICTIONARY', status: 'PENDING_CONFIRMATION', diagnostic: null },
      { sourceHeader: '工作地点', sourceSample: '北京', systemField: 'city', matchMethod: 'CACHE', status: 'PENDING_CONFIRMATION', diagnostic: null },
    ],
    diagnostic: null,
  };
}

// —— STATE-10 / AC-44：无可用映射缓存且 AI 预映射失败 → 显式诊断 + 转人工全量映射 ——

function aiFailureConfirmation(): ImportConfirmationData {
  const unmapped = (sourceHeader: string, sourceSample: string): ImportConfirmationData['mappings'][number] => ({
    sourceHeader,
    sourceSample,
    systemField: null,
    matchMethod: null,
    status: 'UNMAPPED',
    diagnostic: '无可用映射缓存，AI 预映射未返回结果，待人工确认',
  });
  return {
    sourceHeaders: ['企业名称', '职位', '待遇', '截止日期'],
    firstRow: {
      企业名称: '恒晟物流有限公司',
      职位: '运维工程师',
      待遇: '8-12K',
      截止日期: '2026-12-20',
    },
    rawRecordCount: 856,
    mappings: [
      unmapped('企业名称', '恒晟物流有限公司'),
      unmapped('职位', '运维工程师'),
      unmapped('待遇', '8-12K'),
      unmapped('截止日期', '2026-12-20'),
    ],
    diagnostic:
      'AI 预映射失败：ai-service 调用超时（requestId=ai-map-5501，read timeout 120s），且无可用映射缓存。请转人工全量映射。',
  };
}

// —— DD-04 校验/判重样例（AC-08/AC-41，STATE-11/12）——
// 废弃：公司/岗位缺失、格式错误、薪资为负、下限>上限；缺失标记：薪资/发布时间；重复：后出现者标重复、原始保留。
function demoJobItems(): ImportResultJobItem[] {
  return [
    { rawRecordId: '9001', enterpriseName: '星桥科技有限公司', jobName: 'Java开发工程师', status: 'VALID', diagnostic: null },
    { rawRecordId: '9002', enterpriseName: '星桥科技有限公司', jobName: '前端开发工程师', status: 'VALID', diagnostic: null },
    // 缺失标记（AC-41/STATE-11）：薪资/发布时间缺失但其他校验通过，等待异步分析
    { rawRecordId: '9003', enterpriseName: '云帆数据有限公司', jobName: '数据分析工程师', status: 'VALID', diagnostic: '薪资' },
    { rawRecordId: '9004', enterpriseName: '云帆数据有限公司', jobName: '测试开发工程师', status: 'VALID', diagnostic: '发布日期' },
    { rawRecordId: '9005', enterpriseName: '慧联制造有限公司', jobName: '机械设计工程师', status: 'VALID', diagnostic: null },
    // 重复标记（AC-08/STATE-12）：后出现者标重复、原始保留、不入统计与 AI 分析
    {
      rawRecordId: '9006',
      enterpriseName: '星桥科技有限公司',
      jobName: 'Java开发工程师',
      status: 'DUPLICATE',
      diagnostic:
        '判重命中：与记录 9001 公司名称与岗位名称清洗后一致、发布时间相同；后出现者标记重复，原始记录保留，不进入统计与 AI 分析',
    },
    {
      rawRecordId: '9007',
      enterpriseName: '星桥科技有限公司',
      jobName: '前端开发工程师',
      status: 'DUPLICATE',
      diagnostic:
        '判重命中：与记录 9002 公司名称与岗位名称清洗后一致、发布时间相同；后出现者标记重复，原始记录保留，不进入统计与 AI 分析',
    },
    // 废弃标记（AC-41/STATE-11）：公司/岗位缺失、格式错误、薪资为负、下限>上限
    { rawRecordId: '9008', enterpriseName: '', jobName: '数据分析师', status: 'DISCARDED', diagnostic: '公司名称缺失' },
    { rawRecordId: '9009', enterpriseName: '恒晟物流有限公司', jobName: '', status: 'DISCARDED', diagnostic: '岗位名称缺失' },
    { rawRecordId: '9010', enterpriseName: '恒晟物流有限公司', jobName: '运维工程师', status: 'DISCARDED', diagnostic: '薪资为负' },
    { rawRecordId: '9011', enterpriseName: '恒晟物流有限公司', jobName: '运维工程师', status: 'DISCARDED', diagnostic: '薪资下限高于上限' },
    { rawRecordId: '9012', enterpriseName: '云帆数据有限公司！', jobName: '数据分析师', status: 'DISCARDED', diagnostic: '公司名称格式错误' },
  ];
}

function demoResults(): ResultState {
  return { jobItems: demoJobItems(), softwareRelated: 2 };
}

// —— 异步 AI 打标子任务（plan.md#3.5 TaggingTaskView.type 五环节）——

function taggingState(
  type: TaggingTaskView['type'],
  status: TaggingTaskStatus,
  total: number,
  succeeded: number,
  failed = 0,
  failuresLeft = 0,
  diagnostic: string | null = null,
): TaggingState {
  return {
    id: `TAG-${type}`,
    type,
    status,
    total,
    succeeded,
    failed,
    diagnostic,
    failuresLeft,
  };
}

/** 全部待执行（人工确认后自动进入分析，FLOW-04 步骤 1） */
function freshTagging(): TaggingState[] {
  return [
    taggingState('SKILL_EXTRACTION', 'PENDING', 5, 0),
    taggingState('TAG_MAPPING', 'PENDING', 5, 0),
    taggingState('JOB_CLASSIFICATION', 'PENDING', 5, 0),
    taggingState('AI_COLLABORATION', 'PENDING', 5, 0),
    taggingState('ENTERPRISE_MARKING', 'PENDING', 2, 0),
  ];
}

/** DD-02 分析中样例（STATE-13/24/26）：主任务与打标子任务独立状态 */
function analyzingTagging(): TaggingState[] {
  return [
    taggingState('SKILL_EXTRACTION', 'SUCCEEDED', 5, 5),
    taggingState('TAG_MAPPING', 'RUNNING', 5, 3),
    taggingState('JOB_CLASSIFICATION', 'RUNNING', 5, 2),
    taggingState('AI_COLLABORATION', 'PENDING', 5, 0),
    taggingState('ENTERPRISE_MARKING', 'PENDING', 2, 0),
  ];
}

/** DD-02 已完成样例（STATE-15）：全部打标成功 */
function completedTagging(): TaggingState[] {
  return [
    taggingState('SKILL_EXTRACTION', 'SUCCEEDED', 5, 5),
    taggingState('TAG_MAPPING', 'SUCCEEDED', 5, 5),
    taggingState('JOB_CLASSIFICATION', 'SUCCEEDED', 5, 5),
    taggingState('AI_COLLABORATION', 'SUCCEEDED', 5, 5),
    taggingState('ENTERPRISE_MARKING', 'SUCCEEDED', 2, 2),
  ];
}

/** DD-02 失败样例（STATE-14/24/AC-10/45）：显式失败+诊断+已有成果保留（含企业打标正常生成保留），
 *  仅失败/未完成环节可重试；AI 协同环节演示「重试后再失败」分支（FLOW-05） */
function failedTagging(): TaggingState[] {
  return [
    taggingState('SKILL_EXTRACTION', 'SUCCEEDED', 5, 5),
    taggingState('TAG_MAPPING', 'SUCCEEDED', 5, 5),
    // 未完成环节（AC-45：重试仅覆盖失败/未完成环节）
    taggingState('JOB_CLASSIFICATION', 'PENDING', 5, 0),
    taggingState(
      'AI_COLLABORATION',
      'FAILED',
      5,
      3,
      2,
      1,
      'AI 服务调用超时（ai-service，requestId=ai-tag-7788，read timeout 120s）',
    ),
    // STATE-24：企业打标正常生成，失败环节可重试，已生成的企业标记保留
    taggingState('ENTERPRISE_MARKING', 'SUCCEEDED', 2, 2),
  ];
}

// —— 内存态（刷新即重置，PD-05）——

const TIMED_OUT_REASON =
  '待处理超过 2 小时未人工确认，任务、对应临时文件及未发布暂存记录已被删除，请重新发起导入';

let taskSeq = 1010;
let sessionSeq = 0;

function newTaskCode(): string {
  taskSeq += 1;
  return `IMP202612060000${String(taskSeq).padStart(5, '0')}`;
}

function newTaskId(): string {
  taskSeq += 1;
  return String(taskSeq);
}

function taskState(
  view: ImportTaskView,
  options: { timedOut?: boolean; tagging?: TaggingState[]; results?: ResultState | null } = {},
): TaskState {
  return {
    view,
    timedOut: options.timedOut ?? false,
    tagging: options.tagging ?? [],
    results: options.results ?? null,
  };
}

const tasks: TaskState[] = [
  // —— DD-02 排队中×2（STATE-06：单任务串行，其余排队中，AC-49）——
  taskState({
    id: '1001',
    taskCode: 'IMP20261206000000001',
    fileName: '2026届春季软件岗位数据.csv',
    importerName: '数据分析员张三',
    createdAt: '2026-12-06T09:12:00',
    pendingAt: null,
    completedAt: null,
    importStatus: 'QUEUED',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: null,
    version: 1,
  }),
  taskState({
    id: '1002',
    taskCode: 'IMP20261206000000002',
    fileName: '2026届秋季数据分析岗位.xlsx',
    importerName: '数据分析员张三',
    createdAt: '2026-12-06T09:40:00',
    pendingAt: null,
    completedAt: null,
    importStatus: 'QUEUED',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: null,
    version: 1,
  }),
  // —— DD-02/03 待处理 + 人工确认数据（STATE-07/09：任务编码/表头/首行/摘要/预匹配，AC-05/07）——
  taskState({
    id: '1003',
    taskCode: 'IMP20261201000000003',
    fileName: '2026届软件工程岗位.csv',
    importerName: '数据分析员张三',
    createdAt: '2026-12-06T08:20:00',
    pendingAt: '2026-12-06T08:30:00',
    completedAt: null,
    importStatus: 'PENDING',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: fullEnumConfirmation(),
    version: 1,
  }),
  // —— DD-02 待处理滞留超 2 小时（STATE-08/AC-40：已超时清理，详情 404，需重新发起导入）——
  taskState(
    {
      id: '1004',
      taskCode: 'IMP20261201000000004',
      fileName: '2026届运营岗位.csv',
      importerName: '数据分析员张三',
      createdAt: '2026-12-06T05:50:00',
      pendingAt: '2026-12-06T06:00:00',
      completedAt: null,
      importStatus: 'PENDING',
      taggingStatus: 'NOT_STARTED',
      exceptionReason: TIMED_OUT_REASON,
      confirmation: null,
      version: 1,
    },
    { timedOut: true },
  ),
  // —— DD-03 AI 预映射失败样例（STATE-10/AC-44：显式诊断 + 转人工全量映射）——
  taskState({
    id: '1005',
    taskCode: 'IMP20261202000000005',
    fileName: '2026届硬件工程岗位.xlsx',
    importerName: '数据分析员张三',
    createdAt: '2026-12-06T08:45:00',
    pendingAt: '2026-12-06T08:50:00',
    completedAt: null,
    importStatus: 'PENDING',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: aiFailureConfirmation(),
    version: 1,
  }),
  // —— DD-02 已处理（同步校验+判重已完成，等待分析）——
  taskState(
    {
      id: '1006',
      taskCode: 'IMP20261202000000006',
      fileName: '2026届产品岗位.csv',
      importerName: '数据分析员张三',
      createdAt: '2026-12-02T10:00:00',
      pendingAt: '2026-12-02T10:05:00',
      completedAt: null,
      importStatus: 'PROCESSED',
      taggingStatus: 'NOT_STARTED',
      exceptionReason: null,
      confirmation: null,
      version: 2,
    },
    { results: demoResults() },
  ),
  // —— DD-02 分析中（STATE-13/24/26：主任务与打标子任务独立状态，AI 标记自动生效无修改入口）——
  taskState(
    {
      id: '1007',
      taskCode: 'IMP20261203000000007',
      fileName: '2026届测试岗位.csv',
      importerName: '数据分析员张三',
      createdAt: '2026-12-03T09:00:00',
      pendingAt: '2026-12-03T09:05:00',
      completedAt: null,
      importStatus: 'ANALYZING',
      taggingStatus: 'RUNNING',
      exceptionReason: null,
      confirmation: null,
      version: 2,
    },
    { tagging: analyzingTagging(), results: demoResults() },
  ),
  // —— DD-02 已完成（STATE-15：自动正式导入，结果面板全字段）——
  taskState(
    {
      id: '1008',
      taskCode: 'IMP20261203000000008',
      fileName: '2026届算法岗位.xlsx',
      importerName: '数据分析员张三',
      createdAt: '2026-12-03T14:00:00',
      pendingAt: '2026-12-03T14:05:00',
      completedAt: '2026-12-03T18:00:00',
      importStatus: 'COMPLETED',
      taggingStatus: 'SUCCEEDED',
      exceptionReason: null,
      confirmation: null,
      version: 2,
    },
    { tagging: completedTagging(), results: demoResults() },
  ),
  // —— DD-02 失败（STATE-14/AC-10/45：显式失败+诊断+已有成果保留，仅失败/未完成环节可重试）——
  taskState(
    {
      id: '1009',
      taskCode: 'IMP20261204000000009',
      fileName: '2026届运维岗位.csv',
      importerName: '数据分析员张三',
      createdAt: '2026-12-04T09:00:00',
      pendingAt: '2026-12-04T09:05:00',
      completedAt: null,
      importStatus: 'FAILED',
      taggingStatus: 'FAILED',
      exceptionReason: 'AI 协同岗位打标失败（ai-service 调用超时），已有成果保留，可重试失败环节',
      confirmation: null,
      version: 2,
    },
    { tagging: failedTagging(), results: demoResults() },
  ),
];

const sessions = new Map<string, SessionState>();

// —— 状态机推进（模拟定时器驱动的 Mock 进度：每次查询推进一档）——

function advanceTagging(tagging: TaggingState[]): void {
  for (const item of tagging) {
    if (item.status === 'SUCCEEDED' || item.status === 'FAILED') continue;
    if (item.status === 'PENDING') {
      item.status = 'RUNNING';
      continue;
    }
    if (item.failuresLeft > 0) {
      // 再失败继续显式暴露（FLOW-05）
      item.failuresLeft -= 1;
      item.status = 'FAILED';
      item.failed = item.total - item.succeeded;
      item.diagnostic = '重试后再次失败：AI 服务调用超时（ai-service，requestId=ai-tag-7789，read timeout 120s）';
      continue;
    }
    item.succeeded = Math.min(item.total, item.succeeded + 1);
    if (item.succeeded >= item.total) {
      item.status = 'SUCCEEDED';
      item.failed = 0;
      item.diagnostic = null;
    }
  }
}

function syncTaskAfterTagging(state: TaskState): void {
  state.view.taggingStatus = aggregateTaggingStatus(state.tagging);
  // 全部打标与分析成功 → 自动正式导入，任务「已完成」（AC-09/STATE-15）
  if (state.tagging.length > 0 && state.tagging.every((item) => item.status === 'SUCCEEDED')) {
    state.view.importStatus = 'COMPLETED';
    state.view.taggingStatus = 'SUCCEEDED';
    state.view.completedAt = new Date().toISOString();
    state.view.exceptionReason = null;
    if (state.results === null) state.results = demoResults();
  }
}

// —— 处理器 ——

function findTask(id: string): TaskState | undefined {
  return tasks.find((item) => item.view.id === id);
}

/** 任务不存在或已被超时清理：显式 404（AC-40 超时删除提示重新发起导入） */
function taskNotFound(state: TaskState | undefined): MockResult | null {
  if (state === undefined) return errorResult(404, 'NOT_FOUND', '导入任务不存在或已被删除');
  if (state.timedOut) return errorResult(404, 'IMPORT_TASK_TIMEOUT_REMOVED', TIMED_OUT_REASON);
  return null;
}

function intParam(query: URLSearchParams, key: string, fallback: number): number {
  const raw = query.get(key);
  if (raw === null) return fallback;
  const value = Number(raw);
  return Number.isFinite(value) && value >= 1 ? Math.trunc(value) : fallback;
}

function createSessionHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const body = (req.body ?? {}) as { fileName?: unknown; fileSize?: unknown };
  const fileName = typeof body.fileName === 'string' ? body.fileName.trim() : '';
  const fileSize = typeof body.fileSize === 'number' ? body.fileSize : 0;
  // STATE-04 / AC-06：格式不支持显式拒绝，不产生空导入
  if (!/\.xlsx$|\.csv$/i.test(fileName)) {
    return errorResult(
      415,
      'UNSUPPORTED_MEDIA_TYPE',
      `文件格式不支持：「${fileName || '(空文件名)'}」不是 .xlsx（Excel 2007+）或 .csv（UTF-8）。请重新选择文件`,
    );
  }
  // STATE-04 / AC-06：超限（默认 3GB）显式拒绝
  if (fileSize > MAX_FILE_SIZE) {
    return errorResult(
      413,
      'PAYLOAD_TOO_LARGE',
      '文件超过单文件上限（默认 3GB）：请重新选择不超过 3GB 的 .xlsx 或 .csv 文件',
    );
  }
  sessionSeq += 1;
  const state: SessionState = {
    uploadId: `UP${String(sessionSeq).padStart(18, '0')}`,
    fileName,
    fileSize,
    chunkSize: CHUNK_SIZE,
    // DD-02 / AC-48：大文件（超 500MB 阈值）同样按 8MB 切割分批，totalChunks 即分批口径（可观察）
    totalChunks: Math.max(1, Math.ceil(fileSize / CHUNK_SIZE)),
    uploaded: new Set<number>(),
    taskId: null,
  };
  sessions.set(state.uploadId, state);
  return jsonResult(toSessionView(state));
}

function getSessionHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = sessions.get(params.uploadId ?? '');
  // STATE-05：返回已接收分片（部分完成态）供断点续传
  if (state === undefined) return errorResult(404, 'NOT_FOUND', '上传会话不存在或已失效，请重新发起导入');
  return jsonResult(toSessionView(state));
}

function putChunkHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = sessions.get(params.uploadId ?? '');
  if (state === undefined) return errorResult(404, 'NOT_FOUND', '上传会话不存在或已失效，请重新发起导入');
  const chunkIndex = Number(params.chunkIndex);
  if (!Number.isInteger(chunkIndex) || chunkIndex < 0 || chunkIndex >= state.totalChunks) {
    return errorResult(422, 'UNPROCESSABLE', `分片序号越界：${params.chunkIndex}（合法范围 0~${state.totalChunks - 1}）`);
  }
  // 幂等接受（AC-47：重复上传同一分片不重复累计）
  state.uploaded.add(chunkIndex);
  // 分片为高频小请求，缩短模拟延迟使分批进度可观察
  return jsonResult(toSessionView(state), 200, 30);
}

function completionHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = sessions.get(params.uploadId ?? '');
  if (state === undefined) return errorResult(404, 'NOT_FOUND', '上传会话不存在或已失效，请重新发起导入');
  // 幂等（plan.md#3.3 completion 按 uploadId 幂等）：已完成的会话返回既有任务
  if (state.taskId !== null) {
    const existing = findTask(state.taskId);
    if (existing !== undefined) return jsonResult(existing.view);
  }
  // 校验并合并全部分片：缺失分片显式失败（禁静默合并）
  if (state.uploaded.size !== state.totalChunks) {
    return errorResult(
      409,
      'UPLOAD_INCOMPLETE',
      `分片未全部上传完成（已接收 ${state.uploaded.size}/${state.totalChunks}）：请断点续传缺失分片后重试`,
    );
  }
  // AC-05：生成具有任务编码和可见状态的导入任务（排队中 QUEUED）
  const view: ImportTaskView = {
    id: newTaskId(),
    taskCode: newTaskCode(),
    fileName: state.fileName,
    importerName: '数据分析员张三',
    createdAt: new Date().toISOString(),
    pendingAt: null,
    completedAt: null,
    importStatus: 'QUEUED',
    taggingStatus: 'NOT_STARTED',
    exceptionReason: null,
    confirmation: null,
    version: 1,
  };
  tasks.unshift(taskState(view));
  state.taskId = view.id;
  return jsonResult(view);
}

function listHandler(req: MockRequest): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const status = req.query.get('importStatus');
  const from = req.query.get('from');
  const to = req.query.get('to');
  const page = intParam(req.query, 'page', 1);
  const size = intParam(req.query, 'size', 10);
  let items = tasks.map((item) => item.view);
  if (status !== null) items = items.filter((item) => item.importStatus === (status as ImportTaskStatus));
  if (from !== null) items = items.filter((item) => item.createdAt >= from);
  if (to !== null) items = items.filter((item) => item.createdAt <= to);
  const start = (page - 1) * size;
  const result: Page<ImportTaskView> = { items: items.slice(start, start + size), page, size, total: items.length };
  return jsonResult(result);
}

function getTaskHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = findTask(params.id ?? '');
  const missing = taskNotFound(state);
  if (missing !== null || state === undefined) return missing ?? errorResult(404, 'NOT_FOUND', '导入任务不存在或已被删除');
  return jsonResult(state.view);
}

function confirmHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = findTask(params.id ?? '');
  const missing = taskNotFound(state);
  if (missing !== null || state === undefined) return missing ?? errorResult(404, 'NOT_FOUND', '导入任务不存在或已被删除');
  const body = (req.body ?? {}) as { mappings?: unknown; version?: unknown };
  if (!Array.isArray(body.mappings) || typeof body.version !== 'number') {
    return errorResult(400, 'INVALID_ARGUMENT', '人工确认提交参数不合法：需包含映射项列表 mappings 与版本号 version');
  }
  if (body.version !== state.view.version) {
    return errorResult(409, 'CONFLICT', '导入任务已被其他操作更新，请刷新后重试');
  }
  if (state.view.importStatus !== 'PENDING') {
    return errorResult(409, 'CONFLICT', '当前导入任务不在待处理状态，无法提交人工确认');
  }
  // 同步校验 + 判重（AC-08/AC-41）：预计算废弃/缺失/重复标记随确认生效，任务转「已处理」
  state.view.importStatus = 'PROCESSED';
  state.view.version += 1;
  state.view.confirmation = null;
  state.tagging = freshTagging();
  state.view.taggingStatus = 'NOT_STARTED';
  state.results = demoResults();
  return jsonResult({ importStatus: 'PROCESSED' satisfies ImportTaskStatus });
}

function taggingHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = findTask(params.id ?? '');
  const missing = taskNotFound(state);
  if (missing !== null || state === undefined) return missing ?? errorResult(404, 'NOT_FOUND', '导入任务不存在或已被删除');
  // 模拟定时器驱动的 Mock 进度：每次查询推进一档（PENDING→RUNNING→SUCCEEDED/FAILED），子任务独立推进（AC-42/50）
  advanceTagging(state.tagging);
  syncTaskAfterTagging(state);
  return jsonResult(state.tagging.map(toTaggingView));
}

function analysisHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = findTask(params.id ?? '');
  const missing = taskNotFound(state);
  if (missing !== null || state === undefined) return missing ?? errorResult(404, 'NOT_FOUND', '导入任务不存在或已被删除');
  const body = (req.body ?? {}) as { version?: unknown };
  if (typeof body.version !== 'number') {
    return errorResult(400, 'INVALID_ARGUMENT', '重试参数不合法：需包含版本号 version');
  }
  if (body.version !== state.view.version) {
    return errorResult(409, 'CONFLICT', '导入任务已被其他操作更新，请刷新后重试');
  }
  if (state.tagging.length === 0) {
    return errorResult(409, 'ANALYSIS_NOT_STARTED', '本轮分析尚未启动，无失败或未完成环节可重试');
  }
  // 幂等（AC-45）：全部成功环节不重复执行、不重复正式导入
  if (state.tagging.every((item) => item.status === 'SUCCEEDED')) {
    return jsonResult(state.tagging.map(toTaggingView));
  }
  // 仅失败/未完成子任务复转（AC-45/50）：成功环节复用已有结果
  for (const item of state.tagging) {
    if (item.status === 'SUCCEEDED') continue;
    item.status = 'PENDING';
    item.failed = 0;
  }
  state.view.importStatus = 'ANALYZING';
  state.view.taggingStatus = 'PENDING';
  state.view.exceptionReason = null;
  return jsonResult(state.tagging.map(toTaggingView));
}

function resultsHandler(req: MockRequest, params: Record<string, string>): MockResult {
  const denied = requireRoles(req, ['DATA_ANALYST']);
  if (denied !== null) return denied;
  const state = findTask(params.id ?? '');
  const missing = taskNotFound(state);
  if (missing !== null || state === undefined) return missing ?? errorResult(404, 'NOT_FOUND', '导入任务不存在或已被删除');
  const page = intParam(req.query, 'page', 1);
  const size = intParam(req.query, 'size', 10);
  return jsonResult(toResultView(state, page, size));
}

export const importMockRoutes: MockRoute[] = [
  { method: 'POST', pattern: 'imports/upload-sessions', handler: createSessionHandler },
  { method: 'GET', pattern: 'imports/upload-sessions/:uploadId', handler: getSessionHandler },
  { method: 'PUT', pattern: 'imports/upload-sessions/:uploadId/chunks/:chunkIndex', handler: putChunkHandler },
  { method: 'POST', pattern: 'imports/upload-sessions/:uploadId/completion', handler: completionHandler },
  { method: 'GET', pattern: 'imports', handler: listHandler },
  { method: 'POST', pattern: 'imports/:id/confirmation', handler: confirmHandler },
  { method: 'GET', pattern: 'imports/:id/tagging-tasks', handler: taggingHandler },
  { method: 'POST', pattern: 'imports/:id/analysis', handler: analysisHandler },
  { method: 'GET', pattern: 'imports/:id/results', handler: resultsHandler },
  // 放在具体字面模式之后，避免吞掉 imports/upload-sessions 等同段数路径
  { method: 'GET', pattern: 'imports/:id', handler: getTaskHandler },
];
