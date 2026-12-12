package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-05][AC-07] tasks.md T069/T070 — plan.md#3.3 导入任务查询 API
// GET /imports（六态筛选分页）、GET /imports/{id}（ImportTaskView+ImportConfirmationData）
// 路由对齐 plan.md#3.3 路由骨架 + 项目 /api/v1 约定；状态码矩阵 plan.md#3.3/§3.6（400/401/403/404）
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5 Role=DATA_ANALYST），未登录 401、越权 403
// （与 UploadController.authorize 同口径；独立实现避免触碰上传链既有代码）
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.service.ImportQueryService;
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
public class ImportQueryController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final ImportQueryService importQueryService;

    public ImportQueryController(ImportQueryService importQueryService) {
        this.importQueryService = importQueryService;
    }

    @GetMapping
    public ResponseEntity<?> listTasks(@RequestParam(value = "importStatus", required = false) String importStatus,
                                       @RequestParam(value = "page", defaultValue = "1") int page,
                                       @RequestParam(value = "size", defaultValue = "10") int size,
                                       @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                       @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return handle(() -> importQueryService.listTasks(importStatus, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getTaskDetail(@PathVariable("id") Long id,
                                           @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                           @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return handle(() -> importQueryService.queryTaskDetail(id));
    }

    /** 查询 API 状态码翻译（plan.md#3.3）：400 词表/参数非法、404 任务不存在 */
    private ResponseEntity<?> handle(QueryCall action) {
        try {
            return ResponseEntity.ok(action.call());
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    private interface QueryCall {
        Object call();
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
