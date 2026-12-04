package com.jLu.controller;

// Implements: [REQ-27][AC-35] tasks.md T134 — 课程匹配 API
// GET /api/v1/analysis/course-matching（plan.md#3.3：按标准标签分析课程覆盖与缺口，filter、课程体系可选
// → 覆盖、缺口、数据充分性；状态码 400、403、503）。
// 路由套既有 /api/v1/analysis 约定（与 JobDemandController 同口径）；角色门与错误体同 JobDemandController
// （业务查询四角色放行，SYSTEM_ADMIN 403，未登录 401，INV-15/16）。
// 远程（课程服务覆盖快照）失败 → 整体显式不可用 503，不伪造覆盖/缺口结论（plan.md#1.5/2.6）；
// 缺口=筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签（AC-35，与"课程未覆盖标签"方向相反，plan.md#1.3）。
// Controller 只做 HTTP 适配，业务口径在 CourseMatchingService（包依赖规则：Controller 不直访 Mapper/Client）。
import com.jLu.dto.AnalysisFilter;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.service.CourseMatchingService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/analysis")
public class CourseMatchingController {

    private final CourseMatchingService courseMatchingService;

    public CourseMatchingController(CourseMatchingService courseMatchingService) {
        this.courseMatchingService = courseMatchingService;
    }

    @GetMapping("/course-matching")
    public ResponseEntity<?> courseMatching(@RequestParam(value = "from", required = false) String from,
                                            @RequestParam(value = "to", required = false) String to,
                                            @RequestParam(value = "enterpriseNames", required = false) List<String> enterpriseNames,
                                            @RequestParam(value = "cities", required = false) List<String> cities,
                                            @RequestParam(value = "jobNames", required = false) List<String> jobNames,
                                            @RequestParam(value = "standardTagIds", required = false) List<String> standardTagIds,
                                            @RequestParam(value = "curriculumId", required = false) Long curriculumId,
                                            @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorize(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(from);
        filter.setTo(to);
        filter.setEnterpriseNames(enterpriseNames);
        filter.setCities(cities);
        filter.setJobNames(jobNames);
        filter.setStandardTagIds(standardTagIds);
        try {
            return ResponseEntity.ok(courseMatchingService.buildCourseMatching(filter, curriculumId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (RemoteServiceUnavailableException e) {
            return error(503, e.getMessage());
        }
    }

    private ResponseEntity<?> authorize(Long userId, String userRoles) {
        if (userId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (hasRole(userRoles, "SYSTEM_ADMIN")) {
            return error(403, "越权访问业务看板：系统管理员数据范围为系统配置数据（INV-15/16）");
        }
        if (!hasAnyRole(userRoles, "TEACHER", "DATA_ANALYST", "PROGRAM_DIRECTOR", "AUDITOR")) {
            return error(403, "越权访问业务看板（INV-15/16）");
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
        body.put("error", message == null ? "" : message);
        return ResponseEntity.status(status).body(body);
    }
}
