package com.jLu.service;

// Implements: [REQ-08][AC-10][INV-07] tasks.md T403 — AI 失败诊断链路集成测试
// spec.md#AC-10（Given 原始记录和部分人工映射已保存 / When AI 预映射、抽取或分析失败 /
//   Then 系统显式标记失败并保留诊断信息和已有成果，导入与打标状态可独立追踪，且允许重试失败环节）；
// spec.md#INV-07（AI 执行失败必须显式提示并保留诊断信息；已保存的原始数据、人工操作成果和已入库数据
//   必须保留，并允许重试）；
// spec.md#AC-44（无可用映射缓存且 AI 预映射失败 → 显式暴露失败和诊断信息，允许转人工全量映射）；
// spec.md#AC-45/INV-17（仅重试失败或未完成环节并复用成功结果，不重复创建记录、不重复正式导入）。
// plan.md#1.5"AI 服务超时、非法响应或部分失败"行：对应打标子任务 FAILED，导入主任务转为失败；
//   保留诊断与成功成果，仅重试失败/未完成项（主任务状态联动语义逐项断言）。
// 全链路集成：预映射 → 人工确认（映射确认）→ 自动启动分析 → 打标失败 → 独立重试；
// 真实 MySQL（SQL 与库结构一致）+ 真实 Mapper/Service，AI 能力以 Mockito 替身（超时/非法响应/部分失败，
// 确定性注入，plan.md#6.2 禁 sleep 碰运气）。
import com.github.fppt.jedismock.RedisServer;
import com.jLu.client.AiCapabilityClient;
import com.jLu.client.AiFieldMappingClient;
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.FieldMappingRequest;
import com.jLu.dto.ImportMappingItem;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.support.MappingCacheStore;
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
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.unit.DataSize;
import redis.clients.jedis.Jedis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiFailureDiagnosticIntegrationTest extends MySqlIntegrationTestBase {

    /** 打标子任务四类（db-design.md#ENTITY-12 tag_type 词表，统一语言） */
    private static final String TAG_SKILL_EXTRACT_MAP = "SKILL_EXTRACT_MAP";
    private static final String TAG_AI_COLLABORATIVE = "AI_COLLABORATIVE";
    private static final String TAG_ENTERPRISE_TRACK = "ENTERPRISE_TRACK";
    private static final String TAG_JOB_FAMILY = "JOB_FAMILY";

    private static final Clock CLOCK = FixedClock.at(Instant.parse("2026-12-03T10:00:00Z"));

    /** 标准 CSV 表头（与人工映射规范系统字段对应，REQ-07 公司、岗位必填） */
    private static final List<String> CSV_HEADERS =
            Arrays.asList("公司名称", "岗位名称", "待遇", "发布时间");

    private static final String CSV = "公司名称,岗位名称,待遇,发布时间\n"
            + "甲公司,Java开发,10K,2026-01-01\n"
            + "甲公司,前端开发,8000,2026-01-02\n"
            + "乙公司,测试工程师,20K,2026-01-03\n";

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportTaskMapper importTaskMapper;
    private AiTaggingTaskMapper taggingTaskMapper;
    private RawRecruitmentRecordMapper recordMapper;
    private RawSkillTagMapper rawSkillTagMapper;
    private SkillTagMappingMapper skillTagMappingMapper;
    private StandardSkillTagMapper standardSkillTagMapper;
    private ImportFieldMappingMapper mappingMapper;
    private AiCapabilityClient aiClient;
    private AiFieldMappingClient fieldMappingClient;
    private FieldMappingService fieldMappingService;
    private AiTaggingOrchestrationService orchestration;

    private RedisServer redisServer;
    private JedisConnectionFactory redisConnectionFactory;
    private MappingCacheStore cacheStore;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "ai-failure-diagnostic-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "ai-failure-diagnostic-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(AiTaggingTaskMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(RawSkillTagMapper.class);
        configuration.addMapper(SkillTagMappingMapper.class);
        configuration.addMapper(StandardSkillTagMapper.class);
        configuration.addMapper(ImportFieldMappingMapper.class);
        configuration.addMapper(UploadMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM skill_tag_mapping");
            s.execute("DELETE FROM raw_skill_tag");
            s.execute("DELETE FROM ai_tagging_task");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_field_mapping");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        cacheStore = startMappingCacheStore();
        session = sqlSessionFactory.openSession(true);   // 自动提交：逐批落库语义（HTTP 调用在事务外）
        importTaskMapper = session.getMapper(ImportTaskMapper.class);
        taggingTaskMapper = session.getMapper(AiTaggingTaskMapper.class);
        recordMapper = session.getMapper(RawRecruitmentRecordMapper.class);
        rawSkillTagMapper = session.getMapper(RawSkillTagMapper.class);
        skillTagMappingMapper = session.getMapper(SkillTagMappingMapper.class);
        standardSkillTagMapper = session.getMapper(StandardSkillTagMapper.class);
        mappingMapper = session.getMapper(ImportFieldMappingMapper.class);
        aiClient = mock(AiCapabilityClient.class);
        fieldMappingClient = mock(AiFieldMappingClient.class);
        fieldMappingService = new FieldMappingService(mappingMapper, fieldMappingClient,
                cacheStore, importTaskMapper);
        orchestration = new AiTaggingOrchestrationService(importTaskMapper, taggingTaskMapper, recordMapper,
                standardSkillTagMapper,
                new SkillTagResultService(rawSkillTagMapper, skillTagMappingMapper),
                new AutoPublishService(importTaskMapper, taggingTaskMapper, recordMapper, CLOCK,
                        QueryResultCacheStub.empty()),
                aiClient, CLOCK, 2);
    }

    @AfterEach
    void teardown() throws IOException {
        if (session != null) {
            session.close();
        }
        if (redisConnectionFactory != null) {
            redisConnectionFactory.destroy();
        }
        if (redisServer != null) {
            try {
                redisServer.stop();
            } catch (NullPointerException ignored) {
                // jedismock 停止时的已知无害路径（同 MappingCacheStoreTest 先例）
            }
        }
    }

    // ================= 预映射失败（AC-10/AC-44/INV-07） =================

    @Test
    @DisplayName("[AC-10][AC-44][INV-07] 预映射失败：显式诊断+全量未映射，任务保持待处理，原始记录保留且允许人工全量映射")
    void preMapFailure_shouldExposeDiagnostic_andAllowFullManualMapping() throws Exception {
        long taskId = seedTask("PENDING");
        long stagedId = insertRecord(taskId, 1, "甲公司", "Java开发", "负责后端开发");   // 原始记录已保存（AC-10 Given）
        when(fieldMappingClient.preMapFieldMappings(any(FieldMappingRequest.class)))
                .thenThrow(new DownstreamServiceException("ai-service",
                        "字段预映射调用失败：service=ai-service，requestId=req-77，摘要=Read timed out"));

        FieldMappingService.PreMapResult result = fieldMappingService.preMap(taskId, CSV_HEADERS);

        // 显式失败+诊断信息（AC-44），不以默认映射掩盖失败
        assertThat(result.getDiagnostic()).contains("AI 预映射失败").contains("req-77").contains("Read timed out");
        assertThat(result.getItems()).hasSize(4);
        assertThat(result.getItems()).extracting(ImportMappingItem::getStatus)
                .containsOnly(ImportMappingItem.Status.UNMAPPED);
        // 任务保持待处理（plan.md#1.5"映射缓存缺失且 AI 失败"行），诊断随任务保留
        Map<String, Object> task = queryTask(taskId);
        assertThat(task.get("status")).isEqualTo("PENDING");
        assertThat(String.valueOf(task.get("diagnostic"))).contains("AI 预映射失败").contains("req-77");
        // 已保存原始记录保留（INV-07：AI 故障不回滚原始成果）
        assertThat(queryRecordIds(taskId)).containsExactly(stagedId);
        // 未映射表头不静默丢失（AC-07）：全部落 UNMAPPED 映射行
        List<Map<String, Object>> rows = queryMappingRows(taskId);
        assertThat(rows).hasSize(4);
        assertThat(rows).allMatch(row -> "UNMAPPED".equals(row.get("status")) && row.get("target_field") == null);

        // 允许人工全量映射（AC-44）：数据分析员提交全量人工映射确认成功，人工成果落库
        ImportConfirmationService.ConfirmationOutcome outcome = runConfirm(taskId, manualItems());
        assertThat(outcome).isEqualTo(ImportConfirmationService.ConfirmationOutcome.PROCESSED);
        assertThat(queryTask(taskId).get("status")).isEqualTo("PROCESSED");
        List<Map<String, Object>> confirmed = queryMappingRows(taskId);
        assertThat(confirmed).hasSize(4);
        assertThat(confirmed).allMatch(row -> "CONFIRMED".equals(row.get("status")));
    }

    // ================= 技能抽取失败（AI 超时+部分失败，AC-10/INV-07/plan.md#1.5） =================

    @Test
    @DisplayName("[AC-10][INV-07][plan.md#1.5] 技能抽取超时部分失败：子任务 FAILED 保留诊断与已落库成果，人工映射/原始记录不回滚，主任务转失败")
    void skillExtractionTimeout_shouldKeepDiagnosisAndResults_andFailMainTask() throws Exception {
        long taskId = seedConfirmedTask();
        List<Long> recordIds = queryRecordIds(taskId);
        long r1 = recordIds.get(0);
        long r2 = recordIds.get(1);
        orchestration.startAnalysis(taskId);
        // 批次1 成功落库、批次2 超时（部分失败）：HTTP 在事务外，批次1 成果保留（INV-07）
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenReturn(Arrays.asList(item(String.valueOf(r1), "Java开发", "Java"),
                        item(String.valueOf(r2), "前端开发", "Vue")))
                .thenThrow(new DownstreamServiceException("ai-service",
                        "技能抽取调用失败：service=ai-service，requestId=req-9527，摘要=Read timed out executing POST /internal/ai/skill-extractions"));

        orchestration.processNext();

        // 子任务 FAILED + 显式诊断（AC-10）：服务/请求 ID/超时摘要保留（plan.md#1.6）
        Map<String, Object> subTask = querySubTask(taskId, TAG_SKILL_EXTRACT_MAP);
        assertThat(subTask.get("status")).isEqualTo("FAILED");
        assertThat(String.valueOf(subTask.get("diagnostic")))
                .contains("ai-service").contains("req-9527").contains("Read timed out");
        // 已有成果保留：批次1 抽取结果不回滚（INV-07 已入库数据保留）
        assertThat(queryRawTagTexts(r1)).containsExactly("Java");
        assertThat(queryRawTagTexts(r2)).containsExactly("Vue");
        // 人工操作成果与原始数据不回滚（INV-07）
        assertThat(queryMappingRows(taskId)).hasSize(4)
                .allMatch(row -> "CONFIRMED".equals(row.get("status")));
        assertThat(queryRecordIds(taskId)).hasSize(3);
        // 主任务状态联动（plan.md#1.5：任一环节失败→导入主任务转为失败，诊断保留）
        Map<String, Object> task = queryTask(taskId);
        assertThat(task.get("status")).isEqualTo("FAILED");
        assertThat(String.valueOf(task.get("diagnostic"))).contains("req-9527");
        // 导入与打标状态独立追踪（AC-10）：未执行环节保持待执行，不被失败波及
        assertThat(querySubTask(taskId, TAG_AI_COLLABORATIVE).get("status")).isEqualTo("PENDING");
        assertThat(querySubTask(taskId, TAG_ENTERPRISE_TRACK).get("status")).isEqualTo("PENDING");
        assertThat(querySubTask(taskId, TAG_JOB_FAMILY).get("status")).isEqualTo("PENDING");
        // 未判定保持 NULL，不以默认值冒充成功（INV-04/INV-07）
        Map<String, Object> record = queryRecordFields(r1);
        assertThat(record.get("software_category")).isNull();
        assertThat(record.get("enterprise_track")).isNull();
        assertThat(record.get("is_ai_collaborative")).isNull();
        assertThat(queryFormalFlag(r1)).isZero();   // 不得正式导入（AC-36）
    }

    // ================= 岗位分类非法响应（AC-10/INV-07） =================

    @Test
    @DisplayName("[AC-10][INV-07] 岗位分类非法响应（词表越界）：JOB_FAMILY 子任务 FAILED 保留诊断，未判定保持 NULL 不伪装成功")
    void jobFamilyIllegalResponse_shouldFailWithDiagnostic_withoutFakingSuccess() throws Exception {
        long taskId = seedTask("PROCESSED");
        long r1 = insertRecord(taskId, 1, "甲公司", "Java开发", "负责后端开发");
        long r2 = insertRecord(taskId, 2, "甲公司", "销售经理", "客户拓展");
        orchestration.startAnalysis(taskId);
        stubExtractionEcho("Java");
        when(aiClient.mapTags(any(TagMappingRequest.class))).thenReturn(Collections.<TagMappingItem>emptyList());
        // classifyJobs 连续调用：AI 协同阶段合法、岗位分类阶段 jobFamily 越界词表（非法响应）
        when(aiClient.classifyJobs(any(JobClassificationRequest.class)))
                .thenReturn(new JobClassificationResult(Arrays.asList(
                        classifiedJob(String.valueOf(r1), "Java开发", "软件研发", 1),
                        classifiedJob(String.valueOf(r2), "销售经理", "其他岗位", 0)),
                        Collections.<MarkedCompany>emptyList()))
                .thenReturn(new JobClassificationResult(Arrays.asList(
                        classifiedJob(String.valueOf(r1), "Java开发", "产品运营", 0)),
                        Collections.<MarkedCompany>emptyList()));
        when(aiClient.markEnterprises(any(com.jLu.dto.EnterpriseMarkingRequest.class)))
                .thenReturn(Collections.singletonList(markedCompany("甲公司", 1)));

        orchestration.processNext();   // SKILL_EXTRACT_MAP
        orchestration.processNext();   // AI_COLLABORATIVE
        orchestration.processNext();   // ENTERPRISE_TRACK
        orchestration.processNext();   // JOB_FAMILY（非法响应）

        Map<String, Object> subTask = querySubTask(taskId, TAG_JOB_FAMILY);
        assertThat(subTask.get("status")).isEqualTo("FAILED");
        assertThat(String.valueOf(subTask.get("diagnostic"))).contains("JOB_FAMILY").contains("越界");
        // 未判定保持 NULL，不以默认值/词表外取值冒充成功
        assertThat(queryRecordFields(r1).get("software_category")).isNull();
        assertThat(queryRecordFields(r2).get("software_category")).isNull();
        // 成功环节成果保留（INV-07）
        assertThat(querySubTask(taskId, TAG_SKILL_EXTRACT_MAP).get("status")).isEqualTo("SUCCESS");
        assertThat(querySubTask(taskId, TAG_AI_COLLABORATIVE).get("status")).isEqualTo("SUCCESS");
        assertThat(querySubTask(taskId, TAG_ENTERPRISE_TRACK).get("status")).isEqualTo("SUCCESS");
        assertThat(queryRecordFields(r1).get("is_ai_collaborative")).isEqualTo(1);
        assertThat(queryRecordFields(r1).get("enterprise_track")).isEqualTo(1);
        // 主任务转失败，不发布（plan.md#1.5、AC-36）
        assertThat(queryTask(taskId).get("status")).isEqualTo("FAILED");
        assertThat(queryFormalFlag(r1)).isZero();
    }

    // ================= 独立重试仅失败项（AC-45/INV-17） =================

    @Test
    @DisplayName("[AC-45][INV-17] 独立重试仅失败项：成功成果复用不重复请求/不重复创建，全部成功后仅一次自动发布")
    void retry_shouldOnlyRerunFailedStage_andNotDuplicateResults() throws Exception {
        long taskId = seedConfirmedTask();
        List<Long> recordIds = queryRecordIds(taskId);
        long r1 = recordIds.get(0);
        long r2 = recordIds.get(1);
        long r3 = recordIds.get(2);
        orchestration.startAnalysis(taskId);
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenReturn(Arrays.asList(item(String.valueOf(r1), "Java开发", "Java"),
                        item(String.valueOf(r2), "前端开发", "Vue")))
                .thenThrow(new DownstreamServiceException("ai-service",
                        "技能抽取调用失败：service=ai-service，requestId=req-1，摘要=Read timed out"));
        orchestration.processNext();                       // 批次1 成功、批次2 失败
        assertThat(queryTask(taskId).get("status")).isEqualTo("FAILED");

        // 失败重试：仅重置失败/未完成环节，成功结果保持不变（AC-45）
        orchestration.retryFailedAnalysis(taskId);
        assertThat(queryTask(taskId).get("status")).isEqualTo("ANALYZING");
        Map<String, Object> skillSubTask = querySubTask(taskId, TAG_SKILL_EXTRACT_MAP);
        assertThat(skillSubTask.get("status")).isEqualTo("PENDING");

        // 重试仅请求未完成条目（复用成功成果，INV-17）
        when(aiClient.extractSkills(any(SkillExtractionRequest.class))).thenAnswer(invocation -> {
            SkillExtractionRequest request = (SkillExtractionRequest) invocation.getArguments()[0];
            List<SkillExtractionItem> out = new ArrayList<SkillExtractionItem>();
            for (AiJobInput job : request.getJobs()) {
                out.add(item(job.getId(), job.getJobName(), "自动化测试"));
            }
            return out;
        });
        when(aiClient.mapTags(any(TagMappingRequest.class))).thenReturn(Collections.<TagMappingItem>emptyList());
        when(aiClient.classifyJobs(any(JobClassificationRequest.class))).thenAnswer(invocation ->
                new JobClassificationResult(Arrays.asList(
                        classifiedJob(String.valueOf(r1), "Java开发", "软件研发", 1),
                        classifiedJob(String.valueOf(r2), "前端开发", "软件研发", 0),
                        classifiedJob(String.valueOf(r3), "测试工程师", "测试运维", 0)),
                        Collections.<MarkedCompany>emptyList()));
        when(aiClient.markEnterprises(any(com.jLu.dto.EnterpriseMarkingRequest.class)))
                .thenReturn(Collections.singletonList(markedCompany("甲公司", 1)));

        while (orchestration.processNext()) {
            // 领取并执行直至无待执行子任务（确定性排空，无 sleep）
        }

        // 仅失败项重试：重试批次只请求记录3（不重复成功项）
        ArgumentCaptor<SkillExtractionRequest> captor = ArgumentCaptor.forClass(SkillExtractionRequest.class);
        verify(aiClient, times(3)).extractSkills(captor.capture());   // 批次1 成功、批次2 抛错、重试批次
        assertThat(captor.getAllValues().get(2).getJobs())
                .extracting(AiJobInput::getId).containsExactly(String.valueOf(r3));
        // 成果复用不重复创建（AC-45）：每条记录原始标签唯一、记录数不变
        assertThat(queryRawTagTexts(r1)).containsExactly("Java");
        assertThat(queryRawTagTexts(r2)).containsExactly("Vue");
        assertThat(queryRawTagTexts(r3)).containsExactly("自动化测试");
        assertThat(queryRecordIds(taskId)).hasSize(3);
        // 人工成果保留（INV-07）
        assertThat(queryMappingRows(taskId)).hasSize(4)
                .allMatch(row -> "CONFIRMED".equals(row.get("status")));
        // 全部成功后自动发布仅一次（INV-17 不重复正式导入）
        assertThat(querySubTasks(taskId)).extracting(row -> row.get("status")).containsOnly("SUCCESS");
        assertThat(queryTask(taskId).get("status")).isEqualTo("COMPLETED");
        for (long recordId : recordIds) {
            assertThat(queryFormalFlag(recordId)).isEqualTo(1);
        }
    }

    // ================= 重试仍失败继续显式暴露（AC-10/INV-07 不伪装成功、不吞错） =================

    @Test
    @DisplayName("[AC-10][INV-07] 重试仍失败继续显式暴露：新诊断保留、不伪装成功、不吞错、不发布")
    void retryStillFailing_shouldStayExplicitlyFailed_withoutFakingSuccess() throws Exception {
        long taskId = seedConfirmedTask();
        long r1 = queryRecordIds(taskId).get(0);
        orchestration.startAnalysis(taskId);
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenThrow(new DownstreamServiceException("ai-service",
                        "技能抽取调用失败：service=ai-service，requestId=req-1，摘要=Read timed out"));
        orchestration.processNext();
        orchestration.retryFailedAnalysis(taskId);

        // 重试再次失败（非法响应，不同故障源）：继续显式暴露，不吞错
        when(aiClient.extractSkills(any(SkillExtractionRequest.class)))
                .thenThrow(new DownstreamServiceException("ai-service",
                        "技能抽取调用失败：service=ai-service，requestId=req-2，摘要=非法响应缺 id/tags"));
        orchestration.processNext();

        Map<String, Object> subTask = querySubTask(taskId, TAG_SKILL_EXTRACT_MAP);
        assertThat(subTask.get("status")).as("不伪装成功").isEqualTo("FAILED");
        assertThat(String.valueOf(subTask.get("diagnostic")))
                .as("新失败诊断显式保留，不吞错")
                .contains("req-2").contains("非法响应");
        assertThat(((Number) subTask.get("retry_count")).intValue()).isGreaterThanOrEqualTo(2);
        // 主任务显式转失败并保留诊断（plan.md#1.5）
        Map<String, Object> task = queryTask(taskId);
        assertThat(task.get("status")).isEqualTo("FAILED");
        assertThat(String.valueOf(task.get("diagnostic"))).contains("req-2");
        // 不发布（AC-36/INV-10）：正式数据与完成时刻均不产生
        assertThat(queryFormalFlag(r1)).isZero();
        assertThat(task.get("completed_at")).isNull();
        // 已有成果保留（INV-07）
        assertThat(queryRecordIds(taskId)).hasSize(3);
        assertThat(queryMappingRows(taskId)).hasSize(4)
                .allMatch(row -> "CONFIRMED".equals(row.get("status")));
    }

    // ================= 夹具：任务/记录/确认链 =================

    /** 建任务（upload_session + import_task，file_name=.csv 走 CSV 解析） */
    private static long seedTask(String status) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) "
                            + "VALUES (?, 'jobs.csv', 'COMPLETED')", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "S" + System.nanoTime() % 10000000000L);
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    long sessionId = rs.getLong(1);
                    try (PreparedStatement ps2 = c.prepareStatement(
                            "INSERT INTO import_task (task_code, upload_session_id, file_name, status) "
                                    + "VALUES (?, ?, 'jobs.csv', ?)", Statement.RETURN_GENERATED_KEYS)) {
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
        }
    }

    /** 直插原始记录（AC-10 Given 原始记录已保存） */
    private static long insertRecord(long taskId, int rowNo, String company, String position, String jd)
            throws Exception {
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
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** 全链路 Given：预映射 → 人工确认（映射确认）→ 原始记录与人工映射成果已保存，返回任务 ID */
    private long seedConfirmedTask() throws Exception {
        long taskId = seedTask("PENDING");
        ImportConfirmationService.ConfirmationOutcome outcome = runConfirm(taskId, manualItems());
        assertThat(outcome).isEqualTo(ImportConfirmationService.ConfirmationOutcome.PROCESSED);
        assertThat(queryTask(taskId).get("status")).isEqualTo("PROCESSED");
        return taskId;
    }

    /** 人工全量映射（确认映射项：人工匹配/已确认） */
    private static List<ImportMappingItem> manualItems() {
        return Arrays.asList(mapped("公司名称", "company_name"),
                mapped("岗位名称", "position_name"),
                mapped("待遇", "salary_text"),
                mapped("发布时间", "publish_time"));
    }

    private static ImportMappingItem mapped(String sourceHeader, String systemField) {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader(sourceHeader);
        item.setSystemField(systemField);
        item.setMatchMethod(ImportMappingItem.MatchMethod.MANUAL);
        item.setStatus(ImportMappingItem.Status.CONFIRMED);
        return item;
    }

    /** 执行人工确认单事务（成功提交、异常回滚——模拟 @Transactional(rollbackFor = Exception.class)；
     *  真实 Mapper/FieldMappingService，合并文件=内存 CSV） */
    private ImportConfirmationService.ConfirmationOutcome runConfirm(long taskId, List<ImportMappingItem> items) {
        ImportProperties props = new ImportProperties();
        props.setLargeFileThreshold(DataSize.ofMegabytes(1));
        FileStorage storage = mock(FileStorage.class);
        when(storage.openMerged(anyString())).thenAnswer(
                inv -> new ByteArrayInputStream(CSV.getBytes(StandardCharsets.UTF_8)));
        try (SqlSession tx = sqlSessionFactory.openSession()) {
            ImportConfirmationService service = new ImportConfirmationService(
                    tx.getMapper(ImportTaskMapper.class), tx.getMapper(RawRecruitmentRecordMapper.class),
                    tx.getMapper(UploadMapper.class), storage, props,
                    new FieldMappingService(tx.getMapper(ImportFieldMappingMapper.class),
                            mock(AiFieldMappingClient.class), cacheStore, tx.getMapper(ImportTaskMapper.class)),
                    CLOCK);
            try {
                ImportConfirmationService.ConfirmationOutcome outcome =
                        service.confirmImport(taskId, CSV_HEADERS, items, null, 777L, "DATA_ANALYST");
                tx.commit();
                return outcome;
            } catch (RuntimeException e) {
                tx.rollback();
                throw e;
            }
        }
    }

    // ================= 夹具：Mock 响应构造 =================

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

    // ================= 断言查询（直连 JDBC，避开 MyBatis 会话缓存） =================

    private static Map<String, Object> queryTask(long taskId) {
        return queryRow("SELECT status, diagnostic, completed_at FROM import_task WHERE id = " + taskId);
    }

    private static List<Long> queryRecordIds(long taskId) {
        List<Long> ids = new ArrayList<Long>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id FROM raw_recruitment_record WHERE task_id = ? ORDER BY row_no")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        } catch (Exception e) {
            throw new IllegalStateException("查询原始记录失败", e);
        }
    }

    private static Map<String, Object> queryRecordFields(long recordId) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT software_category, is_ai_collaborative, enterprise_track "
                             + "FROM raw_recruitment_record WHERE id = ?")) {
            ps.setLong(1, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                Map<String, Object> row = new java.util.LinkedHashMap<String, Object>();
                row.put("software_category", rs.getString("software_category"));
                int collab = rs.getInt("is_ai_collaborative");
                row.put("is_ai_collaborative", rs.wasNull() ? null : collab);
                int track = rs.getInt("enterprise_track");
                row.put("enterprise_track", rs.wasNull() ? null : track);
                return row;
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询原始记录字段失败", e);
        }
    }

    private static int queryFormalFlag(long recordId) {
        Object value = queryOne("SELECT is_formal FROM raw_recruitment_record WHERE id = " + recordId);
        if (Boolean.TRUE.equals(value)) {
            return 1;
        }
        return value instanceof Number && ((Number) value).intValue() == 1 ? 1 : 0;
    }

    private static List<String> queryRawTagTexts(long recordId) {
        List<String> texts = new ArrayList<String>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT tag_text FROM raw_skill_tag WHERE record_id = ? ORDER BY id")) {
            ps.setLong(1, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    texts.add(rs.getString(1));
                }
            }
            return texts;
        } catch (Exception e) {
            throw new IllegalStateException("查询原始技能标签失败", e);
        }
    }

    private static List<Map<String, Object>> queryMappingRows(long taskId) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT source_field, target_field, status FROM import_field_mapping "
                             + "WHERE task_id = ? ORDER BY id")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new java.util.LinkedHashMap<String, Object>();
                    row.put("source_field", rs.getString("source_field"));
                    row.put("target_field", rs.getString("target_field"));
                    row.put("status", rs.getString("status"));
                    rows.add(row);
                }
            }
            return rows;
        } catch (Exception e) {
            throw new IllegalStateException("查询导入字段映射失败", e);
        }
    }

    private List<Map<String, Object>> querySubTasks(long taskId) {
        session.clearCache();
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

    private static Map<String, Object> queryRow(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            Map<String, Object> row = new java.util.LinkedHashMap<String, Object>();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
            }
            return row;
        } catch (Exception e) {
            throw new IllegalStateException("查询失败：" + sql, e);
        }
    }

    private static Object queryOne(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getObject(1);
        } catch (Exception e) {
            throw new IllegalStateException("查询失败：" + sql, e);
        }
    }

    // ================= 映射缓存（jedismock，同 MappingCacheStoreTest 先例） =================

    private MappingCacheStore startMappingCacheStore() throws Exception {
        int port = freePort();
        redisServer = RedisServer.newRedisServer(port);
        redisServer.start();
        boolean ready = false;
        for (int i = 0; i < 40; i++) {
            try (Jedis jedis = new Jedis("127.0.0.1", port)) {
                if ("PONG".equals(jedis.ping())) {
                    ready = true;
                    break;
                }
            } catch (Exception ignored) {
                // 未就绪，继续轮询（就绪探测，非碰运气等待）
            }
            Thread.sleep(50);
        }
        if (!ready) {
            throw new AssertionError("redis not ready");
        }
        redisConnectionFactory = new JedisConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", port));
        redisConnectionFactory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(redisConnectionFactory);
        template.afterPropertiesSet();
        return new MappingCacheStore(template);
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static String dataDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "data_db" + suffix;
    }
}
