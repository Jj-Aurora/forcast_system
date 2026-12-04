package com.jLu.dto;

// Implements: [REQ-19][AC-46] tasks.md T122 — plan.md#3.3 创建标签合并单请求（sourceIds、targetId）
// 兼作课程服务内部迁移请求体（plan.md#3.4 /internal/tag-merges/{mergeId}，
// 契约样例 contracts/internal-tag-merge.sample.json）；ID 字符串序列化。
import java.util.ArrayList;
import java.util.List;

/** 标签合并请求：源标准技能标签 ID 清单 + 保留（目标）标签 ID。 */
public class TagMergeRequest {

    private List<String> sourceTagIds = new ArrayList<String>();
    private String targetTagId;

    public List<String> getSourceTagIds() { return sourceTagIds; }
    public void setSourceTagIds(List<String> sourceTagIds) { this.sourceTagIds = sourceTagIds; }

    public String getTargetTagId() { return targetTagId; }
    public void setTargetTagId(String targetTagId) { this.targetTagId = targetTagId; }
}
