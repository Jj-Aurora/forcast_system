package com.jLu.service;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T137 — 建议生成编排服务测试（红→绿 TDD）
// spec.md#REQ-24（建议生成参数=目标课程体系（学年+版本号）+分析依据周期（可多个季度合并分析）
//                +建议范围（专业方向/课程内容/知识技能点，可多选）+补充说明；建议及其依据只使用
//                AI 判定为软数智云企业的岗位数据分析）、
// spec.md#AC-30（每次生成 10~14 条，每条标注所属范围三类之一与高/中/低优先级，
//                条数不足或超范围显式暴露）、spec.md#INV-11（建议可追溯产生依据）。
// plan.md#2.6 专业调整建议：课程服务 → 数据服务获取分析快照 → AI 服务 → 课程服务保存建议；
//   快照、模型诊断与建议在课程服务本地保存；远程失败不生成完整建议（plan.md#1.5）。
// db-design.md#ENTITY-29/24：批次（major_suggestion_batch）与建议（major_adjustment_suggestion）
//   一对多落库；状态取值 ENTITY-24：PENDING_UPDATE（待更新）——项目裁决：AI 生成后直接进入待更新，
//   专业负责人采纳即生效（采纳逻辑属 T139/T140）。
// 落库翻译（plan.md#3.4 建议生成提示词契约-落库衔接）：recommendedType→recommended_type 三类组码、
//   level→priority HIGH/MEDIUM/LOW、accordingTo→basis_source、快照→snapshot_json。
// Mock 两个远程客户端（数据快照/AI 建议），覆盖失败路径；验证含真实 MySQL（SQL 与库结构一致）。
import com.jLu.client.AdjustmentSnapshotClient;
import com.jLu.client.AdjustmentSuggestionAiClient;
import com.jLu.dto.AdjustmentSnapshot;
import com.jLu.dto.AdjustmentSnapshotRequest;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
import com.jLu.dto.AnalysisPeriod;
import com.jLu.dto.SuggestionGenerationRequest;
import com.jLu.dto.SuggestionGenerationView;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.mapper.CourseAuditRecordMapper;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import com.jLu.mapper.MajorAdjustmentSuggestionMapper;
import com.jLu.mapper.MajorSuggestionBatchMapper;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SuggestionGenerationServiceTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private AdjustmentSnapshotClient snapshotClient;
    private AdjustmentSuggestionAiClient aiClient;
    private SuggestionGenerationService service;
    private long curriculumId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "suggestion-generation-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "suggestion-generation-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CourseAuditRecordMapper.class);
        configuration.addMapper(MajorSuggestionBatchMapper.class);
        configuration.addMapper(MajorAdjustmentSuggestionMapper.class);
        configuration.addMapper(CurriculumMapper.class);
        configuration.addMapper(KnowledgePointMapper.class);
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
        curriculumId = insertCourseStructure();

        session = sqlSessionFactory.openSession(true);
        snapshotClient = mock(AdjustmentSnapshotClient.class);
        aiClient = mock(AdjustmentSuggestionAiClient.class);
        when(snapshotClient.fetchSnapshot(any(AdjustmentSnapshotRequest.class))).thenReturn(snapshot(true));
        when(aiClient.generate(any(AdjustmentSuggestionRequest.class))).thenReturn(items(10));

        AuditRecorder auditRecorder = new AuditRecorder(session.getMapper(CourseAuditRecordMapper.class));
        MajorSuggestionSaveService saveService = new MajorSuggestionSaveService(
                session.getMapper(MajorSuggestionBatchMapper.class),
                session.getMapper(MajorAdjustmentSuggestionMapper.class),
                auditRecorder,
                FixedClock.at(Instant.parse("2026-12-04T02:00:00Z")));
        service = new SuggestionGenerationService(snapshotClient, aiClient,
                session.getMapper(CurriculumMapper.class),
                session.getMapper(KnowledgePointMapper.class),
                saveService);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= AC-30 正常链路：批次与建议一对多落库、待更新、审计留痕 =================

    @Test
    @DisplayName("[REQ-24][AC-30][INV-11] 生成链路：快照→AI→批次与建议一对多落库，初始状态=待更新，依据快照可追溯")
    void generate_shouldSaveBatchAndSuggestions_asPendingUpdate_withTraceableBasis() throws Exception {
        SuggestionGenerationView view = service.generate(request(), 66L);

        assertThat(view.getTaskStatus()).isEqualTo("SUCCEEDED");
        assertThat(view.getSuggestionCount()).isEqualTo(10);
        assertThat(view.getBatchCode()).isEqualTo("MSB-" + view.getBatchId());

        // 批次（ENTITY-29）：目标课程体系 curriculum_id、analysis_period、scope 组码、remark、sample_count
        Map<String, Object> batch = fetchBatchRow();
        assertThat(((Number) batch.get("curriculum_id")).longValue()).isEqualTo(curriculumId);
        assertThat(batch.get("analysis_period")).isEqualTo("2026 Q1-Q2");
        assertThat(batch.get("scope")).isEqualTo("MAJOR_DIRECTION,COURSE_CONTENT");
        assertThat(batch.get("remark")).isEqualTo("重点关注大模型应用方向");
        assertThat(((Number) batch.get("sample_count")).longValue()).isEqualTo(3L);
        assertThat(((Number) batch.get("created_by")).longValue()).isEqualTo(66L);
        assertThat(batch.get("task_status")).isEqualTo("SUCCEEDED");
        assertThat(batch.get("ai_diagnostic")).isNull();

        // 建议（ENTITY-24）：一卡一范围、依据快照 JSON、来源批次、状态=待更新（PENDING_UPDATE）
        List<Map<String, Object>> suggestions = fetchSuggestionRows();
        assertThat(suggestions).hasSize(10);
        long batchId = ((Number) batch.get("id")).longValue();
        for (Map<String, Object> row : suggestions) {
            assertThat(((Number) row.get("batch_id")).longValue()).isEqualTo(batchId);
            assertThat(row.get("status")).isEqualTo("PENDING_UPDATE");
            assertThat(row.get("recommended_type")).isIn("MAJOR_DIRECTION", "COURSE_CONTENT");
            assertThat(row.get("priority")).isIn("HIGH", "MEDIUM");
            assertThat(String.valueOf(row.get("suggestion_code")))
                    .isEqualTo("ADJ-" + ((Number) row.get("id")).longValue());
            assertThat(((Number) row.get("source_import_id")).longValue()).isEqualTo(12L);
            // 依据快照 JSON（INV-11）：MySQL JSON 列会归一化空白与键序，按内容断言
            assertThat(String.valueOf(row.get("snapshot_json")))
                    .contains("\"scope\"").contains("软数智云企业").contains("sourceImportBatches");
            assertThat(String.valueOf(row.get("basis_source"))).contains("对应岗位数量 12");
            assertThat(row.get("ai_diagnostic")).isNull();
        }

        // 审计留痕（plan.md#4.3 同事务）：专业调整建议生成
        List<Map<String, Object>> audits = fetchAuditRows();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).get("action")).isEqualTo("专业调整建议生成");
        assertThat(audits.get(0).get("target_type")).isEqualTo("MAJOR_SUGGESTION_BATCH");
        assertThat(((Number) audits.get(0).get("target_id")).longValue()).isEqualTo(batchId);
        assertThat(((Number) audits.get(0).get("user_id")).longValue()).isEqualTo(66L);
        assertThat(String.valueOf(audits.get(0).get("detail"))).contains("MSB-" + batchId);
    }

    @Test
    @DisplayName("[REQ-24][INV-11] 编排装配：快照请求按分析周期派生区间；AI 请求含目标课程体系（学年+版本号）、范围与快照")
    void generate_shouldAssembleSnapshotAndAiRequests() {
        service.generate(request(), 66L);

        ArgumentCaptor<AdjustmentSnapshotRequest> snapshotCaptor =
                ArgumentCaptor.forClass(AdjustmentSnapshotRequest.class);
        org.mockito.Mockito.verify(snapshotClient).fetchSnapshot(snapshotCaptor.capture());
        assertThat(snapshotCaptor.getValue().getAnalysisPeriod().getFrom()).isEqualTo("2026-01-01");
        assertThat(snapshotCaptor.getValue().getAnalysisPeriod().getTo()).isEqualTo("2026-06-30");

        ArgumentCaptor<AdjustmentSuggestionRequest> aiCaptor =
                ArgumentCaptor.forClass(AdjustmentSuggestionRequest.class);
        org.mockito.Mockito.verify(aiClient).generate(aiCaptor.capture());
        AdjustmentSuggestionRequest aiRequest = aiCaptor.getValue();
        assertThat(aiRequest.getAnalysisPeriod()).isEqualTo("2026 Q1-Q2");
        assertThat(aiRequest.getAcademicYear()).isEqualTo("2026-2027");
        assertThat(aiRequest.getVersionNo()).isEqualTo("V1");
        assertThat(aiRequest.getRecommendedTypes()).containsExactly("专业方向", "课程内容");
        assertThat(aiRequest.getNotes()).isEqualTo("重点关注大模型应用方向");
        assertThat(aiRequest.getJobs()).hasSize(2);
        assertThat(aiRequest.getJobs().get(0).getJobName()).isEqualTo("java开发");
        assertThat(aiRequest.getJobs().get(0).getJd()).contains("需求数量 2").contains("大模型应用开发");
        assertThat(aiRequest.getCourseSystem().getCourseSystemId()).isEqualTo(String.valueOf(curriculumId));
        assertThat(aiRequest.getCourseSystem().getMajorName()).isEqualTo("软件工程");
        assertThat(aiRequest.getCourseSystem().getCourses()).hasSize(1);
        assertThat(aiRequest.getCourseSystem().getCourses().get(0).getCourseName()).isEqualTo("软件测试");
        assertThat(aiRequest.getCourseSystem().getCourses().get(0).getSkillPoints()).hasSize(1);
        assertThat(aiRequest.getCourseSystem().getCourses().get(0).getSkillPoints().get(0).getSkills())
                .containsExactly("9001");
    }

    // ================= changeItems 建议项落库（2026-12-12 裁决方案 A：变更载荷 AI 直出，plan.md#2.3/#3.4） =================

    @Test
    @DisplayName("[plan.md#2.3][plan.md#3.4] 生成落库含 changeItems 建议项：target_type/target_id/change_payload 落 major_suggestion_item（方案 A）")
    void generate_shouldPersistChangeItems_asSuggestionItems() throws Exception {
        AdjustmentSuggestionItem withItems = item("课程内容", "COURSE_CONTENT", "MEDIUM", "调整课程大纲");
        AdjustmentSuggestionItem.ChangeItem update = new AdjustmentSuggestionItem.ChangeItem();
        update.setTargetType("COURSE");
        update.setTargetId("42");
        Map<String, Object> updatePayload = new HashMap<String, Object>();
        updatePayload.put("syllabus", "新大纲");
        update.setChangePayload(updatePayload);
        AdjustmentSuggestionItem.ChangeItem insert = new AdjustmentSuggestionItem.ChangeItem();
        insert.setTargetType("SKILL_KNOWLEDGE_POINT");
        insert.setTargetId("");
        Map<String, Object> insertPayload = new HashMap<String, Object>();
        insertPayload.put("moduleId", "7");
        insertPayload.put("skillPointCode", "KP-NEW-1");
        insertPayload.put("name", "Kubernetes");
        insertPayload.put("abilityGoal", "具备容器编排能力");
        insertPayload.put("tagIds", Arrays.asList("9001"));
        insert.setChangePayload(insertPayload);
        withItems.setChangeItems(Arrays.asList(update, insert));
        when(aiClient.generate(any(AdjustmentSuggestionRequest.class)))
                .thenReturn(withFirstItem(items(10), withItems));

        service.generate(request(), 66L);

        List<Map<String, Object>> itemRows = fetchSuggestionItemRows();
        assertThat(itemRows).hasSize(2);
        long firstSuggestionId = ((Number) fetchSuggestionRows().get(0).get("id")).longValue();
        Map<String, Object> updateRow = itemRows.get(0);
        assertThat(((Number) updateRow.get("suggestion_id")).longValue()).isEqualTo(firstSuggestionId);
        assertThat(updateRow.get("target_type")).isEqualTo("COURSE");
        assertThat(((Number) updateRow.get("target_id")).longValue()).isEqualTo(42L);
        assertThat(String.valueOf(updateRow.get("change_payload"))).contains("新大纲");
        Map<String, Object> insertRow = itemRows.get(1);
        assertThat(insertRow.get("target_type")).isEqualTo("SKILL_KNOWLEDGE_POINT");
        assertThat(insertRow.get("target_id")).isNull();
        assertThat(String.valueOf(insertRow.get("change_payload")))
                .contains("KP-NEW-1").contains("9001");
    }

    @Test
    @DisplayName("[plan.md#2.3] 无变更明细（changeItems 空）→ 不落建议项（采纳仅记录决策，不冒充生效）")
    void generate_withoutChangeItems_shouldPersistNoSuggestionItems() throws Exception {
        service.generate(request(), 66L);

        assertThat(fetchSuggestionItemRows()).isEmpty();
    }

    @Test
    @DisplayName("[plan.md#3.4] AI 请求变更明细清单：courseCode/modules/moduleId/spCode + tagVocabulary（2026-12-12 方案 A）")
    void generate_shouldAssembleChangeInventoryIntoAiRequest() {
        service.generate(request(), 66L);

        ArgumentCaptor<AdjustmentSuggestionRequest> aiCaptor =
                ArgumentCaptor.forClass(AdjustmentSuggestionRequest.class);
        org.mockito.Mockito.verify(aiClient).generate(aiCaptor.capture());
        AdjustmentSuggestionRequest aiRequest = aiCaptor.getValue();
        AdjustmentSuggestionRequest.Course course = aiRequest.getCourseSystem().getCourses().get(0);
        assertThat(course.getCourseCode()).isEqualTo("SGT001");
        assertThat(course.getModules()).hasSize(1);
        assertThat(course.getModules().get(0).getModuleName()).isEqualTo("测试验证");
        AdjustmentSuggestionRequest.SkillPoint skillPoint = course.getSkillPoints().get(0);
        assertThat(skillPoint.getSpCode()).isEqualTo("SKP-GEN-01");
        assertThat(skillPoint.getModuleId()).isEqualTo(course.getModules().get(0).getModuleId());
        assertThat(aiRequest.getTagVocabulary()).hasSize(1);
        assertThat(aiRequest.getTagVocabulary().get(0).getTagId()).isEqualTo("9001");
        assertThat(aiRequest.getTagVocabulary().get(0).getTagName()).isEqualTo("大模型应用开发");
    }

    // ================= AC-30 产出规模 10~14 条：不足或超范围显式暴露，不落库伪完整建议 =================

    static Stream<Arguments> countBoundaries() {
        return Stream.of(
                Arguments.of(10, true),
                Arguments.of(14, true),
                Arguments.of(9, false),
                Arguments.of(15, false));
    }

    @ParameterizedTest(name = "{0} 条")
    @MethodSource("countBoundaries")
    @DisplayName("[AC-30] 每次生成 10~14 条：条数不足或超范围显式暴露，不落库伪完整建议")
    void countOutOfRange_shouldFailExplicitly_withoutFakeCompleteSuggestions(int count, boolean valid) throws Exception {
        when(aiClient.generate(any(AdjustmentSuggestionRequest.class))).thenReturn(items(count));

        if (valid) {
            assertThat(service.generate(request(), 66L).getSuggestionCount()).isEqualTo(count);
            assertThat(fetchSuggestionRows()).hasSize(count);
        } else {
            assertThatThrownBy(() -> service.generate(request(), 66L))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("10~14");
            assertThat(fetchSuggestionRows()).isEmpty();
            assertThat(fetchBatchRow().get("task_status")).isEqualTo("FAILED");
        }
    }

    static Stream<Arguments> illegalAiResults() {
        return Stream.of(
                Arguments.of("recommendedType 不在勾选范围",
                        withFirstItem(items(10), item("知识技能点", "SKILL_POINT", "HIGH", "建议X")), "勾选范围"),
                Arguments.of("recommendedType 超出三类",
                        withFirstItem(items(10), item("十类旧建议类型", "LEGACY_TYPE", "HIGH", "建议X")), "越界"),
                Arguments.of("level 越界词表",
                        withFirstItem(items(10), item("专业方向", "MAJOR_DIRECTION", "URGENT", "建议X")), "优先级"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalAiResults")
    @DisplayName("[AC-30] 超范围/越界 AI 结果显式暴露，不落库伪完整建议")
    void outOfScopeResult_shouldFailExplicitly(String caseName, List<AdjustmentSuggestionItem> result,
                                               String expectedFragment) throws Exception {
        when(aiClient.generate(any(AdjustmentSuggestionRequest.class))).thenReturn(result);

        assertThatThrownBy(() -> service.generate(request(), 66L))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining(expectedFragment);
        assertThat(fetchSuggestionRows()).isEmpty();
        assertThat(fetchBatchRow().get("task_status")).isEqualTo("FAILED");
    }

    // ================= 远程失败显式失败（plan.md#1.5、REQ-24 异常） =================

    @Test
    @DisplayName("[REQ-24] 数据快照远程失败 → 显式失败（503 语义），不保存无依据的完整建议")
    void snapshotRemoteFailure_shouldFailExplicitly_withoutSuggestions() throws Exception {
        when(snapshotClient.fetchSnapshot(any(AdjustmentSnapshotRequest.class)))
                .thenThrow(new RemoteServiceUnavailableException("data-service", "数据快照服务连接超时"));

        assertThatThrownBy(() -> service.generate(request(), 66L))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("数据快照");
        assertThat(fetchSuggestionRows()).isEmpty();
        Map<String, Object> batch = fetchBatchRow();
        assertThat(batch.get("task_status")).isEqualTo("FAILED");
        assertThat(String.valueOf(batch.get("ai_diagnostic"))).contains("数据快照");
        assertThat(fetchAuditRows()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-24] AI 生成远程失败 → 显式失败（503 语义），不保存无依据的完整建议")
    void aiRemoteFailure_shouldFailExplicitly_withoutSuggestions() throws Exception {
        when(aiClient.generate(any(AdjustmentSuggestionRequest.class)))
                .thenThrow(new RemoteServiceUnavailableException("ai-service", "AI 建议生成服务不可用"));

        assertThatThrownBy(() -> service.generate(request(), 66L))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("AI");
        assertThat(fetchSuggestionRows()).isEmpty();
        Map<String, Object> batch = fetchBatchRow();
        assertThat(batch.get("task_status")).isEqualTo("FAILED");
        assertThat(String.valueOf(batch.get("ai_diagnostic"))).contains("AI");
        assertThat(fetchAuditRows()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-24] 快照 dataSufficient=false → 显式\"数据不足\"提示，不落库伪完整建议")
    void insufficientSnapshotData_shouldPromptExplicitly() throws Exception {
        when(snapshotClient.fetchSnapshot(any(AdjustmentSnapshotRequest.class))).thenReturn(snapshot(false));

        assertThatThrownBy(() -> service.generate(request(), 66L))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("数据不足");
        assertThat(fetchSuggestionRows()).isEmpty();
        assertThat(fetchBatchRow().get("task_status")).isEqualTo("FAILED");
        assertThat(String.valueOf(fetchBatchRow().get("ai_diagnostic"))).contains("数据不足");
    }

    // ================= 请求校验（Fail-Fast，plan.md#3.6） =================

    @Test
    @DisplayName("[REQ-24] 目标课程体系不存在 → 显式 404 语义，不创建批次")
    void missingCurriculum_shouldBeRejected() {
        SuggestionGenerationRequest request = request();
        request.setCurriculumId(999999L);

        assertThatThrownBy(() -> service.generate(request, 66L))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(countBatchRows()).isZero();
    }

    static Stream<Arguments> invalidAnalysisPeriods() {
        return Stream.of(
                Arguments.of((String) null),
                Arguments.of(""),
                Arguments.of("2026Q1-Q2"),
                Arguments.of("2026 Q5"),
                Arguments.of("2026 Q2-Q1"),
                Arguments.of("2026 Q1-Q5"),
                Arguments.of("Q1-Q2"));
    }

    @ParameterizedTest(name = "analysisPeriod=[{0}]")
    @MethodSource("invalidAnalysisPeriods")
    @DisplayName("[REQ-24] 分析依据周期非法（可多季度合并格式\"2026 Q1-Q2\"）→ 显式拒绝，不创建批次")
    void invalidAnalysisPeriod_shouldBeRejected(String analysisPeriod) {
        SuggestionGenerationRequest request = request();
        request.setAnalysisPeriod(analysisPeriod);

        assertThatThrownBy(() -> service.generate(request, 66L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(countBatchRows()).isZero();
    }

    static Stream<Arguments> quarterRanges() {
        return Stream.of(
                Arguments.of("2026 Q1", "2026-01-01", "2026-03-31"),
                Arguments.of("2026 Q1-Q2", "2026-01-01", "2026-06-30"),
                Arguments.of("2026 Q2-Q3", "2026-04-01", "2026-09-30"),
                Arguments.of("2026 Q3-Q4", "2026-07-01", "2026-12-31"));
    }

    @ParameterizedTest(name = "{0} → [{1}, {2}]")
    @MethodSource("quarterRanges")
    @DisplayName("[REQ-24] 分析依据周期（可多季度合并）派生快照查询区间 [from 含, to 不含归一化]")
    void analysisPeriod_shouldDeriveSnapshotRange(String analysisPeriod, String from, String to) {
        SuggestionGenerationRequest request = request();
        request.setAnalysisPeriod(analysisPeriod);

        service.generate(request, 66L);

        ArgumentCaptor<AdjustmentSnapshotRequest> captor =
                ArgumentCaptor.forClass(AdjustmentSnapshotRequest.class);
        org.mockito.Mockito.verify(snapshotClient).fetchSnapshot(captor.capture());
        assertThat(captor.getValue().getAnalysisPeriod().getFrom()).isEqualTo(from);
        assertThat(captor.getValue().getAnalysisPeriod().getTo()).isEqualTo(to);
    }

    // ================= 夹具 =================

    /** 请求夹具（目标课程体系 curriculumId 由 setup 夹具注入）。 */
    private SuggestionGenerationRequest request() {
        SuggestionGenerationRequest request = new SuggestionGenerationRequest();
        request.setCurriculumId(curriculumId);
        request.setImportId(12L);
        request.setAnalysisPeriod("2026 Q1-Q2");
        request.setRecommendedTypes(Arrays.asList("专业方向", "课程内容"));
        request.setNotes("重点关注大模型应用方向");
        return request;
    }

    private static AdjustmentSuggestionItem item(String recommendedType, String code, String level, String title) {
        AdjustmentSuggestionItem item = new AdjustmentSuggestionItem();
        item.setRecommendedType(recommendedType);
        item.setRecommendedTypeCode(code);
        item.setLevel(level);
        item.setTitle(title);
        item.setDesc("详细建议描述，写清楚做什么、落地方式");
        item.setAccordingTo(Arrays.asList("对应岗位数量 12", "岗位技能匹配缺口：Spring Boot"));
        return item;
    }

    /** n 条合法建议（范围在\"专业方向/课程内容\"勾选内，优先级 HIGH/MEDIUM）。 */
    private static List<AdjustmentSuggestionItem> items(int count) {
        List<AdjustmentSuggestionItem> list = new ArrayList<AdjustmentSuggestionItem>();
        for (int i = 0; i < count; i++) {
            if (i % 2 == 0) {
                list.add(item("专业方向", "MAJOR_DIRECTION", "HIGH", "建议" + (i + 1)));
            } else {
                list.add(item("课程内容", "COURSE_CONTENT", "MEDIUM", "建议" + (i + 1)));
            }
        }
        return list;
    }

    private static List<AdjustmentSuggestionItem> withFirstItem(List<AdjustmentSuggestionItem> source,
                                                                AdjustmentSuggestionItem first) {
        List<AdjustmentSuggestionItem> list = new ArrayList<AdjustmentSuggestionItem>(source);
        list.set(0, first);
        return list;
    }

    /** 快照夹具（contracts/internal-analytics-snapshot.sample.json 同形字段）。 */
    private static AdjustmentSnapshot snapshot(boolean dataSufficient) {
        AdjustmentSnapshot snapshot = new AdjustmentSnapshot();
        snapshot.setAnalysisPeriod(new AnalysisPeriod("2026-01-01T00:00:00", "2026-07-01T00:00:00"));
        snapshot.setScope("软数智云企业");
        snapshot.setJobDemandTotal(3);

        AdjustmentSnapshot.ComparisonValue yoy1 = new AdjustmentSnapshot.ComparisonValue();
        yoy1.setCurrent("2");
        yoy1.setBaseline("1");
        yoy1.setRate("100.00%");
        yoy1.setComparisonAvailable(true);
        AdjustmentSnapshot.JobGroup group1 = new AdjustmentSnapshot.JobGroup();
        group1.setJobName("java开发");
        group1.setDemandCount(2);
        group1.setYearOnYear(yoy1);

        AdjustmentSnapshot.ComparisonValue yoy2 = new AdjustmentSnapshot.ComparisonValue();
        yoy2.setCurrent("1");
        yoy2.setBaseline("0");
        yoy2.setComparisonAvailable(false);
        AdjustmentSnapshot.JobGroup group2 = new AdjustmentSnapshot.JobGroup();
        group2.setJobName("测试工程师");
        group2.setDemandCount(1);
        group2.setYearOnYear(yoy2);

        AdjustmentSnapshot.Page<AdjustmentSnapshot.JobGroup> jobGroups =
                new AdjustmentSnapshot.Page<AdjustmentSnapshot.JobGroup>();
        jobGroups.setItems(Arrays.asList(group1, group2));
        jobGroups.setPage(1);
        jobGroups.setSize(500);
        jobGroups.setTotal(2);
        snapshot.setJobGroups(jobGroups);

        AdjustmentSnapshot.SkillDemand skillDemand = new AdjustmentSnapshot.SkillDemand();
        skillDemand.setStandardTagId("9001");
        skillDemand.setTagName("大模型应用开发");
        skillDemand.setDemandCount(2);
        AdjustmentSnapshot.Page<AdjustmentSnapshot.SkillDemand> skillDemands =
                new AdjustmentSnapshot.Page<AdjustmentSnapshot.SkillDemand>();
        skillDemands.setItems(Arrays.asList(skillDemand));
        skillDemands.setPage(1);
        skillDemands.setSize(500);
        skillDemands.setTotal(1);
        snapshot.setSkillDemands(skillDemands);

        AdjustmentSnapshot.SourceImportBatch batch = new AdjustmentSnapshot.SourceImportBatch();
        batch.setTaskId("12");
        batch.setTaskCode("IMP202600000000000001");
        snapshot.setSourceImportBatches(new ArrayList<AdjustmentSnapshot.SourceImportBatch>(
                Arrays.asList(batch)));
        snapshot.setDataSufficient(dataSufficient);
        return snapshot;
    }

    /** 课程体系/课程/模块/技能知识点/标签关联夹具。 */
    private long insertCourseStructure() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD)) {
            long id;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO curriculum (major_name, academic_year, version_no) VALUES ('软件工程', '2026-2027', 'V1')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                id = keys.getLong(1);
            }
            long courseId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO course (curriculum_id, course_name, course_code, objective, syllabus)"
                            + " VALUES (?, '软件测试', 'SGT001', '专业核心课', '测试基础与自动化')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, id);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                courseId = keys.getLong(1);
            }
            long moduleId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO course_module (course_id, module_name) VALUES (?, '测试验证')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, courseId);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                moduleId = keys.getLong(1);
            }
            long knowledgePointId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_knowledge_point (module_id, skill_point_code, name, ability_goal)"
                            + " VALUES (?, 'SKP-GEN-01', '知识技能点测试验证', '掌握测试验证能力')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, moduleId);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                knowledgePointId = keys.getLong(1);
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id) VALUES (?, 9001)")) {
                ps.setLong(1, knowledgePointId);
                ps.executeUpdate();
            }
            return id;
        }
    }

    // ================= JDBC 断言工具 =================

    private Map<String, Object> fetchBatchRow() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, curriculum_id, analysis_period, scope, remark, sample_count, created_by,"
                             + " task_status, ai_diagnostic FROM major_suggestion_batch")) {
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            Map<String, Object> row = new HashMap<String, Object>();
            row.put("id", rs.getLong("id"));
            row.put("curriculum_id", rs.getLong("curriculum_id"));
            row.put("analysis_period", rs.getString("analysis_period"));
            row.put("scope", rs.getString("scope"));
            row.put("remark", rs.getString("remark"));
            Object sampleCount = rs.getObject("sample_count");
            row.put("sample_count", sampleCount == null ? null : ((Number) sampleCount).longValue());
            row.put("created_by", rs.getLong("created_by"));
            row.put("task_status", rs.getString("task_status"));
            row.put("ai_diagnostic", rs.getString("ai_diagnostic"));
            return row;
        }
    }

    private List<Map<String, Object>> fetchSuggestionRows() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, batch_id, suggestion_code, recommended_type, priority, title, description,"
                             + " basis_summary, basis_source, source_import_id, status, snapshot_json, ai_diagnostic"
                             + " FROM major_adjustment_suggestion ORDER BY id")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                Map<String, Object> row = new HashMap<String, Object>();
                row.put("id", rs.getLong("id"));
                row.put("batch_id", rs.getLong("batch_id"));
                row.put("suggestion_code", rs.getString("suggestion_code"));
                row.put("recommended_type", rs.getString("recommended_type"));
                row.put("priority", rs.getString("priority"));
                row.put("title", rs.getString("title"));
                row.put("description", rs.getString("description"));
                row.put("basis_summary", rs.getString("basis_summary"));
                row.put("basis_source", rs.getString("basis_source"));
                Object sourceImportId = rs.getObject("source_import_id");
                row.put("source_import_id", sourceImportId == null ? null : ((Number) sourceImportId).longValue());
                row.put("status", rs.getString("status"));
                row.put("snapshot_json", rs.getString("snapshot_json"));
                row.put("ai_diagnostic", rs.getString("ai_diagnostic"));
                rows.add(row);
            }
        }
        return rows;
    }

    private List<Map<String, Object>> fetchAuditRows() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT user_id, action, target_type, target_id, detail FROM course_audit_record")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                Map<String, Object> row = new HashMap<String, Object>();
                row.put("user_id", rs.getLong("user_id"));
                row.put("action", rs.getString("action"));
                row.put("target_type", rs.getString("target_type"));
                row.put("target_id", rs.getLong("target_id"));
                row.put("detail", rs.getString("detail"));
                rows.add(row);
            }
        }
        return rows;
    }

    private List<Map<String, Object>> fetchSuggestionItemRows() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, suggestion_id, target_type, target_id, change_payload FROM major_suggestion_item ORDER BY id")) {
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                Map<String, Object> row = new HashMap<String, Object>();
                row.put("id", rs.getLong("id"));
                row.put("suggestion_id", rs.getLong("suggestion_id"));
                row.put("target_type", rs.getString("target_type"));
                Object targetId = rs.getObject("target_id");
                row.put("target_id", targetId == null ? null : ((Number) targetId).longValue());
                row.put("change_payload", rs.getString("change_payload"));
                rows.add(row);
            }
        }
        return rows;
    }

    private long countBatchRows() {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM major_suggestion_batch")) {
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getLong(1);
        } catch (Exception e) {
            throw new IllegalStateException("批次行数查询失败", e);
        }
    }
}
