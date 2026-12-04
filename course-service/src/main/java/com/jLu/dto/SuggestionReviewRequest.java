package com.jLu.dto;

// Implements: [REQ-25][AC-31] tasks.md T139/T140 — 专业调整建议评审请求（plan.md#3.3：decision、comment、version）
// decision=采纳/不采纳（spec.md#REQ-25 用语）；version=乐观锁版本（plan.md#2.7 防丢失更新，版本失配 409）。
public class SuggestionReviewRequest {

    private String decision;
    private String comment;
    private Integer version;

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }
}
