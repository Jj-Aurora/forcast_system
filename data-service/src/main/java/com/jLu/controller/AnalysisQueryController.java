package com.jLu.controller;

// Implements: [REQ-09][AC-11] tasks.md T115/T116 — 多维查询聚合 API
// POST /api/v1/analysis/query（响应形状自裁：{dimension, items:[{key,count}], totalCount}，
// plan.md 未细化，见 AnalysisQueryService/contracts/analysis-query-view.sample.json）。
// 路由对齐项目 /api/v1 约定；角色门与错误体同 DashboardController（业务查询四角色，
// SYSTEM_ADMIN 403，未登录 401，INV-15/16）；非法参数 400 显式拒绝（plan.md#3.6）。
import com.jLu.dto.AnalysisQueryRequest;
import com.jLu.service.AnalysisQueryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/analysis")
public class AnalysisQueryController {

    private final AnalysisQueryService analysisQueryService;

    public AnalysisQueryController(AnalysisQueryService analysisQueryService) {
        this.analysisQueryService = analysisQueryService;
    }

    @PostMapping("/query")
    public ResponseEntity<?> query(@RequestBody(required = false) AnalysisQueryRequest request,
                                   @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                   @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(analysisQueryService.buildQuery(request));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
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
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("error", message == null ? "" : message);
        return ResponseEntity.status(status).body(body);
    }
}
