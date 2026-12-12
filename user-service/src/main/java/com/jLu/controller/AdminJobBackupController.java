package com.jLu.controller;

// Implements: [REQ-03] tasks.md T060 — 调度与备份协调 API
// plan.md#3.3：GET /admin/jobs（401、403）、PUT schedule（400、403、404、409、422）、
// POST run（202，403、404、409）、GET/POST /admin/backups（403、409、500）、restore（202，403、404、409、500）
// plan.md#3.6：422=业务字段/内容校验失败、409=版本冲突/重复提交
import com.jLu.entity.RoleCode;
import com.jLu.exception.ApiErrors;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.BackupCoordinationService;
import com.jLu.service.ScheduledTaskService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.Map;

/** 调度任务与备份/恢复协调接口（仅系统管理员，plan.md#2.2）。 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminJobBackupController {

    private final ScheduledTaskService jobService;
    private final BackupCoordinationService backupService;

    public AdminJobBackupController(ScheduledTaskService jobService, BackupCoordinationService backupService) {
        this.jobService = jobService;
        this.backupService = backupService;
    }

    @GetMapping("/jobs")
    public ResponseEntity<Map<String, Object>> listJobs(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String status,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = requireAdmin(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(Collections.<String, Object>singletonMap(
            "items", jobService.listTasks(type, status)));
    }

    @PutMapping("/jobs/{type}/schedule")
    public ResponseEntity<Map<String, Object>> updateSchedule(
            @PathVariable String type,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = requireAdmin(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        Object exprRaw = (body == null) ? null : body.get("scheduleExpr");
        Object versionRaw = (body == null) ? null : body.get("version");
        Object enabledRaw = (body == null) ? null : body.get("enabled");
        if (!(exprRaw instanceof String)) {
            return error(400, "scheduleExpr 不可为空");
        }
        if (!(versionRaw instanceof Number)) {
            return error(400, "version 不可为空且必须为数字");
        }
        if (!(enabledRaw instanceof Boolean)) {
            return error(400, "enabled 不可为空且必须为布尔值");
        }
        try {
            return ResponseEntity.ok(jobService.updateSchedule(
                type, (String) exprRaw, ((Boolean) enabledRaw).booleanValue(),
                ((Number) versionRaw).longValue()));
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    @PostMapping("/jobs/{type}/run")
    public ResponseEntity<Map<String, Object>> runJob(
            @PathVariable String type,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = requireAdmin(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.accepted().body(jobService.runTask(type, reason(body)));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (ForbiddenOperationException e) {
            return error(403, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (RuntimeException e) {
            return error(500, e.getMessage());
        }
    }

    @GetMapping("/backups")
    public ResponseEntity<Map<String, Object>> getBackups(
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = requireAdmin(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(backupService.backupSummary());
    }

    @PostMapping("/backups")
    public ResponseEntity<Map<String, Object>> runBackup(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = requireAdmin(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.accepted().body(backupService.coordinateBackup(reason(body)));
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (RuntimeException e) {
            // plan.md#2.7：任一服务备份失败整体失败，保留失败服务诊断
            return error(500, e.getMessage());
        }
    }

    @PostMapping("/backups/{id}/restore")
    public ResponseEntity<Map<String, Object>> restoreBackup(
            @PathVariable("id") long id,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = requireAdmin(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.accepted().body(backupService.coordinateRestore(id, reason(body)));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (RuntimeException e) {
            return error(500, e.getMessage());
        }
    }

    /** @return 拒绝响应；null 表示通过身份与管理员校验 */
    private static ResponseEntity<Map<String, Object>> requireAdmin(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "缺少登录身份");
        }
        if (!isAdmin(userRoles)) {
            return error(403, "仅系统管理员可维护调度与备份");
        }
        return null;
    }

    /** 网关注入的角色串（逗号分隔），仅 ADMIN 可维护（plan.md#2.2；SUPER_ADMIN 豁免角色门，spec.md#用户与角色）。 */
    private static boolean isAdmin(String userRoles) {
        if (userRoles == null) {
            return false;
        }
        for (String role : userRoles.split(",")) {
            if (RoleCode.SYSTEM_ADMIN.getCode().equals(role.trim())
                    || RoleCode.SUPER_ADMIN.getCode().equals(role.trim())) {
                return true;
            }
        }
        return false;
    }

    private static String reason(Map<String, Object> body) {
        Object raw = (body == null) ? null : body.get("reason");
        return (raw instanceof String) ? (String) raw : "";
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        // T406-⑧：错误体为 ApiError 契约体（plan.md#3.5/§3.6），禁止 {"error":msg}
        return ResponseEntity.status(status).body(ApiErrors.of(status, message));
    }
}
