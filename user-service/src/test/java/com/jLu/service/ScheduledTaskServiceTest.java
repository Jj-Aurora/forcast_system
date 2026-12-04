package com.jLu.service;

// Implements: [REQ-03] tasks.md T060/T061 — 调度记录/配置/手工触发语义测试
// plan.md#3.3：PUT /admin/jobs/{type}/schedule（cron/启用状态、版本；422 业务校验、409 版本冲突）
// plan.md#3.6：422=业务字段/内容校验失败、409=版本冲突/重复提交；手工触发仅限允许的系统任务
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysScheduledTaskMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduledTaskServiceTest {

    private SysScheduledTaskMapper mapper;
    private BackupCoordinationService backupCoordination;
    private ScheduledTaskService service;

    @BeforeEach
    void setUp() {
        mapper = mock(SysScheduledTaskMapper.class);
        backupCoordination = mock(BackupCoordinationService.class);
        service = new ScheduledTaskService(mapper, backupCoordination);
    }

    private static Map<String, Object> taskRow(long version) {
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("task_code", "BACKUP_COORDINATION");
        row.put("task_name", "备份协调");
        row.put("schedule_expr", "0 0 2 * * ?");
        row.put("status", "ENABLED");
        row.put("version", version);
        row.put("updated_at", "2026-12-01T08:00:00");
        return row;
    }

    @Test
    @DisplayName("REQ-03：调度记录返回类型/状态/时间（ENTITY-06 列 → 公共视图）")
    void listTasksMapsPublicShape() {
        when(mapper.findTasks(anyString(), anyString()))
            .thenReturn(Collections.singletonList(taskRow(1)));
        List<Map<String, Object>> records = service.listTasks("BACKUP_COORDINATION", "ENABLED");
        assertThat(records).hasSize(1);
        assertThat(records.get(0).get("type")).isEqualTo("BACKUP_COORDINATION");
        assertThat(records.get(0).get("status")).isEqualTo("ENABLED");
        assertThat(records.get(0).get("updatedAt")).isEqualTo("2026-12-01T08:00:00");
    }

    @Test
    @DisplayName("plan.md#3.6 422：调度表达式非法显式拒绝并标明字段")
    void updateScheduleRejectsInvalidCron() {
        when(mapper.findByCode(anyString())).thenReturn(taskRow(1));
        assertThatThrownBy(() -> service.updateSchedule("BACKUP_COORDINATION", "not-a-cron", true, 1L))
            .isInstanceOf(BusinessValidationException.class)
            .hasMessageContaining("scheduleExpr");
    }

    @Test
    @DisplayName("plan.md#3.3 409：版本不匹配或 CAS 失败显式冲突")
    void updateScheduleVersionConflictRejected() {
        when(mapper.findByCode(anyString())).thenReturn(taskRow(3));
        assertThatThrownBy(() -> service.updateSchedule("BACKUP_COORDINATION", "0 0 3 * * ?", true, 1L))
            .isInstanceOf(StateConflictException.class);

        when(mapper.findByCode(anyString())).thenReturn(taskRow(1));
        when(mapper.updateSchedule(anyString(), anyString(), anyString(), anyLong(), anyLong())).thenReturn(0);
        assertThatThrownBy(() -> service.updateSchedule("BACKUP_COORDINATION", "0 0 3 * * ?", true, 1L))
            .isInstanceOf(StateConflictException.class);
    }

    @Test
    @DisplayName("plan.md#3.3 404：未登记调度任务显式拒绝")
    void updateScheduleUnknownTaskRejected() {
        when(mapper.findByCode(anyString())).thenReturn(null);
        assertThatThrownBy(() -> service.updateSchedule("UNKNOWN_TASK", "0 0 3 * * ?", true, 1L))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("plan.md#3.3：调度配置更新成功返回含新版本的记录（版本防并发覆盖）")
    void updateScheduleSuccessBumpsVersion() {
        when(mapper.findByCode(anyString())).thenReturn(taskRow(1), taskRow(2));
        when(mapper.updateSchedule(eq("BACKUP_COORDINATION"), eq("0 0 3 * * ?"), eq("DISABLED"), eq(2L), eq(1L)))
            .thenReturn(1);
        Map<String, Object> updated = service.updateSchedule("BACKUP_COORDINATION", "0 0 3 * * ?", false, 1L);
        assertThat(updated.get("version")).isEqualTo(2L);
        assertThat(updated.get("status")).isEqualTo("DISABLED");
    }

    @Test
    @DisplayName("plan.md#3.3 404/403：未知任务类型 404；非允许手工触发的任务 403（用户服务仅协调）")
    void runTaskRejectsUnknownOrNonTriggerableType() {
        when(mapper.findByCode(anyString())).thenReturn(null);
        assertThatThrownBy(() -> service.runTask("UNKNOWN_TASK", "手工"))
            .isInstanceOf(ResourceNotFoundException.class);

        Map<String, Object> cleanupRow = new HashMap<String, Object>(taskRow(1));
        cleanupRow.put("task_code", "PENDING_TIMEOUT_CLEANUP");
        when(mapper.findByCode(anyString())).thenReturn(cleanupRow);
        assertThatThrownBy(() -> service.runTask("PENDING_TIMEOUT_CLEANUP", "手工"))
            .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    @DisplayName("REQ-03：手工触发备份协调返回 202 执行记录并实际派发协调")
    void runTaskDispatchesBackupCoordination() {
        when(mapper.findByCode(anyString())).thenReturn(taskRow(1));
        when(backupCoordination.coordinateBackup(anyString())).thenReturn(new HashMap<String, Object>());
        Map<String, Object> record = service.runTask("BACKUP_COORDINATION", "演练前备份");
        assertThat(record.get("type")).isEqualTo("BACKUP_COORDINATION");
        assertThat(record.get("status")).isEqualTo("TRIGGERED");
        assertThat(record.get("reason")).isEqualTo("演练前备份");
        verify(backupCoordination).coordinateBackup("演练前备份");
    }

    @Test
    @DisplayName("plan.md#3.6 重复提交：同任务进行中重复触发显式 409")
    void runTaskConcurrentTriggerRejected() {
        when(mapper.findByCode(anyString())).thenReturn(taskRow(1));
        final AtomicBoolean nestedRejected = new AtomicBoolean(false);
        doAnswer(invocation -> {
            try {
                service.runTask("BACKUP_COORDINATION", "重复触发");
            } catch (StateConflictException e) {
                nestedRejected.set(true);
            }
            return new HashMap<String, Object>();
        }).when(backupCoordination).coordinateBackup(anyString());
        service.runTask("BACKUP_COORDINATION", "首次触发");
        assertThat(nestedRejected.get()).as("进行中的任务必须拒绝重复触发").isTrue();
    }

    @Test
    @DisplayName("REQ-03 失败显式：派发任务失败不吞异常（保留诊断）")
    void runTaskDispatchFailurePropagates() {
        when(mapper.findByCode(anyString())).thenReturn(taskRow(1));
        when(backupCoordination.coordinateBackup(anyString()))
            .thenThrow(new IllegalStateException("备份协调整体失败：data-service"));
        assertThatThrownBy(() -> service.runTask("BACKUP_COORDINATION", "手工"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("data-service");
    }
}
