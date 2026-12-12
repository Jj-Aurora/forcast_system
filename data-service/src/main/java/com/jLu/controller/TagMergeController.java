package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-19][AC-46][INV-18] tasks.md T122 — 标签合并 API
// plan.md#3.3：POST /skills/tags/merges（sourceIds、targetId → mergeId、进度状态；400/403/404/409/422）、
//   GET /skills/tags/merges/{mergeId}（合并状态、诊断；403/404）、
//   POST /skills/tags/merges/{mergeId}/retry（版本 → 202 合并状态；403/404/409）。
// 路由 /api/v1 约定；错误体 {"error":msg}；标签治理=数据分析员职责（AC-03/INV-15/16），
//   未登录 401、SYSTEM_ADMIN→403，服务端校验。
// 失败显式（INV-18/plan.md#5.3）：合并步骤失败以合并单 FAILED + 诊断返回，不报告完成、不吞错。
import com.jLu.dto.TagMergeOrderView;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeRetryRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.TagMergeService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/skills/tags/merges")
public class TagMergeController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final TagMergeService tagMergeService;

    public TagMergeController(TagMergeService tagMergeService) {
        this.tagMergeService = tagMergeService;
    }

    /** 创建跨服务标签合并单（按 mergeId 幂等，重复创建返回同一合并单结果）。 */
    @PostMapping("")
    public ResponseEntity<?> create(@RequestBody TagMergeRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            TagMergeOrderView view = tagMergeService.createMerge(request, userId);
            return ResponseEntity.ok(view);
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 查询合并进度/失败原因。 */
    @GetMapping("/{mergeId}")
    public ResponseEntity<?> get(@PathVariable("mergeId") String mergeId,
                                 @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                 @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(tagMergeService.getMerge(mergeId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 幂等重试未完成合并步骤（版本不匹配 → 409；plan.md#3.3 返回 202 合并状态）。 */
    @PostMapping("/{mergeId}/retry")
    public ResponseEntity<?> retry(@PathVariable("mergeId") String mergeId,
                                   @RequestBody TagMergeRetryRequest request,
                                   @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                   @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            TagMergeOrderView view = tagMergeService.retryMerge(
                    mergeId, request == null ? null : request.getVersion(), userId);
            return ResponseEntity.accepted().body(view);
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    // ---------- 角色门（AC-03/INV-15/16） ----------

    private ResponseEntity<?> authorizeDataAnalyst(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (userRoles != null) {
            for (String candidate : userRoles.split(",")) {
                if ("SUPER_ADMIN".equals(candidate.trim())) {
                    return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
                }
            }
        }
        if (userRoles == null) {
            return error(403, "越权维护标准技能标签：仅数据分析员（AC-03/INV-15/16）");
        }
        for (String candidate : userRoles.split(",")) {
            if (ROLE_DATA_ANALYST.equals(candidate.trim())) {
                return null;
            }
        }
        return error(403, "越权维护标准技能标签：仅数据分析员（AC-03/INV-15/16）");
    }

    private static ResponseEntity<?> error(int status, String message) {
        Map<String, Object> body = new HashMap<String, Object>();
        body.putAll(ApiErrors.of(status, message == null ? "" : message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
