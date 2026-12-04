package com.jLu.dto;

// Implements: [REQ-18][AC-23] tasks.md T084 — plan.md#3.4 技能抽取提示词契约
// 三字段固定结构：保留原 id、jobName，追加 tags（字符串数组，标签为原文短词，INV-03 原文保留）。
import java.util.List;

public class SkillExtractionItem {

    private String id;
    private String jobName;
    private List<String> tags;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getJobName() {
        return jobName;
    }

    public void setJobName(String jobName) {
        this.jobName = jobName;
    }

    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
    }
}
