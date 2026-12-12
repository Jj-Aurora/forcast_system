package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-10][AC-15][INV-04][AC-03] tasks.md T123/T124 — 目标企业清单维护 API
// plan.md#3.3：GET/POST /enterprises/targets（查询/手工新增目标企业）、DELETE /enterprises/targets/{id}
//   （删除目标企业并留审计：版本；400/403/404/409）、POST /enterprises/targets/imports
//   （Excel 批量维护：multipart file → 保存结果、失败明细；400/403/413/415/422）。
// 路由 /api/v1 约定（与 SkillTagController 同口径）；错误体 {"error":msg}。
// 角色门（spec.md 用户与角色、AC-03/INV-15/16）：新增/删除/导入仅数据分析员（服务端校验，
//   SYSTEM_ADMIN→403、未登录 401）；清单查询开放业务角色（教师/数据分析员/专业负责人/审计员）。
// 只做 HTTP 适配（plan.md#2.4），业务规则在 TargetEnterpriseService；
// 软数智云归属无任何人工修正入口（INV-04）：本控制器不接收归属字段。
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.dto.TargetEnterpriseSaveRequest;
import com.jLu.service.TargetEnterpriseService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/enterprises/targets")
public class TargetEnterpriseController {

    private static final String ROLE_DATA_ANALYST = "DATA_ANALYST";

    private final TargetEnterpriseService targetEnterpriseService;

    public TargetEnterpriseController(TargetEnterpriseService targetEnterpriseService) {
        this.targetEnterpriseService = targetEnterpriseService;
    }

    /** 目标企业清单查询（keyword=企业名模糊）。 */
    @GetMapping("")
    public ResponseEntity<?> list(@RequestParam(value = "keyword", required = false) String keyword,
                                  @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                  @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeBusinessRole(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(targetEnterpriseService.listTargets(keyword));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        }
    }

    /** 手工新增目标企业（仅数据分析员；软数智云归属由 AI 异步判定，INV-04 无修正入口）。 */
    @PostMapping("")
    public ResponseEntity<?> create(@RequestBody TargetEnterpriseSaveRequest request,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(targetEnterpriseService.createTarget(request, userId));
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** 带版本删除目标企业并留审计（仅数据分析员；版本不匹配 → 409 防覆盖）。 */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") Long id,
                                    @RequestParam(value = "version", required = false) String version,
                                    @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                    @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        try {
            targetEnterpriseService.deleteTarget(id, version, userId);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        }
    }

    /** Excel 批量维护目标企业（仅数据分析员；返回保存结果与逐行失败明细）。 */
    @PostMapping("/imports")
    public ResponseEntity<?> importExcel(@RequestParam(value = "file", required = false) MultipartFile file,
                                         @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                         @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<?> denied = authorizeDataAnalyst(userId, userRoles);
        if (denied != null) {
            return denied;
        }
        if (file == null || file.isEmpty()) {
            return error(400, "导入文件必填（plan.md#3.3 multipart file）");
        }
        String fileName = file.getOriginalFilename();
        String lower = fileName == null ? "" : fileName.toLowerCase();
        if (!lower.endsWith(".xlsx") && !lower.endsWith(".xls")) {
            return error(415, "仅支持 Excel 文件（.xlsx/.xls）：" + fileName);
        }
        try {
            return ResponseEntity.ok(
                    targetEnterpriseService.importTargets(fileName, file.getInputStream(), userId));
        } catch (IOException e) {
            return error(400, "导入文件读取失败：" + e.getMessage());
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(422, e.getMessage());
        }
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
            return error(403, "越权维护目标企业清单：仅数据分析员（AC-03/INV-15/16）");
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
            return error(403, "越权访问目标企业清单：系统管理员数据范围为系统配置数据（INV-15/16）");
        }
        if (!hasAnyRole(userRoles, "TEACHER", ROLE_DATA_ANALYST, "PROGRAM_DIRECTOR", "AUDITOR")) {
            return error(403, "越权访问目标企业清单（INV-15/16）");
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
