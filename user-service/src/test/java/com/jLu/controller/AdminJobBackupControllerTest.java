package com.jLu.controller;

// Implements: [REQ-03] tasks.md T060 — 调度与备份协调 API 契约测试
// plan.md#3.3：GET /admin/jobs（401、403）、PUT schedule（400、403、404、409、422）、
// POST run（202，403、404、409）、GET/POST /admin/backups（403、409、500）、restore（202，403、404、409、500）
import com.jLu.entity.RoleCode;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.BackupCoordinationService;
import com.jLu.service.ScheduledTaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminJobBackupControllerTest {

    private ScheduledTaskService jobService;
    private BackupCoordinationService backupService;
    private AdminJobBackupController controller;

    @BeforeEach
    void setUp() {
        jobService = mock(ScheduledTaskService.class);
        backupService = mock(BackupCoordinationService.class);
        controller = new AdminJobBackupController(jobService, backupService);
    }

    private static Map<String, Object> body() {
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("scheduleExpr", "0 0 3 * * ?");
        body.put("enabled", Boolean.TRUE);
        body.put("version", 1L);
        return body;
    }

    private static Map<String, Object> coordinationView() {
        Map<String, Object> record = new HashMap<String, Object>();
        record.put("type", "BACKUP");
        record.put("backupId", 1L);
        record.put("overallStatus", "TRIGGERED");
        record.put("results", Arrays.asList(
            Collections.singletonMap("service", "user-service"),
            Collections.singletonMap("service", "data-service")));
        return record;
    }

    @Test
    @DisplayName("REQ-03：管理员查看调度记录 200（类型/状态/时间过滤透传）")
    void listJobsHappyPath() {
        when(jobService.listTasks(anyString(), anyString()))
            .thenReturn(Collections.singletonList(Collections.singletonMap("type", "BACKUP_COORDINATION")));
        ResponseEntity<Map<String, Object>> response =
            controller.listJobs("BACKUP_COORDINATION", "ENABLED", 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        verify(jobService).listTasks("BACKUP_COORDINATION", "ENABLED");
    }

    @Test
    @DisplayName("REQ-03：缺失身份 401，非管理员 403（任务调度为管理员能力，plan.md#2.2）")
    void listJobsRequiresAdmin() {
        assertThat(controller.listJobs(null, null, null, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue())
            .isEqualTo(401);
        assertThat(controller.listJobs(null, null, 7L, RoleCode.TEACHER.getCode()).getStatusCodeValue())
            .isEqualTo(403);
    }

    @Test
    @DisplayName("plan.md#3.3：调度配置更新返回新记录 200")
    void updateScheduleHappyPath() {
        Map<String, Object> updated = new HashMap<String, Object>();
        updated.put("version", 2L);
        when(jobService.updateSchedule(anyString(), anyString(), anyBoolean(), anyLong())).thenReturn(updated);
        ResponseEntity<Map<String, Object>> response =
            controller.updateSchedule("BACKUP_COORDINATION", body(), 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(response.getBody().get("version")).isEqualTo(2L);
    }

    @Test
    @DisplayName("plan.md#3.3 400：请求体缺必填字段（scheduleExpr/version）显式拒绝")
    void updateScheduleRejectsMalformedBody() {
        assertThat(controller.updateSchedule("BACKUP_COORDINATION", null, 7L, RoleCode.SYSTEM_ADMIN.getCode())
            .getStatusCodeValue()).isEqualTo(400);
        Map<String, Object> missingExpr = new HashMap<String, Object>();
        missingExpr.put("version", 1L);
        assertThat(controller.updateSchedule("BACKUP_COORDINATION", missingExpr, 7L, RoleCode.SYSTEM_ADMIN.getCode())
            .getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("T060 完成判据：调度配置 422 校验（业务字段/内容校验失败，plan.md#3.6）")
    void updateScheduleRejectsInvalidCronWith422() {
        when(jobService.updateSchedule(anyString(), anyString(), anyBoolean(), anyLong()))
            .thenThrow(new BusinessValidationException("scheduleExpr 不是合法的 cron 表达式"));
        ResponseEntity<Map<String, Object>> response =
            controller.updateSchedule("BACKUP_COORDINATION", body(), 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(422);
    }

    @Test
    @DisplayName("plan.md#3.3：版本冲突 409、未登记调度 404")
    void updateScheduleConflictAndNotFound() {
        doThrow(new StateConflictException("调度配置并发更新冲突")).when(jobService)
            .updateSchedule(anyString(), anyString(), anyBoolean(), anyLong());
        assertThat(controller.updateSchedule("BACKUP_COORDINATION", body(), 7L, RoleCode.SYSTEM_ADMIN.getCode())
            .getStatusCodeValue()).isEqualTo(409);

        doThrow(new ResourceNotFoundException("调度任务未登记")).when(jobService)
            .updateSchedule(anyString(), anyString(), anyBoolean(), anyLong());
        assertThat(controller.updateSchedule("BACKUP_COORDINATION", body(), 7L, RoleCode.SYSTEM_ADMIN.getCode())
            .getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("plan.md#3.3：手工触发返回 202 执行记录")
    void runJobAccepted202() {
        Map<String, Object> record = new HashMap<String, Object>();
        record.put("type", "BACKUP_COORDINATION");
        record.put("status", "TRIGGERED");
        when(jobService.runTask(anyString(), anyString())).thenReturn(record);
        ResponseEntity<Map<String, Object>> response =
            controller.runJob("BACKUP_COORDINATION", Collections.singletonMap("reason", "演练"), 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(202);
        assertThat(response.getBody().get("status")).isEqualTo("TRIGGERED");
    }

    @Test
    @DisplayName("plan.md#3.3：手工触发 404/403/409，任务失败显式 500")
    void runJobErrorMatrix() {
        doThrow(new ResourceNotFoundException("未登记")).when(jobService).runTask(anyString(), anyString());
        assertThat(controller.runJob("X", null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue()).isEqualTo(404);

        doThrow(new ForbiddenOperationException("不允许触发")).when(jobService).runTask(anyString(), anyString());
        assertThat(controller.runJob("X", null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue()).isEqualTo(403);

        doThrow(new StateConflictException("执行中")).when(jobService).runTask(anyString(), anyString());
        assertThat(controller.runJob("X", null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue()).isEqualTo(409);

        doThrow(new IllegalStateException("备份协调整体失败")).when(jobService).runTask(anyString(), anyString());
        assertThat(controller.runJob("X", null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue()).isEqualTo(500);
    }

    @Test
    @DisplayName("REQ-03：备份汇总逐服务显式（GET /admin/backups 200）")
    void getBackupsReturnsPerServiceSummary() {
        when(backupService.backupSummary()).thenReturn(coordinationView());
        ResponseEntity<Map<String, Object>> response = controller.getBackups(7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("plan.md#2.7/3.3：协调备份返回 202 任务（逐服务结果），失败整体 500 显式，重复提交 409")
    void runBackupAcceptedOrExplicitFailure() {
        when(backupService.coordinateBackup(anyString())).thenReturn(coordinationView());
        ResponseEntity<Map<String, Object>> ok =
            controller.runBackup(Collections.singletonMap("reason", "日常"), 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(ok.getStatusCodeValue()).isEqualTo(202);
        assertThat(ok.getBody().get("results")).isNotNull();

        doThrow(new IllegalStateException("备份协调整体失败：data-service")).when(backupService)
            .coordinateBackup(anyString());
        ResponseEntity<Map<String, Object>> failed =
            controller.runBackup(null, 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(failed.getStatusCodeValue()).isEqualTo(500);
        assertThat(String.valueOf(failed.getBody())).contains("data-service");

        doThrow(new StateConflictException("备份进行中")).when(backupService).coordinateBackup(anyString());
        assertThat(controller.runBackup(null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue()).isEqualTo(409);
    }

    @Test
    @DisplayName("plan.md#3.3：恢复协调 202 逐服务结果；未知备份号 404；重复提交 409；失败整体 500")
    void restoreAcceptedOrExplicitFailure() {
        when(backupService.coordinateRestore(anyLong(), anyString())).thenReturn(coordinationView());
        ResponseEntity<Map<String, Object>> ok = controller.restoreBackup(
            1L, Collections.singletonMap("confirm", "确认恢复"), 7L, RoleCode.SYSTEM_ADMIN.getCode());
        assertThat(ok.getStatusCodeValue()).isEqualTo(202);

        doThrow(new ResourceNotFoundException("备份记录不存在")).when(backupService)
            .coordinateRestore(anyLong(), anyString());
        assertThat(controller.restoreBackup(9L, null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue())
            .isEqualTo(404);

        doThrow(new StateConflictException("恢复进行中")).when(backupService)
            .coordinateRestore(anyLong(), anyString());
        assertThat(controller.restoreBackup(1L, null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue())
            .isEqualTo(409);

        doThrow(new IllegalStateException("恢复协调整体失败：course-service")).when(backupService)
            .coordinateRestore(anyLong(), anyString());
        assertThat(controller.restoreBackup(1L, null, 7L, RoleCode.SYSTEM_ADMIN.getCode()).getStatusCodeValue())
            .isEqualTo(500);
    }

    @Test
    @DisplayName("REQ-03：备份/恢复协调仅限管理员（403），非管理员不得触发")
    void backupEndpointsRequireAdmin() {
        assertThat(controller.getBackups(7L, RoleCode.TEACHER.getCode()).getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.runBackup(null, 7L, RoleCode.TEACHER.getCode()).getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.restoreBackup(1L, null, 7L, RoleCode.AUDITOR.getCode()).getStatusCodeValue())
            .isEqualTo(403);
    }
}
