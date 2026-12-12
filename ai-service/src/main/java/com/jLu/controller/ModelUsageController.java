package com.jLu.controller;

// Implements: [REQ-31][AC-51] tasks.md T149 — 模型用量查询（ModelUsage）
// 端点：GET /api/model-usage（plan.md#3.3 路由原文，勿加 /v1；实时透传大模型套餐余量，仅系统管理员）。
// 角色门（spec.md#REQ-31、AC-51，与其他端点相反）：仅 SYSTEM_ADMIN 放行，其他任何角色 403、未登录 401（SUPER_ADMIN 豁免角色门）。
// 不落库、不缓存（db-design.md#数据生命周期管理）：每次查询实时透传，代码无表、无缓存组件。
// 失败显式（plan.md#4.1、AC-51）：超时/上游失败/响应结构非法 → 503 显式，不展示空值或伪造数值。
//   错误体为 ApiError 契约体（plan.md#3.5/§3.6，T406-⑧）。
// Controller 范式：薄控制器委托 service 包客户端（既有惯例：能力控制器直用 ModelProviderAdapter；
//   ArchUnit 仅禁 controller→mapper/client 包，PackageDependencyTest）。
import com.jLu.dto.ModelUsage;
import com.jLu.exception.ApiErrors;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.service.TokenPlanClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class ModelUsageController {

    private static final String ROLE_SYSTEM_ADMIN = "SYSTEM_ADMIN";

    private final TokenPlanClient tokenPlanClient;

    public ModelUsageController(TokenPlanClient tokenPlanClient) {
        this.tokenPlanClient = tokenPlanClient;
    }

    /** 查询模型用量（套餐余量实时透传不落库不缓存，plan.md#3.3 /model-usage）。 */
    @GetMapping("/api/model-usage")
    public ResponseEntity<?> getModelUsage(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                           @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            ModelUsage usage = tokenPlanClient.fetchModelUsage();
            return ResponseEntity.ok(usage);
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        } catch (DownstreamServiceException e) {
            return error(503, e.getMessage());
        }
    }

    /** 角色门：仅系统管理员可查看模型用量（REQ-31）；其他任何角色 403、未登录 401（SUPER_ADMIN 豁免角色门）。 */
    private ResponseEntity<Map<String, Object>> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (!hasRole(userRoles, ROLE_SYSTEM_ADMIN)) {
            return error(403, "越权查看模型用量：仅系统管理员可查看（REQ-31、AC-51）");
        }
        return null;
    }

    private static boolean hasRole(String userRoles, String role) {
        if (userRoles == null) {
            return false;
        }
        for (String r : userRoles.split(",")) {
            if (role.equals(r.trim())) {
                return true;
            }
        }
        return false;
    }

    /** 错误体为 ApiError 契约体（plan.md#3.5/§3.6、contracts/api-error.sample.json，T406-⑧），禁止 {"error":msg}。 */
    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        return ResponseEntity.status(status).body(ApiErrors.of(status, message));
    }
}
