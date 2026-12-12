package com.jLu.controller;

import com.jLu.exception.ApiErrors;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.StateConflictException;

// Implements: [REQ-09][AC-11][REQ-02][AC-03] tasks.md T115/T116/T402 — 多维查询聚合 API
// POST /api/v1/analysis/query（响应形状自裁：{dimension, items:[{key,count}], totalCount}，
// plan.md 未细化，见 AnalysisQueryService/contracts/analysis-query-view.sample.json）。
// 路由对齐项目 /api/v1 约定；角色门与错误体同 DashboardController（业务查询四角色，
// SYSTEM_ADMIN 403，未登录 401，INV-15/16）；非法参数 400 显式拒绝（plan.md#3.6）。
// 数据范围（[REQ-02] [AC-03] plan.md#2.5）：角色数据范围由服务层执行过滤/拒绝——
// 学校所在城市未配置 409（REQ-13 不猜测）、显式请求范围外城市 403（不降级为空列表，plan.md#错误处理）、
// 用户服务配置不可用 503 显式失败（plan.md#1.5）。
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
            return ResponseEntity.ok(analysisQueryService.buildQuery(request, userRoles));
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
        Map<String, Object> body = new HashMap<String, Object>();
        body.putAll(ApiErrors.of(status, message == null ? "" : message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
