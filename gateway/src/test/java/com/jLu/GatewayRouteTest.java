package com.jLu;

// Implements: [REQ-02] tasks.md T013 — plan.md#3.2 网关路由与服务归属（路由矩阵逐条）、
// plan.md#3.3 REST 资源名（转发路径）、/internal/** 不对外路由（plan.md#3.4）
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayRouteTest {

    /** plan.md#3.2 路由表：公开路径 → 目标服务（逐条即路由矩阵）。 */
    private static final Map<String, String> ROUTE_MATRIX = new LinkedHashMap<>();

    static {
        ROUTE_MATRIX.put("/api/auth/**", "user-service");
        ROUTE_MATRIX.put("/api/admin/users/**", "user-service");
        ROUTE_MATRIX.put("/api/audit/**", "user-service");
        ROUTE_MATRIX.put("/api/admin/**", "user-service");
        ROUTE_MATRIX.put("/api/imports/**", "data-service");
        ROUTE_MATRIX.put("/api/dashboard/**", "data-service");
        ROUTE_MATRIX.put("/api/analysis/**", "data-service");
        ROUTE_MATRIX.put("/api/reports/**", "data-service");
        ROUTE_MATRIX.put("/api/skills/**", "data-service");
        ROUTE_MATRIX.put("/api/enterprises/**", "data-service");
        ROUTE_MATRIX.put("/api/curricula/**", "course-service");
        ROUTE_MATRIX.put("/api/courses/**", "course-service");
        ROUTE_MATRIX.put("/api/knowledge-points/**", "course-service");
        ROUTE_MATRIX.put("/api/adjustments/**", "course-service");
        ROUTE_MATRIX.put("/api/course-updates/**", "course-service");
        ROUTE_MATRIX.put("/api/model-usage", "ai-service");
    }

    @Test
    void routes_shouldForwardApiPathsPerPlanRouteMatrix() throws IOException {
        List<Map<String, Object>> routes = loadRoutes();
        ROUTE_MATRIX.forEach((prefix, service) -> {
            Map<String, Object> route = routeFor(routes, prefix);
            assertThat(route)
                    .as("plan.md#3.2 路由矩阵：公开路径 %s 必须有路由", prefix)
                    .isNotNull();
            assertThat(route.get("uri"))
                    .as("plan.md#3.2 路由矩阵：%s 必须经 lb:// 转发至 %s", prefix, service)
                    .isEqualTo("lb://" + service);
        });
    }

    @Test
    void routes_shouldStripApiPrefix_soForwardPathMatchesRestResourceNames() throws IOException {
        for (Map<String, Object> route : loadRoutes()) {
            assertThat(filters(route))
                    .as("路由 %s 必须仅剥离 /api 前缀，转发路径对齐 plan.md#3.3 REST 资源名", route.get("id"))
                    .contains("StripPrefix=1");
        }
    }

    @Test
    void internalPaths_shouldNotBeRoutedExternally() throws IOException {
        for (Map<String, Object> route : loadRoutes()) {
            for (String pattern : patterns(route)) {
                assertThat(pattern)
                        .as("/internal/** 不对外路由（plan.md#3.4），路由 %s 不得覆盖内部路径", route.get("id"))
                        .doesNotStartWith("/internal");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loadRoutes() throws IOException {
        Map<String, Object> config;
        try (InputStream in = GatewayRouteTest.class.getClassLoader().getResourceAsStream("application.yml")) {
            assertThat(in).as("application.yml 必须存在").isNotNull();
            config = new Yaml().load(in);
        }
        Map<String, Object> gateway = (Map<String, Object>) value(config, "spring", "cloud", "gateway");
        assertThat(gateway).as("spring.cloud.gateway 配置必须存在").isNotNull();
        Object routes = gateway.get("routes");
        assertThat(routes).as("路由表必须存在（plan.md#3.2）").isInstanceOf(List.class);
        return (List<Map<String, Object>>) routes;
    }

    private static Map<String, Object> routeFor(List<Map<String, Object>> routes, String prefix) {
        for (Map<String, Object> route : routes) {
            if (patterns(route).contains(prefix)) {
                return route;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<String> patterns(Map<String, Object> route) {
        List<String> patterns = new ArrayList<>();
        for (String predicate : (List<String>) route.get("predicates")) {
            if (predicate.startsWith("Path=")) {
                for (String pattern : predicate.substring("Path=".length()).split(",")) {
                    patterns.add(pattern.trim());
                }
            }
        }
        return patterns;
    }

    @SuppressWarnings("unchecked")
    private static List<String> filters(Map<String, Object> route) {
        Object filters = route.get("filters");
        return filters instanceof List ? (List<String>) filters : new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    private static Object value(Map<String, Object> config, String... path) {
        Object current = config;
        for (String segment : path) {
            if (!(current instanceof Map)) {
                return null;
            }
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }
}
