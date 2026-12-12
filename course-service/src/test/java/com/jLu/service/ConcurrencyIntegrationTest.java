package com.jLu.service;

// Implements: [ARCH-ADR-05][INV-17] tasks.md T404 — 事务与并发补强测试（course-service）
// plan.md#2.7"建议采纳与课程审批"行（验证重点）：课程服务单事务校验状态，采纳或审批通过时追加审计；
//   版本号防丢失更新——并发评审/更新走版本 CAS，version 失配 → 409 StateConflict，不覆盖胜方结论。
// spec.md#INV-17（重复执行幂等：不重复发布、状态单调）；spec.md#AC-31/AC-32（采纳/不采纳意见留痕、
//   不触碰未变更正式内容）。
// spec.md#AC-46/INV-18（标签合并：课程关联迁移按 mergeId 幂等；重复提交不产生二次副作用，
//   目标已存在的关联不重复插入、既有关联不误删）。
// 并发确定性手段：CyclicBarrier 打开竞争窗口 + 固定 2 线程 + 真实版本条件更新（禁 sleep 碰运气）；
// 真实 MySQL（SQL 与库结构一致），Mapper/Service 只读复用，断言对任意交错均成立。
import com.jLu.client.CacheInvalidateClient;
import com.jLu.client.StandardTagExistenceClient;
import com.jLu.dto.MajorSuggestionView;
import com.jLu.dto.SuggestionReviewRequest;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CourseAuditRecordMapper;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import com.jLu.mapper.KnowledgePointTagRelMapper;
import com.jLu.mapper.MajorAdjustmentSuggestionMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.support.FixedClock;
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
import org.mockito.Mockito;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyIntegrationTest extends MySqlIntegrationTestBase {

    private static final String SNAPSHOT_JSON =
            "{\"totalImportedRecords\":1200,\"validRecords\":1080,\"periodDays\":183,"
                    + "\"matchedGroupCode\":\"MAJOR_DIRECTION\",\"skillTagCounts\":{},"
                    + "\"categoryCounts\":{\"软件研发\":500},\"topCompanies\":[],"
                    + "\"experienceDemandStats\":[],\"trendCompare\":{},\"pulledAt\":\"2026-12-04T12:00:00+08:00\"}";

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private MajorAdjustmentSuggestionMapper suggestionMapper;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "concurrency-integration-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "concurrency-integration-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CourseAuditRecordMapper.class);
        configuration.addMapper(MajorAdjustmentSuggestionMapper.class);
        configuration.addMapper(KnowledgePointTagRelMapper.class);
        configuration.addMapper(CurriculumMapper.class);
        configuration.addMapper(KnowledgePointMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM major_suggestion_item");
            s.execute("DELETE FROM major_adjustment_suggestion");
            s.execute("DELETE FROM major_suggestion_batch");
            s.execute("DELETE FROM course_audit_record");
            s.execute("DELETE FROM knowledge_point_tag_rel");
            s.execute("DELETE FROM skill_knowledge_point");
            s.execute("DELETE FROM course_module");
            s.execute("DELETE FROM course");
            s.execute("DELETE FROM curriculum");
        }
        session = sqlSessionFactory.openSession(true);
        suggestionMapper = session.getMapper(MajorAdjustmentSuggestionMapper.class);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 建议审批版本冲突 409（INV-17/AC-31/AC-32，plan.md#2.7 版本号防丢失更新） =================

    @Test
    @DisplayName("[INV-17][AC-31][AC-32][plan.md#2.7] 并发评审建议：版本 CAS 仅一次生效，败方 409 不覆盖胜方结论")
    void concurrentReview_versionCas_appliesOnce_withoutOverwrite() throws Exception {
        long curriculumId = insertCurriculum();
        long batchId = insertBatch("MSB-C1", curriculumId);
        long suggestionId = insertSuggestion("ADJ-C1", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);

        // 两个并发评审方使用同一 version=1 且结论相反（采纳/不采纳），谁先 CAS 谁生效（不覆盖）
        final long[][] actors = {{9L, 0L}, {11L, 1L}};   // {userId, 决策序号}：0=采纳，1=不采纳
        final String[] decisions = {"采纳", "不采纳"};
        final Map<Long, Object> outcomes = new ConcurrentHashMap<Long, Object>();
        final CyclicBarrier start = new CyclicBarrier(actors.length);
        List<Thread> workers = new ArrayList<Thread>();
        for (long[] actor : actors) {
            final long userId = actor[0];
            final String decision = decisions[(int) actor[1]];
            workers.add(new Thread(() -> {
                try (SqlSession own = sqlSessionFactory.openSession()) {   // 单事务手动提交边界
                    await(start);
                    SuggestionReviewService service = new SuggestionReviewService(
                            own.getMapper(MajorAdjustmentSuggestionMapper.class),
                            own.getMapper(CurriculumMapper.class),
                            own.getMapper(KnowledgePointMapper.class),
                            Mockito.mock(StandardTagExistenceClient.class),
                            new AuditRecorder(own.getMapper(CourseAuditRecordMapper.class)),
                            FixedClock.at(Instant.parse("2026-12-04T02:00:00Z")),
                            Mockito.mock(CacheInvalidateClient.class));
                    outcomes.put(userId, service.review(suggestionId,
                            reviewRequest(decision, "评审意见-" + userId, 1), userId));
                    own.commit();
                } catch (Throwable t) {
                    outcomes.put(userId, t);
                }
            }));
        }
        for (Thread worker : workers) {
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join(30000);
        }

        // 恰好一方生效、另一方显式 409（版本 CAS 失败/重复评审），不吞错
        Long winnerId = null;
        MajorSuggestionView winnerView = null;
        int conflicts = 0;
        for (Map.Entry<Long, Object> entry : outcomes.entrySet()) {
            if (entry.getValue() instanceof MajorSuggestionView) {
                winnerId = entry.getKey();
                winnerView = (MajorSuggestionView) entry.getValue();
            } else {
                assertThat(entry.getValue()).isInstanceOf(StateConflictException.class);
                conflicts++;
            }
        }
        assertThat(winnerId).as("并发评审恰好一方生效").isNotNull();
        assertThat(conflicts).isEqualTo(1);

        // 不覆盖（INV-17/AC-31）：终态仅承载胜方结论与意见，version 仅 +1，审计仅一条
        List<Map<String, Object>> rows = queryRows("SELECT status, version, reviewed_by, review_comment "
                + "FROM major_adjustment_suggestion WHERE id = " + suggestionId);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("status")).isEqualTo(winnerView.getStatus());
        assertThat(((Number) row.get("version")).intValue()).isEqualTo(2);
        assertThat(String.valueOf(row.get("reviewed_by"))).isEqualTo(String.valueOf(winnerId));
        assertThat(row.get("review_comment")).isEqualTo("评审意见-" + winnerId);
        assertThat(queryLong("SELECT COUNT(*) FROM course_audit_record")).isEqualTo(1L);
    }

    // ================= 课程关联按 mergeId 幂等迁移（AC-46/INV-18，plan.md#2.7） =================

    @Test
    @DisplayName("[AC-46][INV-18][plan.md#2.7] 课程关联幂等迁移：重复迁移不重复插入、不误删已存在关联")
    void repeatedTagMigration_shouldBeIdempotent() throws Exception {
        long curriculumId = insertCurriculum();
        long courseId = insertCourse(curriculumId, "大模型应用开发", "AI-401", 64);
        long moduleId = insertModule(courseId, "大模型基础", 1);
        long kp1 = insertKnowledgePoint(moduleId, "SKP-T1", "提示词工程");
        long kp2 = insertKnowledgePoint(moduleId, "SKP-T2", "模型微调");
        insertTagRel(kp1, 101L);            // 源标签关联
        insertTagRel(kp2, 101L);
        insertTagRel(kp1, 200L);            // 目标标签关联已存在（不重复插入场景）
        KnowledgePointTagMigrationService service =
                new KnowledgePointTagMigrationService(sqlSessionFactory.openSession(true)
                        .getMapper(KnowledgePointTagRelMapper.class));

        TagMergeStepResult first = service.migrate("M-IDEMP-1", mergeRequest(101L, 200L));

        assertThat(first.getMigratedCount()).isEqualTo(2);   // 源关联全部迁移
        assertThat(queryTagRelIds(kp1)).containsExactly(200L);   // 目标已存在：不重复插入
        assertThat(queryTagRelIds(kp2)).containsExactly(200L);
        assertThat(queryLong("SELECT COUNT(*) FROM knowledge_point_tag_rel WHERE standard_tag_id = 101"))
                .as("源关联已清理").isZero();

        // 重试同一 mergeId（幂等）：不重复迁移、不误删既有关联（INV-18）
        TagMergeStepResult retried =
                new KnowledgePointTagMigrationService(sqlSessionFactory.openSession(true)
                        .getMapper(KnowledgePointTagRelMapper.class))
                        .migrate("M-IDEMP-1", mergeRequest(101L, 200L));
        assertThat(retried.getMigratedCount()).isZero();
        assertThat(queryTagRelIds(kp1)).containsExactly(200L);
        assertThat(queryTagRelIds(kp2)).containsExactly(200L);
        assertThat(queryLong("SELECT COUNT(*) FROM knowledge_point_tag_rel")).isEqualTo(2L);
    }

    // ================= 夹具 =================

    private static SuggestionReviewRequest reviewRequest(String decision, String comment, Integer version) {
        SuggestionReviewRequest request = new SuggestionReviewRequest();
        request.setDecision(decision);
        request.setComment(comment);
        request.setVersion(version);
        return request;
    }

    private static TagMergeRequest mergeRequest(long sourceTagId, long targetTagId) {
        TagMergeRequest request = new TagMergeRequest();
        List<String> sourceTagIds = new ArrayList<String>();
        sourceTagIds.add(String.valueOf(sourceTagId));
        request.setSourceTagIds(sourceTagIds);
        request.setTargetTagId(String.valueOf(targetTagId));
        return request;
    }

    private long insertCurriculum() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO curriculum (major_name, academic_year, version_no, created_by)"
                             + " VALUES ('软件工程', '2026-2027', 'V1', 7)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertBatch(String batchCode, long curriculumId) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO major_suggestion_batch (batch_code, curriculum_id, analysis_period, scope,"
                             + " created_by, task_status) VALUES (?, ?, '2026 Q1-Q2', 'MAJOR_DIRECTION', 7, 'SUCCEEDED')",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, batchCode);
            ps.setLong(2, curriculumId);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertSuggestion(String suggestionCode, long batchId, String status,
                                  String snapshotJson, String aiDiagnostic, int version) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO major_adjustment_suggestion (batch_id, suggestion_code, recommended_type,"
                             + " priority, title, description, basis_summary, basis_source, responsible_unit,"
                             + " target_grade, affected_desc, ai_confidence, source_import_id, status,"
                             + " snapshot_json, ai_diagnostic, version)"
                             + " VALUES (?, ?, 'MAJOR_DIRECTION', 'HIGH', '增设大模型应用专业方向', '建议描述',"
                             + " '依据摘要', '依据来源', '软件工程系', '2027', '影响 2027 级 2 个教学班共 80 名学生',"
                             + " 87.50, 12, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, batchId);
            ps.setString(2, suggestionCode);
            ps.setString(3, status);
            ps.setString(4, snapshotJson);
            ps.setString(5, aiDiagnostic);
            ps.setInt(6, version);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertCourse(long curriculumId, String courseName, String courseCode, int hours) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course (curriculum_id, course_name, course_code, hours, credit) "
                             + "VALUES (?, ?, ?, ?, 2.0)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, curriculumId);
            ps.setString(2, courseName);
            ps.setString(3, courseCode);
            ps.setInt(4, hours);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertModule(long courseId, String moduleName, int sortNo) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course_module (course_id, module_name, sort_no) VALUES (?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, courseId);
            ps.setString(2, moduleName);
            ps.setInt(3, sortNo);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertKnowledgePoint(long moduleId, String code, String name) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO skill_knowledge_point (module_id, skill_point_code, name) VALUES (?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, moduleId);
            ps.setString(2, code);
            ps.setString(3, name);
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

    // ================= 断言查询 =================

    private static List<Long> queryTagRelIds(long knowledgePointId) {
        List<Long> ids = new ArrayList<Long>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT standard_tag_id FROM knowledge_point_tag_rel WHERE knowledge_point_id = ? ORDER BY id")) {
            ps.setLong(1, knowledgePointId);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
            return ids;
        } catch (Exception e) {
            throw new IllegalStateException("查询知识点标签关联失败", e);
        }
    }

    private static List<Map<String, Object>> queryRows(String sql) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                for (int i = 1; i <= columns; i++) {
                    row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static long queryLong(String sql) throws Exception {
        List<Map<String, Object>> rows = queryRows(sql);
        return ((Number) rows.get(0).values().iterator().next()).longValue();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发夹具等待被中断", e);
        }
    }

    private static String courseDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + TEST_SCHEMA + suffix;
    }
}
