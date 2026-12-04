package com.jLu.entity;

// Implements: [REQ-03] tasks.md T046/T047 — 调度任务登记模型测试
// db-design.md#ENTITY-06 sys_scheduled_task
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 调度任务（sys_scheduled_task）登记模型测试。
 *
 * 登记超时清理、废弃清理、备份协调等调度（db-design.md#ENTITY-06）。
 */
class ScheduledTaskTest {

    @Test
    @DisplayName("REQ-03：调度任务字段与 ENTITY-06 一致")
    void fieldsMatchDataDictionary() {
        ScheduledTask t = new ScheduledTask(
            "PENDING_TIMEOUT_CLEANUP", "待处理超时清理", "0 */10 * * * ?", "ENABLED", 1L);

        assertThat(t.taskCode()).isEqualTo("PENDING_TIMEOUT_CLEANUP");
        assertThat(t.taskName()).isEqualTo("待处理超时清理");
        assertThat(t.scheduleExpr()).isEqualTo("0 */10 * * * ?");
        assertThat(t.status()).isEqualTo("ENABLED");
        assertThat(t.version()).isEqualTo(1L);
    }

    @Test
    @DisplayName("REQ-03：version 乐观锁（版本防并发覆盖）与 ENTITY-06 一致")
    void versionOptimisticLock() {
        ScheduledTask t = new ScheduledTask(
            "BACKUP_COORDINATION", "备份协调", "0 0 2 * * ?", "ENABLED", 2L);

        assertThat(t.version()).isEqualTo(2L);
        assertThatThrownBy(() -> new ScheduledTask("CODE", "任务名", "* * * * * ?", "ENABLED", 0L))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：taskCode/taskName/scheduleExpr/status 均不可为空")
    void failFastValidation() {
        assertThatThrownBy(() -> new ScheduledTask("", "任务名", "* * * * * ?", "ENABLED", 1L))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScheduledTask("CODE", "", "* * * * * ?", "ENABLED", 1L))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScheduledTask("CODE", "任务名", "", "ENABLED", 1L))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScheduledTask("CODE", "任务名", "* * * * * ?", "", 1L))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
