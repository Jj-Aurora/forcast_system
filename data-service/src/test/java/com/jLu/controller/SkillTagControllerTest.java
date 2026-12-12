package com.jLu.controller;

// Implements: [REQ-19][AC-25][AC-46][AC-03][INV-18] tasks.md T119 — 标准标签维护 API 测试（红→绿 TDD）
// spec.md#REQ-19（数据分析员可新增或合并标准技能标签；标签分类为 AI 工程、软件研发、基础架构与云服务、
//   数据工程、测试与质量、安全合规与其他——2026-12-11 用户裁决增设「软件研发」）；
// spec.md#AC-25（标准标签为具体技能标签并归入六类已定义标签分类）；
// spec.md#AC-46/INV-18（标签维护写审计、原始技能标签文本保留）；
// spec.md#AC-03/INV-15/16（越权操作被拒绝：新增/修改仅限数据分析员，服务端校验
//   SYSTEM_ADMIN→403、未登录 401）。
// plan.md#3.3：GET/POST /skills/tags（查询/新增标准技能标签）、PUT /skills/tags/{id}
//   （修改可用标准标签基础信息：标签资料、版本；版本不匹配→409 防覆盖）；错误体 ApiError 契约体（T406-⑧）；
//   路由 /api/v1 约定（与 DashboardController 同口径）。
// Controller 范式：POJO 直接 new Controller，不开 Spring（严格模仿 DashboardMetricsControllerTest）；
//   权限段用 Mockito mock Service 断言服务端校验与不触达 Service；
//   业务段用真实 SkillTagAdminService + MySQL 断言六类分类与版本防覆盖真实语义。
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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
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
    private SkillTagAdminService adminService;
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
        adminService = new SkillTagAdminService(
                skillTagAdminMapper, auditRecordMapper,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")), QueryResultCacheStub.empty());
        controller = new SkillTagController(adminService);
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
    @DisplayName("[spec.md#用户与角色 2026-12-08 裁决] SUPER_ADMIN 豁免角色门：新增/修改/查询/追溯/审计放行（200），未登录仍 401")
    void superAdmin_shouldBeExemptedFromRoleGates() {
        SkillTagAdminService service = Mockito.mock(SkillTagAdminService.class);
        SkillTagController c = new SkillTagController(service);

        assertThat(c.create(request("大模型应用开发", "AI 工程"), null, "SUPER_ADMIN").getStatusCodeValue())
                .as("未登录 401 不因 SUPER_ADMIN 豁免").isEqualTo(401);
        assertThat(c.create(request("大模型应用开发", "AI 工程"), 1L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.update(1L, request("大模型应用开发", "AI 工程"), 1L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.list(null, null, 1L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.listMappings(1L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.listAudit(1L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("[plan.md#3.3] 错误体契约 {\"error\":msg}：Service 异常映射 400/404/409/422")
    void errors_shouldMapStatusCodes_withErrorBody() {
        SkillTagAdminService service = Mockito.mock(SkillTagAdminService.class);
        SkillTagController c = new SkillTagController(service);
        Mockito.when(service.createTag(any(SkillTagSaveRequest.class), any(Long.class)))
                .thenThrow(new IllegalArgumentException("标签分类必须为六类之一"));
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

    // ================= 新增（REQ-19/AC-25：六类分类限界、冲突语义、审计） =================

    @Test
    @DisplayName("[AC-25] 新增标准标签：六类已定义分类全部可归入，ID 字符串序列化、状态 ACTIVE")
    void create_sixFixedCategories_shouldAllBeAccepted() {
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
    @DisplayName("[AC-25] 分类限六类：六类之外分类名出界 → 400，不落库")
    void create_categoryOutOfSix_shouldReturn400() {
        ResponseEntity<?> response = controller.create(
                request("运维开发", "运维开发"), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(400);
        assertThat(errorBodyOf(response)).contains("六类");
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

    // ================= 映射追溯与审计留痕（plan.md#3.3 GET /skills/tags/mappings、/skills/tags/audit） =================

    @Test
    @DisplayName("[INV-15/16] 映射追溯/审计留痕查询角色门：未登录 401；SYSTEM_ADMIN 数据范围为系统配置数据 → 403；业务角色可查")
    void traceQueries_shouldEnforceRoleGate() {
        SkillTagAdminService mockedService = Mockito.mock(SkillTagAdminService.class);
        SkillTagController c = new SkillTagController(mockedService);

        assertThat(c.listMappings(null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(c.listAudit(null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(c.listMappings(1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(c.listAudit(1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        Mockito.verifyNoInteractions(mockedService);
        assertThat(c.listMappings(1L, "TEACHER").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.listAudit(1L, "TEACHER").getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("[REQ-19][AC-25][plan.md#3.3] 映射追溯含待映射：已映射行 status=已映射/standardTagName/mappedBy=AI|MANUAL，待映射行显式、原文保留不被覆盖")
    void listMappings_shouldReturnMappedAndPendingRows() throws Exception {
        long tagId = insertStandardTag("大模型应用开发");
        long ragTagId = insertStandardTag("RAG 工程");
        long recordId = insertRecordChain("TAGTRACETEST00000001");
        long aiMapped = insertRawTag(recordId, "大模型应用开发");
        long manualMapped = insertRawTag(recordId, "rag工程实践");
        long pending = insertRawTag(recordId, "AI Agent 工程化");
        insertMapping(aiMapped, tagId, "AI");
        insertMapping(manualMapped, ragTagId, "MANUAL");

        JsonNode rows = OBJECT_MAPPER.valueToTree(bodyOf(controller.listMappings(1L, "DATA_ANALYST")));

        assertThat(rows.size()).isEqualTo(3);
        JsonNode aiRow = rowByRawTagId(rows, aiMapped);
        assertThat(aiRow.path("rawTagId").isTextual()).isTrue();
        assertThat(aiRow.path("rawTagText").asText()).isEqualTo("大模型应用开发");
        assertThat(aiRow.path("status").asText()).isEqualTo("已映射");
        assertThat(aiRow.path("standardTagName").asText()).isEqualTo("大模型应用开发");
        assertThat(aiRow.path("mappedBy").asText()).isEqualTo("AI");
        JsonNode manualRow = rowByRawTagId(rows, manualMapped);
        assertThat(manualRow.path("status").asText()).isEqualTo("已映射");
        assertThat(manualRow.path("standardTagName").asText()).isEqualTo("RAG 工程");
        assertThat(manualRow.path("mappedBy").asText()).isEqualTo("MANUAL");
        JsonNode pendingRow = rowByRawTagId(rows, pending);
        assertThat(pendingRow.path("rawTagText").asText()).isEqualTo("AI Agent 工程化");
        assertThat(pendingRow.path("status").asText()).isEqualTo("待映射");
        assertThat(pendingRow.path("standardTagName").isNull()).isTrue();
        assertThat(pendingRow.path("mappedBy").isNull()).isTrue();
    }

    @Test
    @DisplayName("[REQ-19][AC-46][INV-18][plan.md#3.3] 审计留痕：新增/修改/合并行含 auditId/createdAt/operator/action/target/detail/mergeId，合并行 mergeId 可回查")
    void listAudit_shouldReturnTagGovernanceTrail() throws Exception {
        long targetId = createTagId("数据治理", "数据工程");
        long sourceId = createTagId("数据治理工具", "数据工程");
        String version = versionOf("数据治理");
        controller.update(targetId, request("数据治理平台", "数据工程", version), 66L, "DATA_ANALYST");
        adminService.applyMergeFinalCommit(Collections.singletonList(sourceId), targetId,
                "M202612030000000001", 66L);

        JsonNode rows = OBJECT_MAPPER.valueToTree(bodyOf(controller.listAudit(1L, "DATA_ANALYST")));

        List<String> targets = new ArrayList<String>();
        List<String> mergeIds = new ArrayList<String>();
        for (JsonNode row : rows) {
            assertThat(row.path("auditId").isTextual()).isTrue();
            assertThat(row.path("createdAt").asText()).isEqualTo("2026-12-03T18:00:00"); // FixedClock 10:00Z @ Asia/Shanghai
            // 操作人：审计用户名快照缺失时回退用户 ID（不静默置空）
            assertThat(row.path("operator").asText()).isEqualTo("66");
            assertThat(row.path("action").asText()).isIn("标准标签新增", "标准标签修改", "标签合并");
            assertThat(row.path("detail").asText()).isNotEmpty();
            targets.add(row.path("target").asText());
            mergeIds.add(row.path("mergeId").isNull() ? null : row.path("mergeId").asText());
        }
        assertThat(targets).containsExactlyInAnyOrder(
                "数据治理（数据工程）", "数据治理工具（数据工程）",
                "数据治理平台（数据工程）", "数据治理工具 → 数据治理平台");
        assertThat(mergeIds).containsExactlyInAnyOrder(null, null, null, "M202612030000000001");
    }

    @Test
    @DisplayName("[REQ-19][AC-25] 新增后再映射（2026-12-08 裁决）：说法一致（忽略大小写与首尾空格）的待映射原始标签自动建 MANUAL 映射，其余不动")
    void create_shouldAutoMapSameNamePendingRawTags() throws Exception {
        long recordId = insertRecordChain("TAGAUTOMAP00000001");
        long exact = insertRawTag(recordId, "大模型应用开发");
        long padded = insertRawTag(recordId, "  大模型应用开发 ");
        long cased = insertRawTag(recordId, "SpringBoot");
        long unrelated = insertRawTag(recordId, "RAG工程");
        long alreadyMapped = insertRawTag(recordId, "大模型应用开发");
        long otherTagId = insertStandardTag("旧标签");
        insertMapping(alreadyMapped, otherTagId, "AI");

        createTagId("大模型应用开发", "AI 工程");
        createTagId("springBoot", "AI 工程");

        JsonNode rows = OBJECT_MAPPER.valueToTree(bodyOf(controller.listMappings(1L, "DATA_ANALYST")));
        assertThat(rowByRawTagId(rows, exact).path("standardTagName").asText()).isEqualTo("大模型应用开发");
        assertThat(rowByRawTagId(rows, exact).path("mappedBy").asText()).isEqualTo("MANUAL");
        assertThat(rowByRawTagId(rows, padded).path("standardTagName").asText()).isEqualTo("大模型应用开发");
        assertThat(rowByRawTagId(rows, padded).path("mappedBy").asText()).isEqualTo("MANUAL");
        assertThat(rowByRawTagId(rows, cased).path("standardTagName").asText()).isEqualTo("springBoot");
        assertThat(rowByRawTagId(rows, cased).path("mappedBy").asText()).isEqualTo("MANUAL");
        assertThat(rowByRawTagId(rows, unrelated).path("status").asText()).isEqualTo("待映射");
        // 已映射行不被新增改写（uk_tag_mapping_raw 多对一裁决保持原映射）
        assertThat(rowByRawTagId(rows, alreadyMapped).path("standardTagName").asText()).isEqualTo("旧标签");
        assertThat(rowByRawTagId(rows, alreadyMapped).path("mappedBy").asText()).isEqualTo("AI");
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

    // —— 追溯/审计/自动映射夹具（真实表语义：raw_skill_tag → skill_tag_mapping → standard_skill_tag）——

    private long createTagId(String tagName, String categoryName) throws Exception {
        ResponseEntity<?> created = controller.create(request(tagName, categoryName), 66L, "DATA_ANALYST");
        assertThat(created.getStatusCodeValue()).isEqualTo(200);
        return Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());
    }

    private String versionOf(String tagName) {
        JsonNode views = OBJECT_MAPPER.valueToTree(bodyOf(controller.list(tagName, null, 1L, "DATA_ANALYST")));
        for (JsonNode item : views) {
            if (tagName.equals(item.path("tagName").asText())) {
                return item.path("version").asText();
            }
        }
        throw new AssertionError("标准技能标签不存在：" + tagName);
    }

    private long insertStandardTag(String tagName) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM skill_tag_category WHERE category_name = 'AI 工程'")) {
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    categoryId = rs.getLong(1);
                } else {
                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO skill_tag_category (category_name, sort_no) VALUES ('AI 工程', 1)",
                            Statement.RETURN_GENERATED_KEYS)) {
                        insert.executeUpdate();
                        ResultSet keys = insert.getGeneratedKeys();
                        keys.next();
                        categoryId = keys.getLong(1);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO standard_skill_tag (tag_name, category_id, status, created_by) VALUES (?, ?, 'ACTIVE', 66)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, tagName);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private long insertRecordChain(String taskCode) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long sessionId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES (?, 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, taskCode);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                sessionId = keys.getLong(1);
            }
            long taskId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO import_task (task_code, upload_session_id, status) VALUES (?, ?, 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, taskCode);
                ps.setLong(2, sessionId);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                taskId = keys.getLong(1);
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                            + "position_name, cleaned_position_name, publish_time, city, is_formal, is_duplicate, "
                            + "is_discarded) VALUES (?, 1, '测试企业', '测试企业', '测试岗位', '测试岗位', "
                            + "'2026-12-01', '上海', 1, 0, 0)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, taskId);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private long insertRawTag(long recordId, String tagText) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, recordId);
            ps.setString(2, tagText);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private void insertMapping(long rawTagId, long standardTagId, String mappedBy) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO skill_tag_mapping (raw_tag_id, standard_tag_id, mapped_by) VALUES (?, ?, ?)")) {
            ps.setLong(1, rawTagId);
            ps.setLong(2, standardTagId);
            ps.setString(3, mappedBy);
            ps.executeUpdate();
        }
    }

    private static JsonNode rowByRawTagId(JsonNode rows, long rawTagId) {
        for (JsonNode row : rows) {
            if (String.valueOf(rawTagId).equals(row.path("rawTagId").asText())) {
                return row;
            }
        }
        throw new AssertionError("映射追溯行缺失：" + rawTagId);
    }
}
