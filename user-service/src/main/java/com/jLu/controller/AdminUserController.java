package com.jLu.controller;

import com.jLu.exception.BusinessValidationException;
import com.jLu.service.AdminUserService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * AdminUserController — 管理员后台用户管理 API
 * Implements: [REQ-03] — tasks.md T052
 * 端点：
 * - GET    /api/v1/admin/users           → 分页查询
 * - PATCH  /api/v1/admin/users/{id}/status → 启用/停用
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

    private Map<String, Object> singleErr(String msg) {
        Map<String, Object> m = new HashMap<>(); m.put("error", msg); return m;
    }
    private Map<String, Object> singleOk() {
        Map<String, Object> m = new HashMap<>(); m.put("success", true); return m;
    }
}
