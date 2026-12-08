// DD-06 标签治理演示数据（prototype-plan.md §6.1 DD-06：标签新增/合并/待映射/追溯，§6.2 Mock 边界）。
// 全部虚构，内存态共享（handlers/tagMock.ts 与 SCR-08 标签治理页共享消费），刷新即重置（PD-05）。
// 词表对齐 plan.md#5.2（AI 响应中文词表：已映射/待映射、完全匹配/AI 语义匹配/待确认、置信度百分比或 "-"）。
// 业务规则：AC-25 待映射显式、映射自动生效、原始标签文本保留可追溯且不以默认标签掩盖；
// AC-46/INV-18 合并迁移岗位映射与课程关联、源标签停用、原始技能标签文本与合并审计记录保留。
import type { SkillTagView, TagMergeResult } from '../../services/tagAdminClient';

/** 原始技能标签 → 标准技能标签映射（spec.md 术语表“标签映射”；AC-25 追溯展示） */
export interface RawSkillTagMappingView {
  rawTagId: string;
  /** 原始技能标签文本（INV-03/INV-18：保留原文，不丢弃、不改写、不被覆盖） */
  rawTagText: string;
  /** 已映射=映射自动生效 / 待映射=暂无合适标准标签（不以默认标签掩盖） */
  status: '已映射' | '待映射';
  standardTagId: string | null;
  standardTagName: string | null;
  matchType: '完全匹配' | 'AI 语义匹配' | '待确认';
  /** 置信度（plan.md#5.2 level 词表：百分比字符串或 "-"） */
  level: string;
}

/** 标签治理审计留痕（REQ-19 操作留审计记录；INV-18 合并审计记录保留） */
export interface TagAuditRecordView {
  auditId: string;
  operator: string;
  action: '新增标准技能标签' | '修改标准技能标签' | '标签合并';
  target: string;
  detail: string;
  /** 关联标签合并单（仅“标签合并”动作） */
  mergeId: string | null;
  createdAt: string;
}

// —— 标准技能标签（含 STATE-25 合并样例：源标签「25」已停用、原始文本保留）——
export const skillTags: SkillTagView[] = [
  {
    id: '21',
    tagName: '大模型应用开发',
    categoryName: 'AI 工程',
    status: 'ACTIVE',
    version: 'v20261201',
    createdAt: '2026-12-01T09:00:00',
    updatedAt: '2026-12-01T09:00:00',
  },
  {
    id: '22',
    tagName: '大模型应用',
    categoryName: 'AI 工程',
    status: 'ACTIVE',
    version: 'v20261201',
    createdAt: '2026-12-01T09:05:00',
    updatedAt: '2026-12-01T09:05:00',
  },
  {
    id: '23',
    tagName: 'RAG 工程',
    categoryName: 'AI 工程',
    status: 'ACTIVE',
    version: 'v20261201',
    createdAt: '2026-12-01T09:10:00',
    updatedAt: '2026-12-01T09:10:00',
  },
  {
    id: '24',
    tagName: '数据治理',
    categoryName: '数据工程',
    status: 'ACTIVE',
    version: 'v20261203',
    createdAt: '2026-12-01T09:15:00',
    updatedAt: '2026-12-03T10:00:05',
  },
  {
    id: '25',
    tagName: '数据治理工具',
    categoryName: '数据工程',
    status: 'DISABLED',
    version: 'v20261203',
    createdAt: '2026-12-01T09:20:00',
    updatedAt: '2026-12-03T10:00:05',
  },
  {
    id: '26',
    tagName: '云原生架构',
    categoryName: '基础架构与云服务',
    status: 'ACTIVE',
    version: 'v20261201',
    createdAt: '2026-12-02T14:20:00',
    updatedAt: '2026-12-02T14:20:00',
  },
  {
    id: '27',
    tagName: '检索增强生成',
    categoryName: 'AI 工程',
    status: 'ACTIVE',
    version: 'v20261201',
    createdAt: '2026-12-04T08:40:00',
    updatedAt: '2026-12-04T08:40:00',
  },
];

