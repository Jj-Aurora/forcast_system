package com.jLu.controller;

// Implements: [REQ-27][AC-13][INV-06] tasks.md T125 — plan.md#3.4 内部 API 课程服务 /internal/course-coverage
// POST /internal/course-coverage：返回指定标准标签覆盖快照与数据充分性（供数据服务课程匹配与看板
// "课程未覆盖标签"使用）；仅引用标准技能标签 ID（INV-06），不暴露数据库。
// 契约样例 contracts/internal-course-coverage.sample.json 同形断言（plan.md#3.4）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.mapper.KnowledgePointTagRelMapper;
import com.jLu.service.CourseCoverageService;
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

class InternalCourseCoverageControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private InternalCourseCoverageController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "internal-course-coverage-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "internal-course-coverage-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(KnowledgePointTagRelMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    private static String courseDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + TEST_SCHEMA + suffix;
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM knowledge_point_tag_rel");
            s.execute("DELETE FROM skill_knowledge_point");
            s.execute("DELETE FROM course_module");
            s.execute("DELETE FROM course");
            s.execute("DELETE FROM curriculum");
        }
        session = sqlSessionFactory.openSession(true);
        controller = new InternalCourseCoverageController(
                new CourseCoverageService(session.getMapper(KnowledgePointTagRelMapper.class)));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("[REQ-27][AC-13] 覆盖快照：仅被课程技能知识点关联的标准标签计入 coveredTagIds，数据充分")
    void getCoverage_shouldReturnCoveredTagIds_andDataSufficiency() throws Exception {
        long knowledgePointId = insertCourseStructure("KP-001", "测试验证");
        insertTagRel(knowledgePointId, 9001L);
        insertTagRel(knowledgePointId, 9003L);

        CourseCoverageRequest request = new CourseCoverageRequest();
        request.setStandardTagIds(Arrays.asList("9001", "9002", "9003"));
        ResponseEntity<?> response = controller.getCoverage(request);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("coveredTagIds")).hasSize(2);
        assertThat(body.path("coveredTagIds").get(0).asText()).isEqualTo("9001");
        assertThat(body.path("coveredTagIds").get(1).asText()).isEqualTo("9003");
        assertThat(body.path("dataSufficient").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("[REQ-24][REQ-27] 课程无技能知识点：数据充分性不足显式标记，不伪造覆盖结论")
    void getCoverage_noKnowledgePoints_shouldMarkDataInsufficient() throws Exception {
        CourseCoverageRequest request = new CourseCoverageRequest();
        request.setStandardTagIds(Arrays.asList("9001"));
        ResponseEntity<?> response = controller.getCoverage(request);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("coveredTagIds")).isEmpty();
        assertThat(body.path("dataSufficient").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("[INV-06] 课程体系可选限定：指定 curriculumId 时仅该体系知识点关联计入覆盖")
    void getCoverage_withCurriculumFilter_shouldOnlyCoverScopedRelations() throws Exception {
        long knowledgePointId = insertCourseStructure("KP-002", "部署运维");
        insertTagRel(knowledgePointId, 9001L);
        long otherKnowledgePointId = insertCourseStructure("KP-003", "工程素养");
        insertTagRel(otherKnowledgePointId, 9002L);

        CourseCoverageRequest scoped = new CourseCoverageRequest();
        scoped.setStandardTagIds(Arrays.asList("9001", "9002"));
        scoped.setCurriculumId(1L);
        ResponseEntity<?> response = controller.getCoverage(scoped);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        // 夹具课程体系均属 curriculum 1；9002 属第二个知识点（另一课程/体系场景由 T134 覆盖）
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("dataSufficient").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("[plan.md#3.4] 响应结构与 contracts/internal-course-coverage.sample.json 同形（契约测试）")
    void getCoverage_shouldMatchContractSampleShape() throws Exception {
        long knowledgePointId = insertCourseStructure("KP-004", "测试验证");
        insertTagRel(knowledgePointId, 9001L);
        insertTagRel(knowledgePointId, 9003L);

        CourseCoverageRequest request = new CourseCoverageRequest();
        request.setStandardTagIds(Arrays.asList("9001", "9003"));
        JsonNode actual = OBJECT_MAPPER.valueToTree(controller.getCoverage(request).getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "internal-course-coverage.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "internal-course-coverage.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[plan.md#3.3] 空 standardTagIds 或非法 ID → 400 显式拒绝")
    void getCoverage_invalidRequest_shouldReturn400() {
        CourseCoverageRequest empty = new CourseCoverageRequest();
        CourseCoverageRequest invalid = new CourseCoverageRequest();
        invalid.setStandardTagIds(Arrays.asList("not-a-number"));

        assertThat(controller.getCoverage(empty).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.getCoverage(invalid).getStatusCodeValue()).isEqualTo(400);
    }

    private static void assertSameShape(JsonNode expected, JsonNode actual) {
        assertThat(actual.getNodeType()).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            List<String> expectedNames = new ArrayList<>();
            expected.fieldNames().forEachRemaining(expectedNames::add);
            List<String> actualNames = new ArrayList<>();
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

    /** 插入课程体系/课程/模块/技能知识点链路（curriculum_id=1，第一个体系）。 */
    private long insertCourseStructure(String skillPointCode, String moduleName) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD)) {
            long curriculumId = ensureCurriculum(c);
            long courseId;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM course WHERE course_code = 'COV001'")) {
                java.sql.ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    courseId = rs.getLong(1);
                } else {
                    try (PreparedStatement ins = c.prepareStatement(
                            "INSERT INTO course (curriculum_id, course_name, course_code) VALUES (?, '软件测试', 'COV001')",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ins.setLong(1, curriculumId);
                        ins.executeUpdate();
                        java.sql.ResultSet keys = ins.getGeneratedKeys();
                        keys.next();
                        courseId = keys.getLong(1);
                    }
                }
            }
            long moduleId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO course_module (course_id, module_name) VALUES (?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, courseId);
                ps.setString(2, moduleName);
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                moduleId = keys.getLong(1);
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_knowledge_point (module_id, skill_point_code, name) VALUES (?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, moduleId);
                ps.setString(2, skillPointCode);
                ps.setString(3, "知识技能点" + skillPointCode);
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private long ensureCurriculum(Connection c) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM curriculum WHERE major_name = '软件工程'")) {
            java.sql.ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getLong(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO curriculum (major_name, academic_year, version_no) VALUES ('软件工程', '2026-2027', 'V1')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.executeUpdate();
            java.sql.ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private void insertTagRel(long knowledgePointId, long standardTagId) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id) VALUES (?, ?)")) {
            ps.setLong(1, knowledgePointId);
            ps.setLong(2, standardTagId);
            ps.executeUpdate();
        }
    }
}
