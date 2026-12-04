// Implements: [REQ-05] [REQ-07] [AC-07] [AC-42] [AC-43] 导入任务 Store（tasks.md T209，来源 plan.md#3.1 Store 边界）
// Store 仅保留确需跨步骤共享的导入任务 ID（plan.md#3.1）：上传完成 → 人工确认 → 打标跟踪 → 结果面板跨路由复用同一 ID；
// 各步骤页面状态由 Composable 管理（plan.md#3.1），故动作直接返回数据、不落 Store。
import { defineStore } from 'pinia';
import {
  confirmImportTask,
  getImportResult,
  getImportTask,
  listTaggingTasks,
  type ConfirmImportInput,
  type ConfirmImportResult,
} from '../services/importClient';
import { ApiError } from '../types/api';
import type { ImportResultView, ImportTaskView, TaggingTaskView } from '../types/import';

/** 未选择导入任务即进入后续步骤：显式失败（失败显式，禁吞错/空返回） */
function requireTaskId(taskId: string | null): string {
  if (taskId === null) {
    throw ApiError.clientFailure(
      'IMPORT_TASK_NOT_SELECTED',
      '尚未选择导入任务，无法进入人工确认/打标跟踪/结果面板步骤',
      0,
      'CLIENT_ERROR',
    );
  }
  return taskId;
}

export const useImportStore = defineStore('import', {
  state: () => ({
    /** 跨步骤共享的导入任务 ID（plan.md#3.1；ID 一律 String 序列化） */
    currentTaskId: null as string | null,
  }),
  actions: {
    /** 上传完成/列表点选后记录导入任务 ID，供后续步骤复用 */
    setCurrentTaskId(taskId: string): void {
      this.currentTaskId = taskId;
    },

    clearCurrentTaskId(): void {
      this.currentTaskId = null;
    },

    // Implements: [REQ-05] [AC-07] 详情与确认数据（表头、首行、记录摘要、预匹配结果）
    async loadTask(): Promise<ImportTaskView> {
      return getImportTask(requireTaskId(this.currentTaskId));
    },

    // Implements: [REQ-05] [AC-07] 人工确认或修正映射并提交（映射项、版本），转为“已处理”
    async confirmMappings(input: ConfirmImportInput): Promise<ConfirmImportResult> {
      return confirmImportTask(requireTaskId(this.currentTaskId), input);
    },

    // Implements: [REQ-07] [AC-42] 打标子任务独立查询：与导入任务分开跟踪，失败诊断显式透出
    async loadTaggingTasks(): Promise<TaggingTaskView[]> {
      return listTaggingTasks(requireTaskId(this.currentTaskId));
    },

    // Implements: [REQ-07] [AC-43] 结果面板：计数/比率/岗位分页
    async loadResult(page?: number, size?: number): Promise<ImportResultView> {
      return getImportResult(requireTaskId(this.currentTaskId), { page, size });
    },
  },
});
