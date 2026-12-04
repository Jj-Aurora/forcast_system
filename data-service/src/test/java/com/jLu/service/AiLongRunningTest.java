package com.jLu.service;

// Implements: [REQ-28][AC-50][INV-09] tasks.md T101 — AI 长运行与超时边界测试（固定 Clock）
// plan.md#5.3 分片表"AI 打标持续运行"行 + plan.md#4.1"AI 打标不设置全任务处理时长上限"：
//   打标持续执行不因总耗时判失败（推进时钟后 RUNNING 子任务/ANALYZING 主任务状态不变）；
//   单次 HTTP 超时按失败处理可重试（保留诊断，仅重试失败环节）；
//   主/子任务状态持续可见（TaggingTask 视图持续可见 RUNNING），最终按实际执行结果更新状态。
// spec.md#AC-50（Then 系统不因处理时长终止或判定失败，任务数据状态和异步结果持续可见）
// 验证含真实 MySQL（SQL 与库结构一致）；AI 能力以 Mock AiCapabilityClient 替身（plan.md#6.2 仅确定性测试）。
import com.jLu.client.AiCapabilityClient;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.EnterpriseMarkingRequest;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.dto.TaggingTaskView;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import com.jLu.mapper.StandardSkillTagMapper;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiLongRunningTest extends MySqlIntegrationTestBase {

    private static final Clock CLOCK = FixedClock.at(Instant.parse("2026-12-03T10:00:00Z"));

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private AiCapabilityClient aiClient;
    private AiTaggingOrchestrationService orchestration;
    private AutoPublishService autoPublishService;
    private TaggingTaskViewBuilder viewBuilder;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "ai-long-running-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "ai-long-running-test", new JdbcTransactionFactory(),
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
        SkillTagResultService resultService = new SkillTagResultService(
                session.getMapper(RawSkillTagMapper.class), session.getMapper(SkillTagMappingMapper.class));
        autoPublishService = new AutoPublishService(session.getMapper(ImportTaskMapper.class),
                session.getMapper(AiTaggingTaskMapper.class),
                session.getMapper(RawRecruitmentRecordMapper.class), CLOCK, QueryResultCacheStub.empty());
        aiClient = mock(AiCapabilityClient.class);
        orchestration = new AiTaggingOrchestrationService(session.getMapper(ImportTaskMapper.class),
                session.getMapper(AiTaggingTaskMapper.class),
                session.getMapper(RawRecruitmentRecordMapper.class),
                session.getMapper(StandardSkillTagMapper.class), resultService,
                autoPublishService, aiClient, CLOCK, 50);
        viewBuilder = new TaggingTaskViewBuilder(session.getMapper(ImportTaskMapper.class),
                session.getMapper(AiTaggingTaskMapper.class),
                session.getMapper(RawRecruitmentRecordMapper.class),
                session.getMapper(RawSkillTagMapper.class),
                session.getMapper(SkillTagMappingMapper.class));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 打标持续运行：不因总耗时判失败（plan.md#5.3/AC-50） =================

    @Test
    @DisplayName("[AC-50][INV-09] 打标持续运行：时钟大幅推进后 RUNNING 子任务/ANALYZING 主任务不因总耗时判失败")
    void longRunningTagging_shouldNotFailByTotalElapsed() {
        long taskId = insertTask("ANALYZING");
        long record1 = insertRecord(taskId, 1, "企业甲", "Java 开发");
        insertRecord(taskId, 2, "企业甲", "数据分析");
        for (String tagType : tagTypes()) {
            insertSubTask(taskId, tagType, "RUNNING", "2026-01-01 00:00:00");   // 已启动近一年（长运行）
        }
        execute("INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (" + record1 + ", 'springboot')");   // 部分成果

        // 推进时钟（FixedClock.at 2026-12-03，远晚于 started_at）后执行调度与自动完成检查
        assertThat(orchestration.processNext()).isFalse();
        Map<String, Object> publish = autoPublishService.tryPublish(taskId);

        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");   // 不因总耗时终止或判失败
        for (String tagType : tagTypes()) {
            assertThat(querySubTaskStatus(taskId, tagType)).isEqualTo("RUNNING");
        }
        assertThat(publish.get("taskStatus")).isEqualTo("ANALYZING");
        assertThat(publish.get("published")).isEqualTo(false);
    }

    @Test
    @DisplayName("[AC-50] 状态持续可见：长运行 RUNNING 子任务与部分成果在打标任务查询持续可见")
    void longRunningTagging_statesShouldStayVisible() {
        long taskId = insertTask("ANALYZING");
        long record1 = insertRecord(taskId, 1, "企业甲", "Java 开发");
        insertRecord(taskId, 2, "企业甲", "数据分析");
        for (String tagType : tagTypes()) {
            insertSubTask(taskId, tagType, "RUNNING", "2026-01-01 00:00:00");
        }
        execute("INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (" + record1 + ", 'springboot')");

        List<TaggingTaskView> rows = viewBuilder.listByTask(taskId);

        assertThat(rows).hasSize(5);
        assertThat(rows).extracting(TaggingTaskView::getStatus).containsOnly("RUNNING");
        // 部分成果作为保守下界持续可见（SKILL_EXTRACTION：1/2 已落库）
        assertThat(rows.get(0).getTotal()).isEqualTo(2);
        assertThat(rows.get(0).getSucceeded()).isEqualTo(1);
    }

    // ================= 单次 HTTP 超时按失败处理可重试（AC-50/AC-45） =================

    @Test
    @DisplayName("[AC-50][AC-45][AC-10] 单次 HTTP 超时：子任务 FAILED 保留诊断可重试，仅重试失败环节并成功落库")
    void httpTimeout_shouldFailExplicitly_andAllowRetry() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "企业甲", "Java 开发");
        for (String tagType : tagTypes()) {
            insertSubTask(taskId, tagType, "PENDING", null);
        }
        // 第一次调用超时，重试后成功（Mock 响应 id 回显请求 id）
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenThrow(new RuntimeException("read timeout"))
                .thenAnswer(invocation -> {
                    SkillExtractionRequest request = (SkillExtractionRequest) invocation.getArguments()[0];
                    List<SkillExtractionItem> out = new ArrayList<SkillExtractionItem>();
                    for (AiJobInput job : request.getJobs()) {
                        out.add(item(job.getId(), job.getJobName(), "springboot"));
                    }
                    return out;
                });
        when(aiClient.mapTags(any(TagMappingRequest.class)))
                .thenReturn(Collections.<TagMappingItem>emptyList());

        assertThat(orchestration.processNext()).isTrue();

        // 按实际执行结果判失败：显式诊断（服务/请求 ID/超时摘要），主任务转失败（INV-07/INV-09）
        assertThat(querySubTaskStatus(taskId, "SKILL_EXTRACT_MAP")).isEqualTo("FAILED");
        assertThat(querySubTaskDiagnostic(taskId, "SKILL_EXTRACT_MAP"))
                .contains("SKILL_EXTRACT_MAP").contains("read timeout");
        assertThat(queryTaskStatus(taskId)).isEqualTo("FAILED");
        assertThat(queryRecordCount(taskId)).isEqualTo(1);   // 成果与源数据保留

        orchestration.retryFailedAnalysis(taskId);

        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(querySubTaskStatus(taskId, "SKILL_EXTRACT_MAP")).isEqualTo("PENDING");
        // retry_count 口径（T089）：markFailed 与 resetForRetry 各计一次
        assertThat(querySubTaskRetryCount(taskId, "SKILL_EXTRACT_MAP")).isEqualTo(2);
        assertThat(querySubTaskStatus(taskId, "JOB_FAMILY")).isEqualTo("PENDING");   // 未执行环节不重复重置

        assertThat(orchestration.processNext()).isTrue();

        assertThat(querySubTaskStatus(taskId, "SKILL_EXTRACT_MAP")).isEqualTo("SUCCESS");
        assertThat(queryRawTagCount(recordId)).isEqualTo(1);   // 重试成功后成果落库
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");   // 其余环节未完成不发布
    }

    // ================= 最终按实际执行结果更新状态（AC-50/REQ-28） =================

    @Test
    @DisplayName("[AC-50][REQ-28][INV-09] 全环节按实际执行结果成功 → 自动正式发布，最终状态=已完成")
    void fullPipeline_shouldFinalizeByActualResults() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "企业甲", "Java 开发");
        for (String tagType : tagTypes()) {
            insertSubTask(taskId, tagType, "PENDING", null);
        }
        when(aiClient.extractSkills(any(SkillExtractionRequest.class))).thenAnswer(invocation -> {
            SkillExtractionRequest request = (SkillExtractionRequest) invocation.getArguments()[0];
            List<SkillExtractionItem> out = new ArrayList<SkillExtractionItem>();
            for (AiJobInput job : request.getJobs()) {
                out.add(item(job.getId(), job.getJobName(), "springboot"));
            }
            return out;
        });
        when(aiClient.mapTags(any(TagMappingRequest.class)))
                .thenReturn(Collections.<TagMappingItem>emptyList());
        when(aiClient.classifyJobs(any(JobClassificationRequest.class))).thenAnswer(invocation -> {
            JobClassificationRequest request = (JobClassificationRequest) invocation.getArguments()[0];
            List<ClassifiedJob> jobs = new ArrayList<ClassifiedJob>();
            for (AiJobInput job : request.getJobs()) {
                jobs.add(classifiedJob(job.getId(), "软件研发", 1));
            }
            return new JobClassificationResult(jobs, Collections.<MarkedCompany>emptyList());
        });
        when(aiClient.markEnterprises(any(EnterpriseMarkingRequest.class))).thenAnswer(invocation -> {
            EnterpriseMarkingRequest request = (EnterpriseMarkingRequest) invocation.getArguments()[0];
            List<MarkedCompany> out = new ArrayList<MarkedCompany>();
            for (CompanyInput company : request.getCompanies()) {
                out.add(markedCompany(company.getId(), 1));
            }
            return out;
        });

        for (int i = 0; i < 4; i++) {
            assertThat(orchestration.processNext()).isTrue();
        }

        for (String tagType : tagTypes()) {
            assertThat(querySubTaskStatus(taskId, tagType)).isEqualTo("SUCCESS");
        }
        assertThat(queryTaskStatus(taskId)).isEqualTo("COMPLETED");   // 最终按实际执行结果更新并自动正式导入
        assertThat(queryFormalFlag(recordId)).isEqualTo(1);
        assertThat(querySoftwareCategory(recordId)).isEqualTo("SOFTWARE_DEV");
        assertThat(queryAiCollaborative(recordId)).isEqualTo(1);
        assertThat(queryEnterpriseTrack(recordId)).isEqualTo(1);
        assertThat(queryRawTagCount(recordId)).isEqualTo(1);
    }

    // ================= 夹具与查询 =================

    private static List<String> tagTypes() {
        return Arrays.asList("SKILL_EXTRACT_MAP", "JOB_FAMILY", "AI_COLLABORATIVE", "ENTERPRISE_TRACK");
    }

    private SkillExtractionItem item(String id, String jobName, String... tags) {
        SkillExtractionItem item = new SkillExtractionItem();
        item.setId(id);
        item.setJobName(jobName);
        item.setTags(new ArrayList<String>(Arrays.asList(tags)));
        return item;
    }

    private ClassifiedJob classifiedJob(String id, String jobFamily, int aiCollaborativeFlag) {
        ClassifiedJob job = new ClassifiedJob();
        job.setId(id);
        job.setJobFamily(jobFamily);
        job.setAiCollaborativeFlag(aiCollaborativeFlag);
        return job;
    }

    private MarkedCompany markedCompany(String companyName, int aiFlag) {
        MarkedCompany company = new MarkedCompany();
        company.setId(companyName);
        company.setCompanyName(companyName);
        company.setAiFlag(aiFlag);
        return company;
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

    private long insertSubTask(long taskId, String tagType, String status, String startedAt) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO ai_tagging_task (task_id, tag_type, status, started_at, retry_count) "
                             + "VALUES (?, ?, ?, ?, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setString(2, tagType);
            ps.setString(3, status);
            ps.setTimestamp(4, startedAt == null ? null : java.sql.Timestamp.valueOf(startedAt));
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

    private String queryTaskStatus(long taskId) {
        return (String) queryOne("SELECT status FROM import_task WHERE id = " + taskId);
    }

    private String querySubTaskStatus(long taskId, String tagType) {
        return (String) queryOne("SELECT status FROM ai_tagging_task WHERE task_id = " + taskId
                + " AND tag_type = '" + tagType + "'");
    }

    private String querySubTaskDiagnostic(long taskId, String tagType) {
        return (String) queryOne("SELECT diagnostic FROM ai_tagging_task WHERE task_id = " + taskId
                + " AND tag_type = '" + tagType + "'");
    }

    private int querySubTaskRetryCount(long taskId, String tagType) {
        return ((Number) queryOne("SELECT retry_count FROM ai_tagging_task WHERE task_id = " + taskId
                + " AND tag_type = '" + tagType + "'")).intValue();
    }

    private long queryRecordCount(long taskId) {
        return ((Number) queryOne("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = " + taskId)).longValue();
    }

    private long queryRawTagCount(long recordId) {
        return ((Number) queryOne("SELECT COUNT(*) FROM raw_skill_tag WHERE record_id = " + recordId)).longValue();
    }

    private String querySoftwareCategory(long recordId) {
        return (String) queryOne("SELECT software_category FROM raw_recruitment_record WHERE id = " + recordId);
    }

    private int queryAiCollaborative(long recordId) {
        return toIntFlag(queryOne("SELECT is_ai_collaborative FROM raw_recruitment_record WHERE id = " + recordId));
    }

    private int queryEnterpriseTrack(long recordId) {
        return toIntFlag(queryOne("SELECT enterprise_track FROM raw_recruitment_record WHERE id = " + recordId));
    }

    /** MySQL TINYINT(1) 经 JDBC getObject 可能返回 Boolean 或 Number */
    private static int toIntFlag(Object value) {
        if (Boolean.TRUE.equals(value)) {
            return 1;
        }
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private int queryFormalFlag(long recordId) {
        Object value = queryOne("SELECT is_formal FROM raw_recruitment_record WHERE id = " + recordId);
        if (Boolean.TRUE.equals(value)) {
            return 1;
        }
        return value instanceof Number && ((Number) value).intValue() == 1 ? 1 : 0;
    }

    private void execute(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (Exception e) {
            throw new IllegalStateException("执行夹具 SQL 失败：" + sql, e);
        }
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
