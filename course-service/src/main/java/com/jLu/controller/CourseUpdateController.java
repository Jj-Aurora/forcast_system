package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-26][AC-32][AC-33][AC-34][INV-12] tasks.md T141/T142 — 课程更新建议提交/审批 API
// 端点（plan.md#3.3，对外路由套 /api/v1 既有约定）：
//   GET  /course-updates（查询）401、403
//   POST /course-updates（教师提交，创建即提交→PENDING）400、403、404、422
//   GET  /course-updates/{id}（详情含变更项）401、403、404
//   PUT  /course-updates/{id}（修改可编辑或驳回稿：变更项、版本）400、403、404、409、422
//   POST /course-updates/{id}/submission（驳回后重新提交）400、403、404、409
//   POST /course-updates/{id}/abandonment（放弃已驳回建议）400、403、404、409
//   POST /course-updates/{id}/approval（决定=通过/驳回、意见、version；通过单事务生效/驳回退回教师）
//        400、403、404、409、422
// 角色门（spec.md 用户与角色、INV-15/16）：创建/修改/提交/放弃=TEACHER；审批=仅 PROGRAM_DIRECTOR
//   （REQ-26 专业负责人最终审批）；读=TEACHER/PROGRAM_DIRECTOR/AUDITOR；SYSTEM_ADMIN→403（AC-04）；
//   未登录 401；错误体 {"error":msg}（plan.md#3.6）。
// Controller 范式：薄控制器委托 Service（ArchUnit：Controller 不得直接访问 Mapper/Client）。
import com.jLu.dto.CourseUpdateActionRequest;
import com.jLu.dto.CourseUpdateApprovalRequest;
import com.jLu.dto.CourseUpdateSaveRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.CourseUpdateService;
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
@RequestMapping("/api/v1")
public class CourseUpdateController {

    private static final String ROLE_TEACHER = "TEACHER";
    private static final String ROLE_PROGRAM_DIRECTOR = "PROGRAM_DIRECTOR";
    private static final String ROLE_AUDITOR = "AUDITOR";
    private static final String ROLE_SYSTEM_ADMIN = "SYSTEM_ADMIN";

    private final CourseUpdateService courseUpdateService;

    public CourseUpdateController(CourseUpdateService courseUpdateService) {
        this.courseUpdateService = courseUpdateService;
    }

    /** 查询课程更新建议（状态可筛选）。 */
    @GetMapping("/course-updates")
    public ResponseEntity<?> list(@RequestParam(value = "status", required = false) String status,
                                  @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                  @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.listSuggestions(status));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        }
    }

    /** 教师提交课程更新建议（创建即提交→PENDING）。 */
    @PostMapping("/course-updates")
    public ResponseEntity<?> create(@RequestBody(required = false) CourseUpdateSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.createSuggestion(request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        }
    }

    /** 查看课程更新建议详情（含变更项）。 */
    @GetMapping("/course-updates/{id}")
    public ResponseEntity<?> detail(@PathVariable("id") long id,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.getSuggestion(id));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 修改可编辑或驳回稿的变更项（版本不匹配 409）。 */
    @PutMapping("/course-updates/{id}")
    public ResponseEntity<?> update(@PathVariable("id") long id,
                                    @RequestBody(required = false) CourseUpdateSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.updateSuggestion(id, request));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        }
    }

    /** 驳回后重新提交（REJECTED→PENDING）。 */
    @PostMapping("/course-updates/{id}/submission")
    public ResponseEntity<?> submit(@PathVariable("id") long id,
                                    @RequestBody(required = false) CourseUpdateActionRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.submitSuggestion(id, request));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 放弃已驳回建议（REJECTED→ABANDONED）。 */
    @PostMapping("/course-updates/{id}/abandonment")
    public ResponseEntity<?> abandon(@PathVariable("id") long id,
                                     @RequestBody(required = false) CourseUpdateActionRequest request,
                                     @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                     @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.abandonSuggestion(id, request));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /**
     * 专业负责人最终审批（通过单事务生效/驳回退回教师，版本防覆盖 409）。
     * <p>
     * Implements: [AC-32][INV-12] 审批通过前正式课程不变；[AC-33] 驳回退回教师可修改重提或放弃。
     */
    @PostMapping("/course-updates/{id}/approval")
    public ResponseEntity<?> approve(@PathVariable("id") long id,
                                     @RequestBody(required = false) CourseUpdateApprovalRequest request,
                                     @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                     @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorizeApprove(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(courseUpdateService.approveSuggestion(id, request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        }
    }

    // ---------- 角色门（INV-15/16） ----------

    /** 读角色门：TEACHER/PROGRAM_DIRECTOR/AUDITOR；SYSTEM_ADMIN→403；未登录 401。 */
    private ResponseEntity<Map<String, Object>> authorizeRead(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, ROLE_SYSTEM_ADMIN)) {
            return error(403, "越权查看课程更新建议：系统管理员不提供业务能力（AC-04、INV-15/16）");
        }
        if (!hasAnyRole(userRoles, ROLE_TEACHER, ROLE_PROGRAM_DIRECTOR, ROLE_AUDITOR)) {
            return error(403, "越权查看课程更新建议（INV-15/16）");
        }
        return null;
    }

    /** 写角色门：仅 TEACHER（教师提交/修改/重提/放弃）。 */
    private ResponseEntity<Map<String, Object>> authorizeTeacher(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (!hasRole(userRoles, ROLE_TEACHER)) {
            return error(403, "越权操作课程更新建议：仅教师可提交/修改/重提/放弃（REQ-26、INV-15/16）");
        }
        return null;
    }

    /** 审批角色门：仅 PROGRAM_DIRECTOR（REQ-26 专业负责人最终审批）。 */
    private ResponseEntity<Map<String, Object>> authorizeApprove(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (!hasRole(userRoles, ROLE_PROGRAM_DIRECTOR)) {
            return error(403, "越权审批课程更新建议：仅专业负责人可最终审批（REQ-26、INV-15/16）");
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

    /** 错误体 {"error":msg}（plan.md#3.6）。 */
    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        Map<String, Object> body = new HashMap<String, Object>();
        body.putAll(ApiErrors.of(status, message == null ? "" : message)); // T406-⑧ ApiError 契约体
        return ResponseEntity.status(status).body(body);
    }
}
