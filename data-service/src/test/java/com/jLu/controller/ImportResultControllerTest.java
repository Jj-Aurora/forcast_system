package com.jLu.controller;

// Implements: [REQ-07][REQ-16][AC-43][AC-21][AC-22] tasks.md T099 — 导入结果面板 API 测试
// plan.md#3.3 GET /imports/{id}/results（ImportResultView，403/404/409）+ plan.md#3.5 ImportResultView/RatioValue/Page 契约。
// spec.md#AC-43（Then 展示原始、有效、重复、废弃、软件相关记录数，有效率、重复率、废弃率、软件岗位导入占比、
//   AI 打标成功率、岗位分页列表，以及任务编码、文件名、导入人、创建时间、完成时间、导入状态、打标状态、异常原因）
// spec.md#AC-21（软件岗位导入占比以去重后的软件相关岗位记录数为分子、去重后的全部有效岗位记录数为分母，分子分母均不含重复记录）
// 口径（2026-12-03 裁决）：valid=is_duplicate=0 AND is_discarded=0；softwareRelated=valid 且
//   software_category∈{SOFTWARE_DEV,DATA_AI,TEST_OPS}；有效/重复/废弃率分母=raw；软件岗位导入占比分子=softwareRelated、
//   分母=valid（REQ-16 不含重复）；AI 打标成功率=成功子任务数÷子任务总数；jobs.status=VALID|DUPLICATE|DISCARDED、
//   diagnostic=missing_fields、skills=SKILL_EXTRACT_MAP 抽取原文技能标签（INV-03，用户裁决 2026-12-10）；
//   零分母 available=false 不给 value；导入结果人工确认（已处理）后可查：PROCESSED/ANALYZING/COMPLETED
//   （用户裁决 2026-12-10，校验步技能标签需要；AC-43 完成后可查不变），未人工确认/失败 409（plan.md#3.3）。
// 角色门（2026-12-01 用户裁决）：导入链仅 DATA_ANALYST，未登录 401、越权 403。
// 验证含真实 MySQL（SQL 与库结构一致）；契约同形断言 contracts/import-result-view.sample.json。
import com.jLu.dto.ImportResultView;
import com.jLu.dto.RatioValue;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.service.ImportResultService;
import com.jLu.support.MySqlIntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ImportResultControllerTest extends MySqlIntegrationTestBase {

    private static final long USER_ID = 7L;
    private static final String ROLES_OK = "DATA_ANALYST";
    private static final String ROLES_NO = "TEACHER";

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportResultController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "import-result-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "import-result-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(AiTaggingTaskMapper.class);
        configuration.addMapper(RawSkillTagMapper.class);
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
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        ImportResultService service = new ImportResultService(session.getMapper(ImportTaskMapper.class),
                session.getMapper(RawRecruitmentRecordMapper.class),
                session.getMapper(AiTaggingTaskMapper.class),
                session.getMapper(RawSkillTagMapper.class));
        controller = new ImportResultController(service);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= AC-43 字段清单逐一断言 =================

    @Test
    @DisplayName("[REQ-07][AC-43] GET /imports/{id}/results：计数、比率、岗位分页与任务字段逐一断言（ImportResultView）")
    void getResult_shouldReturnFullQualityPanel() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "示例科技有限公司", "Java 开发", 0, 0, "SOFTWARE_DEV", "薪资");
        insertRecord(taskId, 2, "示例科技有限公司", "数据分析工程师", 0, 0, "DATA_AI", null);
        insertRecord(taskId, 3, "示例数据有限公司", "运营专员", 0, 0, "OTHER", null);
        insertRecord(taskId, 4, "示例科技有限公司", "Java 开发", 1, 0, null, null);
        insertRecord(taskId, 5, "示例数据有限公司", "测试工程师", 0, 1, null, "发布日期");
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        // 计数：原始/有效/重复/废弃/软件相关（AC-43）
        assertThat(view.getCounts().getRaw()).isEqualTo(5);
        assertThat(view.getCounts().getValid()).isEqualTo(3);
        assertThat(view.getCounts().getDuplicate()).isEqualTo(1);
        assertThat(view.getCounts().getDiscarded()).isEqualTo(1);
        assertThat(view.getCounts().getSoftwareRelated()).isEqualTo(2);
        // 比率（AC-43 有效率/重复率/废弃率/软件岗位导入占比/AI 打标成功率）
        assertRatio(view.getRates().getValid(), 3, 5, "60.00%");
        assertRatio(view.getRates().getDuplicate(), 1, 5, "20.00%");
        assertRatio(view.getRates().getDiscarded(), 1, 5, "20.00%");
        assertRatio(view.getRates().getSoftwareImport(), 2, 3, "66.67%");
        assertRatio(view.getRates().getAiTaggingSuccess(), 4, 4, "100.00%");
        // 岗位分页列表：状态 VALID|DUPLICATE|DISCARDED、diagnostic=missing_fields
        List<ImportResultView.JobItem> jobs = view.getJobs().getItems();
        assertThat(jobs).hasSize(5);
        assertThat(jobs).extracting(ImportResultView.JobItem::getStatus)
                .containsExactly("VALID", "VALID", "VALID", "DUPLICATE", "DISCARDED");
        assertThat(jobs.get(0).getEnterpriseName()).isEqualTo("示例科技有限公司");
        assertThat(jobs.get(0).getJobName()).isEqualTo("Java 开发");
        assertThat(jobs.get(0).getDiagnostic()).isEqualTo("薪资");
        assertThat(jobs.get(4).getDiagnostic()).isEqualTo("发布日期");
        // 任务编码/文件名/导入人/创建时间/完成时间/导入状态/打标状态/异常原因（AC-43）
        assertThat(view.getTask().getTaskCode()).isNotBlank();
        assertThat(view.getTask().getFileName()).isEqualTo("jobs.xlsx");
        assertThat(view.getTask().getImporterName()).isEqualTo("66");
        assertThat(view.getTask().getCreatedAt()).isNotBlank();
        assertThat(view.getTask().getCompletedAt()).isNotBlank();
        assertThat(view.getTask().getImportStatus()).isEqualTo("COMPLETED");
        assertThat(view.getTask().getTaggingStatus()).isEqualTo("SUCCEEDED");
        assertThat(view.getTask().getExceptionReason()).isNull();
    }

    // ================= REQ-16/AC-21 软件岗位导入占比口径 =================

    @Test
    @DisplayName("[REQ-16][AC-21] 软件岗位导入占比：分子分母均不含重复/废弃记录")
    void softwareImportRatio_shouldExcludeDuplicatesFromBothSides() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0, "SOFTWARE_DEV", null);
        insertRecord(taskId, 2, "企业甲", "测试工程师", 0, 0, "TEST_OPS", null);
        insertRecord(taskId, 3, "企业乙", "运营专员", 0, 0, "OTHER", null);
        insertRecord(taskId, 4, "企业甲", "Java 开发", 1, 0, "SOFTWARE_DEV", null);   // 重复：分子分母均排除
        insertRecord(taskId, 5, "企业丙", "数据分析师", 0, 1, "DATA_AI", null);        // 废弃：分子分母均排除
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        assertThat(view.getCounts().getSoftwareRelated()).isEqualTo(2);
        assertRatio(view.getRates().getSoftwareImport(), 2, 3, "66.67%");
    }

    // ================= 零分母不可计算（AC-22 口径） =================

    @Test
    @DisplayName("[AC-22] 零分母不可计算：available=false 且不给 value")
    void zeroDenominator_shouldBeUnavailable_withoutValue() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 1, null, "薪资");
        insertRecord(taskId, 2, "企业乙", "数据分析", 0, 1, null, null);
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        RatioValue softwareImport = view.getRates().getSoftwareImport();   // 分母=有效记录数=0
        assertThat(softwareImport.getAvailable()).isFalse();
        assertThat(softwareImport.getValue()).isNull();
        assertThat(softwareImport.getNumerator()).isEqualTo(0);
        assertThat(softwareImport.getDenominator()).isEqualTo(0);
    }

    @Test
    @DisplayName("[AC-22] 无任何记录：有效/重复/废弃率零分母均不可计算")
    void noRecords_shouldMakeRawBasedRatesUnavailable() {
        long taskId = insertTask("COMPLETED");
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        assertThat(view.getCounts().getRaw()).isEqualTo(0);
        assertThat(view.getRates().getValid().getAvailable()).isFalse();
        assertThat(view.getRates().getDuplicate().getAvailable()).isFalse();
        assertThat(view.getRates().getDiscarded().getAvailable()).isFalse();
    }

    // ================= 岗位分页（AC-43） =================

    @Test
    @DisplayName("[AC-43] 岗位分页列表：page/size 分页与 total 总数")
    void jobs_shouldPaginateWithTotal() {
        long taskId = insertTask("COMPLETED");
        for (int i = 1; i <= 5; i++) {
            insertRecord(taskId, i, "企业" + i, "岗位" + i, 0, 0, "SOFTWARE_DEV", null);
        }
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 2, 2);

        assertThat(view.getJobs().getPage()).isEqualTo(2);
        assertThat(view.getJobs().getSize()).isEqualTo(2);
        assertThat(view.getJobs().getTotal()).isEqualTo(5);
        assertThat(view.getJobs().getItems()).hasSize(2);
        assertThat(view.getJobs().getItems()).extracting(ImportResultView.JobItem::getJobName)
                .containsExactly("岗位3", "岗位4");
    }

    // ================= 状态码矩阵（plan.md#3.3：403、404、409） =================

    @Test
    @DisplayName("[plan.md#3.3][用户裁决 2026-12-10] 人工确认后可查（分析中→200，校验步技能标签需要）；未人工确认/失败→409")
    void getResult_shouldServeFromProcessedButRejectPendingAndFailed() {
        long analyzingTaskId = insertTask("ANALYZING");
        insertAllSubTasks(analyzingTaskId, "RUNNING");
        assertThat(controller.getResult(analyzingTaskId, 1, 10, USER_ID, ROLES_OK).getStatusCodeValue())
                .isEqualTo(200);

        long pendingTaskId = insertTask("PENDING");
        assertThat(controller.getResult(pendingTaskId, 1, 10, USER_ID, ROLES_OK).getStatusCodeValue())
                .isEqualTo(409);

        long failedTaskId = insertTask("FAILED");
        insertAllSubTasks(failedTaskId, "FAILED");
        assertThat(controller.getResult(failedTaskId, 1, 10, USER_ID, ROLES_OK).getStatusCodeValue())
                .isEqualTo(409);
    }

    @Test
    @DisplayName("[REQ-08][AC-10][用户裁决 2026-12-10] jobs.items.skills 回读 SKILL_EXTRACT_MAP 抽取的原文技能标签，未抽取为空数组")
    void jobs_shouldCarryExtractedSkillTagsAsRawText() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技有限公司", "Java 开发", 0, 0, "SOFTWARE_DEV", null);
        insertRecord(taskId, 2, "示例数据有限公司", "数据分析工程师", 0, 0, null, null);
        insertRawSkillTag(recordId, "java");
        insertRawSkillTag(recordId, "springboot");
        insertAllSubTasks(taskId, "RUNNING");

        ImportResultView view = result(taskId, 1, 10);

        List<ImportResultView.JobItem> jobs = view.getJobs().getItems();
        assertThat(jobs.get(0).getSkills()).containsExactly("java", "springboot");
        assertThat(jobs.get(1).getSkills()).isEmpty();
    }

    // ================= publishRange 批次有效记录发布日期范围（2026-12-11 用户裁决） =================

    @Test
    @DisplayName("[REQ-24][INV-11] publishRange=有效记录 publish_time min/max（yyyy-MM-dd），重复/废弃记录不计入")
    void publishRange_shouldSpanValidRecordPublishDates() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0, "SOFTWARE_DEV", null, "2026-11-05");
        insertRecord(taskId, 2, "企业乙", "数据分析", 0, 0, "DATA_AI", null, "2026-03-12");
        insertRecord(taskId, 3, "企业甲", "Java 开发", 1, 0, null, null, "2026-01-01");   // 重复：不计入范围
        insertRecord(taskId, 4, "企业丙", "测试工程师", 0, 1, null, "薪资", "2026-12-31"); // 废弃：不计入范围
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        assertThat(view.getPublishRange()).isNotNull();
        assertThat(view.getPublishRange().getMin()).isEqualTo("2026-03-12");
        assertThat(view.getPublishRange().getMax()).isEqualTo("2026-11-05");
    }

    @Test
    @DisplayName("[REQ-24][INV-11] 无有效记录发布日期：publishRange=null（不以伪范围冒充，失败显式由前端提示）")
    void publishRange_shouldBeNullWhenNoValidPublishDates() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0, "SOFTWARE_DEV", null, null);
        insertRecord(taskId, 2, "企业乙", "数据分析", 1, 0, null, null, "2026-03-12"); // 重复记录的发布日期不作依据
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        assertThat(view.getPublishRange()).isNull();
    }

    // ================= analysisCompanies 批次分析范围内公司清单（2026-12-11 用户裁决，REQ-24/INV-11） =================

    @Test
    @DisplayName("[REQ-24][INV-11] analysisCompanies=有效记录中软数智云企业清洗名精确去重升序，非软数智云/未判定/重复/废弃不计入")
    void analysisCompanies_shouldListSoftCompaniesOfValidRecords() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "B企业", "Java 开发", 0, 0, "SOFTWARE_DEV", null, "2026-11-05", 1);
        insertRecord(taskId, 2, "A企业", "数据分析", 0, 0, "DATA_AI", null, "2026-03-12", 1);
        insertRecord(taskId, 3, "B企业", "Java 开发", 1, 0, null, null, null, 1);      // 重复：不计入
        insertRecord(taskId, 4, "C企业", "测试工程师", 0, 1, null, "薪资", null, 1);   // 废弃：不计入
        insertRecord(taskId, 5, "D企业", "Java 开发", 0, 0, null, null, null, 0);      // 非软数智云：不计入
        insertRecord(taskId, 6, "E企业", "Java 开发", 0, 0, null, null, null, null);   // 未判定：不计入
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        assertThat(view.getAnalysisCompanies()).containsExactly("a企业", "b企业");
    }

    @Test
    @DisplayName("[REQ-24][INV-11] 无分析范围内公司：analysisCompanies=空数组（不以 null 冒充）")
    void analysisCompanies_shouldBeEmptyWhenNoSoftCompanies() {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "A企业", "Java 开发", 0, 0, null, null, null, 0);
        insertRecord(taskId, 2, "B企业", "数据分析", 0, 0, null, null, null, null);
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);

        assertThat(view.getAnalysisCompanies()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-07] 任务不存在 → 404；未登录 → 401；非 DATA_ANALYST → 403")
    void getResult_shouldEnforceNotFoundAndRoleGate() {
        assertThat(controller.getResult(999999L, 1, 10, USER_ID, ROLES_OK).getStatusCodeValue())
                .isEqualTo(404);

        long taskId = insertTask("COMPLETED");
        insertAllSubTasks(taskId, "SUCCESS");
        assertThat(controller.getResult(taskId, 1, 10, null, ROLES_OK).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.getResult(taskId, 1, 10, USER_ID, ROLES_NO).getStatusCodeValue()).isEqualTo(403);
    }

    // ================= 响应契约与共享样例 =================

    @Test
    @DisplayName("[REQ-07][AC-43] 响应键与契约样例 contracts/import-result-view.sample.json 同形")
    void responseShape_shouldMatchSample() throws Exception {
        long taskId = insertTask("COMPLETED");
        insertRecord(taskId, 1, "示例科技有限公司", "Java 开发", 0, 0, "SOFTWARE_DEV", "薪资", "2026-03-12");
        insertAllSubTasks(taskId, "SUCCESS");

        ImportResultView view = result(taskId, 1, 10);
        JsonNode sample = readSample();
        JsonNode actual = new ObjectMapper().valueToTree(view);
        assertThat(keys(actual)).isEqualTo(keys(sample));
        assertThat(keys(actual.get("counts"))).isEqualTo(keys(sample.get("counts")));
        assertThat(keys(actual.get("rates"))).isEqualTo(keys(sample.get("rates")));
        assertThat(keys(actual.get("rates").get("valid"))).isEqualTo(keys(sample.get("rates").get("valid")));
        assertThat(keys(actual.get("publishRange"))).isEqualTo(keys(sample.get("publishRange")));
        assertThat(keys(actual.get("jobs"))).isEqualTo(keys(sample.get("jobs")));
        assertThat(keys(actual.get("jobs").get("items").get(0)))
                .isEqualTo(keys(sample.get("jobs").get("items").get(0)));
    }

    // ================= helpers =================

    private ImportResultView result(long taskId, int page, int size) {
        ResponseEntity<?> response = controller.getResult(taskId, page, size, USER_ID, ROLES_OK);
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        return (ImportResultView) response.getBody();
    }

    private void assertRatio(RatioValue ratio, long numerator, long denominator, String value) {
        assertThat(ratio.getNumerator()).isEqualTo(numerator);
        assertThat(ratio.getDenominator()).isEqualTo(denominator);
        assertThat(ratio.getAvailable()).isTrue();
        assertThat(ratio.getValue()).isEqualTo(value);
    }

    private Set<String> keys(JsonNode node) {
        Set<String> result = new HashSet<>();
        Iterator<String> it = node.fieldNames();
        while (it.hasNext()) {
            result.add(it.next());
        }
        return result;
    }

    private JsonNode readSample() {
        try {
            Path samplePath = Paths.get("..", "contracts", "import-result-view.sample.json");
            if (!Files.exists(samplePath)) {
                samplePath = Paths.get("contracts", "import-result-view.sample.json");
            }
            return new ObjectMapper().readTree(Files.readAllBytes(samplePath));
        } catch (Exception e) {
            throw new IllegalStateException("读取契约样例失败：contracts/import-result-view.sample.json", e);
        }
    }

    private void insertAllSubTasks(long taskId, String status) {
        for (String tagType : new String[]{"SKILL_EXTRACT_MAP", "JOB_FAMILY", "AI_COLLABORATIVE", "ENTERPRISE_TRACK"}) {
            insertSubTask(taskId, tagType, status);
        }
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
                            "INSERT INTO import_task (task_code, upload_session_id, file_name, status, completed_at, version) "
                                    + "VALUES (?, ?, 'jobs.xlsx', ?, ?, 1)", Statement.RETURN_GENERATED_KEYS)) {
                        ps2.setString(1, "T" + System.nanoTime() % 10000000000L);
                        ps2.setLong(2, sessionId);
                        ps2.setString(3, status);
                        if ("COMPLETED".equals(status)) {
                            ps2.setTimestamp(4, java.sql.Timestamp.valueOf("2026-12-03 18:00:00"));
                        } else {
                            ps2.setTimestamp(4, null);
                        }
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

    private long insertSubTask(long taskId, String tagType, String status) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO ai_tagging_task (task_id, tag_type, status, retry_count) VALUES (?, ?, ?, 0)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setString(2, tagType);
            ps.setString(3, status);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入打标子任务夹具失败", e);
        }
    }

    /** 技能抽取原文标签夹具（INV-03：raw_skill_tag 保留原文写法） */
    private void insertRawSkillTag(long recordId, String tagText) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (?, ?)")) {
            ps.setLong(1, recordId);
            ps.setString(2, tagText);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("插入技能标签夹具失败", e);
        }
    }

    private long insertRecord(long taskId, int rowNo, String company, String position,
                              int isDuplicate, int isDiscarded, String softwareCategory, String missingFields) {
        return insertRecord(taskId, rowNo, company, position, isDuplicate, isDiscarded,
                softwareCategory, missingFields, null);
    }

    /** 原始记录夹具（publishDate=发布日期 yyyy-MM-dd，可空；publishRange 依据口径 2026-12-11 裁决） */
    private long insertRecord(long taskId, int rowNo, String company, String position,
                              int isDuplicate, int isDiscarded, String softwareCategory, String missingFields,
                              String publishDate) {
        return insertRecord(taskId, rowNo, company, position, isDuplicate, isDiscarded, softwareCategory,
                missingFields, publishDate, null);
    }

    /** 原始记录夹具（enterpriseTrack=软数智云标记 1/0/未判定 NULL；analysisCompanies 依据口径 2026-12-11 裁决） */
    private long insertRecord(long taskId, int rowNo, String company, String position,
                              int isDuplicate, int isDiscarded, String softwareCategory, String missingFields,
                              String publishDate, Integer enterpriseTrack) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, software_category, missing_fields, "
                             + "is_duplicate, is_discarded, is_formal, publish_time, enterprise_track) "
                             + "VALUES (?, ?, ?, ?, ?, ?, '负责后端开发', ?, ?, ?, ?, 0, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, company.trim().toLowerCase());
            ps.setString(5, position);
            ps.setString(6, position.trim().toLowerCase());
            ps.setString(7, softwareCategory);
            ps.setString(8, missingFields);
            ps.setInt(9, isDuplicate);
            ps.setInt(10, isDiscarded);
            ps.setTimestamp(11, publishDate == null ? null : java.sql.Timestamp.valueOf(publishDate + " 00:00:00"));
            ps.setObject(12, enterpriseTrack);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始记录夹具失败", e);
        }
    }
}
