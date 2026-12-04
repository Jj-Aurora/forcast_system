package com.jLu.entity;

// Implements: [REQ-08][INV-09][INV-17][AC-50] tasks.md T035 — AI 打标子任务状态机
// plan.md#2.3 AI 打标任务、db-design.md#ENTITY-12 ai_tagging_task

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * AI 打标子任务实体。
 * <p>
 * 四态：PENDING / RUNNING / SUCCESS / FAILED。
 * <p>
 * 合法 tagType（db-design.md ENTITY-12）：
 *   SKILL_EXTRACT_MAP / AI_COLLABORATIVE / ENTERPRISE_TRACK / JOB_FAMILY
 * <p>
 * 规则：
 *   - 运行时长本身不触发失败（AC-50）
 *   - 失败重试只重置失败/未完成环节（RESET → PENDING）
 *   - SUCCESS 幂等（AC-45）
 */
public final class AiTaggingTask {

    public enum Status {
        /** 待执行 */
        PENDING,
        /** 执行中 */
        RUNNING,
        /** 已成功 */
        SUCCESS,
        /** 已失败 */
        FAILED
    }

    /** 合法 tagType 集合（db-design.md ENTITY-12）。 */
    private static final Set<String> VALID_TAG_TYPES = new HashSet<>(Arrays.asList(
        "SKILL_EXTRACT_MAP", "AI_COLLABORATIVE",
        "ENTERPRISE_TRACK", "JOB_FAMILY"
    ));

    private final long taskId;
    private final String tagType;
    private final Clock clock;

    private Status status;
    private int retryCount = 0;
    private String diagnostic;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    private AiTaggingTask(long taskId, String tagType, Clock clock) {
        if (taskId <= 0) {
            throw new IllegalArgumentException("taskId must be positive");
        }
        if (!VALID_TAG_TYPES.contains(tagType)) {
            throw new IllegalArgumentException(
                "tagType '" + tagType + "' not in " + VALID_TAG_TYPES);
        }
        this.taskId = taskId;
        this.tagType = tagType;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** 创建 PENDING 子任务（初始态）。 */
    public static AiTaggingTask createPending(long taskId, String tagType, Clock clock) {
        AiTaggingTask t = new AiTaggingTask(taskId, tagType, clock);
        t.status = Status.PENDING;
        return t;
    }

    // ---------- 状态迁移 ----------

    /** PENDING → RUNNING：数据服务后台批次领取执行。 */
    public AiTaggingTask start() {
        assertStatus(Status.PENDING);
        this.status = Status.RUNNING;
        this.startedAt = LocalDateTime.now(clock);
        return this;
    }

    /**
     * RUNNING → SUCCESS：AI 服务结果校验并持久化。
     * SUCCESS → SUCCESS：幂等，不抛错。
     */
    public AiTaggingTask succeed() {
        if (this.status == Status.SUCCESS) {
            return this;   // 幂等（AC-45）
        }
        assertStatus(Status.RUNNING);
        this.status = Status.SUCCESS;
        this.finishedAt = LocalDateTime.now(clock);
        this.diagnostic = null;
        return this;
    }

    /** RUNNING → FAILED：调用/校验失败或中断。 */
    public AiTaggingTask fail(String reason) {
        assertStatus(Status.RUNNING);
        this.status = Status.FAILED;
        this.diagnostic = reason;
        this.finishedAt = LocalDateTime.now(clock);
        this.retryCount++;
        return this;
    }

    /** FAILED → PENDING：独立重试，仅重置本环节（INV-17）。 */
    public AiTaggingTask resetToPendingForRetry() {
        assertStatus(Status.FAILED);
        this.status = Status.PENDING;
        this.diagnostic = null;
        this.startedAt = null;
        this.finishedAt = null;
        this.retryCount++;  // 累加重试次数
        return this;
    }

    private void assertStatus(Status expected) {
        if (this.status != expected) {
            throw new IllegalStateException(
                "Illegal status transition: expected " + expected + " but was " + this.status);
        }
    }

    // ---------- 属性 ----------

    public long taskId()           { return taskId; }
    public String tagType()        { return tagType; }
    public Status status()         { return status; }
    public int retryCount()        { return retryCount; }
    public String diagnostic()     { return diagnostic; }
    public LocalDateTime startedAt()   { return startedAt; }
    public LocalDateTime finishedAt()  { return finishedAt; }
}
