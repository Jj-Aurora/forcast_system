package com.jLu.entity;

// Implements: [REQ-03] tasks.md T047 — 调度任务登记实体
// db-design.md#ENTITY-06 sys_scheduled_task

/**
 * 调度任务登记实体（sys_scheduled_task）。
 * <p>
 * 登记超时清理、废弃清理、备份协调等调度（REQ-03 任务调度）。
 */
public final class ScheduledTask {

    private final String taskCode;
    private final String taskName;
    private final String scheduleExpr;
    private final String status;
    private final long version;

    // Implements: [REQ-03] tasks.md T060 — version 乐观锁（版本防并发覆盖，用户裁决 2026-12-01）
    public ScheduledTask(String taskCode, String taskName, String scheduleExpr, String status, long version) {
        if (taskCode == null || taskCode.trim().isEmpty()) {
            throw new IllegalArgumentException("taskCode must not be blank");
        }
        if (taskName == null || taskName.trim().isEmpty()) {
            throw new IllegalArgumentException("taskName must not be blank");
        }
        if (scheduleExpr == null || scheduleExpr.trim().isEmpty()) {
            throw new IllegalArgumentException("scheduleExpr must not be blank");
        }
        if (status == null || status.trim().isEmpty()) {
            throw new IllegalArgumentException("status must not be blank");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
        this.taskCode = taskCode.trim();
        this.taskName = taskName.trim();
        this.scheduleExpr = scheduleExpr.trim();
        this.status = status.trim();
        this.version = version;
    }

    public String taskCode()     { return taskCode; }
    public String taskName()     { return taskName; }
    public String scheduleExpr() { return scheduleExpr; }
    public String status()       { return status; }
    public long version()        { return version; }
}
