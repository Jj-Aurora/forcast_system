package com.jLu.entity;

// Implements: [REQ-26][AC-33] tasks.md T039 — 课程更新建议状态机
// plan.md#2.3、db-design.md#ENTITY-26
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 课程更新建议状态机。
 * <p>
 * 四态（plan.md §2.3）：
 *   - PENDING_APPROVAL（待审批）：教师提交
 *   - EFFECTIVE（已生效）：专业负责人审批并应用正式变更
 *   - REJECTED（已驳回）：专业负责人驳回
 *   - ABANDONED（已放弃）：教师放弃
 * <p>
 * 迁移规则：
 *   - PENDING_APPROVAL → EFFECTIVE / REJECTED
 *   - REJECTED → PENDING_APPROVAL（修改重提）/ ABANDONED（放弃）
 */
public final class CourseUpdateSuggestion {

    public enum Status {
        /** 待审批：教师提交后等待专业负责人最终审批 */
        PENDING_APPROVAL,
        /** 已生效：专业负责人审批后成为正式课程内容 */
        EFFECTIVE,
        /** 已驳回：专业负责人驳回，教师可修改重提或放弃 */
        REJECTED,
        /** 已放弃：教师主动放弃 */
        ABANDONED
    }

    private final String suggestionCode;
    private final String title;
    private Status status;
    private String rejectReason;       // 驳回时必填
    private String resubmitComment;    // 重提时的修改说明
    private LocalDateTime effectiveAt;
    private final Clock clock;

    private CourseUpdateSuggestion(String suggestionCode, String title, Clock clock) {
        this.suggestionCode = Objects.requireNonNull(suggestionCode, "suggestionCode");
        this.title = Objects.requireNonNull(title, "title");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.status = Status.PENDING_APPROVAL;
    }

    /** 教师提交课程更新建议（初始态 PENDING_APPROVAL）。 */
    public static CourseUpdateSuggestion createByTeacher(String suggestionCode, String title, Clock clock) {
        return new CourseUpdateSuggestion(suggestionCode, title, clock);
    }

    // ---------- 状态迁移 ----------

    /** PENDING_APPROVAL → EFFECTIVE：专业负责人审批并应用正式变更。 */
    public CourseUpdateSuggestion approve() {
        assertStatus(Status.PENDING_APPROVAL);
        this.status = Status.EFFECTIVE;
        this.effectiveAt = LocalDateTime.now(clock);
        return this;
    }

    /** PENDING_APPROVAL → REJECTED：专业负责人驳回。 */
    public CourseUpdateSuggestion reject(String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("reject reason must not be blank");
        }
        assertStatus(Status.PENDING_APPROVAL);
        this.status = Status.REJECTED;
        this.rejectReason = reason;
        return this;
    }

    /** REJECTED → PENDING_APPROVAL：教师修改后重新提交。 */
    public CourseUpdateSuggestion resubmit(String comment) {
        assertStatus(Status.REJECTED);
        this.status = Status.PENDING_APPROVAL;
        this.resubmitComment = comment;
        return this;
    }

    /** REJECTED → ABANDONED：教师放弃。 */
    public CourseUpdateSuggestion abandon(String reason) {
        assertStatus(Status.REJECTED);
        this.status = Status.ABANDONED;
        return this;
    }

    private void assertStatus(Status expected) {
        if (this.status != expected) {
            throw new IllegalStateException(
                "Illegal transition: expected " + expected + " but was " + this.status);
        }
    }

    // ---------- 属性 ----------

    public String suggestionCode()      { return suggestionCode; }
    public String title()               { return title; }
    public Status status()              { return status; }
    public String rejectReason()        { return rejectReason; }
    public String resubmitComment()    { return resubmitComment; }
    public LocalDateTime effectiveAt()  { return effectiveAt; }
}
