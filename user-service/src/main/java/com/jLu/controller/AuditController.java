package com.jLu.controller;

// Implements: [REQ-29][REQ-30][AC-38] tasks.md T058 — 审计汇总查询/导出 API
// plan.md#3.3：/audit/logs（400、401、403、503）、/audit/logs/export（400、403、500、503）
// spec.md#REQ-29（审计员只读、日志不可用显式提示）、spec.md#REQ-30（导出失败明确提示不生成伪成功文件）
import com.jLu.entity.RoleCode;
import com.jLu.exception.ApiErrors;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.service.AuditService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 审计日志查询与 xlsx 导出（仅审计员，REQ-29 审计员只读）。 */
@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private static final MediaType XLSX =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping("/logs")
    public ResponseEntity<Map<String, Object>> queryLogs(
            @RequestParam(required = false) String operator,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        if (userId == null) {
            return error(401, "缺少登录身份");
        }
        if (!isAuditor(userRoles) && !isSuperAdmin(userRoles)) {
            return error(403, "仅审计员可查看审计日志");
        }
        try {
            return ResponseEntity.ok(auditService.queryLogs(
                AuditService.Query.of(operator, action, targetType, from, to, page, size)));
        } catch (BusinessValidationException e) {
            return error(400, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            // REQ-29：日志不可用显式提示，不得返回空审计冒充完整（plan.md#2.6）
            return error(503, e.getMessage());
        }
    }

    @GetMapping("/logs/export")
    public ResponseEntity<?> exportLogs(
            @RequestParam(required = false) String operator,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        if (userId == null) {
            return error(401, "缺少登录身份");
        }
        if (!isAuditor(userRoles) && !isSuperAdmin(userRoles)) {
            return error(403, "仅审计员可导出审计报表");
        }
        try {
            byte[] bytes = auditService.exportLogs(
                AuditService.Query.of(operator, action, targetType, from, to, 1, 20));
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-logs.xlsx\"")
                .contentType(XLSX)
                .body(bytes);
        } catch (BusinessValidationException e) {
            return error(400, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        } catch (RuntimeException e) {
            // REQ-30：导出失败明确提示，不生成不完整却标记成功的文件
            return error(500, "导出失败：" + e.getMessage());
        }
    }

    /** 网关注入的角色串（逗号分隔），审计查看/导出仅限审计员（REQ-29）。 */
    private static boolean isAuditor(String userRoles) {
        if (userRoles == null) {
            return false;
        }
        for (String role : userRoles.split(",")) {
            if (RoleCode.AUDITOR.getCode().equals(role.trim())) {
                return true;
            }
        }
        return false;
    }

    /** 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）。 */
    private static boolean isSuperAdmin(String userRoles) {
        if (userRoles == null) {
            return false;
        }
        for (String role : userRoles.split(",")) {
            if (RoleCode.SUPER_ADMIN.getCode().equals(role.trim())) {
                return true;
            }
        }
        return false;
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        // T406-⑧：错误体为 ApiError 契约体（plan.md#3.5/§3.6、contracts/api-error.sample.json），禁止 {"error":msg}
        return ResponseEntity.status(status).body(ApiErrors.of(status, message));
    }
}
