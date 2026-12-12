package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T145 — plan.md#5.2 跨服务契约测试（WireMock）
// plan.md#5.5：内部 API 由提供方与调用方契约共同验证，contracts/ 共享样例是唯一事实来源。
// 覆盖 plan.md#3.4 内部 API 表中"调用方=数据服务"的客户端：
//   UserConfigClient（school-city、region-cities）、AiFieldMappingClient（field-mappings）、
//   AiCapabilityClient（skill-extractions、tag-mappings、job-classifications）、
//   CourseCoverageClient、CourseTagMergeClient（幂等合并）。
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
import com.jLu.config.AiFeignConfig;
import com.jLu.config.LoggingConfig;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.FieldMappingRequest;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.RawTagInput;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMappingRequest;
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
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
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
        assertThat(result).as("客户端必须显式返回结果，不返回 null 掩盖错误").isNotNull();
        assertSameShape(readTree(kase.okBody), toTree(result));
        // 请求契约同形（请求体形状与调用方 DTO 序列化一致，GET 无请求体）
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
        for (String service : Arrays.asList("ai-service", "user-service", "course-service")) {
            Map<String, Object> timeouts = (Map<String, Object>) clientConfig.get(service);
            assertThat(timeouts).as("feign.client.config.%s 必须显式配置超时", service).isNotNull();
            assertThat((Integer) timeouts.get("connectTimeout")).as("%s connectTimeout", service).isPositive();
            assertThat((Integer) timeouts.get("readTimeout")).as("%s readTimeout", service).isPositive();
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

    // ================= ⑤ 幂等合并（AC-46：CourseTagMergeClient 按 mergeId 幂等） =================

    @Test
    void courseTagMergeClient_repeatCall_shouldBeIdempotentByMergeId() {
        String body = loadContract("internal-tag-merge.sample.json");
        server.stubFor(post(urlEqualTo("/internal/tag-merges/M20261203001"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body)));
        CourseTagMergeClient client = client(CourseTagMergeClient.class, "course-service", CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        TagMergeRequest request = new TagMergeRequest();
        request.setSourceTagIds(Arrays.asList("21", "22"));
        request.setTargetTagId("23");

        Object first = client.migrateTagRelations("M20261203001", request);
        Object second = client.migrateTagRelations("M20261203001", request);

        JsonNode expected = readTree(body);
        assertSameShape(expected, toTree(first));
        assertSameShape(expected, toTree(second));
        // 幂等语义：同一 mergeId 重复调用返回同一步骤结果（mergeId/migratedCount 一致）
        assertThat(toTree(second)).isEqualTo(toTree(first));
        server.verify(2, postRequestedFor(urlEqualTo("/internal/tag-merges/M20261203001")));
    }

    // ================= 用例注册表：plan.md#3.4 "调用方=数据服务" 逐一覆盖 =================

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
        // plan.md#3.4：用户服务 /internal/configs/school-city（GET，未配置不得猜测本地城市）
        list.add(new ClientCase("UserConfigClient#getSchoolCity", "user-service", UserConfigClient.class,
                "GET", "/internal/configs/school-city", null,
                loadContract("internal-configs-school-city.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        return ((UserConfigClient) client).getSchoolCity();
                    }
                }));
        // plan.md#3.4：用户服务 /internal/configs/region-cities（GET，长三角城市清单）
        list.add(new ClientCase("UserConfigClient#getRegionCities", "user-service", UserConfigClient.class,
                "GET", "/internal/configs/region-cities", null,
                loadContract("internal-configs-region-cities.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        return ((UserConfigClient) client).getRegionCities();
                    }
                }));
        // plan.md#3.4：AI 服务 /internal/ai/field-mappings（字段预映射，失败转人工 AC-44）
        // 请求契约：{databaseFields（key=标准编码、value=中文名称，取值域=来源字段映射规范）, headers}
        list.add(new ClientCase("AiFieldMappingClient#preMapFieldMappings", "ai-service", AiFieldMappingClient.class,
                "POST", "/internal/ai/field-mappings",
                "{\"databaseFields\":{\"company_name\":\"公司名称\",\"publish_time\":\"发布日期\"},"
                        + "\"headers\":[\"公司名称\", \"发布日期\", \"备注\"]}",
                loadContract("internal-ai-field-mappings.sample.json"), "{\"bad\":\"shape\"}",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        Map<String, String> databaseFields = new LinkedHashMap<String, String>();
                        databaseFields.put("company_name", "公司名称");
                        databaseFields.put("publish_time", "发布日期");
                        FieldMappingRequest request = new FieldMappingRequest();
                        request.setDatabaseFields(databaseFields);
                        request.setHeaders(Arrays.asList("公司名称", "发布日期", "备注"));
                        return ((AiFieldMappingClient) client).preMapFieldMappings(request);
                    }
                }));
        // plan.md#3.4：AI 服务 /internal/ai/skill-extractions（原始标签抽取）
        list.add(new ClientCase("AiCapabilityClient#extractSkills", "ai-service", AiCapabilityClient.class,
                "POST", "/internal/ai/skill-extractions",
                "{\"jobs\":[{\"id\":\"J001\",\"jobName\":\"java高级开发工程师\",\"jd\":\"熟悉 Java 技术栈\",\"skills\":[\"java\"]}]}",
                loadContract("internal-ai-skill-extractions.sample.json"), "{\"bad\":\"shape\"}",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        return ((AiCapabilityClient) client).extractSkills(skillExtractionRequest());
                    }
                }));
        // plan.md#3.4：AI 服务 /internal/ai/tag-mappings（标准映射；输出契约七字段，
        //   无独立共享样例——T083 口径"按 plan.md#3.4 输出契约直接断言"，缺口见汇报）
        list.add(new ClientCase("AiCapabilityClient#mapTags", "ai-service", AiCapabilityClient.class,
                "POST", "/internal/ai/tag-mappings",
                "{\"standardTags\":{\"T1\":\"大模型应用开发\"},\"rawTags\":[{\"id\":\"R1\",\"tagText\":\"springboot\"}]}",
                "[{\"rawTagId\":\"R1\",\"rawTagText\":\"springboot\",\"standardTagKey\":\"T1\","
                        + "\"standardTagValue\":\"大模型应用开发\",\"matchType\":\"完全匹配\",\"level\":\"100%\",\"status\":\"已映射\"}]",
                "{\"bad\":\"shape\"}",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        Map<String, String> standardTags = new LinkedHashMap<String, String>();
                        standardTags.put("T1", "大模型应用开发");
                        TagMappingRequest request = new TagMappingRequest();
                        request.setStandardTags(standardTags);
                        request.setRawTags(Arrays.asList(rawTag("R1", "springboot")));
                        return ((AiCapabilityClient) client).mapTags(request);
                    }
                }));
        // plan.md#3.4：AI 服务 /internal/ai/job-classifications（岗位族/AI协同/软数智云；网络失败不得默认其他岗位）
        list.add(new ClientCase("AiCapabilityClient#classifyJobs", "ai-service", AiCapabilityClient.class,
                "POST", "/internal/ai/job-classifications",
                "{\"jobs\":[{\"id\":\"J001\",\"jobName\":\"java高级开发工程师\",\"jd\":\"熟悉 Java 技术栈\",\"skills\":[\"java\"]}],"
                        + "\"companies\":[{\"id\":\"C001\",\"companyName\":\"微步在线\"}]}",
                loadContract("internal-ai-job-classifications.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        return ((AiCapabilityClient) client).classifyJobs(jobClassificationRequest());
                    }
                }));
        // plan.md#3.4：课程服务 /internal/course-coverage（课程覆盖快照）
        list.add(new ClientCase("CourseCoverageClient#getCoverage", "course-service", CourseCoverageClient.class,
                "POST", "/internal/course-coverage",
                "{\"standardTagIds\":[\"9001\",\"9003\"],\"curriculumId\":1}",
                loadContract("internal-course-coverage.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        CourseCoverageRequest request = new CourseCoverageRequest();
                        request.setStandardTagIds(Arrays.asList("9001", "9003"));
                        request.setCurriculumId(1L);
                        return ((CourseCoverageClient) client).getCoverage(request);
                    }
                }));
        // plan.md#3.4：课程服务 /internal/tag-merges/{mergeId}（幂等迁移课程关联，AC-46）
        list.add(new ClientCase("CourseTagMergeClient#migrateTagRelations", "course-service", CourseTagMergeClient.class,
                "POST", "/internal/tag-merges/M20261203001",
                "{\"sourceTagIds\":[\"21\",\"22\"],\"targetTagId\":\"23\"}",
                loadContract("internal-tag-merge.sample.json"), "[1,2]",
                new ClientCall() {
                    @Override
                    public Object call(Object client) {
                        TagMergeRequest request = new TagMergeRequest();
                        request.setSourceTagIds(Arrays.asList("21", "22"));
                        request.setTargetTagId("23");
                        return ((CourseTagMergeClient) client).migrateTagRelations("M20261203001", request);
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
                .requestInterceptor(new AiFeignConfig().requestIdPropagationInterceptor())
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

    private static SkillExtractionRequest skillExtractionRequest() {
        return new SkillExtractionRequest(Arrays.asList(aiJob()));
    }

    private static JobClassificationRequest jobClassificationRequest() {
        JobClassificationRequest request = new JobClassificationRequest();
        request.setJobs(Arrays.asList(aiJob()));
        request.setCompanies(Arrays.asList(new CompanyInput("C001", "微步在线")));
        return request;
    }

    private static AiJobInput aiJob() {
        AiJobInput job = new AiJobInput();
        job.setId("J001");
        job.setJobName("java高级开发工程师");
        job.setJd("熟悉 Java 技术栈");
        job.setSkills(Arrays.asList("java"));
        return job;
    }

    private static RawTagInput rawTag(String id, String tagText) {
        RawTagInput tag = new RawTagInput();
        tag.setId(id);
        tag.setTagText(tagText);
        return tag;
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
