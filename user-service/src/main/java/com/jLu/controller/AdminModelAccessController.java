package com.jLu.controller;

// T514 [REQ-32] [AC-53] 模型接入登记 API（plan.md#3.3）：
// - GET  /api/v1/admin/models            → 台账查询
// - POST /api/v1/admin/models            → 新增登记（API Key 不入库，仅提示运维写入 ai-service 环境变量）
// - PUT  /api/v1/admin/models/{id}       → 编辑登记（版本防并发覆盖）
// - PUT  /api/v1/admin/models/{id}/status → 启停用（软状态，不物理删除）
// 角色门（INV-16）：仅系统管理员（SUPER_ADMIN 豁免），未登录 401、越权 403；响应不含任何密钥字段。
import com.jLu.entity.RoleCode;
import com.jLu.exception.ApiErrors;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AdminModelAccessService;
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

/**
 * AdminModelAccessController — 模型接入登记管理 API。
 * Implements: [REQ-32][AC-53] — tasks.md T514
 *
 * @author jLU
 * @date 2026-12-12
 */
@RestController
@RequestMapping("/api/v1/admin/models")
public class AdminModelAccessController {

    private final AdminModelAccessService modelAccessService;

    public AdminModelAccessController(AdminModelAccessService modelAccessService) {
        this.modelAccessService = modelAccessService;
    }

    /**
     * 查询模型接入登记台账接口。
     *
     * <p>用途：系统管理员查看全部模型接入登记（名称/服务商/接入方式/BaseURL/状态/备注/版本），不含 API Key。</p>
     *
     * @param operatorId 操作人 ID（网关注入 X-User-Id）
     * @param userRoles  操作人角色（网关注入 X-User-Roles）
     * @return 统一返回结构，items 为台账视图列表（id 为字符串）
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listModels(
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorize(operatorId, userRoles);
        if (denied != null) {
            return denied;
        }
        Map<String, Object> body = new HashMap<>();
        body.put("items", modelAccessService.listModels());
        return ResponseEntity.ok(body);
    }

    /**
     * 新增模型接入登记接口。
     *
     * <p>用途：登记模型接入元数据；API Key 不入库（由 ai-service 环境变量持有），请求中的 apiKey 字段被忽略。</p>
     *
     * @param body       请求体（modelName、provider、accessMode、baseUrl、remark）
     * @param operatorId 操作人 ID
     * @param userRoles  操作人角色
     * @return 统一返回结构，data 为新登记视图
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> createModel(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorize(operatorId, userRoles);
        if (denied != null) {
            return denied;
        }
        String modelName = text(body, "modelName");
        String provider = text(body, "provider");
        if (modelName == null || modelName.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(singleErr("modelName 不可为空"));
        }
        if (provider == null || provider.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(singleErr("provider 不可为空"));
        }
        try {
            Map<String, Object> view = modelAccessService.createModel(
                    modelName, provider, text(body, "accessMode"),
                    text(body, "baseUrl"), text(body, "remark"), operatorId);
            return ResponseEntity.ok(view);
        } catch (BusinessValidationException | StateConflictException ex) {
            return mapDomainError(ex);
        }
    }

    /**
     * 编辑模型接入登记接口（版本防并发覆盖）。
     *
     * <p>用途：修改登记元数据；请求体必须携带 version，版本不符显式 409。</p>
     *
     * @param id   登记 ID
     * @param body 请求体（modelName、provider、accessMode、baseUrl、remark、version）
     * @return 统一返回结构，data 为更新后视图
     */
    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> updateModel(
            @PathVariable("id") Long id,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorize(operatorId, userRoles);
        if (denied != null) {
            return denied;
        }
        Long version = longValue(body, "version");
        if (version == null) {
            return ResponseEntity.badRequest().body(singleErr("version 不可为空（plan.md#3.3 版本防并发覆盖）"));
        }
        try {
            Map<String, Object> view = modelAccessService.updateModel(id,
                    text(body, "modelName"), text(body, "provider"), text(body, "accessMode"),
                    text(body, "baseUrl"), text(body, "remark"), version, operatorId);
            return ResponseEntity.ok(view);
        } catch (BusinessValidationException | ResourceNotFoundException | StateConflictException ex) {
            return mapDomainError(ex);
        }
    }

    /**
     * 启用/停用模型接入登记接口（软状态，不物理删除）。
     *
     * <p>用途：切换登记状态（1 启用 / 0 停用）；请求体必须携带 status 与 version。</p>
     *
     * @param id   登记 ID
     * @param body 请求体（status、version）
     * @return 统一返回结构，data 为更新后视图
     */
    @PutMapping("/{id}/status")
    public ResponseEntity<Map<String, Object>> updateStatus(
            @PathVariable("id") Long id,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        ResponseEntity<Map<String, Object>> denied = authorize(operatorId, userRoles);
        if (denied != null) {
            return denied;
        }
        Long version = longValue(body, "version");
        Long status = longValue(body, "status");
        if (version == null) {
            return ResponseEntity.badRequest().body(singleErr("version 不可为空（plan.md#3.3 版本防并发覆盖）"));
        }
        if (status == null) {
            return ResponseEntity.badRequest().body(singleErr("status 不可为空（1 启用 / 0 停用）"));
        }
        try {
            Map<String, Object> view = modelAccessService.updateStatus(id, status.intValue(), version, operatorId);
            return ResponseEntity.ok(view);
        } catch (BusinessValidationException | ResourceNotFoundException | StateConflictException ex) {
            return mapDomainError(ex);
        }
    }

    /** 领域异常 → HTTP 状态映射（400/404/409），失败显式 */
    private static ResponseEntity<Map<String, Object>> mapDomainError(RuntimeException ex) {
        if (ex instanceof StateConflictException) {
            return error(409, ex.getMessage());
        }
        if (ex instanceof ResourceNotFoundException) {
            return error(404, ex.getMessage());
        }
        return error(400, ex.getMessage());
    }

    /** 角色门：仅系统管理员（SUPER_ADMIN 豁免），未登录 401、越权 403 */
    private static ResponseEntity<Map<String, Object>> authorize(Long operatorId, String userRoles) {
        if (operatorId == null) {
            return error(401, "未登录或身份校验未通过（plan.md#3.6）");
        }
        if (userRoles != null) {
            for (String role : userRoles.split(",")) {
                if (RoleCode.SYSTEM_ADMIN.getCode().equals(role.trim())
                        || RoleCode.SUPER_ADMIN.getCode().equals(role.trim())) {
                    return null;
                }
            }
        }
        return error(403, "越权访问模型接入登记：仅系统管理员（INV-16）");
    }

    /** 请求体字符串字段读取（缺失/空白→null） */
    private static String text(Map<String, Object> body, String key) {
        Object raw = (body == null) ? null : body.get(key);
        return (raw instanceof String) ? (String) raw : null;
    }

    /** 请求体数值字段读取（Long） */
    private static Long longValue(Map<String, Object> body, String key) {
        Object raw = (body == null) ? null : body.get(key);
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        return null;
    }

    private static Map<String, Object> singleErr(String msg) {
        return ApiErrors.of(400, msg);
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        return ResponseEntity.status(status).body(ApiErrors.of(status, message));
    }
}
