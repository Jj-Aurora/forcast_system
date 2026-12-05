package com.jLu.support;

// Implements: [REQ-01][REQ-02][REQ-31] tasks.md T401/T405 测试基建 — plan.md#5.2 网关测试行：
// “Spring Cloud Gateway 测试 + Redis 集成（开发机用 RESP/TCP 兼容内存 Redis 替身，用户裁决 2026-11-30）
//  + 模拟用户/业务服务”。Redis 键空间与摘要规则见 plan.md#2.6 身份上下文契约、plan.md#ADR-03。
//
// 测试接缝（自裁并汇报）：启动真实网关应用——路由谓词、StripPrefix/PrefixPath、全部 GlobalFilter
// （RequestId/SecurityHeaders/RateLimit/TokenValidation）与 Netty 转发、错误投影均为生产实现；
// 仅将服务发现解析（application.yml 中 lb://<服务>）替换为四个下游服务桩（WireMock 每服务一桩，
// 对应 plan.md#3.2 路由矩阵中的 user/data/course/ai 四服务），路由 id/谓词/过滤器逐字取自 application.yml，
// 保证测试路由表与生产路由表不漂移（路由矩阵本身的静态断言见 GatewayRouteTest）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.fppt.jedismock.RedisServer;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.jLu.config.RedisConfig;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.protocol.ProtocolVersion;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 网关集成测试环境：内存 Redis 替身 + 四服务下游桩 + 真实路由表属性注入。 */
public final class GatewayTestHarness {

    public static final String USER_SERVICE = "user-service";
    public static final String DATA_SERVICE = "data-service";
    public static final String COURSE_SERVICE = "course-service";
    public static final String AI_SERVICE = "ai-service";

    /** plan.md#3.6 稳定错误码清单（ApiError.code 取值）。 */
    private static final List<String> STABLE_ERROR_CODES = Arrays.asList(
            "INVALID_ARGUMENT", "UNAUTHENTICATED", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "UNPROCESSABLE",
            "PAYLOAD_TOO_LARGE", "UNSUPPORTED_MEDIA_TYPE", "RATE_LIMITED", "BAD_GATEWAY",
            "SERVICE_UNAVAILABLE", "INTERNAL_ERROR");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final RedisServer redisServer;
    private final int redisPort;
    private final Map<String, WireMockServer> stubs = new LinkedHashMap<>();
    private final ReactiveStringRedisTemplate redis;
    private boolean redisStopped;

    public static GatewayTestHarness start() throws IOException {
        return new GatewayTestHarness();
    }

    private GatewayTestHarness() throws IOException {
        redisPort = freePort();
        redisServer = RedisServer.newRedisServer(redisPort);
        redisServer.start();
        for (String service : Arrays.asList(USER_SERVICE, DATA_SERVICE, COURSE_SERVICE, AI_SERVICE)) {
            WireMockServer server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
            server.start();
            stubs.put(service, server);
        }
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .clientOptions(ClientOptions.builder().protocolVersion(ProtocolVersion.RESP2).build())
                .build();
        LettuceConnectionFactory factory =
                new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", redisPort), clientConfig);
        factory.afterPropertiesSet();
        redis = new ReactiveStringRedisTemplate(factory);
    }

    /** 目标服务的下游桩（plan.md#5.2 模拟用户/业务服务）。 */
    public WireMockServer stub(String service) {
        WireMockServer server = stubs.get(service);
        assertThat(server).as("未知下游服务桩：%s", service).isNotNull();
        return server;
    }

    public void resetStubs() {
        for (WireMockServer server : stubs.values()) {
            server.resetAll();
        }
    }

    /** 断言四个下游服务桩均未收到任何请求（不匿名放行、不回退调用用户服务）。 */
    public void verifyNoDownstreamCall() {
        for (Map.Entry<String, WireMockServer> entry : stubs.entrySet()) {
            entry.getValue().verify(0, com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(
                    com.github.tomakehurst.wiremock.client.WireMock.anyUrl()));
        }
    }

    /** 模拟令牌存储不可用（plan.md#1.5“网关无法读取 Redis 令牌存储验令牌”行）。 */
    public void stopRedis() throws IOException {
        redisServer.stop();
        redisStopped = true;
    }

    public void close() throws IOException {
        if (!redisStopped) {
            redisServer.stop();
        }
        for (WireMockServer server : stubs.values()) {
            server.stop();
        }
    }

