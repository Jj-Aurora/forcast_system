package com.jLu.dto;

// Implements: [REQ-26][AC-32][AC-33][AC-34] tasks.md T141 — 课程更新建议视图
// （plan.md#3.3 更新建议页/详情，db-design.md#ENTITY-26/27；契约样例
// contracts/course-update-suggestion-view.sample.json，ID/时间戳 String 序列化）。
// 状态（plan.md#2.3）：PENDING/EFFECTIVE/REJECTED/ABANDONED（待审批/已生效/已驳回/已放弃）；
// version 乐观锁（防丢失更新）；reviewComment/reviewedBy/reviewedAt 审批留痕（AC-33）。
// 类名 CourseUpdateSuggestionDetail 区别于维护链路受理视图 CourseUpdateSuggestionView（T129~T132）。
import java.util.ArrayList;
import java.util.List;

/** 课程更新建议视图（含变更项）。 */
public class CourseUpdateSuggestionDetail {

    private String id;
    private String suggestionCode;
    private String status;
    private String createdBy;
    private int version;
    private String reviewComment;
    private String reviewedBy;
    private String reviewedAt;
    private List<CourseUpdateItemView> items = new ArrayList<CourseUpdateItemView>();
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getSuggestionCode() { return suggestionCode; }
    public void setSuggestionCode(String suggestionCode) { this.suggestionCode = suggestionCode; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public String getReviewComment() { return reviewComment; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment; }

    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }

    public String getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(String reviewedAt) { this.reviewedAt = reviewedAt; }

    public List<CourseUpdateItemView> getItems() { return items; }
    public void setItems(List<CourseUpdateItemView> items) { this.items = items; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
