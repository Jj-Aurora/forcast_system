package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-21][AC-27][INV-12] tasks.md T129/T130 — 课程体系/课程/模块维护 API
// Implements: [REQ-21][AC-52] tasks.md T513 — 课程体系删除（软删除，仅限无课程体系）
// plan.md#3.3：GET/POST /curricula、DELETE /curricula/{id}（AC-52 软删除）、GET/POST /curricula/{id}/courses、
//   GET/PUT /courses/{id}、POST /courses/{id}/modules；对外路由套 /api/v1 前缀（对齐 data-service SkillTagController 既有约定）。
// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改直接写正式实体表并即时生效（AC-27），
//   不再生成课程更新建议（维护→建议→审批链路裁撤）。
// 错误口径（plan.md#3.6，错误体 {"error":msg}）：400 参数格式；401 未登录；403 越权；
//   404 对象不存在；409 唯一键重复/版本不匹配；422 必填校验失败（AC-27 不静默保存）。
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
import org.springframework.web.bind.annotation.DeleteMapping;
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

    /** 新建课程体系（保存即生效）。 */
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

    /**
     * 删除课程体系接口（软删除，AC-52）。
     *
     * <p>用途：教师删除误建/不再使用的课程体系；软删除置已删除状态，数据保留可追溯，仅限体系下无课程。</p>
     *
     * @param id        课程体系 ID（路径参数）
     * @param userId    当前登录用户 ID（网关注入头）
     * @param userRoles 当前登录用户角色（网关注入头，写操作仅 TEACHER）
     * @return 成功 204 无响应体；403 非教师、404 不存在/已删除、409 体系下仍有课程
     */
    @DeleteMapping("/curricula/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") Long id,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeTeacher(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            curriculumService.deleteCurriculum(id);
            return ResponseEntity.noContent().build();
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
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

    /** 新建课程（保存即生效）。 */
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

    /**
     * 查询课程内模块列表接口。
     *
     * <p>用途：课程详情展示「课程模块」区（采纳建议后模块可见性），
     * 返回该课程下全部模块（moduleName/sortNo/isNew）。</p>
     *
     * @param id        课程 ID
     * @param userId    当前登录用户 ID（X-User-Id）
     * @param userRoles 当前登录用户角色（X-User-Roles，逗号分隔）
     * @return 统一返回结构，data 为模块视图列表（CourseModuleView[]）；课程不存在 404
     */
    @GetMapping("/courses/{id}/modules")
    public ResponseEntity<?> listModules(@PathVariable("id") Long id,
                                         @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                         @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeRead(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(curriculumService.listModules(id));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 修改课程（保存即生效；版本不匹配 409）。 */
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

    /** 新建课程内模块（保存即生效）。 */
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
        if (hasRole(userRoles, "SUPER_ADMIN")) {
            return null; // 超级管理员不受角色功能划分限制（spec.md#用户与角色，2026-12-08 实现）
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
