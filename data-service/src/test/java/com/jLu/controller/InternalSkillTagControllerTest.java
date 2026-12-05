package com.jLu.controller;

// Implements: [REQ-22][AC-27][REL-18] tasks.md T131/T132 前置小端点（用户裁决 2026-12-04 选项 B）
// plan.md#3.4：数据服务 POST /internal/skills/tags/existence（调用方=课程服务）——
//   批量返回存在且启用（ACTIVE）的标准标签 ID 子集，供技能知识点关联的业务层存在性校验；
//   不存在/已停用不返回，由调用方显式拒绝（422 点名无效 ID，REQ-22/AC-27）。
// /internal/** 不对外路由（plan.md#3.2），无角色门（同 InternalAnalyticsController）；
// 参数非法显式 400 ApiError 契约体（plan.md#1.5 失败显式，T406-⑧）。
// 契约样例 contracts/internal-skills-tags-existence.sample.json 同形断言（ID String 序列化）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.service.SkillTagExistenceService;
import com.jLu.support.MySqlIntegrationTestBase;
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
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InternalSkillTagControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private InternalSkillTagController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "internal-skill-tag-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "internal-skill-tag-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(SkillTagAdminMapper.class);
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
            s.execute("DELETE FROM skill_tag_mapping");
            s.execute("DELETE FROM raw_skill_tag");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
        }
        session = sqlSessionFactory.openSession(true);
        controller = new InternalSkillTagController(
                new SkillTagExistenceService(session.getMapper(SkillTagAdminMapper.class)));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("[REQ-22][AC-27][REL-18] 仅返回存在且启用的标签 ID 子集：不存在/已停用不返回")
    void existence_shouldReturnOnlyExistingActiveTagIds() throws Exception {
        insertTag(9001L, "Java", "ACTIVE");
        insertTag(9002L, "Spring", "ACTIVE");
        insertTag(9003L, "Kubernetes", "DISABLED");

        ResponseEntity<?> response = controller.checkExistence(request("9001", "9002", "9003", "9999"));
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        List<String> existing = new ArrayList<String>();
        body.path("existingTagIds").forEach(node -> existing.add(node.asText()));
        assertThat(existing).containsExactly("9001", "9002");
    }

    @Test
    @DisplayName("[REL-18] 全部不存在或已停用 → existingTagIds 空列表，不伪造存在")
    void existence_allMissingOrDisabled_shouldReturnEmptyList() throws Exception {
        insertTag(9003L, "Kubernetes", "DISABLED");

        ResponseEntity<?> response = controller.checkExistence(request("8888", "9999", "9003"));
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("existingTagIds").size()).isZero();
    }

    @Test
    @DisplayName("[plan.md#3.4] tagIds 空或含非数字 ID → 400 显式拒绝")
    void existence_emptyOrNonNumericTagIds_shouldReturn400() {
        SkillTagExistenceRequest empty = new SkillTagExistenceRequest();
        SkillTagExistenceRequest nullList = new SkillTagExistenceRequest();
        nullList.setTagIds(null);

        assertThat(controller.checkExistence(empty).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.checkExistence(nullList).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.checkExistence(request("not-a-number")).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.checkExistence(request()).getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("[plan.md#3.4] 响应结构与 contracts/internal-skills-tags-existence.sample.json 同形（契约测试）")
    void existence_shouldMatchContractSampleShape() throws Exception {
        insertTag(9001L, "Java", "ACTIVE");
        insertTag(9002L, "Spring", "ACTIVE");
        insertTag(9003L, "Kubernetes", "DISABLED");

        JsonNode actual = OBJECT_MAPPER.valueToTree(
                controller.checkExistence(request("9001", "9002", "9003", "9999")).getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "internal-skills-tags-existence.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "internal-skills-tags-existence.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    private static SkillTagExistenceRequest request(String... tagIds) {
        SkillTagExistenceRequest request = new SkillTagExistenceRequest();
        request.setTagIds(Arrays.asList(tagIds));
        return request;
    }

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

    // ================= 夹具 =================

    private void insertTag(long id, String tagName, String status) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM skill_tag_category WHERE category_name = 'AI 工程'")) {
                java.sql.ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    categoryId = rs.getLong(1);
                } else {
                    try (PreparedStatement ins = c.prepareStatement(
                            "INSERT INTO skill_tag_category (category_name, sort_no) VALUES ('AI 工程', 1)",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ins.executeUpdate();
                        java.sql.ResultSet keys = ins.getGeneratedKeys();
                        keys.next();
                        categoryId = keys.getLong(1);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO standard_skill_tag (id, tag_name, category_id, status, created_by) VALUES (?, ?, ?, ?, 1)")) {
                ps.setLong(1, id);
                ps.setString(2, tagName);
                ps.setLong(3, categoryId);
                ps.setString(4, status);
                ps.executeUpdate();
            }
        }
    }
}
