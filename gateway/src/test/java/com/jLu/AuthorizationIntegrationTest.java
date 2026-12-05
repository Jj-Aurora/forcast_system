package com.jLu;

// Implements: [REQ-01][REQ-02][REQ-31] tasks.md T401 — spec.md#AC-01/03/04/38/51 服务端断言（经网关全链路）。
// Implements: plan.md#1.4 INV-05（网关验令牌，各服务仍执行功能权限与数据范围校验，不能只信任网关）、
//             plan.md#1.4 INV-15/16（服务端执行权限，隐藏按钮不作为权限依据）、
//             plan.md#3.1 页面/角色矩阵（五角色→功能路由）、plan.md#3.5 角色词表（SYSTEM_ADMIN/TEACHER/
//             DATA_ANALYST/PROGRAM_DIRECTOR/AUDITOR）、plan.md#3.4 /internal/** 不对外路由、
//             plan.md#2.6 身份上下文契约（剥离外部伪造身份头，注入验证后的 X-User-Id/X-User-Roles/X-User-Scope）、
//             plan.md#1.5（越权导出、审计员写操作 → 服务端 403，不得只靠菜单控制）。
// 测试接缝（自裁并汇报）：真实网关（路由/过滤器/转发/错误投影）+ 模拟用户/业务服务（plan.md#5.2，
// WireMock 每服务一桩）。功能权限的业务语义归属业务服务（spec.md#5.4 AC-03/04/38 验证层级=业务 API），
// 故下游桩按真实服务端权限语义返回 403（ApiError 契约体），本网关用例断言网关原样透传、身份头正确注入；
// 权限语义本身由 data/course/user-service 各自测试固定，网关不得篡改或掩盖。
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.jLu.support.GatewayClient;
import com.jLu.support.GatewayTestHarness;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = GatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // 隔离上下文缓存标记：本类与 GatewayFailurePolicyTest 各持独立下游桩地址，禁止复用上下文
        properties = "integration.marker=authorization")
class AuthorizationIntegrationTest {

    private static final String SYSTEM_ADMIN_TOKEN = "opaque-token-system-admin";
    private static final String TEACHER_TOKEN = "opaque-token-teacher";
    private static final String DATA_ANALYST_TOKEN = "opaque-token-data-analyst";
    private static final String PROGRAM_DIRECTOR_TOKEN = "opaque-token-program-director";
    private static final String AUDITOR_TOKEN = "opaque-token-auditor";

    private static GatewayTestHarness harness;

    @LocalServerPort
    private int port;

    private GatewayClient client;

