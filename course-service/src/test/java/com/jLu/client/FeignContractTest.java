package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T145 — plan.md#5.2 跨服务契约测试（WireMock）
// plan.md#5.5：内部 API 由提供方与调用方契约共同验证，contracts/ 共享样例是唯一事实来源。
// 覆盖 plan.md#3.4 内部 API 表中"调用方=课程服务"的客户端：
//   AdjustmentSnapshotClient（/internal/analytics/adjustment-snapshot）、
//   AdjustmentSuggestionAiClient（/internal/ai/adjustment-suggestions）、
//   StandardTagExistenceClient（/internal/skills/tags/existence）、
//   CacheInvalidateClient（/internal/cache/invalidate，T145 新增端点，样例 internal-cache-invalidate.sample.json）。
// 每个客户端逐一断言（plan.md#5.2 跨服务契约测试行）：
//   ① 请求/响应契约与 contracts/*.sample.json 同形（assertSameShape）
//   ② 固定超时显式配置生效，超时按失败处理（plan.md#4.1 远程调用故障）
//   ③ 非法响应（结构不符/错误状态码）→ 显式转换 DownstreamServiceException/RemoteServiceUnavailableException
//   ④ requestId 透传（X-Request-Id 贯穿调用链，plan.md#4.3）
//   ⑤ 非幂等 POST 不自动盲目重试（plan.md#4.1）
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.matching.UrlPattern;
import com.jLu.config.LoggingConfig;
import com.jLu.dto.AdjustmentSnapshotRequest;
import com.jLu.dto.AdjustmentSuggestionRequest;
import com.jLu.dto.AnalysisPeriod;
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import feign.Feign;
import feign.Request;
import feign.RequestTemplate;
import feign.Target;
import feign.codec.Encoder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.MDC;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

class FeignContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 请求/响应超时按失败处理用小超时断言（固定超时配置值由 feignTimeouts 显式配置测试固定）。 */
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 3000;
    private static final int SLOW_READ_TIMEOUT_MS = 250;

    private static WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
        MDC.remove(LoggingConfig.REQUEST_ID_MDC_KEY);
    }

    // ================= ① 请求/响应契约同形（assertSameShape，共享样例） =================

    @ParameterizedTest(name = "[AC-10] {0} 请求/响应与契约样例同形")
    @MethodSource("allCases")
    void contract_shouldMatchSharedSampleShape(ClientCase kase) {
        server.stubFor(kase.wireStub(kase.okBody));
        Object result = kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS));
        JsonNode expected = readTree(kase.okBody);
        if (result != null) {
            assertSameShape(expected, toTree(result));
        } else {
            // void 客户端（cache/invalidate 确认式调用）：响应样例固定提供方形状，不解析响应体
            assertThat(expected.isObject()).as("void 端点响应样例必须为对象").isTrue();
        }
        if (kase.requestJson != null) {
            JsonNode sent = readTree(server.getAllServeEvents().get(0).getRequest().getBodyAsString());
            assertSameShape(readTree(kase.requestJson), sent);
        }
    }

    // ================= ② 固定超时：显式配置生效、超时按失败处理（plan.md#4.1） =================

    @ParameterizedTest(name = "[AC-10] {0} 超时按失败处理且不自动重试")
    @MethodSource("allCases")
    void timeout_shouldFailExplicitlyWithoutRetry(ClientCase kase) {
        server.stubFor(kase.wireStubDelayed(kase.okBody, 1200));
        assertThatThrownBy(() -> kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, SLOW_READ_TIMEOUT_MS)))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).contains(kase.service).contains("requestId");
                    assertThat(((RemoteServiceUnavailableException) e).getDownstreamService()).isEqualTo(kase.service);
                });
        server.verify(1, kase.wireRequestedFor(urlEqualTo(kase.path)));
    }

    @Test
    void feignTimeouts_shouldBeExplicitlyConfiguredForEveryDownstreamService() throws Exception {
        // 禁隐式默认：每个下游服务显式声明 connectTimeout/readTimeout（plan.md#4.2/4.1）
        Map<String, Object> root;
        try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
            assertThat(in).as("application.yml 必须在类路径上").isNotNull();
            root = new Yaml().load(in);
        }
        Map<String, Object> feign = (Map<String, Object>) root.get("feign");
        Map<String, Object> clientConfig = (Map<String, Object>) ((Map<String, Object>) feign.get("client")).get("config");
        for (String service : Arrays.asList("data-service", "ai-service")) {
            Map<String, Object> timeouts = (Map<String, Object>) clientConfig.get(service);
            assertThat(timeouts).as("feign.client.config.%s 必须显式配置超时", service).isNotNull();
            assertThat((Integer) timeouts.get("connectTimeout")).as("%s connectTimeout", service).isPositive();
            assertThat((Integer) timeouts.get("readTimeout")).as("%s readTimeout", service).isPositive();
        }
    }

    /**
     * 显式超时必须真正生效：OpenFeign 3.1.x 按 contextId 查找 feign.client.config.*（FeignClientFactoryBean.configureFeign），
     * 服务名键不匹配 contextId → 落回 Feign 默认 read 60s（隐式默认，违反 ADR-04 固定超时/plan.md#4.2 显式配置）。
     * 每个客户端须以 configuration 绑定 Request.Options，预算取自 application.yml 服务名键（单一事实来源）。
     */
    @Test
    void feignClients_shouldBindExplicitRequestOptionsFromServiceBudgets() throws Exception {
        Map<String, Object> root;
        try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
            assertThat(in).as("application.yml 必须在类路径上").isNotNull();
            root = new Yaml().load(in);
        }
        Map<String, Object> clientConfig = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) root.get("feign"))
                .get("client")).get("config");
        Map<String, Class<?>> timeoutConfigByService = new HashMap<String, Class<?>>();
        timeoutConfigByService.put("data-service", DataServiceTimeoutConfig.class);
        timeoutConfigByService.put("ai-service", AiServiceTimeoutConfig.class);
        Map<Class<?>, String> serviceByClient = new HashMap<Class<?>, String>();
        serviceByClient.put(AdjustmentSnapshotClient.class, "data-service");
        serviceByClient.put(AdjustmentSuggestionAiClient.class, "ai-service");
        serviceByClient.put(CacheInvalidateClient.class, "data-service");
        serviceByClient.put(StandardTagExistenceClient.class, "data-service");

        for (Map.Entry<Class<?>, String> entry : serviceByClient.entrySet()) {
            Class<?> apiType = entry.getKey();
            String service = entry.getValue();
            FeignClient annotation = apiType.getAnnotation(FeignClient.class);
            assertThat(annotation).as("%s 必须为 @FeignClient 客户端", apiType.getSimpleName()).isNotNull();
            Class<?>[] configurations = annotation.configuration();
            assertThat(configurations)
                    .as("%s 必须绑定 configuration 显式 Request.Options（禁隐式默认 60s）", apiType.getSimpleName())
                    .containsExactly(timeoutConfigByService.get(service));
            Map<String, Object> budgets = (Map<String, Object>) clientConfig.get(service);
            int connectMs = (Integer) budgets.get("connectTimeout");
            int readMs = (Integer) budgets.get("readTimeout");
            boolean optionsBeanFound = false;
            for (Method method : configurations[0].getDeclaredMethods()) {
                if (method.isAnnotationPresent(Bean.class)
                        && Request.Options.class.isAssignableFrom(method.getReturnType())) {
                    optionsBeanFound = true;
                    Request.Options options = (Request.Options) method.invoke(
                            configurations[0].newInstance(), connectMs, readMs);
                    assertThat(options.connectTimeoutMillis())
                            .as("%s connectTimeout 须取 yml %s 预算", apiType.getSimpleName(), service)
                            .isEqualTo(connectMs);
                    assertThat(options.readTimeoutMillis())
                            .as("%s readTimeout 须取 yml %s 预算", apiType.getSimpleName(), service)
                            .isEqualTo(readMs);
                }
            }
            assertThat(optionsBeanFound)
                    .as("%s 的 configuration 必须提供 Request.Options @Bean", configurations[0].getSimpleName())
                    .isTrue();
        }
    }

    // ================= ③ 非法响应：结构不符/错误状态码 → 显式转换异常 =================

    @ParameterizedTest(name = "[AC-10] {0} 非法响应结构 → DownstreamServiceException")
    @MethodSource("casesWithBadBody")
    void illegalResponseShape_shouldThrowDownstreamServiceException(ClientCase kase) {
        server.stubFor(kase.wireStub(kase.badBody));
        Throwable thrown = catchThrowable(
                () -> kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)));
        assertThat(thrown).isInstanceOf(DownstreamServiceException.class);
        assertThat(thrown.getMessage()).contains(kase.service).contains("requestId");
        assertThat(((DownstreamServiceException) thrown).getDownstreamService()).isEqualTo(kase.service);
    }

    @ParameterizedTest(name = "[AC-10] {0} 下游 500 → DownstreamServiceException 且不吞错")
    @MethodSource("allCases")
    void downstreamErrorStatus_shouldThrowDownstreamServiceException(ClientCase kase) {
        server.stubFor(kase.wireStubStatus("{\"error\":\"boom\"}", 500));
        Throwable thrown = catchThrowable(
                () -> kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)));
        assertThat(thrown).isInstanceOf(DownstreamServiceException.class);
        assertThat(thrown.getMessage()).contains(kase.service).contains("status=500").contains("requestId");
        // 非幂等 POST 不自动盲目重试（plan.md#4.1）：失败恰好 1 次请求
        server.verify(1, kase.wireRequestedFor(urlEqualTo(kase.path)));
    }

    @ParameterizedTest(name = "[AC-10] {0} 下游 503 → RemoteServiceUnavailableException")
    @MethodSource("allCases")
    void serviceUnavailableStatus_shouldThrowRemoteServiceUnavailableException(ClientCase kase) {
        server.stubFor(kase.wireStubStatus("{\"error\":\"unavailable\"}", 503));
        Throwable thrown = catchThrowable(
                () -> kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)));
        assertThat(thrown).isInstanceOf(RemoteServiceUnavailableException.class);
        assertThat(thrown.getMessage()).contains(kase.service).contains("requestId");
        assertThat(((RemoteServiceUnavailableException) thrown).getDownstreamService()).isEqualTo(kase.service);
    }

    // ================= ④ requestId 透传（plan.md#4.3 下游 Client 继续透传） =================

    @ParameterizedTest(name = "[AC-10] {0} X-Request-Id 贯穿调用链")
    @MethodSource("allCases")
    void requestId_shouldPropagateToDownstream(ClientCase kase) {
        MDC.put(LoggingConfig.REQUEST_ID_MDC_KEY, "REQ-CONTRACT-1");
        server.stubFor(kase.wireStub(kase.okBody));
        kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS));
        server.verify(1, kase.wireRequestedFor(urlEqualTo(kase.path))
                .withHeader(LoggingConfig.REQUEST_ID_HEADER, equalTo("REQ-CONTRACT-1")));
    }

    @ParameterizedTest(name = "[AC-10] {0} 异常诊断含服务名与 requestId")
    @MethodSource("allCases")
    void failure_shouldCarryServiceNameAndRequestId(ClientCase kase) {
        MDC.put(LoggingConfig.REQUEST_ID_MDC_KEY, "REQ-CONTRACT-2");
        server.stubFor(kase.wireStubStatus("{\"error\":\"boom\"}", 500));
        Throwable thrown = catchThrowable(
                () -> kase.call.call(client(kase.apiType, kase.service, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)));
        assertThat(thrown).isInstanceOf(DownstreamServiceException.class);
        assertThat(thrown.getMessage()).contains(kase.service).contains("REQ-CONTRACT-2");
    }

    // ================= 用例注册表：plan.md#3.4 "调用方=课程服务" 逐一覆盖 =================

    static Stream<ClientCase> allCases() {
        return cases().stream();
    }

    static Stream<ClientCase> casesWithBadBody() {
        List<ClientCase> withBad = new ArrayList<ClientCase>();
        for (ClientCase kase : cases()) {
            if (kase.badBody != null) {
                withBad.add(kase);
            }
        }
        return withBad.stream();
    }

    private static List<ClientCase> cases() {
        List<ClientCase> list = new ArrayList<ClientCase>();
        // plan.md#3.4：数据服务 /internal/analytics/adjustment-snapshot（建议所需正式分析快照，不暴露数据库）
        list.add(new ClientCase("AdjustmentSnapshotClient#fetchSnapshot", "data-service", AdjustmentSnapshotClient.class,
                "POST", "/internal/analytics/adjustment-snapshot",
                "{\"analysisPeriod\":{\"from\":\"2026-01-01T00:00:00\",\"to\":\"2026-04-01T00:00:00\"},\"page\":1,\"pageSize\":500}",
                loadContract("internal-analytics-snapshot.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        return ((AdjustmentSnapshotClient) client).fetchSnapshot(
                                new AdjustmentSnapshotRequest(new AnalysisPeriod("2026-01-01T00:00:00", "2026-04-01T00:00:00")));
                    }
                }));
        // plan.md#3.4：AI 服务 /internal/ai/adjustment-suggestions（基于调用方快照生成建议，analysis_period 必填）
        list.add(new ClientCase("AdjustmentSuggestionAiClient#generate", "ai-service", AdjustmentSuggestionAiClient.class,
                "POST", "/internal/ai/adjustment-suggestions",
                "{\"analysisPeriod\":\"2026 Q1-Q2\",\"academicYear\":\"2026-2027\",\"versionNo\":\"V1\","
                        + "\"recommendedTypes\":[\"专业方向\",\"课程内容\"],\"notes\":\"补充说明\",\"jobs\":[],"
                        + "\"courseSystem\":null,\"tagVocabulary\":[]}",
                loadContract("internal-ai-adjustment-suggestions.sample.json"), "{\"bad\":\"shape\"}",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        return ((AdjustmentSuggestionAiClient) client).generate(adjustmentSuggestionRequest());
                    }
                }));
        // plan.md#3.4：数据服务 /internal/skills/tags/existence（REL-18 存在性校验，用户裁决 2026-12-04 选项 B）
        list.add(new ClientCase("StandardTagExistenceClient#checkExistence", "data-service", StandardTagExistenceClient.class,
                "POST", "/internal/skills/tags/existence",
                "{\"tagIds\":[\"9001\",\"9002\",\"9999\"]}",
                loadContract("internal-skills-tags-existence.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        SkillTagExistenceRequest request = new SkillTagExistenceRequest();
                        request.setTagIds(Arrays.asList("9001", "9002", "9999"));
                        return ((StandardTagExistenceClient) client).checkExistence(request);
                    }
                }));
        // plan.md#3.4：数据服务 /internal/cache/invalidate（T145 新增端点；调用失败记录日志回源，不阻断课程生效）
        list.add(new ClientCase("CacheInvalidateClient#invalidate", "data-service", CacheInvalidateClient.class,
                "POST", "/internal/cache/invalidate", null,
                loadContract("internal-cache-invalidate.sample.json"), null,
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        ((CacheInvalidateClient) client).invalidate();
                        return null;
                    }
                }));
        return list;
    }

    // ================= Feign 封装（T146 client/ 组件，与运行时同一组件） =================

    private static <T> T client(Class<T> apiType, String service, int connectMs, int readMs) {
        // 与 Spring Cloud OpenFeign 一致：目标 URL = baseUrl + @FeignClient(path)
        String targetUrl = server.baseUrl() + apiType.getAnnotation(
                org.springframework.cloud.openfeign.FeignClient.class).path();
        return Feign.builder()
                .contract(new org.springframework.cloud.openfeign.support.SpringMvcContract())
                .encoder(JSON_ENCODER)
                .decoder(new DownstreamResponseDecoder())
                .errorDecoder(new DownstreamErrorDecoder())
                .retryer(new DownstreamNoRetryPolicy())
                .addCapability(new DownstreamDecodeCapability())
                .requestInterceptor(new FeignClientConfig().requestIdPropagationInterceptor())
                .options(new Request.Options(connectMs, readMs))
                .target(new Target.HardCodedTarget<T>(apiType, service, targetUrl));
    }

    private static final Encoder JSON_ENCODER = new Encoder() {
        @Override
        public void encode(Object object, Type bodyType, RequestTemplate template) {
            try {
                template.header("Content-Type", "application/json");
                template.body(MAPPER.writeValueAsBytes(object), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("请求体序列化失败", e);
            }
        }
    };

    // ================= 夹具与断言 =================

    private static AdjustmentSuggestionRequest adjustmentSuggestionRequest() {
        AdjustmentSuggestionRequest request = new AdjustmentSuggestionRequest();
        request.setAnalysisPeriod("2026 Q1-Q2");
        request.setAcademicYear("2026-2027");
        request.setVersionNo("V1");
        request.setRecommendedTypes(Arrays.asList("专业方向", "课程内容"));
        request.setNotes("补充说明");
        return request;
    }

    private static String loadContract(String name) {
        try {
            Path path = Paths.get("..", "contracts", name);
            if (!Files.exists(path)) {
                path = Paths.get("contracts", name);
            }
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("契约样例缺失：" + name, e);
        }
    }

    private static JsonNode readTree(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException("JSON 解析失败：" + json, e);
        }
    }

    private static JsonNode toTree(Object value) {
        try {
            return MAPPER.readTree(MAPPER.writeValueAsString(value));
        } catch (IOException e) {
            throw new IllegalStateException("结果序列化失败", e);
        }
    }

    /** 契约同形断言（与 InternalTagMergeControllerTest 同口径：节点类型 + 键集 + 递归）。 */
    private static void assertSameShape(JsonNode expected, JsonNode actual) {
        assertThat(actual.getNodeType()).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            List<String> expectedNames = new ArrayList<String>();
            expected.fieldNames().forEachRemaining(expectedNames::add);
            List<String> actualNames = new ArrayList<String>();
            actual.fieldNames().forEachRemaining(actualNames::add);
            assertThat(actualNames).containsExactlyInAnyOrderElementsOf(expectedNames);
            for (String name : expectedNames) {
                assertSameShape(expected.get(name), actual.get(name));
            }
        } else if (expected.isArray()) {
            assertThat(actual.size()).isEqualTo(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                assertSameShape(expected.get(i), actual.get(i));
            }
        }
    }

    /** 单客户端用例（plan.md#3.4 内部 API 行 → 调用方客户端）。 */
    private static final class ClientCase {

        final String key;
        final String service;
        final Class<?> apiType;
        final String method;
        final String path;
        final String requestJson;
        final String okBody;
        final String badBody;
        final ClientCall call;

        ClientCase(String key, String service, Class<?> apiType, String method, String path,
                   String requestJson, String okBody, String badBody, ClientCall call) {
            this.key = key;
            this.service = service;
            this.apiType = apiType;
            this.method = method;
            this.path = path;
            this.requestJson = requestJson;
            this.okBody = okBody;
            this.badBody = badBody;
            this.call = call;
        }

        MappingBuilder wireStub(String body) {
            return stub(body, 200, 0);
        }

        MappingBuilder wireStubStatus(String body, int status) {
            return stub(body, status, 0);
        }

        MappingBuilder wireStubDelayed(String body, int delayMs) {
            return stub(body, 200, delayMs);
        }

        private MappingBuilder stub(String body, int status, int delayMs) {
            MappingBuilder builder = "GET".equals(method) ? get(urlEqualTo(path)) : post(urlEqualTo(path));
            ResponseDefinitionBuilder response = aResponse().withStatus(status)
                    .withHeader("Content-Type", "application/json").withBody(body);
            if (delayMs > 0) {
                response = response.withFixedDelay(delayMs);
            }
            return builder.willReturn(response);
        }

        RequestPatternBuilder wireRequestedFor(UrlPattern urlPattern) {
            return "GET".equals(method) ? getRequestedFor(urlPattern) : postRequestedFor(urlPattern);
        }

        @Override
        public String toString() {
            return key;
        }
    }

    private interface ClientCall {
        Object call(Object client);
    }
}
