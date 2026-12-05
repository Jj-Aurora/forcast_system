package com.jLu;

// Implements: [REQ-02] tasks.md T013 — plan.md#3.2 网关路由与服务归属（路由矩阵逐条）、
// plan.md#3.3 REST 资源名（转发路径）、/internal/** 不对外路由（plan.md#3.4）
// Implements: [REQ-02] tasks.md T406-③ — 外部 /api/<资源名>（路由矩阵原文）必须转发到服务
// Controller 实际映射 /api/v1/<资源名>（model-usage 路由原文无 v1），消除经网关 404 的前缀缺口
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

    /**
     * T406-③ 联调缺口：外部路径（plan.md#3.2 路由矩阵原文，无 v1，与前端 baseURL=/api 一致）
     * 必须经网关转发到服务 Controller 实际映射（user/data/course 服务为 /api/v1/<资源名>；
     * ai-service /model-usage 路由原文无 v1，映射即 /api/model-usage）。
     * 任何仅 StripPrefix=1 的旧口径都会把 /api/auth/login 转发成 /auth/login，与服务映射对不上而 404。
     */
    private static final Map<String, String> FORWARD_SAMPLES = new LinkedHashMap<>();

    static {
        FORWARD_SAMPLES.put("/api/auth/login", "/api/v1/auth/login");
        FORWARD_SAMPLES.put("/api/auth/logout", "/api/v1/auth/logout");
        FORWARD_SAMPLES.put("/api/auth/me", "/api/v1/auth/me");
        FORWARD_SAMPLES.put("/api/admin/users", "/api/v1/admin/users");
        FORWARD_SAMPLES.put("/api/admin/configs/school-city", "/api/v1/admin/configs/school-city");
        FORWARD_SAMPLES.put("/api/audit/logs", "/api/v1/audit/logs");
        FORWARD_SAMPLES.put("/api/imports/upload-sessions", "/api/v1/imports/upload-sessions");
        FORWARD_SAMPLES.put("/api/dashboard/metrics", "/api/v1/dashboard/metrics");
        FORWARD_SAMPLES.put("/api/analysis/jobs", "/api/v1/analysis/jobs");
        FORWARD_SAMPLES.put("/api/reports", "/api/v1/reports");
        FORWARD_SAMPLES.put("/api/skills/tags", "/api/v1/skills/tags");
        FORWARD_SAMPLES.put("/api/enterprises/targets", "/api/v1/enterprises/targets");
        FORWARD_SAMPLES.put("/api/curricula", "/api/v1/curricula");
        FORWARD_SAMPLES.put("/api/courses/1", "/api/v1/courses/1");
        FORWARD_SAMPLES.put("/api/knowledge-points/1", "/api/v1/knowledge-points/1");
        FORWARD_SAMPLES.put("/api/adjustments/suggestions", "/api/v1/adjustments/suggestions");
        FORWARD_SAMPLES.put("/api/course-updates", "/api/v1/course-updates");
        FORWARD_SAMPLES.put("/api/model-usage", "/api/model-usage");
    }

    @Test
    void routes_shouldForwardExternalApiPathToServiceControllerMapping() throws IOException {
        List<Map<String, Object>> routes = loadRoutes();
        FORWARD_SAMPLES.forEach((externalPath, servicePath) -> {
            Map<String, Object> route = routeMatching(routes, externalPath);
            assertThat(route)
                    .as("外部路径 %s 必须命中 plan.md#3.2 路由矩阵中的路由", externalPath)
                    .isNotNull();
            assertThat(forwardPath(route, externalPath))
                    .as("路由 %s：%s 必须转发到服务 Controller 映射 %s（T406-③）",
                            route.get("id"), externalPath, servicePath)
                    .isEqualTo(servicePath);
        });
    }

    /** 按 Path 谓词（支持 /xxx/** 前缀式）匹配外部路径所属路由。 */
    private static Map<String, Object> routeMatching(List<Map<String, Object>> routes, String path) {
        for (Map<String, Object> route : routes) {
            for (String pattern : patterns(route)) {
                if (pattern.endsWith("/**")) {
                    String prefix = pattern.substring(0, pattern.length() - 3);
                    if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                        return route;
                    }
                } else if (pattern.equals(path)) {
                    return route;
                }
            }
        }
        return null;
    }

    /** 按路由 filters 逐条重放路径变换（StripPrefix=N 剥离 N 段，PrefixPath=p 前缀补全）。 */
    private static String forwardPath(Map<String, Object> route, String externalPath) {
        String path = externalPath;
        for (String filter : filters(route)) {
            if (filter.startsWith("StripPrefix=")) {
                int strip = Integer.parseInt(filter.substring("StripPrefix=".length()));
                for (int i = 0; i < strip; i++) {
                    int cut = path.indexOf('/', 1);
                    path = cut < 0 ? "/" : path.substring(cut);
                }
            } else if (filter.startsWith("PrefixPath=")) {
                path = filter.substring("PrefixPath=".length()) + path;
            } else {
                throw new IllegalStateException("路由 " + route.get("id") + " 含未识别路径变换：" + filter);
            }
        }
        return path;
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