// —— 原始标签 → 标准标签映射（STATE-24 待映射显式 + 映射追溯；含 STATE-25 合并迁移痕迹）——
export const rawSkillTagMappings: RawSkillTagMappingView[] = [
  {
    rawTagId: 'RT-1001',
    rawTagText: '大模型应用开发',
    status: '已映射',
    standardTagId: '21',
    standardTagName: '大模型应用开发',
    matchType: '完全匹配',
    level: '100%',
  },
  {
    rawTagId: 'RT-1002',
    rawTagText: '大模型应用',
    status: '已映射',
    standardTagId: '22',
    standardTagName: '大模型应用',
    matchType: '完全匹配',
    level: '100%',
  },
  {
    rawTagId: 'RT-1003',
    rawTagText: 'rag工程实践',
    status: '已映射',
    standardTagId: '23',
    standardTagName: 'RAG 工程',
    matchType: 'AI 语义匹配',
    level: '86%',
  },
  {
    // STATE-25 合并迁移痕迹：原映射「数据治理工具」已迁移到保留标签「数据治理」，原始文本保留可追溯
    rawTagId: 'RT-1004',
    rawTagText: '数据治理工具',
    status: '已映射',
    standardTagId: '24',
    standardTagName: '数据治理',
    matchType: '完全匹配',
    level: '100%',
  },
  {
    // 合并失败样例（可重试）：重试完成后迁往「RAG 工程」并停用源标签「检索增强生成」
    rawTagId: 'RT-1005',
    rawTagText: '检索增强生成',
    status: '已映射',
    standardTagId: '27',
    standardTagName: '检索增强生成',
    matchType: '完全匹配',
    level: '100%',
  },
  {
    // STATE-24 待映射显式：无合适标准标签，不以默认标签掩盖，留待数据分析员新增标准标签后映射
    rawTagId: 'RT-1006',
    rawTagText: 'AI Agent 工程化',
    status: '待映射',
    standardTagId: null,
    standardTagName: null,
    matchType: '待确认',
    level: '-',
  },
  {
    rawTagId: 'RT-1007',
    rawTagText: '多模态检索增强',
    status: '待映射',
    standardTagId: null,
    standardTagName: null,
    matchType: '待确认',
    level: '-',
  },
];

// —— 标签合并单（STATE-25 合并样例 + 合并失败可重试样例；契约形态 contracts/tag-merge-result.sample.json）——
export const tagMerges: TagMergeResult[] = [
  {
    mergeId: 'M202612030000000001',
    sourceTagIds: ['25'],
    targetTagId: '24',
    status: 'SUCCEEDED',
    courseStep: 'SUCCEEDED',
    localStep: 'SUCCEEDED',
    diagnostic: null,
    version: 1,
    createdAt: '2026-12-03T10:00:00',
    updatedAt: '2026-12-03T10:00:05',
  },
  {
    mergeId: 'M202612050000000002',
    sourceTagIds: ['27'],
    targetTagId: '23',
    status: 'FAILED',
    courseStep: 'SUCCEEDED',
    localStep: 'PENDING',
    diagnostic: '本地岗位映射迁移失败：数据服务暂不可用（data-service 503），已完成步骤结果保留，可重试未完成步骤',
    version: 1,
    createdAt: '2026-12-05T09:30:00',
    updatedAt: '2026-12-05T09:31:00',
  },
];

// —— 审计留痕（REQ-19 操作留审计记录；INV-18 合并审计记录与原始技能标签文本保留）——
export const tagAuditRecords: TagAuditRecordView[] = [
  {
    auditId: 'TA-20261202-01',
    operator: '数据分析员',
    action: '新增标准技能标签',
    target: '云原生架构（基础架构与云服务）',
    detail: '标准技能标签新增并即时生效（AC-25）',
    mergeId: null,
    createdAt: '2026-12-02T14:20:00',
  },
  {
    auditId: 'TA-20261203-01',
    operator: '数据分析员',
    action: '标签合并',
    target: '数据治理工具 → 数据治理',
    detail: '合并迁移完成：岗位映射 1 条、课程技能知识点关联 1 个迁移到保留标签；源标签停用；原始技能标签文本和合并审计记录保留（INV-18）',
    mergeId: 'M202612030000000001',
    createdAt: '2026-12-03T10:00:05',
  },
  {
    auditId: 'TA-20261205-01',
    operator: '数据分析员',
    action: '标签合并',
    target: '检索增强生成 → RAG 工程',
    detail: '合并失败：课程关联迁移已完成，本地岗位映射迁移失败（数据服务暂不可用）；源标签未停用，可重试未完成步骤（plan.md#5.3）',
    mergeId: 'M202612050000000002',
    createdAt: '2026-12-05T09:31:00',
  },
];
