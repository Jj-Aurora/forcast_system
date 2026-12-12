package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-07][REQ-08][AC-36][AC-45][INV-17] tasks.md T097/T098 — 分析重试 API
// plan.md#3.3 POST /imports/{id}/analysis（仅重试失败任务的失败/未完成AI环节，202 打标任务集合，403/404/409）
// 重试仅重置失败/未完成环节（AC-45），成功结果保持不变；不伪装成功、不重复创建记录（INV-17）。
// 202 响应体=打标任务集合（TaggingTaskViewBuilder 复用，T093/T098 同一视图口径）。
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5 Role=DATA_ANALYST），未登录 401、越权 403。
// plan.md#3.3"版本"列与既有确认 API（T074）同口径：当前不做强版本校验（既有先例，备注 tasks.md）。
import com.jLu.dto.TaggingTaskView;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AiTaggingOrchestrationService;
import com.jLu.service.support.TaggingTaskViewBuilder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/imports")
public class ImportAnalysisController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final AiTaggingOrchestrationService orchestrationService;
    private final TaggingTaskViewBuilder taggingTaskViewBuilder;

    public ImportAnalysisController(AiTaggingOrchestrationService orchestrationService,
                                    TaggingTaskViewBuilder taggingTaskViewBuilder) {
        this.orchestrationService = orchestrationService;
        this.taggingTaskViewBuilder = taggingTaskViewBuilder;
    }

    @PostMapping("/{id}/analysis")
    public ResponseEntity<?> retryAnalysis(@PathVariable("id") Long id,
                                           @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                           @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            orchestrationService.retryFailedAnalysis(id);
            List<TaggingTaskView> views = taggingTaskViewBuilder.listByTask(id);
            return ResponseEntity.accepted().body(views);
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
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
