package com.jLu.controller;

// Implements: [REQ-03][REQ-13] tasks.md T055 — 系统参数管理 API（GET/PUT /admin/configs/{key}）
// plan.md#3.3 /admin/configs/{key}：400、403、404、409；版本防并发（T054）
// 角色：仅系统管理员可维护（REQ-13 学校城市由系统管理员配置）
import com.jLu.entity.RoleCode;
import com.jLu.entity.SystemConfig;
import com.jLu.exception.ApiErrors;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.SystemConfigService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 系统参数管理接口（学校所在城市、长三角城市清单）。
 * <p>
 * PUT 请求体统一携带 version（读取时的版本号）做并发控制，冲突返回 409。
 */
@RestController
@RequestMapping("/api/v1/admin/configs")
public class AdminConfigController {

    private final SystemConfigService configService;

    public AdminConfigController(SystemConfigService configService) {
        this.configService = configService;
    }

    @GetMapping("/{key}")
    public ResponseEntity<Map<String, Object>> getConfig(
            @PathVariable String key,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles) {
        if (!isAdmin(userRoles)) {
            return error(403, "仅系统管理员可维护系统参数");
        }
        try {
            return ResponseEntity.ok(configService.getConfig(key));
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    @PutMapping("/{key}")
    public ResponseEntity<Map<String, Object>> updateConfig(
            @PathVariable String key,
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-User-Roles", required = false) String userRoles,
            @RequestHeader(value = "X-User-Id", required = false) Long operatorId) {
        if (!isAdmin(userRoles)) {
            return error(403, "仅系统管理员可维护系统参数");
        }
        Object versionRaw = (body == null) ? null : body.get("version");
        if (!(versionRaw instanceof Number)) {
            return error(400, "version 不可为空且必须为数字");
        }
        long expectedVersion = ((Number) versionRaw).longValue();
        try {
            if (SystemConfig.KEY_SCHOOL_CITY.equals(key)) {
                Object value = body.get("value");
                if (!(value instanceof String)) {
                    return error(400, "value 不可为空");
                }
                return ResponseEntity.ok(
                        configService.updateSchoolCity((String) value, operatorId, expectedVersion));
            }
            if (SystemConfigService.KEY_REGION_CITIES.equals(key)) {
                // T406-⑦ 请求字段统一为 value（plan.md#3.3 参数值、版本；前端 SystemConfigUpdateRequest {value, version}）
                Object citiesRaw = body.get("value");
                if (!(citiesRaw instanceof List)) {
                    return error(400, "value 不可为空（region-cities 参数值=城市名数组）");
                }
                List<String> cities = new ArrayList<>();
                for (Object city : (List<?>) citiesRaw) {
                    if (!(city instanceof String)) {
                        return error(400, "value 元素必须为字符串");
                    }
                    cities.add((String) city);
                }
                return ResponseEntity.ok(
                        configService.updateRegionCities(cities, operatorId, expectedVersion));
            }
            return error(404, "未知系统参数键：" + key);
        } catch (StateConflictException e) {
            return error(409, e.getMessage());
        } catch (BusinessValidationException e) {
            return error(400, e.getMessage());
        } catch (ResourceNotFoundException e) {
            return error(404, e.getMessage());
        }
    }

    /** 网关注入的角色串（逗号分隔），仅 ADMIN 可维护系统参数（SUPER_ADMIN 豁免角色门，spec.md#用户与角色）。 */
    private static boolean isAdmin(String userRoles) {
        if (userRoles == null) {
            return false;
        }
        for (String role : userRoles.split(",")) {
            if (RoleCode.SYSTEM_ADMIN.getCode().equals(role.trim())
                    || RoleCode.SUPER_ADMIN.getCode().equals(role.trim())) {
                return true;
            }
        }
        return false;
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String message) {
        // T406-⑧：错误体为 ApiError 契约体（plan.md#3.5/§3.6），禁止 {"error":msg}
        return ResponseEntity.status(status).body(ApiErrors.of(status, message));
    }
}
