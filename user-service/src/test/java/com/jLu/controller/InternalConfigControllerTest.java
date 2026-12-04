package com.jLu.controller;

// Implements: [REQ-13] tasks.md T054/T055 — /internal/configs/school-city 端点适配层测试
// 验收追溯（tasks.md T054）：GET /internal/configs/school-city 供数据服务读取，
//   未配置时显式返回未配置状态（REQ-13 不得猜测本地城市）。
// 未配置/版本语义与契约样例结构断言见 SystemConfigServiceTest（service 层持有真实语义；
//   本类仅验证 HTTP 适配：200 透传两态、FAIL-FAST 不吞错）。测试模式：POJO + Mockito 直调，不拉 Spring Context。
import com.jLu.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InternalConfigControllerTest {

    private SystemConfigService mockService;
    private InternalConfigController controller;

    @BeforeEach
    void setUp() {
        mockService = mock(SystemConfigService.class);
        controller = new InternalConfigController(mockService);
    }

    private static Map<String, Object> view(String value, boolean configured, long version) {
        Map<String, Object> v = new HashMap<>();
        v.put("key", "school-city");
        v.put("value", value);
        v.put("configured", configured);
        v.put("version", version);
        return v;
    }

    @Test
    @DisplayName("已配置：200 透传 key/configured/value/version（tasks.md T054）")
    void schoolCity_configured_returns200() {
        when(mockService.getConfig("school-city")).thenReturn(view("上海", true, 2L));

        ResponseEntity<Map<String, Object>> resp = controller.schoolCity();

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("key", "school-city")
                .containsEntry("configured", true)
                .containsEntry("value", "上海")
                .containsEntry("version", 2L);
    }

    @Test
    @DisplayName("REQ-13 未配置不猜测：显式返回 configured=false、value=null（200，非 404）")
    void schoolCity_unconfigured_returnsExplicitUnconfiguredState() {
        when(mockService.getConfig("school-city")).thenReturn(view(null, false, 1L));

        ResponseEntity<Map<String, Object>> resp = controller.schoolCity();

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("configured", false);
        assertThat(resp.getBody().get("value")).isNull();
    }

    @Test
    @DisplayName("存储不可用时显式上抛（FAIL-FAST）：不得把'不可用'降级为'未配置'（plan.md#3.4）")
    void schoolCity_serviceRuntime_propagates() {
        when(mockService.getConfig("school-city")).thenThrow(new RuntimeException("DB down"));

        assertThatThrownBy(() -> controller.schoolCity())
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("DB down");
    }

    @Test
    @DisplayName("region-cities：200 透传 key/configured/value/version（tasks.md T110，供数据服务区域对比）")
    void regionCities_returns200PassThrough() {
        Map<String, Object> v = new HashMap<>();
        v.put("key", "region-cities");
        v.put("configured", false);
        v.put("value", java.util.Arrays.asList("上海", "南京"));
        v.put("version", 1L);
        when(mockService.regionCitiesConfigView()).thenReturn(v);

        ResponseEntity<Map<String, Object>> resp = controller.regionCities();

        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("key", "region-cities")
                .containsEntry("configured", false)
                .containsEntry("version", 1L);
    }
}
