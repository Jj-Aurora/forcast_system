package com.jLu.controller;

// Implements: [REQ-03][REQ-13] tasks.md T054 — 系统参数 API 契约测试（GET/PUT /admin/configs/{key}）
// 验收追溯（tasks.md T054）：学校城市、长三角清单；版本防并发；400、403、404、409 矩阵（plan.md#3.3）。
// 测试模式沿用 AdminUserControllerTest：POJO + Mockito 直调服务，不拉 Spring Context。
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminConfigControllerTest {

    private SystemConfigService mockService;
    private AdminConfigController controller;

    @BeforeEach
    void setUp() {
        mockService = mock(SystemConfigService.class);
        controller = new AdminConfigController(mockService);
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    // ===== GET /admin/configs/{key} =====

    @Test
    @DisplayName("GET school-city → 200 参数详情（key/value/configured/version）")
    void getConfig_schoolCity_returns200() {
        Map<String, Object> view = new HashMap<>();
        view.put("key", "school-city");
        view.put("value", "上海");
        view.put("configured", true);
        view.put("version", 2L);
        when(mockService.getConfig("school-city")).thenReturn(view);

        ResponseEntity<Map<String, Object>> resp = controller.getConfig("school-city", "SYSTEM_ADMIN");

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody().get("value")).isEqualTo("上海");
    }

    @Test
    @DisplayName("GET region-cities → 200 参数详情（key/configured/value/version，T406-⑦ 形状统一）")
    void getConfig_regionCities_returns200() {
        Map<String, Object> view = new HashMap<>();
        view.put("key", "region-cities");
        view.put("configured", true);
        view.put("value", Arrays.asList("上海", "南京"));
        view.put("version", 3L);
        when(mockService.getConfig("region-cities")).thenReturn(view);

        ResponseEntity<Map<String, Object>> resp = controller.getConfig("region-cities", "SYSTEM_ADMIN");

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody().get("value")).isEqualTo(Arrays.asList("上海", "南京"));
        assertThat(resp.getBody().get("configured")).isEqualTo(true);
        assertThat(resp.getBody().get("version")).isEqualTo(3L);
    }

    @Test
    @DisplayName("GET 未知 key → 404 显式（plan.md#3.3 矩阵）")
    void getConfig_unknownKey_returns404() {
        when(mockService.getConfig("no-such-key")).thenThrow(new ResourceNotFoundException("未知系统参数键：no-such-key"));

        ResponseEntity<Map<String, Object>> resp = controller.getConfig("no-such-key", "SYSTEM_ADMIN");

        assertThat(resp.getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("GET 非管理员角色 → 403 显式（plan.md#3.3 矩阵）")
    void getConfig_nonAdmin_forbidden403() {
        ResponseEntity<Map<String, Object>> resp = controller.getConfig("school-city", "TALENT_ADMIN");

        assertThat(resp.getStatusCodeValue()).isEqualTo(403);
        verify(mockService, never()).getConfig("school-city");
    }

    @Test
    @DisplayName("GET 缺失角色头 → 403 显式（不放行）")
    void getConfig_missingRoles_forbidden403() {
        ResponseEntity<Map<String, Object>> resp = controller.getConfig("school-city", null);

        assertThat(resp.getStatusCodeValue()).isEqualTo(403);
    }

    // ===== PUT /admin/configs/{key} =====

    @Test
    @DisplayName("PUT school-city 版本一致 → 200 并返回更新后参数详情")
    void updateConfig_schoolCity_success_returns200() {
        Map<String, Object> view = new HashMap<>();
        view.put("key", "school-city");
        view.put("value", "南京");
        view.put("configured", true);
        view.put("version", 3L);
        when(mockService.updateSchoolCity("南京", 7L, 2L)).thenReturn(view);

        ResponseEntity<Map<String, Object>> resp =
                controller.updateConfig("school-city", body("value", "南京", "version", 2), "SYSTEM_ADMIN", 7L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody().get("version")).isEqualTo(3L);
        verify(mockService).updateSchoolCity("南京", 7L, 2L);
    }

    @Test
    @DisplayName("PUT 缺少 version → 400 显式")
    void updateConfig_missingVersion_returns400() {
        ResponseEntity<Map<String, Object>> resp =
                controller.updateConfig("school-city", body("value", "上海"), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
        verify(mockService, never()).updateSchoolCity(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.<Long>any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    @DisplayName("版本防并发：PUT 版本过期 → 409（T054 核心断言）")
    void updateConfig_staleVersion_returns409() {
        when(mockService.updateSchoolCity("南京", 1L, 1L))
                .thenThrow(new StateConflictException("系统参数版本冲突"));

        ResponseEntity<Map<String, Object>> resp =
                controller.updateConfig("school-city", body("value", "南京", "version", 1), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(409);
    }

    @Test
    @DisplayName("PUT 未知 key → 404 显式")
    void updateConfig_unknownKey_returns404() {
        ResponseEntity<Map<String, Object>> resp =
                controller.updateConfig("no-such-key", body("value", "上海", "version", 1), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("PUT school-city 业务校验失败 → 400 显式")
    void updateConfig_validationError_returns400() {
        when(mockService.updateSchoolCity("  ", 1L, 1L))
                .thenThrow(new BusinessValidationException("value 不可为空"));

        ResponseEntity<Map<String, Object>> resp =
                controller.updateConfig("school-city", body("value", "  ", "version", 1), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("PUT region-cities 替换清单 → 200 参数详情（value 参数值、T406-⑦ 请求字段统一为 value）")
    void updateConfig_regionCities_success_returns200() {
        Map<String, Object> view = new HashMap<>();
        view.put("key", "region-cities");
        view.put("configured", true);
        view.put("value", Arrays.asList("上海", "南京"));
        view.put("version", 4L);
        when(mockService.updateRegionCities(Arrays.asList("上海", "南京"), 7L, 3L)).thenReturn(view);

        ResponseEntity<Map<String, Object>> resp = controller.updateConfig("region-cities",
                body("value", Arrays.asList("上海", "南京"), "version", 3), "SYSTEM_ADMIN", 7L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody().get("value")).isEqualTo(Arrays.asList("上海", "南京"));
        assertThat(resp.getBody().get("version")).isEqualTo(4L);
        verify(mockService).updateRegionCities(Arrays.asList("上海", "南京"), 7L, 3L);
    }

    @Test
    @DisplayName("PUT region-cities value 非字符串数组 → 400 显式")
    void updateConfig_regionCities_badElementType_returns400() {
        List<Object> bad = Arrays.<Object>asList("上海", 5);

        ResponseEntity<Map<String, Object>> resp = controller.updateConfig("region-cities",
                body("value", bad, "version", 1), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("PUT region-cities 缺少 value → 400 显式")
    void updateConfig_regionCities_missingValue_returns400() {
        ResponseEntity<Map<String, Object>> resp = controller.updateConfig("region-cities",
                body("version", 1), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("PUT 非管理员角色 → 403 显式（不调用服务）")
    void updateConfig_nonAdmin_forbidden403() {
        ResponseEntity<Map<String, Object>> resp = controller.updateConfig("school-city",
                body("value", "上海", "version", 1), "DATA_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(403);
        verify(mockService, never()).updateSchoolCity(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.<Long>any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    @DisplayName("服务层运行时异常显式上抛（FAIL-FAST，不吞）")
    void updateConfig_serviceRuntime_propagates() {
        when(mockService.updateSchoolCity("上海", 1L, 1L)).thenThrow(new RuntimeException("DB down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> controller.updateConfig("school-city", body("value", "上海", "version", 1), "SYSTEM_ADMIN", 1L))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("DB down");
    }

    @Test
    @DisplayName("PUT school-city version 非数字 → 400 显式")
    void updateConfig_nonNumericVersion_returns400() {
        ResponseEntity<Map<String, Object>> resp = controller.updateConfig("school-city",
                body("value", "上海", "version", "abc"), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("空 body → 400 显式")
    void updateConfig_emptyBody_returns400() {
        ResponseEntity<Map<String, Object>> resp = controller.updateConfig("school-city",
                Collections.<String, Object>emptyMap(), "SYSTEM_ADMIN", 1L);

        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
    }
}
