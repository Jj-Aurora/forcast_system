package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-19][AC-25][AC-46][AC-03] tasks.md T120 — 标准技能标签维护 API
// plan.md#3.3：GET/POST /skills/tags（查询/新增标准技能标签，分类、名称等）、
//   PUT /skills/tags/{id}（修改可用标准标签基础信息：标签资料、版本；400/403/404/409）。
// 路由 /api/v1 约定（与 DashboardController 同口径）；错误体 {"error":msg}；
// 角色门（spec.md 用户与角色、AC-03/INV-15/16）：新增/修改仅限数据分析员（服务端校验，
//   SYSTEM_ADMIN→403、未登录 401）；查询开放业务角色（教师/数据分析员/专业负责人/审计员）。
// 只做 HTTP 适配（plan.md#2.4），业务规则在 SkillTagAdminService；标签维护写本地审计（INV-18）。
import com.jLu.dto.SkillTagSaveRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.SkillTagAdminService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/skills/tags")
public class SkillTagController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final SkillTagAdminService skillTagAdminService;

    public SkillTagController(SkillTagAdminService skillTagAdminService) {
        this.skillTagAdminService = skillTagAdminService;
    }

    /** 标准技能标签列表/查询（keyword=标签名模糊、category=分类精确）。 */
    @GetMapping("")
    public ResponseEntity<?> list(@RequestParam(value = "keyword", required = false) String keyword,
                                  @RequestParam(value = "category", required = false) String category,
                                  @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                  @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeBusinessRole(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(skillTagAdminService.listTags(keyword, category));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        }
    }

    /** 新增标准技能标签（仅数据分析员）。 */
    @PostMapping("")
    public ResponseEntity<?> create(@RequestBody SkillTagSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(skillTagAdminService.createTag(request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 修改可用标准技能标签基础信息（仅数据分析员；版本不匹配 → 409 防覆盖）。 */
    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable("id") Long id,
                                    @RequestBody SkillTagSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(skillTagAdminService.updateTag(id, request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 映射追溯（plan.md#3.3 GET /skills/tags/mappings）：原始标签→标准技能标签映射行（含待映射）。 */
    @GetMapping("/mappings")
    public ResponseEntity<?> listMappings(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                          @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeBusinessRole(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(skillTagAdminService.listTagMappings());
    }

    /** 审计留痕（plan.md#3.3 GET /skills/tags/audit）：标签治理操作审计行（INV-18 合并审计可回查合并单）。 */
    @GetMapping("/audit")
    public ResponseEntity<?> listAudit(@RequestHeader(value = "X-User-Id", required = false) Long userId,
                                       @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeBusinessRole(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(skillTagAdminService.listTagAuditRecords());
    }

    // ---------- 角色门（AC-03/INV-15/16） ----------

    private ResponseEntity<?> authorizeDataAnalyst(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (!hasRole(userRoles, ROLE_DATA_ANALYST)) {
            return error(403, "越权维护标准技能标签：仅数据分析员（AC-03/INV-15/16）");
        }
        return null;
    }

    private ResponseEntity<?> authorizeBusinessRole(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (hasRole(userRoles, "SYSTEM_ADMIN")) {
            return error(403, "越权访问标准技能标签：系统管理员数据范围为系统配置数据（INV-15/16）");
        }
        if (!hasAnyRole(userRoles, "TEACHER", ROLE_DATA_ANALYST, "PROGRAM_DIRECTOR", "AUDITOR")) {
            return error(403, "越权访问标准技能标签（INV-15/16）");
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
