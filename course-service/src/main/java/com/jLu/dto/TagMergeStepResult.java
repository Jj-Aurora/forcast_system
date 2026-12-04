package com.jLu.dto;

// Implements: [AC-46][INV-18] tasks.md T128 — plan.md#3.4 课程服务 /internal/tag-merges/{mergeId} 响应
// 本步骤结果：mergeId（幂等键）+ migratedCount（本次迁出的源标签课程关联行数，重复提交为 0）。
// 契约样例 contracts/internal-tag-merge.sample.json。
/** 标签合并课程关联迁移步骤结果（plan.md#3.4 内部 API）。 */
public class TagMergeStepResult {

    private String mergeId;
    private long migratedCount;

    public String getMergeId() { return mergeId; }
    public void setMergeId(String mergeId) { this.mergeId = mergeId; }

    public long getMigratedCount() { return migratedCount; }
    public void setMigratedCount(long migratedCount) { this.migratedCount = migratedCount; }
}
