package com.jLu.controller;

import com.jLu.entity.RoleCode;
import com.jLu.exception.ApiErrors;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AdminUserService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AdminUserController — 管理员后台用户管理 API
 * Implements: [REQ-03] — tasks.md T052
 * Implements: [REQ-03][AC-04] tasks.md T406-⑦ — plan.md#3.3：
 * - POST   /api/v1/admin/users        → 新建用户（用户资料、固定角色分配），400/401/403/409
 * - PUT    /api/v1/admin/users/{id}   → 修改用户及固定角色分配（用户资料、角色、版本→用户详情），400/403/404/409
 * 端点：
 * - GET    /api/v1/admin/users           → 分页查询
 * - PATCH  /api/v1/admin/users/{id}/status → 启用/停用
 * 角色门（T406-⑦）：仅系统管理员可新建/修改用户（INV-16 管理边界），未登录 401、越权 403（SUPER_ADMIN 豁免角色门）。
 */
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    private final AdminUserService adminService;

    public AdminUserController(AdminUserService adminService) {
        this.adminService = adminService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listUsers(
            @RequestParam(required = false) Integer status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {

        if (page < 1 || page > 100) return ResponseEntity.badRequest().body(singleErr("page 1..100"));
        if (size < 1 || size > 200) return ResponseEntity.badRequest().body(singleErr("size 1..200"));

        return ResponseEntity.ok(adminService.listUsers(status, page, size));
    }

    /**
     * 新建用户（plan.md#3.3 POST /admin/users：用户资料、固定角色分配 → 用户详情）。
     * Implements: [REQ-03][AC-04] — 角色分配仅限五类固定角色；用户名重复 409。
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> createUser(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {

        ResponseEntity<Map<String, Object>> denied = authorize(operatorId, userRoles);
        if (denied != null) {
            return denied;
        }
        Object username = (body == null) ? null : body.get("username");
        if (username != null && !(username instanceof String)) {
            return ResponseEntity.badRequest().body(singleErr("username 必须为字符串"));
        }
        List<String> roles = parseRoles(body);
        if (roles == null) {
            return ResponseEntity.badRequest().body(singleErr("roles 不可为空且必须为字符串数组"));
        }
        try {
            return ResponseEntity.ok(adminService.createUser((String) username, roles, operatorId));
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(singleErr(e.getMessage()));
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /**
     * 修改用户及固定角色分配（plan.md#3.3 PUT /admin/users/{id}：用户资料、角色、版本 → 用户详情）。
     * Implements: [REQ-03] — 版本防覆盖：409 显式提示不覆盖；用户不存在 404。
     */
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> updateUser(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {

        ResponseEntity<Map<String, Object>> denied = authorize(operatorId, userRoles);
        if (denied != null) {
            return denied;
        }
        Object username = (body == null) ? null : body.get("username");
        if (!(username instanceof String)) {
            return ResponseEntity.badRequest().body(singleErr("username 必须为字符串"));
        }
        List<String> roles = parseRoles(body);
        if (roles == null) {
            return ResponseEntity.badRequest().body(singleErr("roles 不可为空且必须为字符串数组"));
        }
        Object versionRaw = (body == null) ? null : body.get("version");
        if (!(versionRaw instanceof Number)) {
            return ResponseEntity.badRequest().body(singleErr("version 不可为空且必须为数字（plan.md#3.3 修改用户：用户资料、角色、版本）"));
        }
        try {
            return ResponseEntity.ok(adminService.updateUser(id, (String) username, roles,
                    ((Number) versionRaw).longValue(), operatorId));
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(singleErr(e.getMessage()));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<Map<String, Object>> updateStatus(
            @PathVariable Long id,
            @RequestBody Map<String, Integer> body,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId) {

        Integer status = body.get("status");
        if (status == null) return ResponseEntity.badRequest().body(singleErr("status 不可为空"));

        try {
            adminService.updateStatus(id, status, operatorId);
            return ResponseEntity.ok(singleOk());
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(singleErr(e.getMessage()));
        }
    }

    /** 角色门（T406-⑦，INV-16）：仅系统管理员可新建/修改用户；未登录 401、越权 403（SUPER_ADMIN 豁免角色门） */
    private static ResponseEntity<Map<String, Object>> authorize(Long operatorId, String userRoles) {
        if (operatorId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (userRoles != null) {
            for (String role : userRoles.split(",")) {
                if (RoleCode.SYSTEM_ADMIN.getCode().equals(role.trim())
                        || RoleCode.SUPER_ADMIN.getCode().equals(role.trim())) {
                    return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
                }
            }
        }
        return error(403, "越权访问用户管理：仅系统管理员（INV-16）");
    }

    /** roles 请求体解析：非字符串数组 → null（控制器报 400） */
    private static List<String> parseRoles(Map<String, Object> body) {
        Object raw = (body == null) ? null : body.get("roles");
        if (!(raw instanceof List<?>) || ((List<?>) raw).isEmpty()) {
            return null;
        }
        List<String> roles = new ArrayList<>();
        for (Object element : (List<?>) raw) {
            if (!(element instanceof String)) {
                return null;
            }
            roles.add((String) element);
        }
        return roles;
    }

    /** T406-⑧：局部错误体一律 ApiError 契约体（plan.md#3.5/§3.6），禁止 {"error":msg}。 */
    private static Map<String, Object> singleErr(String msg) {
        return ApiErrors.of(400, msg);
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        return ResponseEntity.status(status).body(ApiErrors.of(status, message));
    }

    private Map<String, Object> singleOk() {
        Map<String, Object> m = new HashMap<>(); m.put("success", true); return m;
    }
}
