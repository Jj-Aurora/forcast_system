package com.jLu.service;

// Implements: [REQ-25][AC-31][AC-32][INV-12] tasks.md T139/T140 — 专业调整建议评审采纳服务测试（红→绿 TDD）
// 用户裁决 2026-12-04（选项 A，plan.md#2.3 L223 已标注）：专业负责人采纳=专业调整决策正式生效——
//   单事务内状态条件更新（PENDING_UPDATE→EFFECTIVE，version 失配 409）+审计留痕，
//   不写课程四类实体（curriculum/course/course_module/skill_knowledge_point 零写入，本测试负向断言）；
//   不采纳→NOT_ADOPTED 同样不触碰正式内容（AC-32/INV-12）。
// plan.md#2.7 建议采纳与课程审批：单事务校验状态→版本条件更新→追加审计，版本号防丢失更新。
// spec.md#REQ-25 异常分支：依据不足（ai_diagnostic 非空或 snapshot_json 缺失）不得以完整依据状态展示
//   （basisSufficient=false + 说明）；REQ-25：每项建议可追溯依据、影响评估、本轮评审进度。
// 失败显式：状态非法/版本失配（409）、记录不存在（404）、请求非法（400）语义分明，不吞错。
// JDBC 造数（InternalTagMergeControllerTest 范式），真实 MySQL 验证 SQL 与库结构一致。
import com.jLu.client.CacheInvalidateClient;
import com.jLu.dto.MajorSuggestionListView;
import com.jLu.dto.MajorSuggestionView;
import com.jLu.dto.SuggestionReviewRequest;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CourseAuditRecordMapper;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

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
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuggestionReviewServiceTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    /** 与 contracts/major-suggestion-view.sample.json 同形的依据快照（INV-11 可追溯产生依据）。 */
    private static final String SNAPSHOT_JSON =
            "{\"jobDemandTotal\":1280,\"sourceImportBatches\":[{\"taskId\":\"12\",\"taskCode\":\"IMP-2026-001\"}],"
                    + "\"dataSufficient\":true}";

    private SqlSession session;
    private SuggestionReviewService service;
    private CacheInvalidateClient cacheInvalidateClient;
    private long curriculumId;
    private long batchId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "suggestion-review-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS course_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "suggestion-review-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CourseAuditRecordMapper.class);
        configuration.addMapper(MajorAdjustmentSuggestionMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    private static String courseDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "course_db" + suffix;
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
        curriculumId = insertCurriculum();
        batchId = insertBatch("MSB-901", curriculumId);

        session = sqlSessionFactory.openSession(true);
        AuditRecorder auditRecorder = new AuditRecorder(session.getMapper(CourseAuditRecordMapper.class));
        cacheInvalidateClient = Mockito.mock(CacheInvalidateClient.class);
        service = new SuggestionReviewService(session.getMapper(MajorAdjustmentSuggestionMapper.class),
                auditRecorder, FixedClock.at(Instant.parse("2026-12-04T02:00:00Z")), cacheInvalidateClient);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 采纳=单事务状态生效+审计留痕，不写课程四类实体（AC-31/AC-32/INV-12） =================

    @Test
    @DisplayName("[AC-31][AC-32] 采纳=PENDING_UPDATE→EFFECTIVE 单事务生效+审计留痕；不写课程四类实体（负向断言）")
    void review_adopt_shouldApplyDecisionWithoutTouchingFormalContent() throws Exception {
        long suggestionId = insertSuggestion("ADJ-901", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);
        Map<String, Long> formalBaseline = formalTableCounts();

        MajorSuggestionView view = service.review(suggestionId, request("采纳", "同意采纳", 1), 66L);

        assertThat(view.getStatus()).isEqualTo("EFFECTIVE");
        assertThat(view.getReviewComment()).isEqualTo("同意采纳");
        assertThat(view.getReviewedBy()).isEqualTo("66");
        // 固定时钟 2026-12-04T02:00:00Z = 业务时区 2026-12-04T10:00:00
        assertThat(view.getReviewedAt()).isEqualTo("2026-12-04T10:00:00");
        List<Map<String, Object>> rows = queryRows(
                "SELECT status, version, review_comment, reviewed_by FROM major_adjustment_suggestion"
                        + " WHERE id = " + suggestionId);
        assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("EFFECTIVE");
        assertThat(((Number) rows.get(0).get("version")).intValue()).isEqualTo(2);
        assertThat(String.valueOf(rows.get(0).get("review_comment"))).isEqualTo("同意采纳");
        // 审计留痕与业务事务同提交（plan.md#4.3）
        List<Map<String, Object>> audits = queryRows(
                "SELECT user_id, action, target_type, target_id, detail FROM course_audit_record");
        assertThat(audits).hasSize(1);
        assertThat(String.valueOf(audits.get(0).get("user_id"))).isEqualTo("66");
        assertThat(String.valueOf(audits.get(0).get("action"))).isEqualTo("专业调整建议采纳");
        assertThat(String.valueOf(audits.get(0).get("target_type"))).isEqualTo("MAJOR_ADJUSTMENT_SUGGESTION");
        assertThat(String.valueOf(audits.get(0).get("target_id"))).isEqualTo(String.valueOf(suggestionId));
        assertThat(String.valueOf(audits.get(0).get("detail"))).contains("ADJ-901");
        // AC-32/INV-12 用户裁决 2026-12-04 选项 A：采纳=专业调整决策生效，不写课程四类实体
        assertThat(formalTableCounts()).isEqualTo(formalBaseline);
    }

    @Test
    @DisplayName("[AC-32][INV-12] 不采纳→NOT_ADOPTED，同样不触碰正式内容（AC-32）")
    void review_notAdopt_shouldNotTouchFormalContent() throws Exception {
        long suggestionId = insertSuggestion("ADJ-902", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);
        Map<String, Long> formalBaseline = formalTableCounts();

        MajorSuggestionView view = service.review(suggestionId, request("不采纳", "本轮暂缓", 1), 66L);

        assertThat(view.getStatus()).isEqualTo("NOT_ADOPTED");
        List<Map<String, Object>> rows = queryRows(
                "SELECT status FROM major_adjustment_suggestion WHERE id = " + suggestionId);
        assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("NOT_ADOPTED");
        List<Map<String, Object>> audits = queryRows("SELECT action FROM course_audit_record");
        assertThat(audits).hasSize(1);
        assertThat(String.valueOf(audits.get(0).get("action"))).isEqualTo("专业调整建议不采纳");
        assertThat(formalTableCounts()).isEqualTo(formalBaseline);
    }

    // ================= 失败显式：版本防覆盖、状态防重复、记录不存在（plan.md#2.7、plan.md#3.6） =================

    @Test
    @DisplayName("[plan.md#2.7] 版本失配 → 409（StateConflictException），状态不变、无审计写入（防丢失更新）")
    void review_versionMismatch_shouldConflict_withoutAnyWrite() throws Exception {
        long suggestionId = insertSuggestion("ADJ-903", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);

        assertThatThrownBy(() -> service.review(suggestionId, request("采纳", null, 2), 66L))
                .isInstanceOf(StateConflictException.class)
                .hasMessageContaining("版本");

        List<Map<String, Object>> rows = queryRows(
                "SELECT status, version FROM major_adjustment_suggestion WHERE id = " + suggestionId);
        assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("PENDING_UPDATE");
        assertThat(((Number) rows.get(0).get("version")).intValue()).isEqualTo(1);
        assertThat(countTable("course_audit_record")).isZero();
    }

    @ParameterizedTest(name = "先前决定={0}")
    @MethodSource("decisions")
    @DisplayName("[AC-31] 已生效/不采纳重复评审 → 409 显式，状态与审计不变")
    void review_repeat_shouldConflict(String priorDecision) throws Exception {
        long suggestionId = insertSuggestion("ADJ-904", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);
        service.review(suggestionId, request(priorDecision, null, 1), 66L);

        assertThatThrownBy(() -> service.review(suggestionId, request("采纳", null, 2), 66L))
                .isInstanceOf(StateConflictException.class)
                .hasMessageContaining("重复评审");

        List<Map<String, Object>> rows = queryRows(
                "SELECT status, version FROM major_adjustment_suggestion WHERE id = " + suggestionId);
        assertThat(((Number) rows.get(0).get("version")).intValue()).isEqualTo(2);
        assertThat(countTable("course_audit_record")).isEqualTo(1);
    }

    @Test
    @DisplayName("[plan.md#3.6] 记录不存在 → 404（ResourceNotFoundException）")
    void review_notFound_shouldReturn404Semantics() {
        assertThatThrownBy(() -> service.review(999L, request("采纳", null, 1), 66L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("invalidRequests")
    @DisplayName("[plan.md#3.6] 请求非法（decision 非法/缺 version/空请求）→ 400（IllegalArgumentException）表驱动")
    void review_invalidRequest_shouldFailExplicitly(String label, SuggestionReviewRequest request) throws Exception {
        long suggestionId = insertSuggestion("ADJ-905", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);

        assertThatThrownBy(() -> service.review(suggestionId, request, 66L))
                .isInstanceOf(IllegalArgumentException.class);

        List<Map<String, Object>> rows = queryRows(
                "SELECT status FROM major_adjustment_suggestion WHERE id = " + suggestionId);
        assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("PENDING_UPDATE");
        assertThat(countTable("course_audit_record")).isZero();
    }

    // ================= 列表：筛选 + 本轮评审进度（REQ-25、AC-31） =================

    @Test
    @DisplayName("[REQ-25][AC-31] 列表批次/状态/类型筛选 + 本批次评审进度（待更新/已生效/不采纳计数）")
    void list_shouldFilterAndSummarizeReviewProgress() throws Exception {
        insertSuggestion("ADJ-911", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);
        insertSuggestion("ADJ-912", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);
        insertSuggestion("ADJ-913", batchId, "EFFECTIVE", SNAPSHOT_JSON, null, 2);
        insertSuggestion("ADJ-914", batchId, "NOT_ADOPTED", SNAPSHOT_JSON, null, 2);

        MajorSuggestionListView all = service.listSuggestions(batchId, null, null);
        assertThat(all.getItems()).hasSize(4);
        assertThat(all.getReviewProgress().getPendingUpdate()).isEqualTo(2);
        assertThat(all.getReviewProgress().getEffective()).isEqualTo(1);
        assertThat(all.getReviewProgress().getNotAdopted()).isEqualTo(1);

        // 状态筛选只作用于条目，评审进度仍为本轮（本批次）三态分布
        MajorSuggestionListView pending = service.listSuggestions(batchId, "PENDING_UPDATE", null);
        assertThat(pending.getItems()).hasSize(2);
        assertThat(pending.getReviewProgress().getPendingUpdate()).isEqualTo(2);

        MajorSuggestionListView byType = service.listSuggestions(batchId, null, "COURSE_CONTENT");
        assertThat(byType.getItems()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-25] 列表非法筛选值（状态/类型）→ 400 显式")
    void list_invalidFilter_shouldFailExplicitly() {
        assertThatThrownBy(() -> service.listSuggestions(batchId, "待定", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.listSuggestions(batchId, null, "十类建议类型"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ================= 详情：依据快照/影响评估/依据充分性（REQ-25） =================

    static Stream<Arguments> basisSufficiencyCases() {
        return Stream.of(
                Arguments.of("快照+无诊断", SNAPSHOT_JSON, null, true),
                Arguments.of("快照+AI 诊断非空", SNAPSHOT_JSON, "分析样本不足，依据有限", false),
                Arguments.of("快照缺失", null, null, false),
                Arguments.of("快照缺失+AI 诊断非空", null, "分析样本不足，依据有限", false));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("basisSufficiencyCases")
    @DisplayName("[REQ-25 异常分支] ai_diagnostic 非空或 snapshot_json 缺失 → basisSufficient=false+说明，不得以完整依据展示")
    void detail_shouldMarkInsufficientBasisExplicitly(String label, String snapshotJson,
                                                      String aiDiagnostic, boolean sufficient) throws Exception {
        long suggestionId = insertSuggestion("ADJ-921", batchId, "PENDING_UPDATE", snapshotJson, aiDiagnostic, 1);

        MajorSuggestionView view = service.getSuggestion(suggestionId);

        assertThat(view.isBasisSufficient()).isEqualTo(sufficient);
        if (sufficient) {
            assertThat(view.getBasisInsufficientReason()).isNull();
        } else {
            assertThat(view.getBasisInsufficientReason()).isNotEmpty();
            if (snapshotJson == null) {
                assertThat(view.getBasisInsufficientReason()).contains("依据快照缺失");
            }
            if (aiDiagnostic != null) {
                assertThat(view.getBasisInsufficientReason()).contains("AI 生成诊断");
            }
        }
    }

    @Test
    @DisplayName("[REQ-25][AC-31] 详情返回依据快照（INV-11）与影响评估；不存在 → 404")
    void detail_shouldReturnBasisAndImpact_or404() throws Exception {
        long suggestionId = insertSuggestion("ADJ-922", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);

        MajorSuggestionView view = service.getSuggestion(suggestionId);

        // 依据快照可追溯（INV-11）
        assertThat(view.getSnapshot()).isNotNull();
        assertThat(view.getSnapshot().get("jobDemandTotal")).isEqualTo(1280);
        assertThat(view.getSourceImportId()).isEqualTo("12");
        // 影响评估（affected_desc）
        assertThat(view.getAffectedDesc()).isEqualTo("影响 2027 级 2 个教学班共 80 名学生");
        assertThat(view.getId()).isEqualTo(String.valueOf(suggestionId));
        assertThat(view.getVersion()).isEqualTo(1);

        assertThatThrownBy(() -> service.getSuggestion(999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ================= 夹具与断言辅助 =================

    // ================= 课程内容/建议生效 → 失效数据服务查询结果缓存（T147 失效时机④，plan.md#3.4） =================

    @Test
    @DisplayName("[AC-31][REQ-09~15] 采纳生效后调用数据服务 POST /internal/cache/invalidate 失效查询结果缓存（失效时机④）")
    void review_adopt_shouldInvalidateQueryResultCache() throws Exception {
        long suggestionId = insertSuggestion("ADJ-901", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);

        service.review(suggestionId, request("采纳", "同意采纳", 1), 66L);

        Mockito.verify(cacheInvalidateClient, Mockito.times(1)).invalidate();
    }

    @Test
    @DisplayName("[AC-31][REQ-09~15] 不采纳不触发缓存失效（仅生效变更失效，spec.md#术语表-查询结果缓存）")
    void review_notAdopt_shouldNotInvalidateQueryResultCache() throws Exception {
        long suggestionId = insertSuggestion("ADJ-902", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);

        service.review(suggestionId, request("不采纳", "依据不足", 1), 66L);

        Mockito.verify(cacheInvalidateClient, Mockito.never()).invalidate();
    }

    @Test
    @DisplayName("[AC-31][REQ-09~15] 缓存失效调用失败只记日志不阻断课程生效，下次查询回源（plan.md#3.4）")
    void review_adopt_cacheInvalidateFailure_shouldLogAndNotBlockEffect() throws Exception {
        long suggestionId = insertSuggestion("ADJ-903", batchId, "PENDING_UPDATE", SNAPSHOT_JSON, null, 1);
        Mockito.doThrow(new RuntimeException("data-service 不可用（模拟）")).when(cacheInvalidateClient).invalidate();
        Logger logger = (Logger) LoggerFactory.getLogger(SuggestionReviewService.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        try {
            MajorSuggestionView view = service.review(suggestionId, request("采纳", "同意采纳", 1), 66L);
            assertThat(view.getStatus())
                    .as("缓存失效失败不得阻断课程生效（plan.md#3.4：调用失败记录日志并下次查询回源）")
                    .isEqualTo("EFFECTIVE");
        } finally {
            logger.detachAppender(logs);
        }
        boolean warned = false;
        for (ILoggingEvent event : logs.list) {
            if (event.getFormattedMessage().contains("查询结果缓存失效调用失败")) {
                warned = true;
            }
        }
        assertThat(warned).as("失效调用失败必须显式记录日志（失败显式原则）").isTrue();
    }

    private static SuggestionReviewRequest request(String decision, String comment, Integer version) {
        SuggestionReviewRequest request = new SuggestionReviewRequest();
        request.setDecision(decision);
        request.setComment(comment);
        request.setVersion(version);
        return request;
    }

    static Stream<Arguments> decisions() {
        return Stream.of(Arguments.of("采纳"), Arguments.of("不采纳"));
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("空请求", null),
                Arguments.of("decision 缺失", request(null, null, 1)),
                Arguments.of("decision 非法", request("考虑下", null, 1)),
                Arguments.of("version 缺失", request("采纳", null, null)));
    }

    /** AC-32/INV-12 负向断言基线：课程四类实体表行数。 */
    private Map<String, Long> formalTableCounts() throws Exception {
        Map<String, Long> counts = new LinkedHashMap<String, Long>();
        String[] tables = new String[] {"curriculum", "course", "course_module", "skill_knowledge_point"};
        for (String table : tables) {
            counts.put(table, countTable(table));
        }
        return counts;
    }

    private long countTable(String table) throws Exception {
        List<Map<String, Object>> rows = queryRows("SELECT COUNT(*) AS cnt FROM " + table);
        return ((Number) rows.get(0).get("cnt")).longValue();
    }

    private List<Map<String, Object>> queryRows(String sql) throws Exception {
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
}
