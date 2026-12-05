package com.jLu.controller;

// Implements: [REQ-24][REQ-27][INV-11] tasks.md T125 — 数据服务内部端点测试（红→绿 TDD）
// plan.md#3.4：数据服务 /internal/analytics/adjustment-snapshot（POST，调用方=课程服务）
//   —— 返回专业调整建议所需的正式分析快照，不暴露数据库（仅聚合口径，不返回原始记录明细）。
// spec.md#REQ-24（建议及其依据只使用 AI 判定为软数智云企业的岗位数据分析）、INV-11（建议必须能够
//   追溯其产生依据：快照含来源导入批次溯源）、REQ-27/AC-35（数据不足时明确提示无法形成完整结论）；
// spec.md#REQ-17/AC-22（零基期 comparisonAvailable=false 不给 rate）。
// 契约样例 contracts/internal-analytics-snapshot.sample.json 为前端/课程服务类型唯一事实来源
//   （assertSameShape，ID/时间戳 String 序列化）。
// 远程失败策略显式（plan.md#1.5/2.6）：参数/分页非法 → 400；数据不足 → 显式 dataSufficient=false
//   标记，不伪造空快照数值；/internal/** 不对外路由（plan.md#3.2），无角色门（同 InternalAuditController）。
// 分析范围仅限软数智云企业数据：enterprise_track=1 叠加 formalScope/formalPeriod（INV-01，
//   禁止另写判重/正式口径 SQL）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AdjustmentSnapshotRequest;
import com.jLu.dto.AnalysisPeriod;
import com.jLu.mapper.AdjustmentSnapshotMapper;
import com.jLu.service.AdjustmentSnapshotService;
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
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InternalAnalyticsControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private InternalAnalyticsController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "internal-analytics-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "internal-analytics-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        // formalScope/formalPeriod 共享片段先注册（INV-01 唯一维护点，DashboardMetricsControllerTest 同口径）
        configuration.addMapper(com.jLu.mapper.FormalRecordQueryMapper.class);
        configuration.addMapper(AdjustmentSnapshotMapper.class);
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
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        controller = new InternalAnalyticsController(
                new AdjustmentSnapshotService(session.getMapper(AdjustmentSnapshotMapper.class)));
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 聚合口径（REQ-24/INV-11：仅软数智云企业数据，不暴露数据库） =================

    @Test
    @DisplayName("[REQ-24][INV-11] 快照仅聚合软数智云企业正式数据：岗位/技能依据、来源导入批次溯源、数据充分性")
    void snapshot_shouldAggregateSoftDataIntelCloudScopeOnly_withJobSkillAndBatchBasis() throws Exception {
        long r1 = insertRecord("甲公司", "java开发", "2026-03-05 10:00:00", 1, 0, 0, 1);
        insertRecord("乙公司", "java开发", "2026-03-06 10:00:00", 1, 0, 0, 1);
        // 非软数智云（0/NULL）不进入分析范围（REQ-24）
        long r5 = insertRecord("丁公司", "前端开发", "2026-03-08 10:00:00", 1, 0, 0, 0);
        insertRecord("戊公司", "前端开发", "2026-03-08 10:00:00", 1, 0, 0, null);
        // 期间外不进入（from 含 to 不含）
        insertRecord("己公司", "大数据开发", "2026-05-01 10:00:00", 1, 0, 0, 1);
        long tagA = insertStandardTag("大模型应用开发");
        insertTagMapping(r1, "大模型应用开发", tagA);
        insertTagMapping(r5, "大模型应用开发", tagA);   // 非范围记录的标签不得计入

        ResponseEntity<?> response = controller.adjustmentSnapshot(
                request("2026-01-01", "2026-03-31", 1, 50));

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.path("scope").asText()).isEqualTo("软数智云企业");
        assertThat(body.path("analysisPeriod").path("from").asText()).isEqualTo("2026-01-01T00:00:00");
        assertThat(body.path("analysisPeriod").path("to").asText()).isEqualTo("2026-04-01T00:00:00");
        assertThat(body.path("jobDemandTotal").asLong()).isEqualTo(2L);
        assertThat(body.path("jobGroups").path("total").asLong()).isEqualTo(1L);
        assertThat(body.path("jobGroups").path("items").get(0).path("jobName").asText()).isEqualTo("java开发");
        assertThat(body.path("jobGroups").path("items").get(0).path("demandCount").asLong()).isEqualTo(2L);
        assertThat(body.path("skillDemands").path("items").get(0).path("standardTagId").isTextual()).isTrue();
        assertThat(body.path("skillDemands").path("items").get(0).path("demandCount").asLong()).isEqualTo(1L);
        // 来源导入批次溯源（INV-11）：ID String 序列化
        JsonNode batches = body.path("sourceImportBatches");
        assertThat(batches).hasSize(1);
        assertThat(batches.get(0).path("taskId").isTextual()).isTrue();
        assertThat(batches.get(0).path("taskCode").isTextual()).isTrue();
        assertThat(body.path("dataSufficient").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("[plan.md#3.4] 响应结构与 contracts/internal-analytics-snapshot.sample.json 同形（契约测试）")
    void snapshot_shouldMatchContractSampleShape() throws Exception {
        long r1 = insertRecord("甲公司", "java开发", "2026-03-05 10:00:00", 1, 0, 0, 1);
        long r2 = insertRecord("乙公司", "java开发", "2026-03-06 10:00:00", 1, 0, 0, 1);
        long r3 = insertRecord("丙公司", "测试工程师", "2026-03-07 10:00:00", 1, 0, 0, 1);
        insertRecord("甲公司", "java开发", "2025-03-05 10:00:00", 1, 0, 0, 1);
        long tagA = insertStandardTag("大模型应用开发");
        insertTagMapping(r1, "大模型应用开发", tagA);
        insertTagMapping(r2, "大模型应用开发", tagA);
        insertTagMapping(r3, "大模型应用开发", tagA);

        ResponseEntity<?> response = controller.adjustmentSnapshot(
                request("2026-01-01", "2026-03-31", 1, 50));
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "internal-analytics-snapshot.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "internal-analytics-snapshot.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[INV-01] 重复/废弃/未发布记录不进入快照（formalScope 复用，不另写判重口径）")
    void snapshot_shouldExcludeDuplicateDiscardedUnpublished() throws Exception {
        insertRecord("甲公司", "java开发", "2026-03-05 10:00:00", 1, 0, 0, 1);
        insertRecord("乙公司", "java开发", "2026-03-06 10:00:00", 1, 1, 0, 1);
        insertRecord("丙公司", "java开发", "2026-03-07 10:00:00", 1, 0, 1, 1);
        insertRecord("丁公司", "java开发", "2026-03-08 10:00:00", 0, 0, 0, 1);

        JsonNode body = OBJECT_MAPPER.valueToTree(
                bodyOf(controller.adjustmentSnapshot(request("2026-01-01", "2026-03-31", 1, 50))));

        assertThat(body.path("jobDemandTotal").asLong()).isEqualTo(1L);
        assertThat(body.path("jobGroups").path("items").get(0).path("demandCount").asLong()).isEqualTo(1L);
    }

    // ================= 远程失败策略显式（plan.md#1.5：参数非法 400、数据不足显式标记） =================

    @Test
    @DisplayName("[plan.md#3.4] 参数/分页非法 → 400 显式拒绝：缺周期、坏日期、from≥to、page/pageSize 非法")
    void snapshot_invalidParams_shouldReturn400() {
        AdjustmentSnapshotRequest noPeriod = new AdjustmentSnapshotRequest();
        AdjustmentSnapshotRequest badDate = request("not-a-date", "2026-03-31", 1, 50);
        AdjustmentSnapshotRequest reversed = request("2026-03-31", "2026-01-01", 1, 50);
        AdjustmentSnapshotRequest badPage = request("2026-01-01", "2026-03-31", 0, 50);
        AdjustmentSnapshotRequest badSize = request("2026-01-01", "2026-03-31", 1, 0);
        AdjustmentSnapshotRequest oversized = request("2026-01-01", "2026-03-31", 1, 501);

        assertThat(errorOf(controller.adjustmentSnapshot(noPeriod))).isEqualTo(400);
        assertThat(errorOf(controller.adjustmentSnapshot(badDate))).isEqualTo(400);
        assertThat(errorOf(controller.adjustmentSnapshot(reversed))).isEqualTo(400);
        assertThat(errorOf(controller.adjustmentSnapshot(badPage))).isEqualTo(400);
        assertThat(errorOf(controller.adjustmentSnapshot(badSize))).isEqualTo(400);
        assertThat(errorOf(controller.adjustmentSnapshot(oversized))).isEqualTo(400);
    }

    @Test
    @DisplayName("[REQ-24][AC-35] 数据不足：显式 dataSufficient=false 标记，不伪造快照数值")
    void snapshot_insufficientData_shouldMarkExplicitly() throws Exception {
        insertRecord("丁公司", "前端开发", "2026-03-08 10:00:00", 1, 0, 0, 0);

        JsonNode body = OBJECT_MAPPER.valueToTree(
                bodyOf(controller.adjustmentSnapshot(request("2026-01-01", "2026-03-31", 1, 50))));

        assertThat(body.path("dataSufficient").asBoolean()).isFalse();
        assertThat(body.path("jobDemandTotal").asLong()).isEqualTo(0L);
        assertThat(body.path("jobGroups").path("items")).isEmpty();
        assertThat(body.path("skillDemands").path("items")).isEmpty();
    }

    @Test
    @DisplayName("[REQ-17][AC-22] 零基期：岗位同比 comparisonAvailable=false 不给 rate")
    void snapshot_zeroBaseline_shouldWithholdRate() throws Exception {
        insertRecord("甲公司", "java开发", "2026-03-05 10:00:00", 1, 0, 0, 1);

        JsonNode yearOnYear = OBJECT_MAPPER.valueToTree(
                bodyOf(controller.adjustmentSnapshot(request("2026-01-01", "2026-03-31", 1, 50))))
                .path("jobGroups").path("items").get(0).path("yearOnYear");

        assertThat(yearOnYear.path("current").asText()).isEqualTo("1");
        assertThat(yearOnYear.path("comparisonAvailable").asBoolean()).isFalse();
        assertThat(yearOnYear.path("rate").isNull()).isTrue();
    }

    @Test
    @DisplayName("[plan.md#3.4] 分页：岗位/技能聚合按需分页（count 降序稳定排序）")
    void snapshot_shouldPageAggregates() throws Exception {
        long r1 = insertRecord("甲公司", "java开发", "2026-03-05 10:00:00", 1, 0, 0, 1);
        insertRecord("乙公司", "java开发", "2026-03-06 10:00:00", 1, 0, 0, 1);
        insertRecord("丙公司", "测试工程师", "2026-03-07 10:00:00", 1, 0, 0, 1);
        long tagA = insertStandardTag("大模型应用开发");
        insertTagMapping(r1, "大模型应用开发", tagA);

        JsonNode body = OBJECT_MAPPER.valueToTree(
                bodyOf(controller.adjustmentSnapshot(request("2026-01-01", "2026-03-31", 2, 1))));

        assertThat(body.path("jobGroups").path("total").asLong()).isEqualTo(2L);
        assertThat(body.path("jobGroups").path("items")).hasSize(1);
        assertThat(body.path("jobGroups").path("items").get(0).path("jobName").asText()).isEqualTo("测试工程师");
    }

    // ================= 契约同形断言工具与夹具 =================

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

    private static AdjustmentSnapshotRequest request(String from, String to, Integer page, Integer pageSize) {
        AdjustmentSnapshotRequest request = new AdjustmentSnapshotRequest();
        AnalysisPeriod period = new AnalysisPeriod();
        period.setFrom(from);
        period.setTo(to);
        request.setAnalysisPeriod(period);
        request.setPage(page);
        request.setPageSize(pageSize);
        return request;
    }

    private static int errorOf(ResponseEntity<?> response) {
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.has("message")).as("错误体必须为 ApiError 契约体（T406-⑧）").isTrue();
        assertThat(body.path("message").asText()).isNotEmpty();
        return response.getStatusCodeValue();
    }

    private static Object bodyOf(ResponseEntity<?> response) {
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        return response.getBody();
    }

    private long insertRecord(String company, String job, String publishTime,
                              int isFormal, int isDuplicate, int isDiscarded, Integer enterpriseTrack) throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask();
        }
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, publish_time, city, is_formal, is_duplicate, "
                             + "is_discarded, enterprise_track) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, fixtureTaskId);
            ps.setInt(2, 1);
            ps.setString(3, company);
            ps.setString(4, company);
            ps.setString(5, job);
            ps.setString(6, job);
            ps.setString(7, publishTime);
            ps.setString(8, "上海");
            ps.setInt(9, isFormal);
            ps.setInt(10, isDuplicate);
            ps.setInt(11, isDiscarded);
            if (enterpriseTrack == null) {
                ps.setObject(12, null);
            } else {
                ps.setInt(12, enterpriseTrack);
            }
            ps.executeUpdate();
            java.sql.ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertStandardTag(String tagName) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_tag_category (category_name) VALUES ('AI 工程')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                categoryId = keys.getLong(1);
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO standard_skill_tag (tag_name, category_id, status) VALUES (?, ?, 'ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, tagName);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private void insertTagMapping(long recordId, String tagText, long standardTagId) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long rawTagId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, recordId);
                ps.setString(2, tagText);
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                rawTagId = keys.getLong(1);
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_tag_mapping (raw_tag_id, standard_tag_id, mapped_by) VALUES (?, ?, 'AI')")) {
                ps.setLong(1, rawTagId);
                ps.setLong(2, standardTagId);
                ps.executeUpdate();
            }
        }
    }

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('ADJSNAPTEST000000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('ADJSNAPTEST000000001', ?, 'COMPLETED')",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps2.setLong(1, sessionId);
                    ps2.executeUpdate();
                    java.sql.ResultSet keys2 = ps2.getGeneratedKeys();
                    keys2.next();
                    return keys2.getLong(1);
                }
            }
        }
    }
}
