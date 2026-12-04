package com.jLu.dto;

// Implements: [REQ-20][AC-26] tasks.md T086 — plan.md#3.4 岗位分类提示词契约、AI 协同岗位判定提示词契约
// 合并结果元素：保留原 id、jobName，追加 jobFamily（四类岗位族词表）与 aiCollaborativeFlag（数字 0/1）。
public class ClassifiedJob {

    private String id;
    private String jobName;
    private String jobFamily;
    private Integer aiCollaborativeFlag;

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

    public String getJobFamily() {
        return jobFamily;
    }

    public void setJobFamily(String jobFamily) {
        this.jobFamily = jobFamily;
    }

    public Integer getAiCollaborativeFlag() {
        return aiCollaborativeFlag;
    }

    public void setAiCollaborativeFlag(Integer aiCollaborativeFlag) {
        this.aiCollaborativeFlag = aiCollaborativeFlag;
    }
}
