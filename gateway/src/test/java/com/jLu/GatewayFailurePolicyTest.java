package com.jLu;

// Implements: [REQ-02] tasks.md T405 — plan.md#1.5“网关无法读取 Redis 令牌存储验令牌 → 503/401 明确策略，
// 不得匿名放行或默认拥有权限”行、plan.md#3.6“下游服务不可用 | 503；携带 requestId 与服务标识，不伪装空结果”行、
// plan.md#3.6 401 行（未登录/令牌失效）、plan.md#ADR-03（网关直读 Redis 令牌存储，不回退调用用户服务 introspection）、
// spec.md#AC-02（未登录/错误凭证拒绝访问且明确提示，不泄露业务数据）。
// 测试接缝：真实网关（路由/过滤器/错误投影）+ 模拟用户/业务服务（plan.md#5.2，WireMock 每服务一桩）；
// Redis 令牌存储为内存替身（plan.md#5.2，用户裁决 2026-11-30）。
import com.jLu.support.GatewayClient;
import com.jLu.support.GatewayTestHarness;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = GatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // 隔离上下文缓存标记：本类与 AuthorizationIntegrationTest 各持独立下游桩地址，禁止复用上下文
        properties = "integration.marker=failure-policy")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GatewayFailurePolicyTest {

    private static final String VALID_TOKEN = "opaque-token-valid-user";
    private static final String REQUEST_ID = "ac02-failure-policy-001";

    private static GatewayTestHarness harness;

    @LocalServerPort
    private int port;

    private GatewayClient client;

    @BeforeAll
    static void startHarness() throws IOException {
        harness = GatewayTestHarness.start();
        harness.seedToken(VALID_TOKEN, 201, java.util.Collections.singletonList("TEACHER"), "SCHOOL");
    }

    @AfterAll
    static void stopHarness() throws IOException {
        harness.close();
    }

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) throws IOException {
        harness.registerDynamicProperties(registry);
    }

    @BeforeEach
    void newClient() {
        harness.resetStubs();
        client = new GatewayClient(WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + port).build());
    }

    /** spec.md#AC-02：未登录访问业务功能必须 401 明确提示，不得触达下游、不泄露业务数据（plan.md#3.6 401 行）。 */
    @Test
    @Order(1)
    void ac02_requestWithoutToken_shouldBeRejected401_andNotReachAnyDownstream() {
        GatewayClient.Result result = client.get("/api/imports", null, REQUEST_ID, null);

        assertThat(result.status())
                .as("[AC-02] 未登录必须返回 401 明确策略（plan.md#3.6），实际响应=%s", result.body())
                .isEqualTo(401);
        GatewayTestHarness.assertApiErrorContract(result.body(), "UNAUTHENTICATED", REQUEST_ID);
        assertThat(result.header("X-Request-Id"))
                .as("[AC-02] 错误响应必须携带同一 requestId（plan.md#4.3）").isEqualTo(REQUEST_ID);
        harness.verifyNoDownstreamCall();
    }

    /** spec.md#AC-02：错误凭证（令牌失效）401 明确策略，不匿名放行（plan.md#1.5/plan.md#3.6）。 */
    @Test
    @Order(2)
    void ac02_invalidToken_shouldBeRejected401_andNotReachAnyDownstream() {
        GatewayClient.Result result = client.get("/api/imports", "opaque-token-unknown", REQUEST_ID, null);

        assertThat(result.status())
                .as("[AC-02] 令牌失效必须 401（plan.md#3.6 401 行），实际响应=%s", result.body())
                .isEqualTo(401);
        GatewayTestHarness.assertApiErrorContract(result.body(), "UNAUTHENTICATED", REQUEST_ID);
        harness.verifyNoDownstreamCall();
    }

    /**
     * plan.md#3.6“下游服务不可用 | 503；携带 requestId 与服务标识，不伪装空结果”：
     * 下游（模拟业务服务）返回不可用 503 时，网关必须原样透传 ApiError 契约体（service/requestId 字段保留），
     * 不得改写为空成功。
     */
    @Test
    @Order(3)
    void plan36_downstreamUnavailability503_shouldPassThroughUnmasked_withRequestIdAndServiceIdentity() {
        harness.stub(GatewayTestHarness.DATA_SERVICE).stubFor(get(urlEqualTo("/api/v1/imports"))
                .willReturn(aResponse().withStatus(503)
                        .withHeader("Content-Type", "application/json;charset=UTF-8")
                        .withBody("{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"data-service 依赖不可用\","
                                + "\"requestId\":\"" + REQUEST_ID + "\",\"service\":\"data-service\"}")));

        GatewayClient.Result result = client.get("/api/imports", VALID_TOKEN, REQUEST_ID, null);

        assertThat(result.status())
                .as("[plan.md#3.6] 下游 503 必须原样透传，不得伪装成功，实际响应=%s", result.body())
                .isEqualTo(503);
        assertThat(result.body())
                .as("[plan.md#3.6] 错误体必须原样透传下游 ApiError 契约体（携带 requestId 与服务标识）")
                .isEqualTo("{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"data-service 依赖不可用\","
                        + "\"requestId\":\"" + REQUEST_ID + "\",\"service\":\"data-service\"}");
        GatewayTestHarness.assertApiErrorContract(result.body(), "SERVICE_UNAVAILABLE", REQUEST_ID);
    }

    /**
     * plan.md#3.6“下游服务不可用 | 503；携带 requestId 与服务标识，不伪装空结果”：
     * 下游进程不可达（连接失败）时，网关必须 503 显式失败并携带 requestId 与服务标识，
     * 不得返回 2xx/空数据伪装成功（plan.md#1.6 显式失败）。
     */
    @Test
    @Order(4)
    void plan36_downstreamProcessUnavailable_shouldFailExplicitly503_withRequestIdAndServiceIdentity() {
        harness.stub(GatewayTestHarness.DATA_SERVICE).stop();
        try {
            GatewayClient.Result result = client.get("/api/imports", VALID_TOKEN, REQUEST_ID, null);

            assertThat(result.status())
                    .as("[plan.md#3.6] 下游不可用必须 503 显式失败，不得伪装空结果，实际响应=%d 体=%s"
                                    + "（T405 熔断项：生产缺网关侧下游失败→503 ApiError 映射，见《熔断报告》，严禁放宽断言凑绿）",
                            result.status(), result.body())
                    .isEqualTo(503);
            GatewayTestHarness.assertApiErrorContract(result.body(), "SERVICE_UNAVAILABLE", REQUEST_ID);
            assertThat(result.header("X-Request-Id"))
                    .as("[plan.md#4.3] 错误响应必须携带同一 requestId").isEqualTo(REQUEST_ID);
            String service = extractService(result.body());
            assertThat(service)
                    .as("[plan.md#3.6] 503 错误体必须携带服务标识（ApiError.service：网关自身或不可达的下游服务）")
                    .isIn("gateway", "data-service");
        } finally {
            harness.stub(GatewayTestHarness.DATA_SERVICE).start();
        }
    }

    /**
     * plan.md#1.5“网关无法读取 Redis 令牌存储验令牌 → 503/401 明确策略，不得匿名放行或默认拥有权限”：
     * 令牌存储不可用必须 503 显式失败，不匿名放行、不回退调用用户服务（plan.md#ADR-03 无 introspection）、
     * 不伪装空结果。
     */
    @Test
    @Order(5)
    void plan15_redisTokenStoreUnavailable_shouldFailExplicitly503_neverAnonymousOrFallbackToUserService()
            throws IOException {
        harness.stopRedis();

        GatewayClient.Result result = client.get("/api/imports", VALID_TOKEN, REQUEST_ID, null);

        assertThat(result.status())
                .as("[plan.md#1.5] 令牌存储不可用必须 503 明确策略，不得匿名放行，实际响应=%d 体=%s",
                        result.status(), result.body())
                .isEqualTo(503);
        GatewayTestHarness.assertApiErrorContract(result.body(), "SERVICE_UNAVAILABLE", REQUEST_ID);
        assertThat(result.header("X-Request-Id"))
                .as("[plan.md#4.3] 错误响应必须携带同一 requestId").isEqualTo(REQUEST_ID);
        harness.verifyNoDownstreamCall();
    }

    private static String extractService(String body) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("service").asText();
        } catch (IOException e) {
            throw new AssertionError("错误响应不是合法 JSON：" + body, e);
        }
    }
}
