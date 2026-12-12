package com.jLu.dto;

// Implements: [REQ-25][AC-31][INV-11] tasks.md T139 — 专业调整建议视图（plan.md#3.3 建议/依据/影响/评审）
// 契约：contracts/major-suggestion-view.sample.json 同形（ID/时间戳 String 序列化，plan.md#3.5）。
// db-design.md#ENTITY-24：依据快照 snapshot_json（INV-11 可追溯产生依据）、影响范围 affected_desc、
//   状态 PENDING_UPDATE/EFFECTIVE/NOT_ADOPTED、乐观锁 version、评审意见与评审人/时刻。
// 依据充分性（spec.md#REQ-25 异常分支）：ai_diagnostic 非空或 snapshot_json 缺失时
//   basisSufficient=false + basisInsufficientReason 显式标注，不得以完整依据状态展示。
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 专业调整建议视图（列表条目与详情同形）。 */
public class MajorSuggestionView {

    private String id;
    private String suggestionCode;
    private String batchId;
    private String batchCode;
    private String recommendedType;
    private String priority;
    private String title;
    private String description;
    private String basisSummary;
    private String basisSource;
    private String responsibleUnit;
    private String targetGrade;
    private String affectedDesc;
    private String aiConfidence;
    private String sourceImportId;
    private String status;
    private Map<String, Object> snapshot;
    private String aiDiagnostic;
    private boolean basisSufficient;
    private String basisInsufficientReason;
    /** 变更明细（2026-12-12 方案 A：采纳回放载荷可查看；空列表=无变更明细，plan.md#3.5 契约）。 */
    private List<ChangeItem> changeItems = new ArrayList<ChangeItem>();
    private int version;
    private String reviewComment;
    private String reviewedBy;
    private String reviewedAt;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getSuggestionCode() { return suggestionCode; }
    public void setSuggestionCode(String suggestionCode) { this.suggestionCode = suggestionCode; }

    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }

    public String getBatchCode() { return batchCode; }
    public void setBatchCode(String batchCode) { this.batchCode = batchCode; }

    public String getRecommendedType() { return recommendedType; }
    public void setRecommendedType(String recommendedType) { this.recommendedType = recommendedType; }

    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getBasisSummary() { return basisSummary; }
    public void setBasisSummary(String basisSummary) { this.basisSummary = basisSummary; }

    public String getBasisSource() { return basisSource; }
    public void setBasisSource(String basisSource) { this.basisSource = basisSource; }

    public String getResponsibleUnit() { return responsibleUnit; }
    public void setResponsibleUnit(String responsibleUnit) { this.responsibleUnit = responsibleUnit; }

    public String getTargetGrade() { return targetGrade; }
    public void setTargetGrade(String targetGrade) { this.targetGrade = targetGrade; }

    public String getAffectedDesc() { return affectedDesc; }
    public void setAffectedDesc(String affectedDesc) { this.affectedDesc = affectedDesc; }

    public String getAiConfidence() { return aiConfidence; }
    public void setAiConfidence(String aiConfidence) { this.aiConfidence = aiConfidence; }

    public String getSourceImportId() { return sourceImportId; }
    public void setSourceImportId(String sourceImportId) { this.sourceImportId = sourceImportId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Map<String, Object> getSnapshot() { return snapshot; }
    public void setSnapshot(Map<String, Object> snapshot) { this.snapshot = snapshot; }

    public String getAiDiagnostic() { return aiDiagnostic; }
    public void setAiDiagnostic(String aiDiagnostic) { this.aiDiagnostic = aiDiagnostic; }

    public boolean isBasisSufficient() { return basisSufficient; }
    public void setBasisSufficient(boolean basisSufficient) { this.basisSufficient = basisSufficient; }

    public String getBasisInsufficientReason() { return basisInsufficientReason; }
    public void setBasisInsufficientReason(String basisInsufficientReason) {
        this.basisInsufficientReason = basisInsufficientReason;
    }

    public List<ChangeItem> getChangeItems() { return changeItems; }
    public void setChangeItems(List<ChangeItem> changeItems) { this.changeItems = changeItems; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public String getReviewComment() { return reviewComment; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment; }

    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }

    public String getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(String reviewedAt) { this.reviewedAt = reviewedAt; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }

    /** 变更明细元素（targetType 对象类型、targetId 空=新增/非空=修改、changePayload 行字段载荷）。 */
    public static class ChangeItem {
        private String targetType;
        private String targetId;
        private Map<String, Object> changePayload;

        public String getTargetType() { return targetType; }
        public void setTargetType(String targetType) { this.targetType = targetType; }

        public String getTargetId() { return targetId; }
        public void setTargetId(String targetId) { this.targetId = targetId; }

        public Map<String, Object> getChangePayload() { return changePayload; }
        public void setChangePayload(Map<String, Object> changePayload) { this.changePayload = changePayload; }
    }
}
