package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-07][REQ-16][AC-43] tasks.md T099/T100 — 导入结果面板 API
// plan.md#3.3 GET /imports/{id}/results（ImportResultView，403/404/409）：
// 导入结果仅任务已完成（自动正式导入）后可查（AC-43 Given），非已完成 409 显式冲突。
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5 Role=DATA_ANALYST），未登录 401、越权 403。
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.ImportResultService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/imports")
public class ImportResultController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final ImportResultService importResultService;

    public ImportResultController(ImportResultService importResultService) {
        this.importResultService = importResultService;
    }

    @GetMapping("/{id}/results")
    public ResponseEntity<?> getResult(@PathVariable("id") Long id,
                                       @RequestParam(value = "page", defaultValue = "1") int page,
                                       @RequestParam(value = "size", defaultValue = "10") int size,
                                       @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                       @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(importResultService.queryResult(id, page, size));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    private ResponseEntity<?> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (!hasRole(userRoles, ROLE_DATA_ANALYST)) {
            return error(403, "越权访问导入链路：仅数据分析员（INV-15/16，2026-12-01 用户裁决）");
        }
        return null;
    }

    private static boolean hasRole(String userRoles, String role) {
        if (userRoles == null) {
            return false;
        }
        for (String candidate : userRoles.split(",")) {
            if (role.equals(candidate.trim())) {
                return true;
            }
        }
        return false;
    }

    private static ResponseEntity<?> error(int status, String message) {
        Map<String, Object> body = new HashMap<>();
        body.putAll(ApiErrors.of(status, message == null ? "" : message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
