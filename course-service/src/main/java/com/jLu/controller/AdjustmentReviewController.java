package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-25][AC-31][AC-32] tasks.md T139/T140 — 专业调整建议查询与评审 API（plan.md#3.3）
// 端点（对外路由套 /api/v1 既有约定）：
//   GET  /adjustments/suggestions（批次/状态/类型筛选、评审进度）401、403
//   GET  /adjustments/suggestions/{id}（依据快照、影响评估、依据充分性）401、403、404
//   POST /adjustments/suggestions/{id}/review（decision、comment、version；采纳单事务状态生效/不采纳；
//        版本防覆盖 409）400、403、404、409
// 角色门（spec.md 用户与角色、INV-15/16 自裁矩阵）：读=TEACHER/PROGRAM_DIRECTOR/AUDITOR；
//   评审=仅 PROGRAM_DIRECTOR（REQ-25 专业负责人评审）；SYSTEM_ADMIN→403（AC-04 系统管理员不提供业务能力）；
//   未登录 401；错误体 {"error":msg}（plan.md#3.6）。
// Controller 范式：薄控制器委托 Service（ArchUnit：Controller 不得直接访问 Mapper/Client）。
import com.jLu.dto.SuggestionReviewRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.SuggestionReviewService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class AdjustmentReviewController {

    private static final String ROLE_TEACHER = "TEACHER";
    private static final String ROLE_PROGRAM_DIRECTOR = "PROGRAM_DIRECTOR";
    private static final String ROLE_AUDITOR = "AUDITOR";
    private static final String ROLE_SYSTEM_ADMIN = "SYSTEM_ADMIN";

    private final SuggestionReviewService suggestionReviewService;

    public AdjustmentReviewController(SuggestionReviewService suggestionReviewService) {
        this.suggestionReviewService = suggestionReviewService;
    }

    /**
     * 查询专业调整建议及本轮评审进度。
     * <p>
     * Implements: [REQ-25][AC-31] 批次/状态/类型筛选 + 本轮（本批次）评审进度（待更新/已生效/不采纳计数）。
     */
    @GetMapping("/adjustments/suggestions")
    public ResponseEntity<?> list(@RequestParam(value = "batchId", required = false) Long batchId,
                                  @RequestParam(value = "status", required = false) String status,
                                  @RequestParam(value = "recommendedType", required = false) String recommendedType,
                                  @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                  @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(suggestionReviewService.listSuggestions(batchId, status, recommendedType));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        }
    }

    /**
     * 查看建议、依据快照及影响。
     * <p>
     * Implements: [REQ-25][AC-31] 依据快照（INV-11）、影响评估、依据充分性（依据不足显式标注）。
     */
    @GetMapping("/adjustments/suggestions/{id}")
    public ResponseEntity<?> detail(@PathVariable("id") long id,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(suggestionReviewService.getSuggestion(id));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /**
     * 专业负责人采纳或不采纳（2026-12-11 裁决：采纳单事务应用建议项变更写入正式实体即生效，版本防覆盖 409）。
     * <p>
     * Implements: [AC-31] 作出采纳或不采纳决定；[AC-32][INV-12] 采纳前正式课程不变，采纳后变更直接生效；
     * plan.md#2.7 版本号防丢失更新。建议项非法/目标悬空/载荷不完整 → 400/404/422，整单回滚不生效。
     */
    @PostMapping("/adjustments/suggestions/{id}/review")
    public ResponseEntity<?> review(@PathVariable("id") long id,
                                    @RequestBody(required = false) SuggestionReviewRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeReview(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(suggestionReviewService.review(id, request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        }
    }

    /** 读角色门：未登录 401；SYSTEM_ADMIN→403；TEACHER/PROGRAM_DIRECTOR/AUDITOR 可读（INV-15/16）；SUPER_ADMIN 豁免角色门。 */
    private ResponseEntity<Map<String, Object>> authorizeRead(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (hasRole(userRoles, ROLE_SYSTEM_ADMIN)) {
            return error(403, "越权查看专业调整建议：系统管理员不提供业务能力（AC-04、INV-15/16）");
        }
        if (!hasRole(userRoles, ROLE_TEACHER) && !hasRole(userRoles, ROLE_PROGRAM_DIRECTOR)
                && !hasRole(userRoles, ROLE_AUDITOR)) {
            return error(403, "越权查看专业调整建议（INV-15/16）");
        }
        return null;
    }

    /** 评审角色门：仅 PROGRAM_DIRECTOR（REQ-25 专业负责人评审）；未登录 401；SUPER_ADMIN 豁免角色门。 */
    private ResponseEntity<Map<String, Object>> authorizeReview(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (!hasRole(userRoles, ROLE_PROGRAM_DIRECTOR)) {
            return error(403, "越权评审专业调整建议：仅专业负责人可采纳或不采纳（REQ-25、INV-15/16）");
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
