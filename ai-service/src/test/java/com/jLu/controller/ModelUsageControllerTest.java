package com.jLu.controller;

// Implements: [REQ-31][AC-51] tasks.md T148 — AI 服务模型用量查询测试（ModelUsage）
// spec.md#REQ-31（模型用量查看）、spec.md#AC-51、spec.md#术语表"模型用量"（8 字段）、
// spec.md#外部依赖与约束 9（大模型套餐余量接口，接口参考 mimo credits-get）。
// 端点：GET /api/model-usage（plan.md#3.3 路由原文，勿加 /v1；实时透传不落库不缓存，异常 401、403、503）。
// 角色门与其他端点相反：仅 SYSTEM_ADMIN 放行；其他任何角色 403、未登录 401（spec.md#REQ-31 非系统管理员不得访问；
//   SUPER_ADMIN 豁免角色门，spec.md#用户与角色 2026-12-08 裁决）。
// WireMock 模拟大模型套餐余量接口（GET /v1/platform/token_plan，Token Plan API Key 鉴权），
// 细节封装在 TokenPlanUpstreamStub（controller 包不得依赖 ..client..，PackageDependencyTest）；
// 错误体 ApiError 契约体（T406-⑧）；超时/上游失败/响应结构非法 → 503 显式，不展示空值或伪造数值（AC-51）。
// 测试手法：MockMvc standalone 直挂 Controller + 真实 TokenPlanClient 指向 WireMock
// （user-service GlobalExceptionHandlerTest 同源手法；ai-service 既有控制器测试同为不开 Spring 的 POJO 测试）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.ModelUsage;
import com.jLu.service.TokenPlanClient;
import com.jLu.support.TokenPlanUpstreamStub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ModelUsageControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ADMIN = "SYSTEM_ADMIN";
    private static final String UPSTREAM_PATH = "/v1/platform/token_plan";
    private static final String API_KEY = "tp-test-key";

    private TokenPlanUpstreamStub upstream;

    @BeforeEach
    void setup() {
        upstream = new TokenPlanUpstreamStub(UPSTREAM_PATH);
        upstream.start();
    }

    @AfterEach
    void teardown() {
        upstream.stop();
    }

    /** 真实 TokenPlanClient 指向 WireMock（plan.md#4.1 固定连接/读取超时）。 */
    private MockMvc mockMvc(long timeoutMs) {
        TokenPlanClient client = new TokenPlanClient(upstream.url(), API_KEY, timeoutMs);
        return MockMvcBuilders.standaloneSetup(new ModelUsageController(client)).build();
    }

    private static MvcResult query(MockMvc mockMvc, Long userId, String userRoles) throws Exception {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.get("/api/model-usage");
        if (userId != null) {
            builder.header("X-User-Id", userId);
        }
        if (userRoles != null) {
            builder.header("X-User-Roles", userRoles);
        }
        return mockMvc.perform(builder).andReturn();
    }

    private static JsonNode bodyOf(MvcResult result) throws Exception {
        return MAPPER.readTree(result.getResponse().getContentAsByteArray());
    }

    /** 大模型套餐余量接口响应（spec 外部依赖 9，接口参考 mimo credits-get 响应样例）。 */
    private static String validUpstream() {
        return "{\"object\":\"token_plan\""
                + ",\"plan_code\":\"pro\""
                + ",\"period\":{\"start_at\":\"2026-09-21 23:59:59\",\"end_at\":\"2027-09-21 23:59:59\"}"
                + ",\"quota\":{\"total_credits\":10000000,\"used_credits\":1500000,\"remaining_credits\":8500000}"
                + ",\"auto_renew\":false,\"claw_enabled\":true}";
    }

    /** 负向断言：错误响应只含 ApiError 契约字段（T406-⑧），不含兜底 0、空对象或伪造的模型用量字段（AC-51）。 */
    private static void assertOnlyErrorWithoutFallback(JsonNode body) {
        Set<String> keys = new HashSet<String>();
        Iterator<String> it = body.fieldNames();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        assertThat(keys).as("错误响应只含 ApiError 契约字段，不得返回空对象或兜底数值")
            .containsExactlyInAnyOrder("code", "message", "requestId", "service");
        assertThat(body.get("message").asText()).isNotEmpty();
    }

    // ================= 8 字段映射（AC-51 实时展示五项+套餐属性，逐一映射） =================

    static Stream<Arguments> fieldMappings() {
        return Stream.of(
                Arguments.of("套餐标识", "/plan_code", "planCode", "\"pro\""),
                Arguments.of("计费周期起", "/period/start_at", "periodStart", "\"2026-09-21 23:59:59\""),
                Arguments.of("计费周期止", "/period/end_at", "periodEnd", "\"2027-09-21 23:59:59\""),
                Arguments.of("周期积分总额度", "/quota/total_credits", "totalCredits", "10000000"),
                Arguments.of("已用积分", "/quota/used_credits", "usedCredits", "1500000"),
                Arguments.of("剩余积分", "/quota/remaining_credits", "remainingCredits", "8500000"),
                Arguments.of("是否自动续费", "/auto_renew", "autoRenew", "false"),
                Arguments.of("是否启用 MiMo Claw", "/claw_enabled", "clawEnabled", "true"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fieldMappings")
    @DisplayName("[REQ-31][AC-51] ModelUsage 8 字段逐一映射套餐余量接口返回，展示值与接口返回一致")
    void modelUsage_shouldMapAllEightFields(String fieldName, String upstreamPath,
                                            String responseField, String expectedJson) throws Exception {
        upstream.stubJson(validUpstream());

        MvcResult result = query(mockMvc(3000), 1L, ADMIN);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode actual = bodyOf(result);
        assertThat(actual.get(responseField)).as(fieldName).isEqualTo(MAPPER.readTree(expectedJson));
        assertThat(actual.get(responseField)).as(fieldName + " 与接口返回一致（不重算、不修改）")
                .isEqualTo(MAPPER.readTree(validUpstream()).at(upstreamPath));
        // 仅 AI 服务持有 Token Plan API Key（plan.md#4.2），随请求以 Bearer 发送
        upstream.verifyAuthorizationBearer(API_KEY);
    }

    @Test
    @DisplayName("[plan.md#3.5] ModelUsage 响应与 contracts/model-usage.sample.json 同形（assertSameShape，ID/时间戳 String 序列化）")
    void modelUsageResponse_shouldMatchContractSampleShape() throws Exception {
        upstream.stubJson(validUpstream());

        JsonNode actual = bodyOf(query(mockMvc(3000), 1L, ADMIN));

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "model-usage.sample.json"))) {
            expected = MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = MAPPER.readTree(Files.newInputStream(Paths.get("contracts", "model-usage.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[REQ-31][AC-51] 展示值以大模型平台返回为准，不重算、不修改（剩余积分按上游原值透传）")
    void modelUsage_shouldPassThroughValues_withoutRecalculation() throws Exception {
        // 上游剩余积分 8500000 ≠ 总额度 10000000 - 已用 1000000，必须原样透传不得重算
        upstream.stubJson(validUpstream().replace("\"used_credits\":1500000", "\"used_credits\":1000000"));

        JsonNode actual = bodyOf(query(mockMvc(3000), 1L, ADMIN));

        assertThat(actual.get("totalCredits").asLong()).isEqualTo(10000000L);
        assertThat(actual.get("usedCredits").asLong()).isEqualTo(1000000L);
        assertThat(actual.get("remainingCredits").asLong())
                .as("剩余积分按接口返回原值展示，不得按 总额度-已用 重算为 9000000")
                .isEqualTo(8500000L);
    }

    // ================= 角色门（AC-51：仅系统管理员，其他任何角色 403、未登录 401；SUPER_ADMIN 豁免） =================

    @Test
    @DisplayName("[REQ-31][AC-51] 仅系统管理员可查看：其他任何角色 403、未登录 401，且不触达套餐余量接口")
    void roleGate_shouldAllowOnlySystemAdmin_andNotTouchUpstream() throws Exception {
        String[] deniedRoles = {"TEACHER", "AUDITOR", "DATA_ANALYST", "PROGRAM_DIRECTOR", null};
        for (String roles : deniedRoles) {
            MvcResult denied = query(mockMvc(3000), 66L, roles);
            assertThat(denied.getResponse().getStatus()).as("非系统管理员角色 %s", roles).isEqualTo(403);
            assertOnlyErrorWithoutFallback(bodyOf(denied));
        }
        MvcResult unauthenticated = query(mockMvc(3000), null, ADMIN);
        assertThat(unauthenticated.getResponse().getStatus()).isEqualTo(401);
        assertOnlyErrorWithoutFallback(bodyOf(unauthenticated));
        upstream.verifyRequestCount(0);
    }

    @Test
    @DisplayName("[spec.md#用户与角色 2026-12-08 裁决] SUPER_ADMIN 豁免角色门：可查看模型用量（200），未登录仍 401")
    void roleGate_shouldExemptSuperAdmin() throws Exception {
        upstream.stubJson(validUpstream());

        MvcResult superAdmin = query(mockMvc(3000), 66L, "SUPER_ADMIN");
        assertThat(superAdmin.getResponse().getStatus()).isEqualTo(200);
        assertThat(bodyOf(superAdmin).get("planCode").asText()).isEqualTo("pro");

        MvcResult unauthenticated = query(mockMvc(3000), null, "SUPER_ADMIN");
        assertThat(unauthenticated.getResponse().getStatus()).isEqualTo(401);
    }

    // ================= 失败显式（AC-51：超时/失败 → 503，不展示空值或伪造数值） =================

    @Test
    @DisplayName("[REQ-31][AC-51] 套餐余量接口超时 → 503 显式错误，不展示空值或伪造数值")
    void upstreamTimeout_shouldReturn503_withoutFallbackValues() throws Exception {
        upstream.stubJsonWithDelay(validUpstream(), 1500);

        MvcResult result = query(mockMvc(300), 1L, ADMIN);

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        JsonNode body = bodyOf(result);
        assertOnlyErrorWithoutFallback(body);
        assertThat(body.get("message").asText()).contains("套餐余量");
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 401})
    @DisplayName("[REQ-31][AC-51] 套餐余量接口失败（上游错误）→ 503 显式错误，不返回空对象或兜底数值")
    void upstreamFailure_shouldReturn503_withoutEmptyObject(int upstreamStatus) throws Exception {
        upstream.stubFailure(upstreamStatus, "boom");

        MvcResult result = query(mockMvc(3000), 1L, ADMIN);

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        JsonNode body = bodyOf(result);
        assertOnlyErrorWithoutFallback(body);
        assertThat(body.get("message").asText()).contains("套餐余量");
    }

    static Stream<Arguments> illegalUpstreamBodies() {
        return Stream.of(
                Arguments.of("空响应", ""),
                Arguments.of("空对象", "{}"),
                Arguments.of("非 JSON 文本", "套餐余量获取失败"),
                Arguments.of("非严格 JSON（尾随文本）", validUpstream() + "以上为余量"),
                Arguments.of("缺套餐标识", validUpstream().replace("\"plan_code\":\"pro\",", "")),
                Arguments.of("缺计费周期对象", validUpstream()
                        .replace("\"period\":{\"start_at\":\"2026-09-21 23:59:59\",\"end_at\":\"2027-09-21 23:59:59\"},", "")),
                Arguments.of("缺额度对象", validUpstream()
                        .replace("\"quota\":{\"total_credits\":10000000,\"used_credits\":1500000,\"remaining_credits\":8500000},", "")),
                Arguments.of("已用积分为字符串（类型非法）",
                        validUpstream().replace("\"used_credits\":1500000", "\"used_credits\":\"1500000\"")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalUpstreamBodies")
    @DisplayName("[REQ-31][AC-51] 响应结构非法 → 503 显式报错，不伪造数值、不以 0 或空值冒充")
    void illegalUpstreamResponse_shouldReturn503_withoutFabricatedValues(String caseName, String raw) throws Exception {
        upstream.stubJson(raw);

        MvcResult result = query(mockMvc(3000), 1L, ADMIN);

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        JsonNode body = bodyOf(result);
        assertOnlyErrorWithoutFallback(body);
        assertThat(body.get("message").asText()).contains("套餐余量");
    }

    // ================= 无落库无缓存（AC-51：实时透传，每次查询一次上游请求） =================

    @Test
    @DisplayName("[REQ-31][AC-51] 无落库无缓存：两次查询各实时透传一次套餐余量接口（WireMock 请求数=2）")
    void twoQueries_shouldHitUpstreamTwice_withoutCaching() throws Exception {
        upstream.stubJson(validUpstream());
        MockMvc mockMvc = mockMvc(3000);

        JsonNode first = bodyOf(query(mockMvc, 1L, ADMIN));
        JsonNode second = bodyOf(query(mockMvc, 1L, ADMIN));

        assertThat(second).isEqualTo(first);
        upstream.verifyRequestCount(2);
    }

    @Test
    @DisplayName("[REQ-31] 不建表不引入缓存组件：ModelUsage 恰为 8 字段视图，TokenPlanClient 无缓存/存储字段")
    void structure_shouldPersistNothingAndCacheNothing() {
        Set<String> fields = new HashSet<String>();
        for (Field field : ModelUsage.class.getDeclaredFields()) {
            fields.add(field.getName());
        }
        assertThat(fields).isEqualTo(new HashSet<String>(Arrays.asList(
                "planCode", "periodStart", "periodEnd",
                "totalCredits", "usedCredits", "remainingCredits",
                "autoRenew", "clawEnabled")));
        List<Field> cacheLike = new ArrayList<Field>();
        for (Field field : TokenPlanClient.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType()) || Collection.class.isAssignableFrom(field.getType())) {
                cacheLike.add(field);
            }
        }
        assertThat(cacheLike).as("模型用量实时透传不缓存（spec.md#REQ-31）").isEmpty();
    }

    /** 与 contracts/*.sample.json 同形断言（同 KnowledgePointControllerTest 手法）。 */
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
}