    /**
     * 注入集成测试属性：真实路由表（id/谓词/过滤器取自 application.yml）仅将 lb://<服务> 解析
     * 替换为该服务下游桩地址（服务发现层即本测试的替身边界）；其余为运行环境属性。
     */
    public void registerDynamicProperties(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.redis.host", () -> "127.0.0.1");
        registry.add("spring.redis.port", () -> String.valueOf(redisPort));
        // Nacos 服务发现由下游桩替代，测试环境禁用（生产 fail-fast 语义由 StartupCompatibilityTest 固定）
        registry.add("spring.cloud.nacos.discovery.enabled", () -> "false");
        registry.add("spring.cloud.service-registry.auto-registration.enabled", () -> "false");
        // 提高限流阈值，避免限流（plan.md#3.6 429）干扰鉴权/失败策略用例
        registry.add("gateway.rate-limit.requests-per-second", () -> "1000");
        registry.add("gateway.rate-limit.burst", () -> "2000");

        List<Map<String, Object>> routes = loadRoutes();
        for (int i = 0; i < routes.size(); i++) {
            Map<String, Object> route = routes.get(i);
            String id = String.valueOf(route.get("id"));
            String uri = String.valueOf(route.get("uri"));
            assertThat(uri).as("路由 %s 必须经 lb:// 服务发现转发（plan.md#1.1）", id).startsWith("lb://");
            String service = uri.substring("lb://".length());
            assertThat(stubs).as("路由 %s 指向未知服务 %s（plan.md#3.2 路由矩阵）", id, service).containsKey(service);
            String downstreamUri = "http://127.0.0.1:" + stubs.get(service).port();
            String idKey = "spring.cloud.gateway.routes[" + i + "].id";
            registry.add(idKey, () -> id);
            String uriKey = "spring.cloud.gateway.routes[" + i + "].uri";
            registry.add(uriKey, () -> downstreamUri);
            List<String> predicates = stringList(route.get("predicates"));
            for (int p = 0; p < predicates.size(); p++) {
                String predicate = predicates.get(p);
                String key = "spring.cloud.gateway.routes[" + i + "].predicates[" + p + "]";
                registry.add(key, () -> predicate);
            }
            List<String> filters = stringList(route.get("filters"));
            for (int f = 0; f < filters.size(); f++) {
                String filter = filters.get(f);
                String key = "spring.cloud.gateway.routes[" + i + "].filters[" + f + "]";
                registry.add(key, () -> filter);
            }
        }
    }

    /** plan.md#2.6 身份上下文契约：值 JSON {"userId":…,"roles":[…],"scope":"…"}，键 user:token:<sha256hex>（仅存摘要）。 */
    public void seedToken(String token, long userId, List<String> roles, String scope) {
        Map<String, Object> session = new LinkedHashMap<>();
        session.put("userId", userId);
        session.put("roles", roles);
        session.put("scope", scope);
        String json;
        try {
            json = JSON.writeValueAsString(session);
        } catch (IOException e) {
            throw new IllegalStateException("会话 JSON 序列化失败", e);
        }
        redis.opsForValue().set(RedisConfig.TOKEN_KEY_PREFIX + sha256Hex(token), json).block();
    }

    /**
     * 断言错误响应为 ApiError 契约体（contracts/api-error.sample.json，plan.md#3.5）：
     * code/message/requestId/service 齐全（details 可选），code 取自 plan.md#3.6 稳定错误码清单。
     */
    public static void assertApiErrorContract(String body, String expectedCode, String expectedRequestId) {
        JsonNode node;
        try {
            node = JSON.readTree(body);
        } catch (IOException e) {
            throw new AssertionError("错误响应不是合法 JSON：" + body, e);
        }
        assertThat(node.isObject()).as("ApiError 契约体必须为 JSON 对象，实际=%s", body).isTrue();
        for (String field : new String[]{"code", "message", "requestId", "service"}) {
            assertThat(node.path(field).isTextual())
                    .as("ApiError 契约体必须含字符串字段 %s（contracts/api-error.sample.json），实际=%s", field, body)
                    .isTrue();
            assertThat(node.path(field).asText()).as("ApiError.%s 不得为空", field).isNotBlank();
        }
        java.util.Iterator<String> fieldNames = node.fieldNames();
        while (fieldNames.hasNext()) {
            String field = fieldNames.next();
            assertThat(Arrays.asList("code", "message", "requestId", "service", "details"))
                    .as("ApiError 契约体不得含未定义字段 %s（plan.md#3.5）", field)
                    .contains(field);
        }
        assertThat(STABLE_ERROR_CODES)
                .as("ApiError.code 必须取自 plan.md#3.6 稳定错误码清单，实际=%s", node.path("code").asText())
                .contains(node.path("code").asText());
        assertThat(node.path("code").asText()).isEqualTo(expectedCode);
        assertThat(node.path("requestId").asText()).isEqualTo(expectedRequestId);
    }

    /** plan.md#2.6 身份上下文契约：摘要 = 令牌原文 UTF-8 字节的 SHA-256 十六进制小写。 */
    private static String sha256Hex(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest(token.getBytes(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("令牌摘要计算失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loadRoutes() throws IOException {
        Map<String, Object> config;
        try (InputStream in = GatewayTestHarness.class.getClassLoader().getResourceAsStream("application.yml")) {
            assertThat(in).as("application.yml 必须存在（plan.md#3.2 路由矩阵）").isNotNull();
            config = new Yaml().load(in);
        }
        Object routes = config;
        for (String segment : new String[]{"spring", "cloud", "gateway", "routes"}) {
            assertThat(routes).as("application.yml 缺少 %s（plan.md#3.2）", segment).isInstanceOf(Map.class);
            routes = ((Map<String, Object>) routes).get(segment);
        }
        assertThat(routes).as("路由表必须存在（plan.md#3.2）").isInstanceOf(List.class);
        return (List<Map<String, Object>>) routes;
    }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Object value) {
        if (!(value instanceof List)) {
            return new ArrayList<>();
        }
        List<String> result = new ArrayList<>();
        for (Object item : (List<Object>) value) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
