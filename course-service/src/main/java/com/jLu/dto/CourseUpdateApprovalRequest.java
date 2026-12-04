package com.jLu.dto;

// Implements: [REQ-26][AC-32][AC-33] tasks.md T141/T142 — 课程更新建议审批请求
// （plan.md#3.3 approval：decision、comment、version）。
// decision=通过/驳回（spec.md#REQ-26 用语）；驳回必须填写意见（AC-33 退回教师）；
// version=乐观锁版本（plan.md#2.7 防丢失更新，失配 409）。
public class CourseUpdateApprovalRequest {

    private String decision;
    private String comment;
    private Integer version;

    public String getDecision() { return decision; }
    public void setDecision(String decision) { this.decision = decision; }

    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
