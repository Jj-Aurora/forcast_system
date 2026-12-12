package com.jLu.controller;

// Implements: [AC-46][INV-18] tasks.md T127 — plan.md#3.4 内部 API 课程服务 POST /internal/tag-merges/{mergeId}
// 数据服务调用（标签合并编排）：幂等迁移课程关联（knowledge_point_tag_rel 源标签→保留标签）并返回本步骤结果；
// 重复调用不重复迁移（plan.md#2.7 接口按 mergeId 幂等，首次 200/重复 200）。
// 错误口径（自裁）：400=sourceTagIds 空/非数字或 targetTagId 非数字；404=mergeId 缺失或格式非法（空）；
// 409=源标签包含目标标签（合并冲突）；错误体 ApiError 契约体（T406-⑧）。
// 契约样例 contracts/internal-tag-merge.sample.json 同形断言（plan.md#3.4）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.TagMergeRequest;
import com.jLu.mapper.KnowledgePointTagRelMapper;
import com.jLu.service.KnowledgePointTagMigrationService;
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
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InternalTagMergeControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String MERGE_ID = "M20261203001";

    private SqlSession session;
    private InternalTagMergeController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "internal-tag-merge-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "internal-tag-merge-test", new JdbcTransactionFactory(),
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
        controller = new InternalTagMergeController(
                new KnowledgePointTagMigrationService(session.getMapper(KnowledgePointTagRelMapper.class)));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("[AC-46][INV-18] 迁移课程关联：源标签关联迁至保留标签、源关联删除，返回本步骤结果")
    void migrate_shouldMoveSourceRelationsToTargetTag_andReturnStepResult() throws Exception {
        long kp1 = insertCourseStructure("TM-KP-001", "测试验证");
        long kp2 = insertCourseStructure("TM-KP-002", "部署运维");
        long kp3 = insertCourseStructure("TM-KP-003", "工程素养");
        insertTagRel(kp1, 9001L);
        insertTagRel(kp2, 9001L);
        insertTagRel(kp3, 9002L);

        ResponseEntity<?> response = controller.migrateTagRelations(MERGE_ID, request("9005", "9001", "9002"));
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("mergeId").asText()).isEqualTo(MERGE_ID);
        assertThat(body.path("migratedCount").asLong()).isEqualTo(3L);
        // INV-18：课程关联迁移到保留标签，源标签关联删除
        assertThat(findTagIdsByKnowledgePoint(kp1)).containsExactly(9005L);
        assertThat(findTagIdsByKnowledgePoint(kp2)).containsExactly(9005L);
        assertThat(findTagIdsByKnowledgePoint(kp3)).containsExactly(9005L);
        assertThat(countRelsByTagId(9001L)).isZero();
        assertThat(countRelsByTagId(9002L)).isZero();
    }

    @Test
    @DisplayName("[AC-46][INV-18] 重复调用同一 mergeId 幂等：不重复迁移，200/200 且 migratedCount=0")
    void migrate_repeat_shouldNotMigrateTwice() throws Exception {
        long kp1 = insertCourseStructure("TM-KP-004", "测试验证");
        long kp2 = insertCourseStructure("TM-KP-005", "部署运维");
        insertTagRel(kp1, 9001L);
        insertTagRel(kp2, 9001L);

        ResponseEntity<?> first = controller.migrateTagRelations(MERGE_ID, request("9005", "9001"));
        ResponseEntity<?> second = controller.migrateTagRelations(MERGE_ID, request("9005", "9001"));
        JsonNode secondBody = OBJECT_MAPPER.valueToTree(second.getBody());

        assertThat(first.getStatusCodeValue()).isEqualTo(200);
        assertThat(OBJECT_MAPPER.valueToTree(first.getBody()).path("migratedCount").asLong()).isEqualTo(2L);
        // 幂等（plan.md#2.7）：重复提交同结构 200，不产生二次副作用
        assertThat(second.getStatusCodeValue()).isEqualTo(200);
        assertThat(secondBody.path("mergeId").asText()).isEqualTo(MERGE_ID);
        assertThat(secondBody.path("migratedCount").asLong()).isZero();
        assertThat(countRelsByTagId(9005L)).isEqualTo(2L);
    }

    @Test
    @DisplayName("[INV-18] 目标标签关联已存在：不重复插入（uk_kp_tag），源关联仍迁移")
    void migrate_targetRelAlreadyExists_shouldNotDuplicateRelation() throws Exception {
        long kp1 = insertCourseStructure("TM-KP-006", "测试验证");
        insertTagRel(kp1, 9001L);
        insertTagRel(kp1, 9005L);

        ResponseEntity<?> response = controller.migrateTagRelations(MERGE_ID, request("9005", "9001"));
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // migratedCount=本次迁出的源标签课程关联行数（自裁口径：目标已存在的关联不重复插入，但源关联行仍计为已迁移）
        assertThat(body.path("migratedCount").asLong()).isEqualTo(1L);
        assertThat(findTagIdsByKnowledgePoint(kp1)).containsExactly(9005L);
        assertThat(countRelsByTagId(9005L)).isEqualTo(1L);
    }

    @Test
    @DisplayName("[plan.md#3.4] 响应结构与 contracts/internal-tag-merge.sample.json 同形（契约测试）")
    void migrate_shouldMatchContractSampleShape() throws Exception {
        long kp1 = insertCourseStructure("TM-KP-007", "测试验证");
        insertTagRel(kp1, 9001L);

        JsonNode actual = OBJECT_MAPPER.valueToTree(
                controller.migrateTagRelations(MERGE_ID, request("9005", "9001")).getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "internal-tag-merge.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "internal-tag-merge.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[plan.md#3.4] sourceTagIds 空/非数字或 targetTagId 非数字 → 400 显式拒绝")
    void migrate_invalidRequest_shouldReturn400() {
        TagMergeRequest empty = new TagMergeRequest();
        TagMergeRequest nonNumericSource = request("9005", "not-a-number");
        TagMergeRequest nonNumericTarget = request("not-a-number", "9001");
        TagMergeRequest nullTarget = request(null, "9001");

        assertThat(controller.migrateTagRelations(MERGE_ID, empty).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.migrateTagRelations(MERGE_ID, nonNumericSource).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.migrateTagRelations(MERGE_ID, nonNumericTarget).getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.migrateTagRelations(MERGE_ID, nullTarget).getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("[AC-46] 源标签包含目标标签 → 409 合并冲突，不迁移任何关联")
    void migrate_sourceContainsTarget_shouldReturn409() throws Exception {
        long kp1 = insertCourseStructure("TM-KP-008", "测试验证");
        insertTagRel(kp1, 9001L);

        ResponseEntity<?> response = controller.migrateTagRelations(MERGE_ID, request("9005", "9001", "9005"));
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(body.path("message").asText()).isNotEmpty();
        assertThat(findTagIdsByKnowledgePoint(kp1)).containsExactly(9001L);
    }

    @Test
    @DisplayName("[plan.md#3.4] mergeId 缺失或格式非法（空）→ 404 显式拒绝")
    void migrate_invalidMergeId_shouldReturn404() {
        TagMergeRequest request = request("9005", "9001");

        assertThat(controller.migrateTagRelations(null, request).getStatusCodeValue()).isEqualTo(404);
        assertThat(controller.migrateTagRelations("", request).getStatusCodeValue()).isEqualTo(404);
        assertThat(controller.migrateTagRelations("   ", request).getStatusCodeValue()).isEqualTo(404);
    }

    private static TagMergeRequest request(String targetTagId, String... sourceTagIds) {
        TagMergeRequest request = new TagMergeRequest();
        request.setSourceTagIds(Arrays.asList(sourceTagIds));
        request.setTargetTagId(targetTagId);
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

    /** 插入课程体系/课程/模块/技能知识点链路（curriculum_id=1，第一个体系）。 */
    private long insertCourseStructure(String skillPointCode, String moduleName) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD)) {
            long curriculumId = ensureCurriculum(c);
            long courseId;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM course WHERE course_code = 'TMG001'")) {
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    courseId = rs.getLong(1);
                } else {
                    try (PreparedStatement ins = c.prepareStatement(
                            "INSERT INTO course (curriculum_id, course_name, course_code) VALUES (?, '软件测试', 'TMG001')",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ins.setLong(1, curriculumId);
                        ins.executeUpdate();
                        ResultSet keys = ins.getGeneratedKeys();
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
                ResultSet keys = ps.getGeneratedKeys();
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
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private long ensureCurriculum(Connection c) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM curriculum WHERE major_name = '软件工程'")) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getLong(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO curriculum (major_name, academic_year, version_no) VALUES ('软件工程', '2026-2027', 'V1')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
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

    private List<Long> findTagIdsByKnowledgePoint(long knowledgePointId) throws Exception {
        List<Long> tagIds = new ArrayList<Long>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT standard_tag_id FROM knowledge_point_tag_rel WHERE knowledge_point_id = ? ORDER BY standard_tag_id")) {
            ps.setLong(1, knowledgePointId);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                tagIds.add(rs.getLong(1));
            }
        }
        return tagIds;
    }

    private long countRelsByTagId(long standardTagId) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT COUNT(*) FROM knowledge_point_tag_rel WHERE standard_tag_id = ?")) {
            ps.setLong(1, standardTagId);
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getLong(1);
        }
    }
}
