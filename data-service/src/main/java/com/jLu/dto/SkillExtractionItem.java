package com.jLu.dto;

// Implements: [REQ-18][AC-23] tasks.md T090 — AI 服务内部契约技能抽取结果项
// {id, jobName, tags[]}：tags 为岗位文本原文子串（INV-03 原文保留），允许空数组
public class SkillExtractionItem {

    private String id;
    private String jobName;
    private java.util.List<String> tags;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getJobName() { return jobName; }
    public void setJobName(String jobName) { this.jobName = jobName; }

    public java.util.List<String> getTags() { return tags; }
    public void setTags(java.util.List<String> tags) { this.tags = tags; }
}
