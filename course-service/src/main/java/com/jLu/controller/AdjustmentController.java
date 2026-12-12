package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-24][AC-30] tasks.md T138 — 专业调整建议生成端点
// 端点：POST /api/v1/adjustments/suggestions/generation（plan.md#3.3 课程服务基于数据快照生成建议，
//   202 AI 任务；对外路由套 /api/v1 既有约定）。
// 角色门（spec.md 用户与角色、INV-15/16）：生成=教师发起（REQ-24 触发条件），本组生成端点允许
//   TEACHER/PROGRAM_DIRECTOR（自裁）；未登录 401；SYSTEM_ADMIN→403（AC-04 系统管理员不提供业务能力）；
//   审计员只读→403。请求头 X-User-Id/X-User-Roles（plan.md 身份上下文契约）。
// 失败显式映射（plan.md#3.6，错误体 {"error":msg}）：400 参数非法 / 404 体系不存在 /
//   422 生成校验失败（数据不足、10~14 条、范围越界）/ 503 远程服务不可用（快照或 AI）。
// Controller 范式：薄控制器委托 Service（ArchUnit：Controller 不得直接访问 Mapper/Client）。
import com.jLu.dto.SuggestionGenerationRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.service.SuggestionGenerationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class AdjustmentController {

    private static final String ROLE_TEACHER = "TEACHER";
    private static final String ROLE_PROGRAM_DIRECTOR = "PROGRAM_DIRECTOR";
    private static final String ROLE_SYSTEM_ADMIN = "SYSTEM_ADMIN";

    private final SuggestionGenerationService suggestionGenerationService;

    public AdjustmentController(SuggestionGenerationService suggestionGenerationService) {
        this.suggestionGenerationService = suggestionGenerationService;
    }

    /**
     * 发起专业调整建议生成（202 AI 任务）。
     * <p>
     * Implements: [REQ-24][AC-30] 生成参数=目标课程体系（学年+版本号）+分析依据周期（可多季度合并）
     * +建议范围+补充说明；每次生成 10~14 条，不足或超范围显式暴露。
     */
    @PostMapping("/adjustments/suggestions/generation")
    public ResponseEntity<?> generate(@RequestBody SuggestionGenerationRequest request,
                                      @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                      @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.accepted().body(suggestionGenerationService.generate(request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        }
    }

    /** 角色门：未登录 401；SYSTEM_ADMIN/审计员等非生成角色 403（INV-15/16）；SUPER_ADMIN 豁免角色门。 */
    private ResponseEntity<Map<String, Object>> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (hasRole(userRoles, ROLE_SYSTEM_ADMIN)) {
            return error(403, "越权发起专业调整建议生成：系统管理员不提供业务能力（AC-04、INV-15/16）");
        }
        if (!hasRole(userRoles, ROLE_TEACHER) && !hasRole(userRoles, ROLE_PROGRAM_DIRECTOR)) {
            return error(403, "越权发起专业调整建议生成（INV-15/16）");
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

    /** 错误体 {"error":msg}（plan.md#3.6）。 */
    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        Map<String, Object> body = new HashMap<String, Object>();
        body.putAll(ApiErrors.of(status, message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
