package com.jLu.controller;

import com.jLu.exception.ApiErrors;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.StateConflictException;

// Implements: [AC-19][REQ-14] tasks.md T112 — 软件岗位 AI 协同占比环形图 API
// GET /api/v1/dashboard/ai-collaboration-structure（plan.md#3.3 路由骨架：filter → 协同/非协同数、
// AI 协同占比；异常状态码 400/403）。角色门与错误体同 DashboardController（业务查询四角色，
// SYSTEM_ADMIN 403，未登录 401，INV-15/16）；口径=spec.md 术语表"AI 协同占比（环形图）"（INV-14）。
// 数据范围（[REQ-02] [AC-03] plan.md#2.5）：公开统计聚合同样按记录城市归属过滤，由服务端执行过滤/拒绝——
// 学校所在城市未配置 409（REQ-13 不猜测）、显式请求范围外城市 403（不降级空列表，plan.md#错误处理）、
// 用户服务配置不可用 503 显式失败（plan.md#1.5）。
import com.jLu.dto.AnalysisFilter;
import com.jLu.service.DashboardService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/dashboard")
public class AiCollaborationController {

    private final DashboardService dashboardService;

    public AiCollaborationController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/ai-collaboration-structure")
    public ResponseEntity<?> aiCollaboration(@RequestParam(value = "from", required = false) String from,
                                             @RequestParam(value = "to", required = false) String to,
                                             @RequestParam(value = "enterpriseNames", required = false) List<String> enterpriseNames,
                                             @RequestParam(value = "cities", required = false) List<String> cities,
                                             @RequestParam(value = "jobNames", required = false) List<String> jobNames,
                                             @RequestParam(value = "standardTagIds", required = false) List<String> standardTagIds,
                                             @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                             @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(from);
        filter.setTo(to);
        filter.setEnterpriseNames(enterpriseNames);
        filter.setCities(cities);
        filter.setJobNames(jobNames);
        filter.setStandardTagIds(standardTagIds);
        try {
            return ResponseEntity.ok(dashboardService.buildAiCollaborationRing(filter, userRoles));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (ForbiddenOperationException e) {
            return error(403, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        }
    }

    private ResponseEntity<?> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (hasRole(userRoles, "SYSTEM_ADMIN")) {
            return error(403, "越权访问业务看板：系统管理员数据范围为系统配置数据（INV-15/16）");
        }
        if (!hasAnyRole(userRoles, "TEACHER", "DATA_ANALYST", "PROGRAM_DIRECTOR", "AUDITOR")) {
            return error(403, "越权访问业务看板（INV-15/16）");
        }
        return null;
    }

    private static boolean hasRole(String userRoles, String role) {
        return hasAnyRole(userRoles, role);
    }

    private static boolean hasAnyRole(String userRoles, String... roles) {
        if (userRoles == null) {
            return false;
        }
        for (String candidate : userRoles.split(",")) {
            String trimmed = candidate.trim();
            for (String role : roles) {
                if (role.equals(trimmed)) {
                    return true;
                }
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
