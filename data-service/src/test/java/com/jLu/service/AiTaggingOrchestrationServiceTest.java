package com.jLu.service;

// Implements: [REQ-08][AC-10][AC-45][INV-17] tasks.md T089 — AI 打标编排服务测试
// plan.md#2.7"自动启动与失败重试""AI 批次领取"逐项断言：
//   人工确认后自动转分析中并创建打标子任务（SKILL_EXTRACT_MAP=技能抽取/标签映射、JOB_FAMILY=岗位分类、
//   AI_COLLABORATIVE=AI 协同、ENTERPRISE_TRACK=企业标记，db-design.md#ENTITY-12）；
//   批次条件领取（条件状态迁移，INV-17）、唯一幂等键防重复结果、HTTP 调用在数据库事务外；
//   失败子任务 FAILED 保留诊断与成功成果（INV-07）；重试仅重置失败/未完成环节（AC-45）。
// spec.md#AC-10（Given 原始记录和部分人工映射已保存 / When AI 抽取或分析失败 /
//   Then 显式标记失败并保留诊断信息和已有成果，允许重试失败环节）
// spec.md#AC-45（Given 部分环节成功部分失败 / When 重复执行本轮分析 / Then 仅重试失败或未完成环节并复用成功结果，不重复创建记录）
// 验证含真实 MySQL（SQL 与库结构一致）；AI 能力以 Mock AiCapabilityClient 替身（plan.md#6.2 仅确定性测试）。
import com.jLu.client.AiCapabilityClient;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import com.jLu.mapper.StandardSkillTagMapper;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiTaggingOrchestrationServiceTest extends MySqlIntegrationTestBase {

    /** 打标子任务四类（db-design.md#ENTITY-12 tag_type 词表，统一语言） */
    private static final String TAG_SKILL_EXTRACT_MAP = "SKILL_EXTRACT_MAP";
    private static final String TAG_AI_COLLABORATIVE = "AI_COLLABORATIVE";
    private static final String TAG_ENTERPRISE_TRACK = "ENTERPRISE_TRACK";
    private static final String TAG_JOB_FAMILY = "JOB_FAMILY";

    private static final Clock CLOCK = FixedClock.at(Instant.parse("2026-12-03T10:00:00Z"));

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportTaskMapper importTaskMapper;
    private AiTaggingTaskMapper taggingTaskMapper;
    private RawRecruitmentRecordMapper recordMapper;
    private RawSkillTagMapper rawSkillTagMapper;
    private SkillTagMappingMapper skillTagMappingMapper;
    private StandardSkillTagMapper standardSkillTagMapper;
    private SkillTagResultService skillTagResultService;
    private AiCapabilityClient aiClient;
    private AiTaggingOrchestrationService orchestration;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "tagging-orchestration-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "tagging-orchestration-test", new JdbcTransactionFactory(),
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
        session = sqlSessionFactory.openSession(true);   // 自动提交：逐批落库语义（HTTP 在事务外）
        importTaskMapper = session.getMapper(ImportTaskMapper.class);
        taggingTaskMapper = session.getMapper(AiTaggingTaskMapper.class);
        recordMapper = session.getMapper(RawRecruitmentRecordMapper.class);
        rawSkillTagMapper = session.getMapper(RawSkillTagMapper.class);
        skillTagMappingMapper = session.getMapper(SkillTagMappingMapper.class);
        standardSkillTagMapper = session.getMapper(StandardSkillTagMapper.class);
        skillTagResultService = new SkillTagResultService(rawSkillTagMapper, skillTagMappingMapper);
        aiClient = mock(AiCapabilityClient.class);
        orchestration = newService(aiClient, 50);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    private AiTaggingOrchestrationService newService(AiCapabilityClient client, int batchSize) {
        return newService(session, client, batchSize);
    }

    private AiTaggingOrchestrationService newService(SqlSession ownSession, AiCapabilityClient client, int batchSize) {
        SkillTagResultService resultService = new SkillTagResultService(
                ownSession.getMapper(RawSkillTagMapper.class), ownSession.getMapper(SkillTagMappingMapper.class));
        return new AiTaggingOrchestrationService(ownSession.getMapper(ImportTaskMapper.class),
                ownSession.getMapper(AiTaggingTaskMapper.class), ownSession.getMapper(RawRecruitmentRecordMapper.class),
                ownSession.getMapper(StandardSkillTagMapper.class), resultService,
                mock(AutoPublishService.class), client, CLOCK, batchSize);
    }

    // ================= 自动启动与创建打标子任务（plan.md#2.7 自动启动与失败重试） =================

    @Test
    @DisplayName("[REQ-08][AC-10][INV-09] 人工确认后自动转分析中并创建打标子任务（技能抽取/标签映射/岗位分类/AI 协同/企业标记）")
    void confirmedTask_shouldAutoStartAnalysis_andCreateTaggingSubTasks() {
        long taskId = insertTask("PROCESSED");
        insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");

        List<Map<String, Object>> subTasks = orchestration.startAnalysis(taskId);

        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(subTasks).hasSize(4);
        assertThat(subTasks).extracting(row -> row.get("tag_type"))
                .containsExactlyInAnyOrder(TAG_SKILL_EXTRACT_MAP, TAG_AI_COLLABORATIVE,
                        TAG_ENTERPRISE_TRACK, TAG_JOB_FAMILY);
        assertThat(subTasks).extracting(row -> row.get("status"))
                .containsOnly("PENDING");
    }

    @Test
    @DisplayName("[INV-17][AC-45] 唯一幂等键：重复启动分析不重复创建打标子任务")
    void repeatedStartAnalysis_shouldNotDuplicateTaggingSubTasks() {
        long taskId = insertTask("PROCESSED");
        insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");

        orchestration.startAnalysis(taskId);
        List<Map<String, Object>> second = orchestration.startAnalysis(taskId);

        assertThat(second).hasSize(4);
        assertThat(querySubTasks(taskId)).hasSize(4);   // UNIQUE(task_id, tag_type) 幂等
    }

    @Test
    @DisplayName("[REQ-08][Fail-Fast] 非已处理任务启动分析显式冲突，不静默转状态")
    void startAnalysis_shouldFailExplicitly_whenTaskNotProcessed() {
        long taskId = insertTask("PENDING");

        assertThatThrownBy(() -> orchestration.startAnalysis(taskId))
                .isInstanceOf(StateConflictException.class);
        assertThat(queryTaskStatus(taskId)).isEqualTo("PENDING");
        assertThat(querySubTasks(taskId)).isEmpty();
    }

    @Test
    @DisplayName("[REQ-08][AC-10][plan.md#2.7] 已处理任务由系统自动启动分析：startNextAnalysis 领取已处理任务转分析中并创建打标子任务")
    void startNextAnalysis_shouldPickUpProcessedTaskAutomatically() {
        long taskId = insertTask("PROCESSED");
        insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");

        assertThat(orchestration.startNextAnalysis()).isTrue();

        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(querySubTasks(taskId)).hasSize(4);
    }

    @Test
    @DisplayName("[plan.md#2.7] 无已处理任务时 startNextAnalysis 返回 false，不热循环")
    void startNextAnalysis_shouldReturnFalse_whenNoProcessedTask() {
        insertTask("PENDING");

        assertThat(orchestration.startNextAnalysis()).isFalse();
    }

    // ================= AI 批次领取（plan.md#2.7 条件更新领取、唯一幂等键防重复结果、HTTP 在事务外） =================

    @Test
    @DisplayName("[INV-17][AC-10] 批次条件领取：并发执行同一子任务仅一个执行者（防重复结果）")
    void concurrentClaim_shouldExecuteSubTaskOnlyOnce() throws Exception {
        long taskId = insertTask("PROCESSED");
        insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");
        orchestration.startAnalysis(taskId);
        stubExtractionEcho("Java");
        when(aiClient.mapTags(any(TagMappingRequest.class))).thenReturn(Collections.<TagMappingItem>emptyList());

        final CountDownLatch start = new CountDownLatch(1);
        final AtomicInteger executed = new AtomicInteger();
        // 两个执行者各自独立会话（SqlSession 非线程安全，模拟多实例并发领取）
        final SqlSession sessionA = sqlSessionFactory.openSession(true);
        final SqlSession sessionB = sqlSessionFactory.openSession(true);
        AiTaggingOrchestrationService runnerA = newService(sessionA, aiClient, 50);
        AiTaggingOrchestrationService runnerB = newService(sessionB, aiClient, 50);
        Thread a = new Thread(() -> {
            await(start);
            if (runnerA.processNext()) {
                executed.incrementAndGet();
            }
        });
        Thread b = new Thread(() -> {
            await(start);
            if (runnerB.processNext()) {
                executed.incrementAndGet();
            }
        });
        a.start();
        b.start();
        start.countDown();
        a.join();
        b.join();
        sessionA.close();
        sessionB.close();
        session.clearCache();   // 清除主会话查询缓存：runner 会话提交的结果需重新可见

        // 唯一执行者：条件领取（PENDING→RUNNING）另一方 0 行，不得重复执行产生重复结果
        assertThat(executed.get()).isEqualTo(1);
        verify(aiClient, times(1)).extractSkills(any(SkillExtractionRequest.class));
        Map<String, Object> subTask = querySubTask(taskId, TAG_SKILL_EXTRACT_MAP);
        assertThat(subTask.get("status")).isEqualTo("SUCCESS");
        assertThat(((Number) subTask.get("retry_count")).intValue()).isEqualTo(0);
    }

    // ================= 失败显式与成果保留（AC-10、INV-07） =================

    @Test
    @DisplayName("[AC-10][INV-07] AI 调用失败：子任务显式 FAILED 保留诊断（服务/请求ID/超时摘要）与成功成果，主任务转失败")
    void aiFailure_shouldMarkFailedWithDiagnostic_andKeepSucceededResults() {
        long taskId = insertTask("PROCESSED");
        long r1 = insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");
        long r2 = insertRecord(taskId, 2, "示例科技", "前端开发", "负责前端开发");
        insertRecord(taskId, 3, "示例科技", "测试工程师", "负责测试");
        orchestration.startAnalysis(taskId);
        // batchSize=2：批次1 成功落库，批次2 远程失败（HTTP 调用在事务外，批次1 成果保留）
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenReturn(Arrays.asList(item(String.valueOf(r1), "Java 开发", "Java"),
                        item(String.valueOf(r2), "前端开发", "Vue")))
                .thenThrow(new com.jLu.exception.DownstreamServiceException("ai-service",
                        "技能抽取调用失败：service=ai-service，requestId=req-9527，摘要=Read timed out executing POST /internal/ai/skill-extractions"));
        orchestration = newService(aiClient, 2);

        orchestration.processNext();

        Map<String, Object> subTask = querySubTask(taskId, TAG_SKILL_EXTRACT_MAP);
        assertThat(subTask.get("status")).isEqualTo("FAILED");
        String diagnostic = (String) subTask.get("diagnostic");
        assertThat(diagnostic).contains("ai-service").contains("req-9527").contains("Read timed out");
        // 保留成功成果：批次1 两条记录的原始标签仍在（不回滚）
        assertThat(queryRawTagTexts(r1)).containsExactly("Java");
        assertThat(queryRawTagTexts(r2)).containsExactly("Vue");
        // 任一 AI 环节失败 → 主任务转失败（plan.md#2.3），诊断保留
        assertThat(queryTaskStatus(taskId)).isEqualTo("FAILED");
        assertThat((String) queryTaskRow(taskId).get("diagnostic")).contains("req-9527");
        // 未执行环节不得以默认值冒充判定结果（INV-04：未判定保持 NULL）
        Map<String, Object> record = queryRecord(r1);
        assertThat(record.get("is_ai_collaborative")).isNull();
        assertThat(record.get("enterprise_track")).isNull();
        assertThat(record.get("software_category")).isNull();
    }

    @Test
    @DisplayName("[AC-45][INV-17] 幂等重试复用成功结果：已有成果条目不重复请求、不重复创建记录")
    void retry_shouldReuseSucceededResults_andNotDuplicateRecords() {
        long taskId = insertTask("PROCESSED");
        long r1 = insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");
        long r2 = insertRecord(taskId, 2, "示例科技", "前端开发", "负责前端开发");
        long r3 = insertRecord(taskId, 3, "示例科技", "测试工程师", "负责测试");
        orchestration.startAnalysis(taskId);
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenReturn(Arrays.asList(item(String.valueOf(r1), "Java 开发", "Java"),
                        item(String.valueOf(r2), "前端开发", "Vue")))
                .thenThrow(new com.jLu.exception.DownstreamServiceException("ai-service",
                        "技能抽取调用失败：service=ai-service，requestId=req-1，摘要=Read timed out"))
                .thenReturn(Collections.singletonList(item(String.valueOf(r3), "测试工程师", "自动化测试")));
        when(aiClient.mapTags(any(TagMappingRequest.class))).thenReturn(Collections.<TagMappingItem>emptyList());
        orchestration = newService(aiClient, 2);

        orchestration.processNext();                       // 批次1 成功、批次2 失败
        orchestration.retryFailedAnalysis(taskId);         // 仅重置失败/未完成环节
        orchestration.processNext();                       // 重试：仅未完成条目

        // 复用成功结果：记录 1/2 已有原始标签，不再重复请求（重试批次仅请求记录 3）
        org.mockito.ArgumentCaptor<SkillExtractionRequest> captor =
                org.mockito.ArgumentCaptor.forClass(SkillExtractionRequest.class);
        verify(aiClient, times(3)).extractSkills(captor.capture());   // 批次1 成功、批次2 抛错、重试批次
        List<AiJobInput> retriedJobs = captor.getAllValues().get(2).getJobs();
        assertThat(retriedJobs).extracting(AiJobInput::getId).containsExactly(String.valueOf(r3));
        // 不重复创建记录：每条记录原始标签唯一（AC-45）
        assertThat(queryRawTagTexts(r1)).containsExactly("Java");
        assertThat(queryRawTagTexts(r2)).containsExactly("Vue");
        assertThat(queryRawTagTexts(r3)).containsExactly("自动化测试");
        assertThat(querySubTask(taskId, TAG_SKILL_EXTRACT_MAP).get("status")).isEqualTo("SUCCESS");
    }

    // ================= 失败重试仅重置失败/未完成环节（AC-45、INV-17） =================

    @Test
    @DisplayName("[AC-45][INV-17] 重试仅重置失败/未完成环节，成功结果保持不变")
    void retry_shouldResetOnlyFailedOrUnfinishedStages() {
        long taskId = insertTask("FAILED");
        insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");
        long done = insertSubTask(taskId, TAG_SKILL_EXTRACT_MAP, "SUCCESS");
        long failed = insertSubTask(taskId, TAG_AI_COLLABORATIVE, "FAILED");
        long running = insertSubTask(taskId, TAG_ENTERPRISE_TRACK, "RUNNING");
        long pending = insertSubTask(taskId, TAG_JOB_FAMILY, "PENDING");

        List<Map<String, Object>> rows = orchestration.retryFailedAnalysis(taskId);

        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(rows).hasSize(4);
        // 成功环节保持不变（不重置、不重复执行）
        assertThat(querySubTaskById(done).get("status")).isEqualTo("SUCCESS");
        assertThat(((Number) querySubTaskById(done).get("retry_count")).intValue()).isEqualTo(0);
        // 失败/未完成（执行中）环节重置为待执行并累计重试次数
        assertThat(querySubTaskById(failed).get("status")).isEqualTo("PENDING");
        assertThat(((Number) querySubTaskById(failed).get("retry_count")).intValue()).isEqualTo(1);
        assertThat(querySubTaskById(running).get("status")).isEqualTo("PENDING");
        assertThat(querySubTaskById(pending).get("status")).isEqualTo("PENDING");
        assertThat(((Number) querySubTaskById(pending).get("retry_count")).intValue()).isEqualTo(0);
    }

    @Test
    @DisplayName("[AC-36][Fail-Fast] 仅失败任务可重试分析，其余状态显式冲突")
    void retry_shouldFailExplicitly_whenTaskNotFailed() {
        long taskId = insertTask("ANALYZING");
        insertRecord(taskId, 1, "示例科技", "Java 开发", "负责后端开发");

        assertThatThrownBy(() -> orchestration.retryFailedAnalysis(taskId))
                .isInstanceOf(StateConflictException.class);
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
    }

    // ================= 打标结果落库（REQ-18/19/20/10、plan.md#3.4 落库翻译表） =================

    @Test
    @DisplayName("[REQ-18][REQ-19][INV-03] 技能抽取与标签映射落库：原文保留、已映射 mapped_by=AI、待映射不建映射行")
    void skillExtractionAndMapping_shouldPersistRawTextAndAiMappings() {
        long taskId = insertTask("PROCESSED");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java  开发", "负责 ＲＡＧ 工程");
        insertSubTask(taskId, TAG_SKILL_EXTRACT_MAP, "PENDING");
        long standardTagId = insertStandardTag("AI 工程", "RAG 工程");
        orchestration.startAnalysis(taskId);
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenReturn(Collections.singletonList(
                        item(String.valueOf(recordId), "Java  开发", "Java  开发", "ＲＡＧ")));
        // 映射响应 rawTagId 回显请求 id（契约）：首条原始标签→已映射，其余→待映射
        when(aiClient.mapTags(any(TagMappingRequest.class))).thenAnswer(invocation -> {
            TagMappingRequest request = (TagMappingRequest) invocation.getArguments()[0];
            List<TagMappingItem> out = new ArrayList<TagMappingItem>();
            for (int i = 0; i < request.getRawTags().size(); i++) {
                com.jLu.dto.RawTagInput raw = request.getRawTags().get(i);
                out.add(i == 0 ? mappedTag(raw.getId(), raw.getTagText(), standardTagId, "RAG 工程")
                        : unmappedTag(raw.getId(), raw.getTagText()));
            }
            return out;
        });

        orchestration.processNext();

        // 原始标签原文保留（不改写/不翻译/不统一大小写，INV-03），按记录保存
        assertThat(queryRawTagTexts(recordId)).containsExactly("Java  开发", "ＲＡＧ");
        // 已映射自动生效：skill_tag_mapping（mapped_by=AI）；待映射不建映射行（plan.md#3.4 翻译表）
        List<Map<String, Object>> mappings = queryMappings(taskId);
        assertThat(mappings).hasSize(1);
        assertThat(((Number) mappings.get(0).get("standard_tag_id")).longValue()).isEqualTo(standardTagId);
        assertThat(mappings.get(0).get("mapped_by")).isEqualTo("AI");
        assertThat(querySubTask(taskId, TAG_SKILL_EXTRACT_MAP).get("status")).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("[REQ-20] 岗位族归类落库：四类词表翻译为 software_category（plan.md#3.4 翻译表）")
    void jobFamilyClassification_shouldTranslateFourFamiliesToSoftwareCategory() {
        long taskId = insertTask("ANALYZING");
        long r1 = insertRecord(taskId, 1, "示例科技", "后端开发", "jd1");
        long r2 = insertRecord(taskId, 2, "示例科技", "算法工程师", "jd2");
        long r3 = insertRecord(taskId, 3, "示例科技", "测试开发", "jd3");
        long r4 = insertRecord(taskId, 4, "示例科技", "销售经理", "jd4");
        insertSubTask(taskId, TAG_JOB_FAMILY, "PENDING");
        when(aiClient.classifyJobs(any(JobClassificationRequest.class))).thenReturn(
                new JobClassificationResult(Arrays.asList(
                        classifiedJob(String.valueOf(r1), "后端开发", "软件研发", 0),
                        classifiedJob(String.valueOf(r2), "算法工程师", "数据与 AI", 1),
                        classifiedJob(String.valueOf(r3), "测试开发", "测试运维", 0),
                        classifiedJob(String.valueOf(r4), "销售经理", "其他岗位", 0)),
                        Collections.<MarkedCompany>emptyList()));

        orchestration.processNext();

        assertThat(queryRecord(r1).get("software_category")).isEqualTo("SOFTWARE_DEV");
        assertThat(queryRecord(r2).get("software_category")).isEqualTo("DATA_AI");
        assertThat(queryRecord(r3).get("software_category")).isEqualTo("TEST_OPS");
        assertThat(queryRecord(r4).get("software_category")).isEqualTo("OTHER");
    }

    @Test
    @DisplayName("[REQ-20][INV-04] AI 协同标记落库：数字 1/0 生效，不可人工修正入口不存在")
    void aiCollaborativeMarking_shouldPersistNumericFlags() {
        long taskId = insertTask("ANALYZING");
        long r1 = insertRecord(taskId, 1, "示例科技", "Java 开发", "用 AI 编程助手开发");
        long r2 = insertRecord(taskId, 2, "示例科技", "销售经理", "客户拓展");
        insertSubTask(taskId, TAG_AI_COLLABORATIVE, "PENDING");
        when(aiClient.classifyJobs(any(JobClassificationRequest.class))).thenReturn(
                new JobClassificationResult(Arrays.asList(
                        classifiedJob(String.valueOf(r1), "Java 开发", "软件研发", 1),
                        classifiedJob(String.valueOf(r2), "销售经理", "其他岗位", 0)),
                        Collections.<MarkedCompany>emptyList()));

        orchestration.processNext();

        assertThat(queryRecord(r1).get("is_ai_collaborative")).isEqualTo(1);
        assertThat(queryRecord(r2).get("is_ai_collaborative")).isEqualTo(0);
    }

    @Test
    @DisplayName("[REQ-10][INV-04] 企业软数智云标记落库：aiFlag 1/0 按企业回填，未返回企业保持未判定")
    void enterpriseMarking_shouldPersistAiFlagPerCompany() {
        long taskId = insertTask("ANALYZING");
        long r1 = insertRecord(taskId, 1, "示例科技", "Java 开发", "jd");
        long r2 = insertRecord(taskId, 2, "示例科技", "前端开发", "jd");
        long r3 = insertRecord(taskId, 3, "另一家公司", "测试工程师", "jd");
        insertSubTask(taskId, TAG_ENTERPRISE_TRACK, "PENDING");
        when(aiClient.markEnterprises(any(com.jLu.dto.EnterpriseMarkingRequest.class))).thenReturn(
                Collections.singletonList(markedCompany("示例科技", 1)));

        orchestration.processNext();

        assertThat(queryRecord(r1).get("enterprise_track")).isEqualTo(1);
        assertThat(queryRecord(r2).get("enterprise_track")).isEqualTo(1);
        // 未判定保持 NULL，不以 0 冒充（INV-04/plan.md#3.4 落库翻译）
        assertThat(queryRecord(r3).get("enterprise_track")).isNull();
    }

    @Test
    @DisplayName("[REQ-20][plan.md#3.4] 岗位分类/AI 协同输入携带已映射标准技能标签（skills 参考），未映射记录为空数组")
    void classifyJobs_shouldPassMappedStandardSkillsAsReference() {
        long taskId = insertTask("ANALYZING");
        long r1 = insertRecord(taskId, 1, "示例科技", "后端开发", "jd1");
        long r2 = insertRecord(taskId, 2, "示例科技", "销售经理", "jd2");
        long standardTagId = insertStandardTag("AI 工程", "RAG 工程");
        long rawTagId = insertRawSkillTag(r1, "rag");
        insertSkillTagMapping(rawTagId, standardTagId);
        insertSubTask(taskId, TAG_JOB_FAMILY, "PENDING");
        insertSubTask(taskId, TAG_AI_COLLABORATIVE, "PENDING");
        org.mockito.ArgumentCaptor<JobClassificationRequest> captor =
                org.mockito.ArgumentCaptor.forClass(JobClassificationRequest.class);
        when(aiClient.classifyJobs(any(JobClassificationRequest.class))).thenReturn(
                new JobClassificationResult(Arrays.asList(
                        classifiedJob(String.valueOf(r1), "后端开发", "软件研发", 0),
                        classifiedJob(String.valueOf(r2), "销售经理", "其他岗位", 0)),
                        Collections.<MarkedCompany>emptyList()));

        orchestration.processNext();   // JOB_FAMILY（插入序领取）
        orchestration.processNext();   // AI_COLLABORATIVE

        // plan.md#3.4 {dynamicJson} 元素 skills=已映射标准技能标签（参考）：两环节输入一致
        verify(aiClient, times(2)).classifyJobs(captor.capture());
        for (JobClassificationRequest request : captor.getAllValues()) {
            assertThat(request.getJobs().get(0).getSkills()).containsExactly("RAG 工程");
            assertThat(request.getJobs().get(1).getSkills()).isEmpty();
        }
    }

    // ================= 辅助：夹具与查询 =================

    private long insertTask(String status) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, total_chunks, status, created_by) "
                            + "VALUES (?, 'jobs.xlsx', 1, 'COMPLETED', 66)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "S" + System.nanoTime());
                ps.executeUpdate();
                try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    long sessionId = rs.getLong(1);
                    try (PreparedStatement ps2 = c.prepareStatement(
                            "INSERT INTO import_task (task_code, upload_session_id, file_name, status, version) "
                                    + "VALUES (?, ?, 'jobs.xlsx', ?, 1)", Statement.RETURN_GENERATED_KEYS)) {
                        ps2.setString(1, "T" + System.nanoTime() % 10000000000L);
                        ps2.setLong(2, sessionId);
                        ps2.setString(3, status);
                        ps2.executeUpdate();
                        try (java.sql.ResultSet rs2 = ps2.getGeneratedKeys()) {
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

    private long insertRecord(long taskId, int rowNo, String company, String position, String jd) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, company.trim().toLowerCase());
            ps.setString(5, position);
            ps.setString(6, position.trim().toLowerCase());
            ps.setString(7, jd);
            ps.executeUpdate();
            try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始记录夹具失败", e);
        }
    }

    private long insertSubTask(long taskId, String tagType, String status) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO ai_tagging_task (task_id, tag_type, status, retry_count) VALUES (?, ?, ?, 0)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setString(2, tagType);
            ps.setString(3, status);
            ps.executeUpdate();
            try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入打标子任务夹具失败", e);
        }
    }

    private long insertStandardTag(String category, String tagName) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_tag_category (category_name) VALUES (?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, category);
                ps.executeUpdate();
                try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    categoryId = rs.getLong(1);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO standard_skill_tag (tag_name, category_id, status) VALUES (?, ?, 'ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, tagName);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
                try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入标准技能标签夹具失败", e);
        }
    }

    /** 原始技能标签夹具（INV-03 原文保留）。 */
    private long insertRawSkillTag(long recordId, String tagText) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, recordId);
            ps.setString(2, tagText);
            ps.executeUpdate();
            try (java.sql.ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始技能标签夹具失败", e);
        }
    }

    /** 标准映射夹具（mapped_by=AI）。 */
    private void insertSkillTagMapping(long rawTagId, long standardTagId) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO skill_tag_mapping (raw_tag_id, standard_tag_id, mapped_by) VALUES (?, ?, 'AI')")) {
            ps.setLong(1, rawTagId);
            ps.setLong(2, standardTagId);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("插入标签映射夹具失败", e);
        }
    }

    private String queryTaskStatus(long taskId) {
        return (String) queryTaskRow(taskId).get("status");
    }

    private Map<String, Object> queryTaskRow(long taskId) {
        return importTaskMapper.findTaskRowById(taskId);
    }

    private List<Map<String, Object>> querySubTasks(long taskId) {
        return taggingTaskMapper.findByTaskId(taskId);
    }

    private Map<String, Object> querySubTask(long taskId, String tagType) {
        for (Map<String, Object> row : querySubTasks(taskId)) {
            if (tagType.equals(row.get("tag_type"))) {
                return row;
            }
        }
        throw new AssertionError("打标子任务不存在：" + taskId + "/" + tagType);
    }

    private Map<String, Object> querySubTaskById(long subTaskId) {
        return taggingTaskMapper.findById(subTaskId);
    }

    private Map<String, Object> queryRecord(long recordId) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, software_category, is_ai_collaborative, enterprise_track "
                             + "FROM raw_recruitment_record WHERE id = ?")) {
            ps.setLong(1, recordId);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                rs.next();
                Map<String, Object> row = new java.util.HashMap<String, Object>();
                row.put("id", rs.getLong("id"));
                row.put("software_category", rs.getString("software_category"));
                int collab = rs.getInt("is_ai_collaborative");
                row.put("is_ai_collaborative", rs.wasNull() ? null : collab);
                int track = rs.getInt("enterprise_track");
                row.put("enterprise_track", rs.wasNull() ? null : track);
                return row;
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询原始记录失败", e);
        }
    }

    private List<String> queryRawTagTexts(long recordId) {
        List<String> texts = new ArrayList<String>();
        for (Map<String, Object> row : rawSkillTagMapper.findByRecordId(recordId)) {
            texts.add((String) row.get("tag_text"));
        }
        return texts;
    }

    private List<Map<String, Object>> queryMappings(long taskId) {
        return skillTagMappingMapper.findByTaskId(taskId);
    }

    // ================= 辅助：Mock 响应构造 =================

    /** 技能抽取替身：回显请求 id（契约 id 保序），每个岗位返回同名标签。 */
    private void stubExtractionEcho(final String tag) {
        when(aiClient.extractSkills(any(SkillExtractionRequest.class))).thenAnswer(invocation -> {
            SkillExtractionRequest request = (SkillExtractionRequest) invocation.getArguments()[0];
            List<SkillExtractionItem> out = new ArrayList<SkillExtractionItem>();
            for (AiJobInput job : request.getJobs()) {
                out.add(item(job.getId(), job.getJobName(), tag));
            }
            return out;
        });
    }

    private SkillExtractionItem item(String id, String jobName, String... tags) {
        SkillExtractionItem item = new SkillExtractionItem();
        item.setId(id);
        item.setJobName(jobName);
        item.setTags(new ArrayList<String>(Arrays.asList(tags)));
        return item;
    }

    private TagMappingItem mappedTag(String rawTagId, String rawTagText, long standardTagId, String standardTagValue) {
        TagMappingItem item = new TagMappingItem();
        item.setRawTagId(rawTagId);
        item.setRawTagText(rawTagText);
        item.setStandardTagKey(String.valueOf(standardTagId));
        item.setStandardTagValue(standardTagValue);
        item.setMatchType("AI 语义匹配");
        item.setLevel("90%");
        item.setStatus("已映射");
        return item;
    }

    private TagMappingItem unmappedTag(String rawTagId, String rawTagText) {
        TagMappingItem item = new TagMappingItem();
        item.setRawTagId(rawTagId);
        item.setRawTagText(rawTagText);
        item.setMatchType("待确认");
        item.setLevel("-");
        item.setStatus("待映射");
        return item;
    }

    private ClassifiedJob classifiedJob(String id, String jobName, String jobFamily, int aiCollaborativeFlag) {
        ClassifiedJob job = new ClassifiedJob();
        job.setId(id);
        job.setJobName(jobName);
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

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发夹具等待被中断", e);
        }
    }
}
