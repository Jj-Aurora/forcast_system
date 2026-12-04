package com.jLu.controller;

// Implements: [REQ-11][AC-16][AC-22] tasks.md T106 — 软件岗位趋势 API
// GET /api/v1/dashboard/software-trend（plan.md#3.3 路由骨架：filter、months → 月度、环比、分类同比；
// 异常状态码 400/403/503）。角色门与错误体同 DashboardController（业务查询四角色，SYSTEM_ADMIN 403，
// 未登录 401，INV-15/16）；months 仅 3/12（REQ-11 近 3/12 个月），非法显式 400。
import com.jLu.dto.AnalysisFilter;
import com.jLu.exception.RemoteServiceUnavailableException;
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
public class SoftwareTrendController {

    private final DashboardService dashboardService;

    public SoftwareTrendController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/software-trend")
    public ResponseEntity<?> softwareTrend(@RequestParam(value = "months", required = false) String months,
                                           @RequestParam(value = "from", required = false) String from,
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
        int monthsValue;
        try {
            monthsValue = Integer.parseInt(months);
        } catch (NumberFormatException e) {
            return error(400, "months 仅支持 3 或 12（REQ-11 近 3/12 个月趋势）：" + months);
        }
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(from);
        filter.setTo(to);
        filter.setEnterpriseNames(enterpriseNames);
        filter.setCities(cities);
        filter.setJobNames(jobNames);
        filter.setStandardTagIds(standardTagIds);
        try {
            return ResponseEntity.ok(dashboardService.buildSoftwareTrend(filter, monthsValue));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        }
    }

    private ResponseEntity<?> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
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
        body.put("error", message == null ? "" : message);
        return ResponseEntity.status(status).body(body);
    }
}
