package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-07][REQ-08][AC-42][AC-50] tasks.md T093/T094 — 打标任务独立查询 API
// plan.md#3.3 GET /imports/{id}/tagging-tasks（打标任务列表，401/403/404），返回裸数组（TaggingTaskView 集合）
// 状态独立展示：与导入主任务状态分离（AC-42），不因长运行隐藏状态（AC-50）
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5 Role=DATA_ANALYST），未登录 401、越权 403
// （沿用 ImportQueryController 同口径；独立实现避免触碰既有查询链代码）
import com.jLu.dto.TaggingTaskView;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.service.support.TaggingTaskViewBuilder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/imports")
public class TaggingTaskController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final TaggingTaskViewBuilder taggingTaskViewBuilder;

    public TaggingTaskController(TaggingTaskViewBuilder taggingTaskViewBuilder) {
        this.taggingTaskViewBuilder = taggingTaskViewBuilder;
    }

    @GetMapping("/{id}/tagging-tasks")
    public ResponseEntity<?> listTaggingTasks(@PathVariable("id") Long id,
                                              @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                              @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            List<TaggingTaskView> views = taggingTaskViewBuilder.listByTask(id);
            return ResponseEntity.ok(views);
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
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
