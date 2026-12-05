package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-21][AC-27][INV-12] tasks.md T129/T130 — 课程体系/课程/模块维护 API
// plan.md#3.3：GET/POST /curricula、GET/POST /curricula/{id}/courses、GET/PUT /courses/{id}、
//   POST /courses/{id}/modules；对外路由套 /api/v1 前缀（对齐 data-service SkillTagController 既有约定）。
// 维护→建议→审批链路（plan.md#3.3 附注）：基础维护端点不修改已正式生效内容，新建/修改均以课程更新
//   建议（PENDING）进入审批流，专业负责人审批后生效（T141/T142）。
// 错误口径（plan.md#3.6，错误体 {"error":msg}）：400 参数格式；401 未登录；403 越权；
//   404 对象不存在；409 唯一键重复/重复提交/版本不匹配；422 必填校验失败（AC-27 不静默保存）。
// 角色门（spec.md 用户与角色、INV-15/16）：写=TEACHER（教师维护全校课程）；
//   读=TEACHER/PROGRAM_DIRECTOR/AUDITOR（自裁，INV-15 审计员只读）；SYSTEM_ADMIN→403。
// 只做 HTTP 适配（plan.md#2.4），业务规则在 CurriculumService。
import com.jLu.dto.CourseModuleSaveRequest;
import com.jLu.dto.CourseSaveRequest;
import com.jLu.dto.CurriculumSaveRequest;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.CurriculumService;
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
public class CurriculumController {

    private static final String ROLE_TEACHER = "TEACHER";

    private final CurriculumService curriculumService;

    public CurriculumController(CurriculumService curriculumService) {
        this.curriculumService = curriculumService;
    }

    /** 查询已生效课程体系（按学年+版本号可选筛选）。 */
    @GetMapping("/curricula")
    public ResponseEntity<?> list(@RequestParam(value = "academicYear", required = false) String academicYear,
                                  @RequestParam(value = "versionNo", required = false) String versionNo,
                                  @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                  @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        return ResponseEntity.ok(curriculumService.listCurricula(academicYear, versionNo));
    }

    /** 新建课程体系（=课程更新建议，待审批）。 */
    @PostMapping("/curricula")
    public ResponseEntity<?> create(@RequestBody CurriculumSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.createCurriculum(request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 查询课程体系下的课程页。 */
    @GetMapping("/curricula/{id}/courses")
    public ResponseEntity<?> listCourses(@PathVariable("id") Long id,
                                         @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                         @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.listCourses(id));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 新建课程（=课程更新建议，待审批）。 */
    @PostMapping("/curricula/{id}/courses")
    public ResponseEntity<?> createCourse(@PathVariable("id") Long id,
                                          @RequestBody CourseSaveRequest request,
                                          @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                          @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.createCourse(id, request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 查看课程详情。 */
    @GetMapping("/courses/{id}")
    public ResponseEntity<?> getCourse(@PathVariable("id") Long id,
                                       @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                       @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.getCourse(id));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 修改课程（=课程更新建议，待审批；版本不匹配 409）。 */
    @PutMapping("/courses/{id}")
    public ResponseEntity<?> updateCourse(@PathVariable("id") Long id,
                                          @RequestBody CourseSaveRequest request,
                                          @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                          @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.updateCourse(id, request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 新建课程内模块（=课程更新建议，待审批）。 */
    @PostMapping("/courses/{id}/modules")
    public ResponseEntity<?> createModule(@PathVariable("id") Long id,
                                          @RequestBody CourseModuleSaveRequest request,
                                          @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                          @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.createModule(id, request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        }
    }

    // ---------- 角色门（INV-15/16） ----------

    private ResponseEntity<?> authorizeTeacher(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (!hasRole(userRoles, ROLE_TEACHER)) {
            return error(403, "越权维护课程：仅教师可维护全校课程（REQ-21、INV-15/16）");
        }
        return null;
    }

    private ResponseEntity<?> authorizeRead(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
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
