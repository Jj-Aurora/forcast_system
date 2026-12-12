package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-05][REQ-07][AC-41] tasks.md T406-⑤ — plan.md#3.3 POST /imports/{id}/confirmation
// 数据分析员确认或修正映射，同步校验判重并转为已处理，随后自动启动分析（plan.md#3.3 原文）；
// 请求=映射项、版本（"版本"沿用 T074/T098 先例：接受但不强校验，备注 tasks.md）；
// 响应=已处理状态 {"importStatus":"PROCESSED"}（分析任务由系统后续启动）。
// 状态码矩阵 plan.md#3.3：400（mappings 缺失/映射项重复来源/表外来源/与文件表头不一致）、401/403（角色门）、
// 404/409（任务不存在/非待处理/映射缓存版本冲突）、422（必填字段无法映射且放弃，plan.md#2.3 待处理→失败）。
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员（plan.md#3.5 Role=DATA_ANALYST），未登录 401、越权 403。
import com.jLu.dto.ImportConfirmationRequest;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AiTaggingOrchestrationService;
import com.jLu.service.ImportConfirmationService;
import com.jLu.service.support.MappingCacheStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/imports")
public class ImportConfirmationController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final ImportConfirmationService confirmationService;
    private final AiTaggingOrchestrationService orchestrationService;

    public ImportConfirmationController(ImportConfirmationService confirmationService,
                                        AiTaggingOrchestrationService orchestrationService) {
        this.confirmationService = confirmationService;
        this.orchestrationService = orchestrationService;
    }

    /**
     * 人工确认（plan.md#3.3）：确认或修正映射，同步校验判重并转为已处理，随后自动启动分析。
     * Implements: [REQ-05][REQ-07][AC-41] — 确认动作内同步完成校验判重（REQ-07 流程）
     */
    @PostMapping("/{id}/confirmation")
    public ResponseEntity<?> confirmImport(@PathVariable("id") Long id,
                                           @RequestBody ImportConfirmationRequest body,
                                           @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                           @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        if (body == null || body.getMappings() == null) {
            return error(400, "mappings 不可为 null（plan.md#3.3 确认请求=映射项、版本）");
        }
        try {
            ImportConfirmationService.ConfirmationOutcome outcome =
                    confirmationService.confirmImport(id, body.getMappings(), userId, userRoles);
            if (outcome == ImportConfirmationService.ConfirmationOutcome.REQUIRED_FIELDS_UNMAPPED) {
                // plan.md#2.3 待处理→失败：必填字段无法映射且用户放弃（REQ-07 公司、岗位必填），任务已转失败
                return error(422, "必填字段无法映射且已放弃：最终映射缺少公司/岗位（REQ-07），导入任务转为失败");
            }
            // plan.md#3.3"随后自动启动分析"（PROCESSED→ANALYZING+打标子任务）；响应仍报已处理状态
            orchestrationService.startAnalysis(id);
            Map<String, Object> resp = new HashMap<>();
            resp.put("importStatus", "PROCESSED");
            return ResponseEntity.ok(resp);
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (MappingCacheStore.VersionConflictException e) {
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
