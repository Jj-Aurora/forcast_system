package com.jLu.entity;

// Implements: [REQ-25][AC-32] tasks.md T039 — 专业调整建议状态机
// plan.md#2.3、db-design.md#ENTITY-24
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 专业调整建议状态机。
 * <p>
 * 三态（plan.md §2.3）：
 *   - PENDING_UPDATE（待更新）：AI 生成后未被采纳前
 *   - EFFECTIVE（已生效）：专业负责人采纳即生效
 *   - NOT_ADOPTED（不采纳）：专业负责人拒绝
 * <p>
 * 迁移规则：
 *   - PENDING_UPDATE → EFFECTIVE / NOT_ADOPTED（终态）
 */
public final class MajorAdjustmentSuggestion {

    public enum Status {
        /** 待更新：AI 生成后等待专业负责人决定 */
        PENDING_UPDATE,
        /** 已生效：专业负责人采纳即生效，单事务内应用正式变更 */
        EFFECTIVE,
        /** 不采纳 */
        NOT_ADOPTED
    }

    private final String suggestionCode;
    private final String title;
    private final RecommendedType recommendedType;
    private Priority priority;

    private Status status;
    private LocalDateTime effectiveAt;
    private final Clock clock;

    private MajorAdjustmentSuggestion(String suggestionCode, String title,
                                       RecommendedType recommendedType, Clock clock) {
        this.suggestionCode = Objects.requireNonNull(suggestionCode, "suggestionCode");
        this.title = Objects.requireNonNull(title, "title");
        this.recommendedType = Objects.requireNonNull(recommendedType, "recommendedType");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.status = Status.PENDING_UPDATE;
        this.priority = Priority.MEDIUM;  // 默认中
    }

    /** AI 自动生成（初始态 PENDING_UPDATE）。 */
    public static MajorAdjustmentSuggestion createAuto(String suggestionCode, String title,
                                                         RecommendedType recommendedType, Clock clock) {
        MajorAdjustmentSuggestion s = new MajorAdjustmentSuggestion(suggestionCode, title,
            recommendedType, clock);
        return s;
    }

    // ---------- 状态迁移 ----------

    /** PENDING_UPDATE → EFFECTIVE（专业负责人采纳即生效，单事务内应用正式变更）。 */
    public MajorAdjustmentSuggestion adopt() {
        assertStatus(Status.PENDING_UPDATE);
        this.status = Status.EFFECTIVE;
        this.effectiveAt = LocalDateTime.now(clock);
        return this;
    }

    /** PENDING_UPDATE → NOT_ADOPTED。 */
    public MajorAdjustmentSuggestion notAdopt() {
        assertStatus(Status.PENDING_UPDATE);
        this.status = Status.NOT_ADOPTED;
        return this;
    }

    private void assertStatus(Status expected) {
        if (this.status != expected) {
            throw new IllegalStateException(
                "Illegal transition: expected " + expected + " but was " + this.status);
        }
    }

    // ---------- 属性 ----------

    public String suggestionCode()       { return suggestionCode; }
    public String title()                { return title; }
    public RecommendedType recommendedType() { return recommendedType; }
    public Status status()               { return status; }
    public Priority priority()           { return priority; }
    public LocalDateTime effectiveAt()   { return effectiveAt; }

    public void setPriority(Priority priority) {
        this.priority = Objects.requireNonNull(priority, "priority");
    }
}
