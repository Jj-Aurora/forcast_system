package com.jLu.entity;

// Implements: [REQ-04] tasks.md T033 — 导入任务六态状态机
// plan.md#2.3 核心状态机、db-design.md#ENTITY-09 import_task

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 导入任务实体（纯业务状态机 + 少量业务方法）。
 * <p>
 * 六态：QUEUED / PENDING / PROCESSED / ANALYZING / COMPLETED / FAILED。
 * <p>
 * 状态迁移在本实体内部集中管理，非法迁移显式抛 {@link IllegalStateException}（FAIL-FAST）。
 */
public final class ImportTask {

    public enum Status {
        /** 排队中：覆盖等待解析执行权 + 正在解析 */
        QUEUED,
        /** 待处理：解析完成，等待人工确认 */
        PENDING,
        /** 已处理：人工确认、校验与判重成功 */
        PROCESSED,
        /** 分析中：异步 AI 打标与分析 */
        ANALYZING,
        /** 已完成：全部 AI 成功 + 原子自动发布 */
        COMPLETED,
        /** 失败：任一环节失败 */
        FAILED
    }

    private final String taskCode;
    private Status status;
    private LocalDateTime pendingAt;     // 进入 PENDING 的时刻（2 小时清理起点）
    private LocalDateTime completedAt;   // 进入 COMPLETED 的时刻
    private String diagnostic;           // 失败诊断（显式暴露）
    private final Clock clock;

    private ImportTask(String taskCode, Clock clock) {
        this.taskCode = Objects.requireNonNull(taskCode, "taskCode");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** 初始态创建：分片合并成功后创建 QUEUED 任务。 */
    public static ImportTask createQueued(String taskCode, Clock clock) {
        ImportTask t = new ImportTask(taskCode, clock);
        t.status = Status.QUEUED;
        return t;
    }

    // ---------- 状态迁移（FAIL-FAST 非法迁移抛异常）----------

    /**
     * 迁移：获得唯一执行权，解析/分批入库/预映射完成 → PENDING。
     * 记录 pendingAt。
     */
    public ImportTask obtainExecutionAndPreprocess() {
        assertStatus(Status.QUEUED);
        this.status = Status.PENDING;
        this.pendingAt = LocalDateTime.now(clock);
        return this;
    }

    /**
     * 迁移：人工确认、校验与判重成功 → PROCESSED。
     */
    public ImportTask confirmAndProcess() {
        assertStatus(Status.PENDING);
        this.status = Status.PROCESSED;
        return this;
    }

    /**
     * 迁移：自动启动异步打标与分析 → ANALYZING。
     */
    public ImportTask startAnalysis() {
        assertStatus(Status.PROCESSED);
        this.status = Status.ANALYZING;
        return this;
    }

    /**
     * 迁移：全部 AI 环节成功 + 原子自动发布 → COMPLETED（终态）。
     */
    public ImportTask markAllAnalysesSuccessfulAndComplete() {
        assertStatus(Status.ANALYZING);
        this.status = Status.COMPLETED;
        this.completedAt = LocalDateTime.now(clock);
        this.diagnostic = null;
        return this;
    }

    /**
     * 迁移：任一环节失败 → FAILED。
     */
    public ImportTask fail(String reason) {
        if (reason == null || reason.isEmpty()) {
            throw new IllegalArgumentException("failure reason must not be blank");
        }
        switch (this.status) {
            case QUEUED:
            case PENDING:
            case ANALYZING:
                break;   // 合法：QUEUED 解析失败 / PENDING 放弃 / ANALYZING AI 失败
            default:
                throw new IllegalStateException(
                    "Illegal status transition from " + this.status + " to FAILED");
        }
        this.status = Status.FAILED;
        this.diagnostic = reason;
        return this;
    }

    /**
     * 迁移：FAILED 重试仅针对失败/未完成 AI 环节 → ANALYZING。
     */
    public ImportTask retryAnalysis() {
        assertStatus(Status.FAILED);
        this.status = Status.ANALYZING;
        this.diagnostic = null;
        return this;
    }

    private void assertStatus(Status expected) {
        if (this.status != expected) {
            throw new IllegalStateException(
                "Illegal status transition: expected " + expected + " but was " + this.status);
        }
    }

    // ---------- 属性 ----------

    public String taskCode()       { return taskCode; }
    public Status status()         { return status; }
    public LocalDateTime pendingAt()   { return pendingAt; }
    public LocalDateTime completedAt() { return completedAt; }
    public String diagnostic()     { return diagnostic; }

    /** 终态判断：COMPLETED 或 FAILED。 */
    public boolean isTerminal() {
        return status == Status.COMPLETED || status == Status.FAILED;
    }
}
