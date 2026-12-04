package com.jLu.dto;

// Implements: [REQ-21][REQ-22][AC-27][INV-12] tasks.md T129~T132 — 基础维护端点返回视图
// 维护→建议→审批链路（db-design.md#ENTITY-26/27、plan.md#3.3 附注）：新建/修改生成课程更新建议
// （status=PENDING 待审批）+变更项，审批后才生效；本视图仅反馈建议受理结果，不暴露正式实体。
public class CourseUpdateSuggestionView {

    private String suggestionId;
    private String suggestionCode;
    private String status;
    private String changeType;
    private String targetType;
    private String targetId;

    public String getSuggestionId() { return suggestionId; }
    public void setSuggestionId(String suggestionId) { this.suggestionId = suggestionId; }

    public String getSuggestionCode() { return suggestionCode; }
    public void setSuggestionCode(String suggestionCode) { this.suggestionCode = suggestionCode; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getChangeType() { return changeType; }
    public void setChangeType(String changeType) { this.changeType = changeType; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }
}
