package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-10][AC-12][AC-13][AC-14][AC-15][AC-22] tasks.md T103/T104 — plan.md#3.3 看板 API
// GET /dashboard/metrics 四指标卡（AnalysisFilter）→ DashboardMetrics
// 路由对齐 plan.md#3.3 路由骨架 + 项目 /api/v1 约定（与 ImportQueryController 同口径）；
// 状态码矩阵 plan.md#3.3（400/401/403/503）。
// 角色门（spec.md 用户与角色数据范围）：教师/数据分析员/专业负责人/审计员可查业务看板，
// 系统管理员数据范围=系统配置数据 → 403；未登录 401（INV-15/16）。
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.DashboardMetrics;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.StateConflictException;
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
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/metrics")
    public ResponseEntity<?> metrics(@RequestParam(value = "from", required = false) String from,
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
            DashboardMetrics metrics = dashboardService.buildMetrics(filter, userRoles);
            return ResponseEntity.ok(metrics);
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
        // 系统管理员数据范围=系统配置数据，不查业务看板（spec.md 用户与角色）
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
