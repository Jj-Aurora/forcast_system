package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-22][AC-27][AC-28][INV-06] tasks.md T131/T132 — 技能知识点维护 API
// plan.md#3.3：GET/POST /courses/{id}/knowledge-points（编码、模块、单一名称、目标、tagIds）、
//   PUT /knowledge-points/{id}（知识点资料、版本）；对外路由套 /api/v1 前缀。
// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改直接写正式实体表与标签关联并即时生效
//   （AC-27），不再生成课程更新建议（维护→建议→审批链路裁撤）；标签关联按 tagIds 整体替换。
// 关联标签不存在显式提示（用户裁决 2026-12-04 选项 B）：tagIds 经数据服务存在性校验，
//   不存在/已停用 → 422 点名无效 ID；标签服务不可用 → 503 显式报错，不静默保存（plan.md#1.5）。
// 错误口径（plan.md#3.6，错误体 {"error":msg}）：400 参数格式；401 未登录；403 越权；404 对象不存在；
//   409 版本不匹配/技能点编码重复；422 必填校验失败/标签无效。
// 角色门（spec.md 用户与角色、INV-15/16）：写=TEACHER；读=TEACHER/PROGRAM_DIRECTOR/AUDITOR（自裁）；
//   SYSTEM_ADMIN→403。只做 HTTP 适配（plan.md#2.4），业务规则在 KnowledgePointService。
import com.jLu.dto.KnowledgePointSaveRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.KnowledgePointService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class KnowledgePointController {

    private static final String ROLE_TEACHER = "TEACHER";

    private final KnowledgePointService knowledgePointService;

    public KnowledgePointController(KnowledgePointService knowledgePointService) {
        this.knowledgePointService = knowledgePointService;
    }

    /** 查询课程下的技能知识点页（含关联标签 ID 列表，AC-28 两对象分离）。 */
    @GetMapping("/courses/{id}/knowledge-points")
    public ResponseEntity<?> list(@PathVariable("id") Long id,
                                  @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                  @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(knowledgePointService.listKnowledgePoints(id));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 新建技能知识点及标签关联（保存即生效）。 */
    @PostMapping("/courses/{id}/knowledge-points")
    public ResponseEntity<?> create(@PathVariable("id") Long id,
                                    @RequestBody KnowledgePointSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(knowledgePointService.createKnowledgePoint(id, request, userId));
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

    /** 修改技能知识点及关联（保存即生效；版本不匹配 409）。 */
    @PutMapping("/knowledge-points/{id}")
    public ResponseEntity<?> update(@PathVariable("id") Long id,
                                    @RequestBody KnowledgePointSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(knowledgePointService.updateKnowledgePoint(id, request, userId));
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

    // ---------- 角色门（INV-15/16） ----------

    private ResponseEntity<?> authorizeTeacher(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (!hasRole(userRoles, ROLE_TEACHER)) {
            return error(403, "越权维护技能知识点：仅教师可维护全校课程（REQ-22、INV-15/16）");
        }
        return null;
    }

    private ResponseEntity<?> authorizeRead(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
        }
        if (hasRole(userRoles, "SYSTEM_ADMIN")) {
            return error(403, "越权访问课程数据：系统管理员数据范围为系统配置数据（INV-15/16）");
        }
        if (!hasAnyRole(userRoles, ROLE_TEACHER, "PROGRAM_DIRECTOR", "AUDITOR")) {
            return error(403, "越权访问课程数据（INV-15/16）");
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
