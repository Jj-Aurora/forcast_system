package com.jLu.controller;

// Implements: [REQ-07][REQ-08][AC-36][AC-45][INV-17] tasks.md T097 — 分析重试 API 测试
// plan.md#3.3 POST /imports/{id}/analysis（仅重试失败任务的失败/未完成AI环节，202 打标任务集合，403/404/409）。
// spec.md#AC-45（Then 仅重试失败或未完成环节并复用成功结果，不重复创建记录）
// 完成判据：失败→分析中迁移仅重试失败环节（SUCCESS 子任务不重置）；不伪装成功、不重复创建记录（INV-17）。
// "已完成任务重复完成回调幂等"= 重复 tryPublish 幂等（AutoPublishService 层，经完成回调入口断言）。
// 角色门（2026-12-01 用户裁决）：导入链仅 DATA_ANALYST，未登录 401、越权 403。
// 验证含真实 MySQL（SQL 与库结构一致）；AI 能力以 Mock AiCapabilityClient 替身（重试路径不触发 HTTP）。
import com.jLu.client.AiCapabilityClient;
import com.jLu.dto.TaggingTaskView;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import com.jLu.service.AiTaggingOrchestrationService;
import com.jLu.service.AutoPublishService;
import com.jLu.service.SkillTagResultService;
import com.jLu.service.support.TaggingTaskViewBuilder;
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
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ImportAnalysisControllerTest extends MySqlIntegrationTestBase {

    private static final Clock CLOCK = FixedClock.at(Instant.parse("2026-12-03T10:00:00Z"));
    private static final long USER_ID = 7L;
    private static final String ROLES_OK = "DATA_ANALYST";
    private static final String ROLES_NO = "TEACHER";

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportAnalysisController controller;
    private AutoPublishService autoPublishService;
    private AiTaggingTaskMapper taggingTaskMapper;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "import-analysis-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "import-analysis-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(AiTaggingTaskMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(RawSkillTagMapper.class);
        configuration.addMapper(SkillTagMappingMapper.class);
        configuration.addMapper(StandardSkillTagMapper.class);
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
            s.execute("DELETE FROM ai_tagging_task");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        taggingTaskMapper = session.getMapper(AiTaggingTaskMapper.class);
        autoPublishService = new AutoPublishService(session.getMapper(ImportTaskMapper.class),
                taggingTaskMapper, session.getMapper(RawRecruitmentRecordMapper.class), CLOCK,
                QueryResultCacheStub.empty());
        SkillTagResultService resultService = new SkillTagResultService(
                session.getMapper(RawSkillTagMapper.class), session.getMapper(SkillTagMappingMapper.class));
        AiTaggingOrchestrationService orchestration = new AiTaggingOrchestrationService(
                session.getMapper(ImportTaskMapper.class), taggingTaskMapper,
                session.getMapper(RawRecruitmentRecordMapper.class),
                session.getMapper(StandardSkillTagMapper.class), resultService,
                autoPublishService, mock(AiCapabilityClient.class), CLOCK, 50);
        TaggingTaskViewBuilder viewBuilder = new TaggingTaskViewBuilder(
                session.getMapper(ImportTaskMapper.class), taggingTaskMapper,
                session.getMapper(RawRecruitmentRecordMapper.class),
                session.getMapper(RawSkillTagMapper.class),
                session.getMapper(SkillTagMappingMapper.class));
        controller = new ImportAnalysisController(orchestration, viewBuilder);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 重试仅失败/未完成环节（AC-45/INV-17） =================

    @Test
    @DisplayName("[REQ-08][AC-45][INV-17] POST /imports/{id}/analysis：失败任务 → 202 打标任务集合，仅重试失败/未完成环节")
    void retryAnalysis_shouldResetOnlyFailedAndUnfinished_andReturn202() {
        long taskId = insertTask("FAILED");
        insertRecord(taskId, 1, "企业甲", "Java 开发");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "SUCCESS", null);
        long failedSubTaskId = insertSubTask(taskId, "JOB_FAMILY", "FAILED", "AI 服务调用超时");
        long runningSubTaskId = insertSubTask(taskId, "AI_COLLABORATIVE", "RUNNING", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "SUCCESS", null);

        ResponseEntity<?> response = controller.retryAnalysis(taskId, USER_ID, ROLES_OK);

        assertThat(response.getStatusCodeValue()).isEqualTo(202);
        @SuppressWarnings("unchecked")
        List<TaggingTaskView> rows = (List<TaggingTaskView>) response.getBody();
        assertThat(rows).hasSize(5);
        // 仅失败/未完成环节重置为 PENDING；成功环节保持 SUCCEEDED（复用成功结果）
        assertThat(rows).extracting(TaggingTaskView::getType)
                .containsExactly("SKILL_EXTRACTION", "TAG_MAPPING", "JOB_CLASSIFICATION",
                        "AI_COLLABORATION", "ENTERPRISE_MARKING");
        assertThat(rows).extracting(TaggingTaskView::getStatus)
                .containsExactly("SUCCEEDED", "SUCCEEDED", "PENDING", "PENDING", "SUCCEEDED");
        // 失败→分析中迁移；不重复创建记录（INV-17）
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(querySubTaskStatus(failedSubTaskId)).isEqualTo("PENDING");
        assertThat(querySubTaskStatus(runningSubTaskId)).isEqualTo("PENDING");
        assertThat(querySubTaskRetryCount(failedSubTaskId)).isEqualTo(1);   // 仅失败/未完成环节被重置
        assertThat(querySubTaskRetryCount(firstSuccessSubTaskId(taskId))).isEqualTo(0);
        assertThat(queryRecordCount(taskId)).isEqualTo(1);
    }

    // ================= 已完成任务重复完成回调幂等（AC-45） =================

    @Test
    @DisplayName("[AC-45] 已完成任务重复完成回调幂等：重复 tryPublish 返回既有结果，不重复发布")
    void repeatedCompletionCallback_shouldBeIdempotent() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "企业甲", "Java 开发");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "SUCCESS", null);
        insertSubTask(taskId, "JOB_FAMILY", "SUCCESS", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "SUCCESS", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "SUCCESS", null);

        Map<String, Object> first = autoPublishService.tryPublish(taskId);
        Map<String, Object> second = autoPublishService.tryPublish(taskId);

        assertThat(first.get("published")).isEqualTo(true);
        assertThat(second.get("published")).isEqualTo(false);
        assertThat(second.get("taskStatus")).isEqualTo("COMPLETED");
        assertThat(queryTaskStatus(taskId)).isEqualTo("COMPLETED");
        assertThat(queryFormalFlag(recordId)).isEqualTo(1);
        assertThat(queryRecordCount(taskId)).isEqualTo(1);   // 不重复创建记录
    }

    // ================= 状态码矩阵（plan.md#3.3：403、404、409） =================

    @Test
    @DisplayName("[REQ-08][AC-45] 非失败任务重试 → 409 显式冲突，不伪装成功")
    void retryAnalysis_shouldReturn409_whenTaskNotFailed() {
        long taskId = insertTask("ANALYZING");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "RUNNING", null);
        insertSubTask(taskId, "JOB_FAMILY", "PENDING", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "PENDING", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "PENDING", null);

        ResponseEntity<?> response = controller.retryAnalysis(taskId, USER_ID, ROLES_OK);

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
    }

    @Test
    @DisplayName("[REQ-08] 任务不存在 → 404 显式失败")
    void retryAnalysis_shouldReturn404_whenTaskNotFound() {
        ResponseEntity<?> response = controller.retryAnalysis(999999L, USER_ID, ROLES_OK);

        assertThat(response.getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("[REQ-07] 未登录 → 401；非 DATA_ANALYST 角色 → 403（导入链角色门，2026-12-01 用户裁决）")
    void retryAnalysis_shouldEnforceRoleGate_with401And403() {
        long taskId = insertTask("FAILED");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "FAILED", "超时");
        insertSubTask(taskId, "JOB_FAMILY", "SUCCESS", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "SUCCESS", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "SUCCESS", null);

        assertThat(controller.retryAnalysis(taskId, null, ROLES_OK).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.retryAnalysis(taskId, USER_ID, ROLES_NO).getStatusCodeValue()).isEqualTo(403);
        assertThat(queryTaskStatus(taskId)).isEqualTo("FAILED");   // 越权不改变状态
    }

    // ================= 夹具与查询 =================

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

    private long insertRecord(long taskId, int rowNo, String company, String position) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, '负责后端开发', 0, 0, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, company.trim().toLowerCase());
            ps.setString(5, position);
            ps.setString(6, position.trim().toLowerCase());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始记录夹具失败", e);
        }
    }

    private long firstSuccessSubTaskId(long taskId) {
        for (Map<String, Object> row : taggingTaskMapper.findByTaskId(taskId)) {
            if ("SUCCESS".equals(row.get("status"))) {
                return ((Number) row.get("id")).longValue();
            }
        }
        throw new IllegalStateException("无 SUCCESS 子任务");
    }

    private String queryTaskStatus(long taskId) {
        return (String) queryOne("SELECT status FROM import_task WHERE id = " + taskId);
    }

    private String querySubTaskStatus(long subTaskId) {
        return (String) queryOne("SELECT status FROM ai_tagging_task WHERE id = " + subTaskId);
    }

    private int querySubTaskRetryCount(long subTaskId) {
        return ((Number) queryOne("SELECT retry_count FROM ai_tagging_task WHERE id = " + subTaskId)).intValue();
    }

    private int queryFormalFlag(long recordId) {
        Object value = queryOne("SELECT is_formal FROM raw_recruitment_record WHERE id = " + recordId);
        return (Boolean.TRUE.equals(value) || (value instanceof Number && ((Number) value).intValue() == 1)) ? 1 : 0;
    }

    private long queryRecordCount(long taskId) {
        return ((Number) queryOne("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = " + taskId)).longValue();
    }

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
