package com.jLu.service;

// Implements: [REQ-28][AC-09][AC-36][AC-45][INV-10][INV-17] tasks.md T095 — 自动正式发布测试
// plan.md#5.3 发布表逐行断言：
//   至少一个打标任务非终态 → 主任务保持分析中，正式数据不变；
//   任一打标任务失败 → 主任务转为失败，正式数据不变；
//   两个并发完成回调 → 最多一次发布，数据不重复；
//   全部成功 → 自动正式导入（REQ-28/AC-09）：有效记录转正式、主任务转已完成；
//   已完成任务重复完成回调 → 幂等返回既有结果，不重复发布（AC-45）。
// spec.md#INV-10（全部异步打标与分析成功后才自动正式导入并更新正式首页和分析结果，任一环节失败或未结束均不得发布）
// 发布前复核在本地事务内（selectForUpdate 锁任务 + 条件状态迁移），不跨库 Join（plan.md#1.4）。
// 验证含真实 MySQL（SQL 与库结构一致）；时钟固定（FixedClock）。
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AutoPublishServiceTest extends MySqlIntegrationTestBase {

    private static final Clock CLOCK = FixedClock.at(Instant.parse("2026-12-03T10:00:00Z"));

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private AutoPublishService publishService;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "auto-publish-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "auto-publish-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(AiTaggingTaskMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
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
            s.execute("DELETE FROM ai_tagging_task");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        publishService = new AutoPublishService(session.getMapper(ImportTaskMapper.class),
                session.getMapper(AiTaggingTaskMapper.class),
                session.getMapper(RawRecruitmentRecordMapper.class), CLOCK, QueryResultCacheStub.empty());
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= plan.md#5.3 发布表逐行断言 =================

    @Test
    @DisplayName("[REQ-28][AC-09][INV-10] 全部子任务成功 → 自动正式发布：有效记录转正式、主任务转已完成（重复/废弃不转正）")
    void allSucceeded_shouldPublishFormally_andCompleteTask() {
        long taskId = insertTask("ANALYZING");
        long validId = insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);
        long duplicateId = insertRecord(taskId, 2, "企业甲", "Java 开发", 1, 0);
        long discardedId = insertRecord(taskId, 3, "企业乙", "数据分析", 0, 1);
        insertAllSubTasks(taskId, "SUCCESS");

        Map<String, Object> result = publishService.tryPublish(taskId);

        assertThat(result.get("published")).isEqualTo(true);
        assertThat(result.get("taskStatus")).isEqualTo("COMPLETED");
        assertThat(queryFormalFlag(validId)).isEqualTo(1);
        assertThat(queryFormalFlag(duplicateId)).isEqualTo(0);   // INV-01 重复不进入正式统计
        assertThat(queryFormalFlag(discardedId)).isEqualTo(0);   // INV-08 废弃不转正
        assertThat(queryTaskStatus(taskId)).isEqualTo("COMPLETED");
        assertThat(queryCompletedAt(taskId)).isEqualTo("2026-12-03T18:00");   // 固定时钟 Asia/Shanghai
    }

    @Test
    @DisplayName("[plan.md#5.3][AC-36][INV-10] 至少一个子任务非终态 → 不发布，主任务保持分析中，正式数据不变")
    void anyNonTerminal_shouldNotPublish_andKeepAnalyzing() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "SUCCESS", null);
        insertSubTask(taskId, "JOB_FAMILY", "RUNNING", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "PENDING", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "SUCCESS", null);

        Map<String, Object> result = publishService.tryPublish(taskId);

        assertThat(result.get("published")).isEqualTo(false);
        assertThat(result.get("taskStatus")).isEqualTo("ANALYZING");
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(queryFormalFlag(recordId)).isEqualTo(0);
    }

    @Test
    @DisplayName("[plan.md#5.3][AC-36][INV-07][INV-10] 任一子任务失败 → 不发布，主任务转失败并保留诊断，正式数据不变")
    void anyFailed_shouldNotPublish_andFailTask() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "SUCCESS", null);
        insertSubTask(taskId, "JOB_FAMILY", "FAILED", "AI 服务调用超时（requestId=abc123）");
        insertSubTask(taskId, "AI_COLLABORATIVE", "SUCCESS", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "SUCCESS", null);

        Map<String, Object> result = publishService.tryPublish(taskId);

        assertThat(result.get("published")).isEqualTo(false);
        assertThat(result.get("taskStatus")).isEqualTo("FAILED");
        assertThat(queryTaskStatus(taskId)).isEqualTo("FAILED");
        assertThat(queryTaskDiagnostic(taskId)).contains("JOB_FAMILY").contains("requestId=abc123");
        assertThat(queryFormalFlag(recordId)).isEqualTo(0);
    }

    @Test
    @DisplayName("[plan.md#5.3][INV-17] 两个并发完成回调同时自动发布 → 最多一次发布，数据不重复")
    void concurrentCompletionCallbacks_shouldPublishAtMostOnce() throws Exception {
        long taskId = insertTask("ANALYZING");
        long validId = insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);
        insertRecord(taskId, 2, "企业甲", "数据分析", 1, 0);
        insertAllSubTasks(taskId, "SUCCESS");

        final CountDownLatch start = new CountDownLatch(1);
        final List<Map<String, Object>> results = Collections.synchronizedList(new ArrayList<Map<String, Object>>());
        final List<Throwable> errors = Collections.synchronizedList(new ArrayList<Throwable>());
        Runnable publish = new Runnable() {
            @Override
            public void run() {
                SqlSession own = sqlSessionFactory.openSession(false);   // 手动提交边界（模拟 @Transactional）
                try {
                    start.await();
                    AutoPublishService service = new AutoPublishService(own.getMapper(ImportTaskMapper.class),
                            own.getMapper(AiTaggingTaskMapper.class),
                            own.getMapper(RawRecruitmentRecordMapper.class), CLOCK, QueryResultCacheStub.empty());
                    results.add(service.tryPublish(taskId));
                    own.commit();
                } catch (Throwable t) {
                    errors.add(t);
                    own.rollback();
                } finally {
                    own.close();
                }
            }
        };
        Thread first = new Thread(publish);
        Thread second = new Thread(publish);
        first.start();
        second.start();
        start.countDown();
        first.join(30000);
        second.join(30000);

        assertThat(errors).isEmpty();
        assertThat(results).hasSize(2);
        // 恰好一次发布（另一个幂等返回既有结果），数据不重复
        long publishCount = 0;
        for (Map<String, Object> result : results) {
            if (Boolean.TRUE.equals(result.get("published"))) {
                publishCount++;
            }
        }
        assertThat(publishCount).isEqualTo(1);
        assertThat(queryTaskStatus(taskId)).isEqualTo("COMPLETED");
        assertThat(queryFormalFlag(validId)).isEqualTo(1);
        assertThat(queryRecordCount(taskId)).isEqualTo(2);   // 不产生新行
    }

    @Test
    @DisplayName("[AC-45] 已完成任务重复完成回调幂等：返回既有结果，不重复发布")
    void repeatedCompletionCallback_shouldBeIdempotent() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);
        insertAllSubTasks(taskId, "SUCCESS");

        Map<String, Object> first = publishService.tryPublish(taskId);
        Map<String, Object> second = publishService.tryPublish(taskId);

        assertThat(first.get("published")).isEqualTo(true);
        assertThat(second.get("published")).isEqualTo(false);   // 本次未重复发布
        assertThat(second.get("taskStatus")).isEqualTo("COMPLETED");   // 幂等返回既有结果
        assertThat(queryFormalFlag(recordId)).isEqualTo(1);
        assertThat(queryCompletedAt(taskId)).isEqualTo("2026-12-03T18:00");   // 完成时刻不变
    }

    // ================= Fail-Fast（plan.md#1.6 显式失败） =================

    @Test
    @DisplayName("[Fail-Fast] 任务不存在显式 404；非分析中/已完成状态显式冲突，不静默发布")
    void invalidTaskOrState_shouldFailExplicitly() {
        assertThatThrownBy(() -> publishService.tryPublish(999999L))
                .isInstanceOf(com.jLu.exception.ResourceNotFoundException.class);

        long processedTaskId = insertTask("PROCESSED");
        insertAllSubTasks(processedTaskId, "SUCCESS");
        assertThatThrownBy(() -> publishService.tryPublish(processedTaskId))
                .isInstanceOf(com.jLu.exception.StateConflictException.class);
    }

    @Test
    @DisplayName("[INV-17][Fail-Fast] 打标子任务缺失（不一致状态）显式失败，不按全部成功发布")
    void missingSubTasks_shouldFailExplicitly() {
        long taskId = insertTask("ANALYZING");
        insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);

        assertThatThrownBy(() -> publishService.tryPublish(taskId))
                .isInstanceOf(IllegalStateException.class);
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
    }

    // ================= 夹具与查询 =================

    private void insertAllSubTasks(long taskId, String status) {
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", status, null);
        insertSubTask(taskId, "JOB_FAMILY", status, null);
        insertSubTask(taskId, "AI_COLLABORATIVE", status, null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", status, null);
    }

    private long insertTask(String status) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, total_chunks, status, created_by) "
                            + "VALUES (?, 'jobs.xlsx', 1, 'COMPLETED', 66)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "S" + System.nanoTime());
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    long sessionId = rs.getLong(1);
                    try (PreparedStatement ps2 = c.prepareStatement(
                            "INSERT INTO import_task (task_code, upload_session_id, file_name, status, version) "
                                    + "VALUES (?, ?, 'jobs.xlsx', ?, 1)", Statement.RETURN_GENERATED_KEYS)) {
                        ps2.setString(1, "T" + System.nanoTime() % 10000000000L);
                        ps2.setLong(2, sessionId);
                        ps2.setString(3, status);
                        ps2.executeUpdate();
                        try (ResultSet rs2 = ps2.getGeneratedKeys()) {
                            rs2.next();
                            return rs2.getLong(1);
                        }
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入导入任务夹具失败", e);
        }
    }

    private long insertSubTask(long taskId, String tagType, String status, String diagnostic) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO ai_tagging_task (task_id, tag_type, status, diagnostic, retry_count) "
                             + "VALUES (?, ?, ?, ?, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setString(2, tagType);
            ps.setString(3, status);
            ps.setString(4, diagnostic);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入打标子任务夹具失败", e);
        }
    }

    private long insertRecord(long taskId, int rowNo, String company, String position,
                              int isDuplicate, int isDiscarded) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, '负责后端开发', ?, ?, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, company.trim().toLowerCase());
            ps.setString(5, position);
            ps.setString(6, position.trim().toLowerCase());
            ps.setInt(7, isDuplicate);
            ps.setInt(8, isDiscarded);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始记录夹具失败", e);
        }
    }

    private String queryTaskStatus(long taskId) {
        return (String) queryOne("SELECT status FROM import_task WHERE id = " + taskId);
    }

    private String queryTaskDiagnostic(long taskId) {
        return (String) queryOne("SELECT diagnostic FROM import_task WHERE id = " + taskId);
    }

    private String queryCompletedAt(long taskId) {
        Object value = queryOne("SELECT completed_at FROM import_task WHERE id = " + taskId);
        return value == null ? null : value.toString();
    }

    private int queryFormalFlag(long recordId) {
        // MySQL TINYINT(1) 经 JDBC getObject 可能返回 Boolean 或 Number
        Object value = queryOne("SELECT is_formal FROM raw_recruitment_record WHERE id = " + recordId);
        if (Boolean.TRUE.equals(value)) {
            return 1;
        }
        return value instanceof Number && ((Number) value).intValue() == 1 ? 1 : 0;
    }

    private long queryRecordCount(long taskId) {
        return ((Number) queryOne("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = " + taskId)).longValue();
    }

    /** 直连 JDBC 查询，避开 MyBatis 会话缓存（跨会话/并发断言一致性） */
    private Object queryOne(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getObject(1);
        } catch (Exception e) {
            throw new IllegalStateException("查询失败：" + sql, e);
        }
    }
}
