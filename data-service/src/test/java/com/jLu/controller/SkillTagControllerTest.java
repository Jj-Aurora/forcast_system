package com.jLu.controller;

// Implements: [REQ-19][AC-25][AC-46][AC-03][INV-18] tasks.md T119 — 标准标签维护 API 测试（红→绿 TDD）
// spec.md#REQ-19（数据分析员可新增或合并标准技能标签；标签分类为 AI 工程、基础架构与云服务、
//   数据工程、测试与质量、安全合规与其他）；
// spec.md#AC-25（标准标签为具体技能标签并归入五类已定义标签分类）；
// spec.md#AC-46/INV-18（标签维护写审计、原始技能标签文本保留）；
// spec.md#AC-03/INV-15/16（越权操作被拒绝：新增/修改仅限数据分析员，服务端校验
//   SYSTEM_ADMIN→403、未登录 401）。
// plan.md#3.3：GET/POST /skills/tags（查询/新增标准技能标签）、PUT /skills/tags/{id}
//   （修改可用标准标签基础信息：标签资料、版本；版本不匹配→409 防覆盖）；错误体 ApiError 契约体（T406-⑧）；
//   路由 /api/v1 约定（与 DashboardController 同口径）。
// Controller 范式：POJO 直接 new Controller，不开 Spring（严格模仿 DashboardMetricsControllerTest）；
//   权限段用 Mockito mock Service 断言服务端校验与不触达 Service；
//   业务段用真实 SkillTagAdminService + MySQL 断言五类分类与版本防覆盖真实语义。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.SkillTagSaveRequest;
import com.jLu.entity.SkillTagCategory;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.service.SkillTagAdminService;
import com.jLu.support.FixedClock;
import com.jLu.support.MySqlIntegrationTestBase;
import com.jLu.support.QueryResultCacheStub;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class SkillTagControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private SkillTagAdminMapper skillTagAdminMapper;
    private DataAuditRecordMapper auditRecordMapper;
    private SkillTagController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "skill-tag-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "skill-tag-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(SkillTagAdminMapper.class);
        configuration.addMapper(DataAuditRecordMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    private static String dataDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "data_db" + suffix;
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM data_audit_record");
            s.execute("DELETE FROM skill_tag_mapping");
            s.execute("DELETE FROM raw_skill_tag");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
        }
        session = sqlSessionFactory.openSession(true);
        skillTagAdminMapper = session.getMapper(SkillTagAdminMapper.class);
        auditRecordMapper = session.getMapper(DataAuditRecordMapper.class);
        SkillTagAdminService service = new SkillTagAdminService(
                skillTagAdminMapper, auditRecordMapper,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")), QueryResultCacheStub.empty());
        controller = new SkillTagController(service);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 权限门（AC-03/INV-15/16，新增/修改仅限数据分析员） =================

    @Test
    @DisplayName("[AC-03] 新增/修改仅限数据分析员服务端校验：未登录 401 且不触达 Service；SYSTEM_ADMIN/教师 403")
    void createAndUpdate_shouldEnforceDataAnalystOnly_andNotTouchService() {
        SkillTagAdminService service = Mockito.mock(SkillTagAdminService.class);
        SkillTagController c = new SkillTagController(service);

        ResponseEntity<?> unauthenticatedCreate = c.create(request("大模型应用开发", "AI 工程"), null, null);
        ResponseEntity<?> adminCreate = c.create(request("大模型应用开发", "AI 工程"), 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> teacherCreate = c.create(request("大模型应用开发", "AI 工程"), 1L, "TEACHER");
        ResponseEntity<?> unauthenticatedUpdate = c.update(1L, request("大模型应用开发", "AI 工程"), null, null);
        ResponseEntity<?> adminUpdate = c.update(1L, request("大模型应用开发", "AI 工程"), 2L, "SYSTEM_ADMIN");

        assertThat(unauthenticatedCreate.getStatusCodeValue()).isEqualTo(401);
        assertThat(adminCreate.getStatusCodeValue()).isEqualTo(403);
        assertThat(teacherCreate.getStatusCodeValue()).isEqualTo(403);
        assertThat(unauthenticatedUpdate.getStatusCodeValue()).isEqualTo(401);
        assertThat(adminUpdate.getStatusCodeValue()).isEqualTo(403);
        Mockito.verifyNoInteractions(service);
    }

    @Test
    @DisplayName("[INV-15/16] 查询角色门：未登录 401；SYSTEM_ADMIN 数据范围为系统配置数据 → 403；教师可查")
    void list_shouldEnforceRoleGate() {
        SkillTagAdminService service = Mockito.mock(SkillTagAdminService.class);
        SkillTagController c = new SkillTagController(service);

        assertThat(c.list(null, null, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(c.list(null, null, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        Mockito.verifyNoInteractions(service);
        assertThat(c.list(null, null, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("[plan.md#3.3] 错误体契约 {\"error\":msg}：Service 异常映射 400/404/409/422")
    void errors_shouldMapStatusCodes_withErrorBody() {
        SkillTagAdminService service = Mockito.mock(SkillTagAdminService.class);
        SkillTagController c = new SkillTagController(service);
        Mockito.when(service.createTag(any(SkillTagSaveRequest.class), any(Long.class)))
                .thenThrow(new IllegalArgumentException("标签分类必须为五类之一"));
        Mockito.when(service.createTag(any(SkillTagSaveRequest.class), Mockito.eq(2L)))
                .thenThrow(new BusinessValidationException("标签资料不完整"));
        Mockito.when(service.updateTag(Mockito.eq(9L), any(SkillTagSaveRequest.class), any(Long.class)))
                .thenThrow(new StateConflictException("版本不匹配"));
        Mockito.when(service.updateTag(Mockito.eq(8L), any(SkillTagSaveRequest.class), any(Long.class)))
                .thenThrow(new ResourceNotFoundException("标准技能标签不存在"));

        assertThat(errorOf(c.create(request("x", "越界分类"), 1L, "DATA_ANALYST"))).isEqualTo(400);
        assertThat(errorOf(c.create(request("x", "AI 工程"), 2L, "DATA_ANALYST"))).isEqualTo(422);
        assertThat(errorOf(c.update(9L, request("x", "AI 工程"), 1L, "DATA_ANALYST"))).isEqualTo(409);
        assertThat(errorOf(c.update(8L, request("x", "AI 工程"), 1L, "DATA_ANALYST"))).isEqualTo(404);
    }

    // ================= 新增（REQ-19/AC-25：五类分类限界、冲突语义、审计） =================

    @Test
    @DisplayName("[AC-25] 新增标准标签：五类已定义分类全部可归入，ID 字符串序列化、状态 ACTIVE")
    void create_fiveFixedCategories_shouldAllBeAccepted() {
        for (SkillTagCategory category : SkillTagCategory.values()) {
            ResponseEntity<?> response = controller.create(
                    request(category.getDisplayName() + "示例标签", category.getDisplayName()),
                    1L, "DATA_ANALYST");

            assertThat(response.getStatusCodeValue()).isEqualTo(200);
            JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
            assertThat(body.path("id").isTextual()).isTrue();
            assertThat(body.path("categoryName").asText()).isEqualTo(category.getDisplayName());
            assertThat(body.path("status").asText()).isEqualTo("ACTIVE");
            assertThat(body.path("version").isTextual()).isTrue();
        }
    }

    @Test
    @DisplayName("[AC-25] 分类限五类：五类之外分类名出界 → 400，不落库")
    void create_categoryOutOfFive_shouldReturn400() {
        ResponseEntity<?> response = controller.create(
                request("运维开发", "运维开发"), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(400);
        assertThat(errorBodyOf(response)).contains("五类");
        assertThat(skillTagAdminMapper.findTags(null, null)).isEmpty();
    }

    @Test
    @DisplayName("[plan.md#3.3] 新增标签名为空 → 422 显式拒绝，不静默落库")
    void create_blankTagName_shouldReturn422() {
        ResponseEntity<?> response = controller.create(request("  ", "AI 工程"), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(422);
        assertThat(skillTagAdminMapper.findTags(null, null)).isEmpty();
    }

    @Test
    @DisplayName("[plan.md#3.3] 新增重名 → 409 冲突语义（uk_tag_name），不产生第二条")
    void create_duplicateTagName_shouldReturn409() {
        controller.create(request("大模型应用开发", "AI 工程"), 1L, "DATA_ANALYST");

        ResponseEntity<?> response = controller.create(request("大模型应用开发", "数据工程"), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        List<Map<String, Object>> rows = skillTagAdminMapper.findTags(null, null);
        assertThat(rows).hasSize(1);
    }

    @Test
    @DisplayName("[INV-18][T120 完成判据] 标签维护写本地审计：新增/修改各留痕且可检索")
    void createAndUpdate_shouldWriteLocalAudit() {
        ResponseEntity<?> created = controller.create(request("RAG 工程", "AI 工程"), 66L, "DATA_ANALYST");
        JsonNode createdBody = OBJECT_MAPPER.valueToTree(created.getBody());
        long id = Long.parseLong(createdBody.path("id").asText());

        ResponseEntity<?> updated = controller.update(id,
                request("RAG工程", "数据工程", createdBody.path("version").asText()),
                66L, "DATA_ANALYST");

        assertThat(updated.getStatusCodeValue()).isEqualTo(200);
        List<Map<String, Object>> createAudits =
                auditRecordMapper.selectFiltered(null, "标准标签新增", "SKILL_TAG", null, null);
        List<Map<String, Object>> updateAudits =
                auditRecordMapper.selectFiltered(null, "标准标签修改", "SKILL_TAG", null, null);
        assertThat(createAudits).hasSize(1);
        assertThat(updateAudits).hasSize(1);
        assertThat(String.valueOf(updateAudits.get(0).get("detail"))).contains("RAG工程");
    }

    // ================= 查询与修改（REQ-19、版本防覆盖） =================

    @Test
    @DisplayName("[plan.md#3.3] GET /skills/tags 列表/查询：keyword 与 category 过滤")
    void list_shouldFilterByKeywordAndCategory() {
        controller.create(request("大模型应用开发", "AI 工程"), 1L, "DATA_ANALYST");
        controller.create(request("数据治理", "数据工程"), 1L, "DATA_ANALYST");

        JsonNode all = OBJECT_MAPPER.valueToTree(bodyOf(controller.list(null, null, 1L, "DATA_ANALYST")));
        JsonNode byKeyword = OBJECT_MAPPER.valueToTree(bodyOf(controller.list("模型", null, 1L, "DATA_ANALYST")));
        JsonNode byCategory = OBJECT_MAPPER.valueToTree(bodyOf(controller.list(null, "数据工程", 1L, "TEACHER")));

        assertThat(all.size()).isEqualTo(2);
        assertThat(byKeyword.size()).isEqualTo(1);
        assertThat(byKeyword.get(0).path("tagName").asText()).isEqualTo("大模型应用开发");
        assertThat(byCategory.size()).isEqualTo(1);
        assertThat(byCategory.get(0).path("categoryName").asText()).isEqualTo("数据工程");
    }

    @Test
    @DisplayName("[REQ-19][plan.md#3.3] PUT /skills/tags/{id}：按标签资料修改基础信息并返回最新版本")
    void update_shouldApplyBasicInfoChanges() {
        ResponseEntity<?> created = controller.create(request("大模型应用开发", "AI 工程"), 1L, "DATA_ANALYST");
        JsonNode before = OBJECT_MAPPER.valueToTree(created.getBody());

        ResponseEntity<?> response = controller.update(
                Long.parseLong(before.path("id").asText()),
                request("智能体开发", "AI 工程", before.path("version").asText()), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.path("tagName").asText()).isEqualTo("智能体开发");
        assertThat(body.path("version").asText()).isNotEqualTo(before.path("version").asText());
    }

    @Test
    @DisplayName("[AC-46][plan.md#3.3] 版本防覆盖：版本不匹配 → 409，且不覆盖他人修改")
    void update_staleVersion_shouldReturn409_andNotOverwrite() {
        ResponseEntity<?> created = controller.create(request("大模型应用开发", "AI 工程"), 1L, "DATA_ANALYST");
        JsonNode createdBody = OBJECT_MAPPER.valueToTree(created.getBody());
        long id = Long.parseLong(createdBody.path("id").asText());
        String staleVersion = createdBody.path("version").asText();

        // 用当前版本成功修改
        ResponseEntity<?> ok = controller.update(id,
                request("智能体开发", "AI 工程", staleVersion), 1L, "DATA_ANALYST");
        // 用最初读取的旧版本再改 → 409（版本不匹配，防覆盖）
        ResponseEntity<?> stale = controller.update(id,
                request("云原生架构", "基础架构与云服务", staleVersion), 1L, "DATA_ANALYST");

        JsonNode current = OBJECT_MAPPER.valueToTree(bodyOf(controller.list(null, null, 1L, "DATA_ANALYST")));
        assertThat(ok.getStatusCodeValue()).isEqualTo(200);
        assertThat(stale.getStatusCodeValue()).isEqualTo(409);
        assertThat(errorBodyOf(stale)).contains("版本");
        // 防覆盖断言：旧版本请求未覆盖最新修改
        assertThat(current.get(0).path("tagName").asText()).isEqualTo("智能体开发");
    }

    @Test
    @DisplayName("[plan.md#3.3] 修改不存在的标签 → 404；修改已停用（合并后）标签 → 409")
    void update_unknownOrDisabled_shouldFailExplicitly() throws Exception {
        ResponseEntity<?> unknown = controller.update(9999L, request("x", "AI 工程", "v"), 1L, "DATA_ANALYST");

        ResponseEntity<?> created = controller.create(request("大模型应用开发", "AI 工程"), 1L, "DATA_ANALYST");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("UPDATE standard_skill_tag SET status = 'DISABLED' WHERE id = " + id);
        }
        ResponseEntity<?> disabled = controller.update(id, request("x", "AI 工程", "v"), 1L, "DATA_ANALYST");

        assertThat(unknown.getStatusCodeValue()).isEqualTo(404);
        assertThat(disabled.getStatusCodeValue()).isEqualTo(409);
    }

    // ================= 夹具与断言工具 =================

    private static SkillTagSaveRequest request(String tagName, String categoryName) {
        return request(tagName, categoryName, null);
    }

    private static SkillTagSaveRequest request(String tagName, String categoryName, String version) {
        SkillTagSaveRequest request = new SkillTagSaveRequest();
        request.setTagName(tagName);
        request.setCategoryName(categoryName);
        request.setVersion(version);
        return request;
    }

    private static int errorOf(ResponseEntity<?> response) {
        assertThat(errorBodyOf(response)).isNotEmpty();
        return response.getStatusCodeValue();
    }

    private static String errorBodyOf(ResponseEntity<?> response) {
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.has("message")).as("错误体必须为 ApiError 契约体（T406-⑧）").isTrue();
        return body.path("message").asText();
    }

    private static Object bodyOf(ResponseEntity<?> response) {
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        return response.getBody();
    }
}
