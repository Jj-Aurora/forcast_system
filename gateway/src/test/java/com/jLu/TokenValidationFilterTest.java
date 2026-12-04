package com.jLu;

// Implements: [REQ-02] tasks.md T013 — plan.md#2.6 身份头防伪造（剥离外部身份头、注入验证后的用户/角色/范围）、
// plan.md#ADR-03 网关直读 Redis 令牌（仅存摘要：键 user:token:<sha256hex>，值 JSON 用户/角色/数据范围，
// 摘要=SHA-256 hex，见 plan.md#2.6 身份上下文契约）。
// 令牌无效 401 / Redis 不可用 503 明确策略（稳定错误码），不匿名放行、不回退调用用户服务（无每请求 introspection）。
import com.github.fppt.jedismock.RedisServer;
import com.jLu.config.RedisConfig;
import com.jLu.filter.RequestIdFilter;
import com.jLu.filter.TokenValidationFilter;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.protocol.ProtocolVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class TokenValidationFilterTest {

    private static final String TOKEN = "opaque-token-001";
    private static final String IDENTITY_JSON =
            "{\"userId\":1,\"roles\":[\"ADMINISTRATOR\"],\"scope\":\"SCHOOL\"}";

    private RedisServer redisServer;
    private int redisPort;
    private ReactiveStringRedisTemplate template;
    private TokenValidationFilter filter;

    @BeforeEach
    void setUp() throws IOException {
        redisPort = freePort();
        redisServer = RedisServer.newRedisServer(redisPort);
        redisServer.start();
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .clientOptions(ClientOptions.builder().protocolVersion(ProtocolVersion.RESP2).build())
                .build();
        LettuceConnectionFactory factory =
                new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", redisPort), clientConfig);
        factory.afterPropertiesSet();
        template = new ReactiveStringRedisTemplate(factory);
        filter = new TokenValidationFilter(template);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (redisServer != null) {
            redisServer.stop();
        }
    }

    @Test
    void validToken_shouldInjectVerifiedIdentity_andStripForgedIdentityHeaders() {
        seedToken(TOKEN, IDENTITY_JSON);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/imports/upload-sessions")
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-User-Id", "999")
                        .header("X-User-Roles", "SYSTEM_ADMIN")
                        .header("X-User-Scope", "GLOBAL")
                        .build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(chained.get()).as("令牌有效必须放行至下游").isNotNull();
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Id"))
                .as("外部伪造身份头必须被剥离，仅注入验证后的用户（plan.md#2.6）").isEqualTo("1");
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Roles"))
                .as("外部伪造角色头必须被剥离，仅注入验证后的角色").isEqualTo("ADMINISTRATOR");
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Scope"))
                .as("外部伪造范围头必须被剥离，仅注入验证后的数据范围").isEqualTo("SCHOOL");
        assertThat(exchange.getResponse().getStatusCode())
                .as("令牌有效必须放行至下游，网关不得拦截或改写响应状态（plan.md#2.6，放行结果由下游决定）")
                .isNull();
    }

    @Test
    void unknownToken_shouldReturn401_andNotContinue() {
        seedToken(TOKEN, IDENTITY_JSON);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/imports/upload-sessions")
                        .header("Authorization", "Bearer unknown-token")
                        .build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(exchange.getResponse().getStatusCode())
                .as("令牌无效必须返回 401 明确策略（plan.md#2.6）").isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(chained.get()).as("不匿名放行：令牌无效不得进入下游").isNull();
        assertThat(exchange.getResponse().getBodyAsString().block())
                .as("错误响应必须携带稳定错误码（plan.md#3.6）").contains("\"code\":\"UNAUTHENTICATED\"");
    }

    @Test
    void missingAuthorization_shouldReturn401_andNotContinue() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/imports/upload-sessions").build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(exchange.getResponse().getStatusCode())
                .as("未登录不可用：缺失令牌必须返回 401（spec.md REQ-01/REQ-02）").isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(chained.get()).as("不匿名放行").isNull();
    }

    @Test
    void redisUnavailable_shouldReturn503_andNotFallbackToUserService() throws IOException {
        seedToken(TOKEN, IDENTITY_JSON);
        redisServer.stop();
        redisServer = null;
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/imports/upload-sessions")
                        .header("Authorization", "Bearer " + TOKEN)
                        .build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(exchange.getResponse().getStatusCode())
                .as("Redis 不可用必须返回 503 明确策略（plan.md#2.6）").isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(chained.get()).as("不匿名放行、不回退调用用户服务").isNull();
        assertThat(exchange.getResponse().getBodyAsString().block())
                .as("错误响应必须携带稳定错误码（plan.md#3.6）").contains("\"code\":\"SERVICE_UNAVAILABLE\"");
    }

    @Test
    void loginPath_shouldPassThroughWithoutToken_andStillStripIdentityHeaders() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/auth/login")
                        .header("X-User-Id", "999")
                        .header("X-User-Roles", "SYSTEM_ADMIN")
                        .header("X-User-Scope", "GLOBAL")
                        .build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(chained.get()).as("登录路径无需令牌即可放行（plan.md#3.3 /auth/login）").isNotNull();
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Id"))
                .as("登录请求也必须剥离外部伪造身份头（plan.md#2.6）").isNull();
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Roles")).isNull();
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Scope")).isNull();
    }

    @Test
    void optionsPreflight_shouldPassWithoutToken_andStripIdentityHeaders() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.options("/api/imports/upload-sessions")
                        .header("X-User-Id", "999")
                        .build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(chained.get())
                .as("OPTIONS 预检不携带 Authorization，必须放行以支撑 CORS 白名单（plan.md#4.4）")
                .isNotNull();
        assertThat(chained.get().getRequest().getHeaders().getFirst("X-User-Id"))
                .as("预检请求同样必须剥离外部伪造身份头（plan.md#2.6）").isNull();
    }

    @Test
    void malformedSessionJson_shouldReturn401_andNotContinue() {
        seedToken(TOKEN, "{not-json");
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/imports/upload-sessions")
                        .header("Authorization", "Bearer " + TOKEN)
                        .build());
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(exchange.getResponse().getStatusCode())
                .as("会话数据不可解析=令牌校验失败，必须 401 显式拒绝，不得匿名放行（plan.md#4.4 认证安全）")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(chained.get()).as("不匿名放行").isNull();
        assertThat(exchange.getResponse().getBodyAsString().block())
                .as("错误响应必须携带稳定错误码（plan.md#3.6）").contains("\"code\":\"UNAUTHENTICATED\"");
    }

    @Test
    void tokenFilter_shouldRunAfterRequestIdFilter() {
        assertThat(filter.getOrder())
                .as("令牌校验必须在请求 ID 建立之后执行，错误响应携带同一 requestId（plan.md#4.3）")
                .isGreaterThan(new RequestIdFilter().getOrder());
    }

    private static GatewayFilterChain capture(AtomicReference<ServerWebExchange> target) {
        return ex -> {
            target.set(ex);
            return reactor.core.publisher.Mono.empty();
        };
    }

    private void seedToken(String token, String identityJson) {
        String key = RedisConfig.TOKEN_KEY_PREFIX + sha256Hex(token);
        template.opsForValue().set(key, identityJson).block();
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
            throw new IllegalStateException("SHA-256 摘要计算失败", e);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
