package com.jLu.dto;

// Implements: [REQ-19][AC-46] tasks.md T122 — plan.md#3.4 课程服务标签合并迁移步骤结果
// mergeId=幂等键（回显）；migratedCount=本次迁出的源标签课程关联行数（重复提交为 0）。
// 契约样例 contracts/internal-tag-merge.sample.json。
/** 标签合并课程关联迁移步骤结果（课程服务 /internal/tag-merges/{mergeId} 响应）。 */
public class TagMergeStepResult {

    private String mergeId;
    private long migratedCount;

    public String getMergeId() { return mergeId; }
    public void setMergeId(String mergeId) { this.mergeId = mergeId; }

    public long getMigratedCount() { return migratedCount; }
    public void setMigratedCount(long migratedCount) { this.migratedCount = migratedCount; }
}
