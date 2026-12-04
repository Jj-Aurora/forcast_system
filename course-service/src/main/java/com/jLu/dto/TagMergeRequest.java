package com.jLu.dto;

// Implements: [AC-46][INV-18] tasks.md T128 — plan.md#3.4 课程服务 /internal/tag-merges/{mergeId} 请求
// 请求=合并单与标签：源标签 ID 集合 + 保留（目标）标签 ID；ID 全部字符串序列化（contracts/*.sample.json 口径）。
import java.util.ArrayList;
import java.util.List;

/** 标签合并课程关联迁移请求（plan.md#3.4 内部 API）。 */
public class TagMergeRequest {

    private List<String> sourceTagIds = new ArrayList<String>();
    private String targetTagId;

    public List<String> getSourceTagIds() { return sourceTagIds; }
    public void setSourceTagIds(List<String> sourceTagIds) { this.sourceTagIds = sourceTagIds; }

    public String getTargetTagId() { return targetTagId; }
    public void setTargetTagId(String targetTagId) { this.targetTagId = targetTagId; }
}