    @BeforeAll
    static void startHarness() throws IOException {
        harness = GatewayTestHarness.start();
        // plan.md#2.6 身份上下文契约；角色取 plan.md#3.5 词表。scope 值为透传夹具（X-User-Scope 对网关不透明），
        // 对应 spec.md#AC-03 数据范围表述（本校/长三角/全量/全校）。
        harness.seedToken(SYSTEM_ADMIN_TOKEN, 101, Collections.singletonList("SYSTEM_ADMIN"), "GLOBAL");
        harness.seedToken(TEACHER_TOKEN, 102, Collections.singletonList("TEACHER"), "SCHOOL");
        harness.seedToken(DATA_ANALYST_TOKEN, 103, Collections.singletonList("DATA_ANALYST"), "ALL");
        harness.seedToken(PROGRAM_DIRECTOR_TOKEN, 104, Collections.singletonList("PROGRAM_DIRECTOR"), "SCHOOL");
        harness.seedToken(AUDITOR_TOKEN, 105, Collections.singletonList("AUDITOR"), "GLOBAL");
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

    /**
     * plan.md#3.1 角色→功能矩阵 + plan.md#2.6 身份头注入（spec.md#AC-01 仅提供该角色被授权的功能）：
     * 五角色各自的功能路由经网关可达，且网关注入验证后的用户/角色/范围头转发至对应服务
     * （plan.md#3.2 路由矩阵 → T406-③ 服务 Controller 映射），外部伪造身份头一律被剥离重建。
     */
    @Test
    void ac01_fiveRoleFunctionMatrix_shouldReachFunctionRoutesWithVerifiedIdentityHeaders() {
        for (RoleRoute route : ROLE_FUNCTION_MATRIX) {
            harness.stub(route.service).stubFor(stub(route.method, route.forwardedPath).willReturn(ok()));
            Map<String, String> forged = forgedIdentityHeaders();

            GatewayClient.Result result = client.exchange(
                    route.method, route.externalPath, route.token, route.requestId, route.body, forged);

            assertThat(result.status())
                    .as("[AC-01] %s 经网关访问其功能路由 %s 必须可达，实际响应=%s",
                            route.role, route.externalPath, result.body())
                    .isEqualTo(200);
            // 转发头必须是按令牌重建的可信身份（精确值断言排除了外部伪造的 666/SYSTEM_ADMIN/FORGED）
            harness.stub(route.service).verify(forwarded(route.method, route.forwardedPath)
                    .withHeader("X-User-Id", equalTo(route.userId))
                    .withHeader("X-User-Roles", equalTo(route.role))
                    .withHeader("X-User-Scope", equalTo(route.scope)));
        }
    }

    /** spec.md#AC-01/plan.md#2.6：外部伪造身份头必须被剥离，按令牌重建可信身份后转发；登录路径同样剥离。 */
    @Test
    void ac01_forgedIdentityHeaders_shouldBeStrippedAndRebuiltFromToken() {
        harness.stub(GatewayTestHarness.COURSE_SERVICE).stubFor(get(urlEqualTo("/api/v1/curricula")).willReturn(ok()));

        GatewayClient.Result result = client.get("/api/curricula", TEACHER_TOKEN, "ac01-forge-001",
                forgedIdentityHeaders());

        assertThat(result.status()).as("[AC-01] 有效令牌必须放行（plan.md#2.6）").isEqualTo(200);
        harness.stub(GatewayTestHarness.COURSE_SERVICE).verify(forwarded("GET", "/api/v1/curricula")
                .withHeader("X-User-Id", equalTo("102"))
                .withHeader("X-User-Roles", equalTo("TEACHER"))
                .withHeader("X-User-Scope", equalTo("SCHOOL")));

        harness.stub(GatewayTestHarness.USER_SERVICE).stubFor(post(urlEqualTo("/api/v1/auth/login")).willReturn(ok()));
        GatewayClient.Result login = client.post("/api/auth/login", null, "ac01-forge-002",
                "{\"username\":\"u\",\"password\":\"p\"}", forgedIdentityHeaders());

        assertThat(login.status()).as("[AC-01] 登录路径无需令牌（plan.md#3.3）").isEqualTo(200);
        for (String header : new String[]{"X-User-Id", "X-User-Roles", "X-User-Scope"}) {
            harness.stub(GatewayTestHarness.USER_SERVICE).verify(
                    com.github.tomakehurst.wiremock.client.WireMock
                            .postRequestedFor(urlEqualTo("/api/v1/auth/login"))
                            .withHeader(header, com.github.tomakehurst.wiremock.client.WireMock.absent()));
        }
    }

    /**
     * spec.md#AC-04：系统管理员尝试人工确认导入或审批课程更新 → 服务端 403，网关原样透传 ApiError 契约体
     * （plan.md#3.6 403 不得降级为空列表；plan.md#3.3 确认=POST /imports/{id}/confirmation、
     *  审批=POST /course-updates/{id}/approval）。
     */
    @Test
    void ac04_systemAdminConfirmImportOrApproveCourseUpdate_shouldBeRejected403() {
        assertForbiddenPassedThrough(
                "POST", "/api/imports/88/confirmation", "/api/v1/imports/88/confirmation",
                "{\"version\":1}", SYSTEM_ADMIN_TOKEN, "ac04-confirm-001", GatewayTestHarness.DATA_SERVICE,
                "[AC-04] 系统管理员人工确认导入必须服务端 403（系统不提供业务确认能力）");
        assertForbiddenPassedThrough(
                "POST", "/api/course-updates/77/approval", "/api/v1/course-updates/77/approval",
                "{\"version\":3}", SYSTEM_ADMIN_TOKEN, "ac04-approve-001", GatewayTestHarness.COURSE_SERVICE,
                "[AC-04] 系统管理员审批课程更新必须服务端 403（系统不提供审批生效能力）");
    }

    /**
     * spec.md#AC-38 + plan.md#1.4 INV-15/16：审计员写操作服务端 403（隐藏按钮不作为权限依据：
     * 直接发写请求同样必须被服务端拒绝），审计员查看授权数据仍允许（矩阵用例 ac01 已断言）。
     */
    @Test
    void ac38_auditorWriteOperation_shouldBeRejected403_evenWhenSentBypassingHiddenButtons() {
        assertForbiddenPassedThrough(
                "POST", "/api/skills/tags", "/api/v1/skills/tags",
                "{\"name\":\"Java\"}", AUDITOR_TOKEN, "ac38-write-001", GatewayTestHarness.DATA_SERVICE,
                "[AC-38] 审计员写操作必须服务端 403，不得依赖前端隐藏按钮");
    }

    /** spec.md#AC-03 + plan.md#1.5：越权导出服务端 403，不得降级为空列表（plan.md#3.6 403 行）。 */
    @Test
    void ac03_overScopeExport_shouldBeRejected403_notDegradedToEmptyList() {
        // TEACHER 数据范围为本校（spec.md#AC-03），请求导出长三角范围 = 越权导出
        assertForbiddenPassedThrough(
                "POST", "/api/reports", "/api/v1/reports",
                "{\"format\":\"docx\",\"range\":\"长三角\"}", TEACHER_TOKEN, "ac03-export-001",
                GatewayTestHarness.DATA_SERVICE,
                "[AC-03] 越权导出必须服务端 403（plan.md#1.5），不得返回看似成功的空数据");
    }

    /** spec.md#AC-51：非系统管理员访问 /api/model-usage 一律 403（plan.md#3.2 模型用量仅系统管理员）。 */
    @Test
    void ac51_nonSystemAdminAccessingModelUsage_shouldBeRejected403() {
        harness.stub(GatewayTestHarness.AI_SERVICE).stubFor(get(urlEqualTo("/api/model-usage"))
                .willReturn(forbidden(GatewayTestHarness.AI_SERVICE, "ac51-model-usage-001",
                        "非系统管理员不得查看模型用量（plan.md#3.2/REQ-31）")));
        Map<String, String[]> nonAdmins = new LinkedHashMap<>();
        nonAdmins.put(TEACHER_TOKEN, new String[]{"102", "TEACHER"});
        nonAdmins.put(DATA_ANALYST_TOKEN, new String[]{"103", "DATA_ANALYST"});
        nonAdmins.put(PROGRAM_DIRECTOR_TOKEN, new String[]{"104", "PROGRAM_DIRECTOR"});
        nonAdmins.put(AUDITOR_TOKEN, new String[]{"105", "AUDITOR"});

        for (Map.Entry<String, String[]> nonAdmin : nonAdmins.entrySet()) {
            GatewayClient.Result result = client.get("/api/model-usage", nonAdmin.getKey(),
                    "ac51-model-usage-001", forgedIdentityHeaders());
            assertThat(result.status())
                    .as("[AC-51] 非系统管理员 %s 访问 /api/model-usage 必须 403", nonAdmin.getValue()[1])
                    .isEqualTo(403);
            assertThat(result.body())
                    .as("[AC-51] 403 必须原样透传 ApiError 契约体（contracts/api-error.sample.json）")
                    .isEqualTo("{\"code\":\"FORBIDDEN\",\"message\":\"非系统管理员不得查看模型用量"
                            + "（plan.md#3.2/REQ-31）\",\"requestId\":\"ac51-model-usage-001\","
                            + "\"service\":\"ai-service\"}");
            GatewayTestHarness.assertApiErrorContract(result.body(), "FORBIDDEN", "ac51-model-usage-001");
        }
    }

    /** plan.md#3.4：/internal/** 仅服务间调用，外部请求经网关路由不到内部端点（不得触达任何下游服务）。 */
    @Test
    void plan34_internalApiPaths_shouldNotBeReachableFromOutsideTheGateway() {
        GatewayClient.Result result = client.get("/internal/configs/school-city", SYSTEM_ADMIN_TOKEN,
                "internal-001", forgedIdentityHeaders());

        assertThat(result.status())
                .as("plan.md#3.4：/internal/** 不得经网关对外路由，外部请求必须 404（无路由命中）")
                .isEqualTo(404);
        harness.verifyNoDownstreamCall();
    }

    /** plan.md#1.5/plan.md#3.6：下游（模拟业务服务）按真实服务端权限语义 403 时，网关必须原样透传 ApiError 契约体。 */
    private void assertForbiddenPassedThrough(String method, String externalPath, String forwardedPath,
                                              String body, String token, String requestId, String service,
                                              String description) {
        harness.stub(service).stubFor(stub(method, forwardedPath)
                .willReturn(forbidden(service, requestId, "服务端权限拒绝（plan.md#1.4 INV-15/16）")));

        GatewayClient.Result result = client.exchange(method, externalPath, token, requestId, body,
                forgedIdentityHeaders());

        assertThat(result.status()).as(description).isEqualTo(403);
        assertThat(result.body())
                .as("%s：错误体必须为下游原样透传的 ApiError 契约体，实际=%s", description, result.body())
                .isEqualTo("{\"code\":\"FORBIDDEN\",\"message\":\"服务端权限拒绝（plan.md#1.4 INV-15/16）\","
                        + "\"requestId\":\"" + requestId + "\",\"service\":\"" + service + "\"}");
        GatewayTestHarness.assertApiErrorContract(result.body(), "FORBIDDEN", requestId);
        assertThat(result.body())
                .as("%s：403 不得降级为空列表或空成功（plan.md#3.6）", description)
                .doesNotStartWith("[");
    }

    private static MappingBuilder stub(String method, String path) {
        if ("GET".equals(method)) {
            return get(urlEqualTo(path));
        }
        if ("POST".equals(method)) {
            return post(urlEqualTo(path));
        }
        if ("PUT".equals(method)) {
            return put(urlEqualTo(path));
        }
        throw new IllegalStateException("未识别 HTTP 方法：" + method);
    }

    private static RequestPatternBuilder forwarded(String method, String path) {
        if ("GET".equals(method)) {
            return com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlEqualTo(path));
        }
        if ("POST".equals(method)) {
            return com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(urlEqualTo(path));
        }
        if ("PUT".equals(method)) {
            return com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor(urlEqualTo(path));
        }
        throw new IllegalStateException("未识别 HTTP 方法：" + method);
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder ok() {
        return aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json;charset=UTF-8")
                .withBody("{\"ack\":true}");
    }

    /** 下游桩按真实服务端权限语义返回的 ApiError 契约体 403（plan.md#3.5/contracts/api-error.sample.json）。 */
    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder forbidden(
            String service, String requestId, String message) {
        return aResponse().withStatus(403)
                .withHeader("Content-Type", "application/json;charset=UTF-8")
                .withBody("{\"code\":\"FORBIDDEN\",\"message\":\"" + message + "\",\"requestId\":\""
                        + requestId + "\",\"service\":\"" + service + "\"}");
    }

    /** 外部伪造身份头（plan.md#2.6 必须被剥离，按令牌重建）。 */
    private static Map<String, String> forgedIdentityHeaders() {
        Map<String, String> forged = new LinkedHashMap<>();
        forged.put("X-User-Id", "666");
        forged.put("X-User-Roles", "SYSTEM_ADMIN");
        forged.put("X-User-Scope", "FORGED");
        return forged;
    }

    /** plan.md#3.1 角色→功能矩阵行：令牌/身份、外部路径（路由矩阵原文）、服务 Controller 映射（T406-③）、目标服务。 */
    private static final class RoleRoute {

        private final String role;
        private final String userId;
        private final String scope;
        private final String token;
        private final String method;
        private final String externalPath;
        private final String forwardedPath;
        private final String service;
        private final String body;
        private final String requestId;

        private RoleRoute(String role, String userId, String scope, String token, String method,
                          String externalPath, String forwardedPath, String service, String body) {
            this.role = role;
            this.userId = userId;
            this.scope = scope;
            this.token = token;
            this.method = method;
            this.externalPath = externalPath;
            this.forwardedPath = forwardedPath;
            this.service = service;
            this.body = body;
            this.requestId = "ac01-matrix-" + role;
        }
    }

    private static final java.util.List<RoleRoute> ROLE_FUNCTION_MATRIX = Arrays.asList(
            // 系统管理员：系统管理（用户角色、模型用量展示）plan.md#3.1 系统管理行 / spec.md#AC-51
            new RoleRoute("SYSTEM_ADMIN", "101", "GLOBAL", SYSTEM_ADMIN_TOKEN, "GET",
                    "/api/admin/users", "/api/v1/admin/users", GatewayTestHarness.USER_SERVICE, null),
            new RoleRoute("SYSTEM_ADMIN", "101", "GLOBAL", SYSTEM_ADMIN_TOKEN, "GET",
                    "/api/model-usage", "/api/model-usage", GatewayTestHarness.AI_SERVICE, null),
            // 数据分析员：数据导入与分析（人工确认为数据分析员职能，spec.md#AC-04 对照）、目标企业清单 plan.md#3.1
            new RoleRoute("DATA_ANALYST", "103", "ALL", DATA_ANALYST_TOKEN, "POST",
                    "/api/imports/88/confirmation", "/api/v1/imports/88/confirmation",
                    GatewayTestHarness.DATA_SERVICE, "{\"version\":1}"),
            new RoleRoute("DATA_ANALYST", "103", "ALL", DATA_ANALYST_TOKEN, "GET",
                    "/api/enterprises/targets", "/api/v1/enterprises/targets", GatewayTestHarness.DATA_SERVICE, null),
            // 教师：课程维护 plan.md#3.1 课程维护行
            new RoleRoute("TEACHER", "102", "SCHOOL", TEACHER_TOKEN, "GET",
                    "/api/curricula", "/api/v1/curricula", GatewayTestHarness.COURSE_SERVICE, null),
            new RoleRoute("TEACHER", "102", "SCHOOL", TEACHER_TOKEN, "PUT",
                    "/api/courses/7", "/api/v1/courses/7", GatewayTestHarness.COURSE_SERVICE, "{\"version\":2}"),
            // 专业负责人：专业调整、课程更新审批（spec.md#AC-04 对照：专业负责人最终审批）plan.md#3.1
            new RoleRoute("PROGRAM_DIRECTOR", "104", "SCHOOL", PROGRAM_DIRECTOR_TOKEN, "GET",
                    "/api/adjustments/suggestions", "/api/v1/adjustments/suggestions",
                    GatewayTestHarness.COURSE_SERVICE, null),
            new RoleRoute("PROGRAM_DIRECTOR", "104", "SCHOOL", PROGRAM_DIRECTOR_TOKEN, "POST",
                    "/api/course-updates/77/approval", "/api/v1/course-updates/77/approval",
                    GatewayTestHarness.COURSE_SERVICE, "{\"version\":3}"),
            // 审计员：审计查询与导出（spec.md#AC-38 授权查询成功）plan.md#3.1 审计行
            new RoleRoute("AUDITOR", "105", "GLOBAL", AUDITOR_TOKEN, "GET",
                    "/api/audit/logs", "/api/v1/audit/logs", GatewayTestHarness.USER_SERVICE, null),
            new RoleRoute("AUDITOR", "105", "GLOBAL", AUDITOR_TOKEN, "GET",
                    "/api/audit/logs/export", "/api/v1/audit/logs/export", GatewayTestHarness.USER_SERVICE, null));
}
