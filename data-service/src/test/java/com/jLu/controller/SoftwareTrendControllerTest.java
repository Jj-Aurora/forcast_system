package com.jLu.controller;

// Implements: [REQ-11][AC-16][AC-22] tasks.md T105 — 软件岗位趋势 API 测试
// spec.md#REQ-11（近 3/12 个月、按发布时间逐月、悬浮上月新增与环比、底部三类总量及同比；
// 软件研发/数据与 AI/测试运维三类并集为软件相关岗位，其他岗位不进入该趋势）、
// spec.md#AC-16（缺发布时间记录不进入趋势，但可进入其他适用统计并标记缺失）、
// spec.md#术语表-软件相关岗位、INV-01（重复/废弃/未发布不出现在任何统计）、INV-13（服务端出数）。
// 口径（2026-12-03 裁决）：按月聚合 softwareCount/otherCount/softwareRatio；软件相关=software_category
// ∈ {SOFTWARE_DEV, DATA_AI, TEST_OPS}（勿混 AI_COLLABORATIVE）；months 仅 3/12（REQ-11 近 3/12 个月），
// 窗口=近 N 个自然月（含当前时钟月，自裁）；同比基期=去年同区间（口径 1）；月环比=相邻自然月软件岗位数环比。
// 缺发布时间记录不进趋势桶，仅以 missingPublishTimeCount 标记（自裁：仅统计软件相关人群，其他岗位不进入该趋势）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.mapper.DashboardMetricsMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.DashboardService;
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
import org.mockito.Mockito;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SoftwareTrendControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private SoftwareTrendController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "software-trend-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "software-trend-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(FormalRecordQueryMapper.class);
        configuration.addMapper(DashboardMetricsMapper.class);
        configuration.addMapper(TargetEnterpriseMapper.class);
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
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        // 数据范围配置（[REQ-02] [AC-03]）：本校=上海（夹具记录城市均为上海，范围过滤不改变既有口径数值）
        UserConfigClient userConfigClient = Mockito.mock(UserConfigClient.class);
        SchoolCityConfigView school = new SchoolCityConfigView();
        school.setKey("school-city");
        school.setConfigured(Boolean.TRUE);
        school.setValue("上海");
        RegionCitiesConfigView regions = new RegionCitiesConfigView();
        regions.setKey("region-cities");
        regions.setConfigured(Boolean.TRUE);
        regions.setValue(Arrays.asList("上海", "苏州"));
        Mockito.when(userConfigClient.getSchoolCity()).thenReturn(school);
        Mockito.when(userConfigClient.getRegionCities()).thenReturn(regions);
        DashboardService dashboardService = new DashboardService(
                session.getMapper(FormalRecordQueryMapper.class),
                session.getMapper(DashboardMetricsMapper.class),
                session.getMapper(TargetEnterpriseMapper.class),
                session.getMapper(StandardSkillTagMapper.class),
                Mockito.mock(CourseCoverageClient.class),
                userConfigClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")),
                QueryResultCacheStub.empty());
        controller = new SoftwareTrendController(dashboardService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= Happy Path（AC-16/REQ-11） =================

    @Test
    @DisplayName("[AC-16][REQ-11] 近 3 个月：按发布时间逐月 softwareCount/otherCount/softwareRatio、悬浮上月新增与环比、底部三类总量及同比")
    void trend_shouldAggregateMonthlySoftwareCounts_withMoMAndCategoryYoY() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-09-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2026-10-10 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("乙公司", "前端开发", "2026-10-11 10:00:00", "上海", 1, 0, 0, 0, "SOFTWARE_DEV");
        insertRecord("丙公司", "运营专员", "2026-10-15 10:00:00", "北京", 1, 0, 0, 0, "OTHER");
        insertRecord("甲公司", "算法工程师", "2026-11-05 10:00:00", "上海", 1, 0, 0, 1, "DATA_AI");
        insertRecord("乙公司", "测试工程师", "2026-11-06 10:00:00", "上海", 1, 0, 0, 0, "TEST_OPS");
        insertRecord("甲公司", "Java开发", "2026-12-01 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        // 去年同区间（同比基期，口径 1：各减 1 年）
        insertRecord("甲公司", "Java开发", "2025-10-10 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "算法工程师", "2025-11-05 10:00:00", "上海", 1, 0, 0, 1, "DATA_AI");
        insertRecord("乙公司", "算法工程师", "2025-11-06 10:00:00", "上海", 1, 0, 0, 1, "DATA_AI");
        insertRecord("乙公司", "测试工程师", "2025-12-01 10:00:00", "上海", 1, 0, 0, 0, "TEST_OPS");

        ResponseEntity<?> response = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode monthly = body.path("monthly");
        assertThat(monthly).hasSize(3);
        // 2026-10：软件 2（三类并集）、其他 1、占比 2/3；上月（09）软件 1 → 环比 +100.00%
        assertThat(monthly.get(0).path("month").asText()).isEqualTo("2026-10");
        assertThat(monthly.get(0).path("softwareCount").asLong()).isEqualTo(2L);
        assertThat(monthly.get(0).path("otherCount").asLong()).isEqualTo(1L);
        assertThat(monthly.get(0).path("softwareRatio").asText()).isEqualTo("66.67%");
        assertThat(monthly.get(0).path("monthOnMonth").path("baseline").asText()).isEqualTo("1");
        assertThat(monthly.get(0).path("monthOnMonth").path("rate").asText()).isEqualTo("100.00%");
        // 2026-11：软件 2、其他 0；上月 2 → 环比 0.00%
        assertThat(monthly.get(1).path("month").asText()).isEqualTo("2026-11");
        assertThat(monthly.get(1).path("softwareCount").asLong()).isEqualTo(2L);
        assertThat(monthly.get(1).path("softwareRatio").asText()).isEqualTo("100.00%");
        assertThat(monthly.get(1).path("monthOnMonth").path("rate").asText()).isEqualTo("0.00%");
        // 2026-12：软件 1；上月 2 → 环比 -50.00%
        assertThat(monthly.get(2).path("month").asText()).isEqualTo("2026-12");
        assertThat(monthly.get(2).path("softwareCount").asLong()).isEqualTo(1L);
        assertThat(monthly.get(2).path("monthOnMonth").path("rate").asText()).isEqualTo("-50.00%");
        assertThat(monthly.get(2).path("monthOnMonth").path("comparisonAvailable").asBoolean()).isTrue();
        // 底部三类总量及同比（基期=去年同区间）
        JsonNode totals = body.path("categoryTotals");
        assertThat(totals).hasSize(3);
        assertThat(totals.get(0).path("category").asText()).isEqualTo("SOFTWARE_DEV");
        assertThat(totals.get(0).path("count").asLong()).isEqualTo(3L);
        assertThat(totals.get(0).path("yearOnYear").path("baseline").asText()).isEqualTo("1");
        assertThat(totals.get(0).path("yearOnYear").path("rate").asText()).isEqualTo("200.00%");
        assertThat(totals.get(1).path("category").asText()).isEqualTo("DATA_AI");
        assertThat(totals.get(1).path("count").asLong()).isEqualTo(1L);
        assertThat(totals.get(1).path("yearOnYear").path("rate").asText()).isEqualTo("-50.00%");
        assertThat(totals.get(2).path("category").asText()).isEqualTo("TEST_OPS");
        assertThat(totals.get(2).path("count").asLong()).isEqualTo(1L);
        assertThat(totals.get(2).path("yearOnYear").path("rate").asText()).isEqualTo("0.00%");
        assertThat(body.path("missingPublishTimeCount").asLong()).isEqualTo(0L);
    }

    @Test
    @DisplayName("[AC-16] 缺发布时间记录不进入趋势，但标记缺失（missingPublishTimeCount）")
    void trend_missingPublishTime_excludedFromTrendButMarked() throws Exception {
        insertRecord("甲公司", "Java开发", null, "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("乙公司", "前端开发", "2026-11-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("missingPublishTimeCount").asLong()).isEqualTo(1L);
        JsonNode monthly = body.path("monthly");
        assertThat(monthly).hasSize(3);
        assertThat(monthly.get(0).path("softwareCount").asLong()).isEqualTo(0L);
        assertThat(monthly.get(1).path("softwareCount").asLong()).isEqualTo(1L);
        assertThat(monthly.get(2).path("softwareCount").asLong()).isEqualTo(0L);
    }

    @Test
    @DisplayName("[T106 完成判据][REQ-11] 其他岗位不进入该趋势：OTHER 不影响软件计数、月环比与三类总量")
    void trend_otherJobs_shouldNotEnterSoftwareTrend() throws Exception {
        insertRecord("丙公司", "运营专员", "2026-11-05 10:00:00", "北京", 1, 0, 0, 1, "OTHER");
        insertRecord("丁公司", "销售顾问", "2026-11-06 10:00:00", "北京", 1, 0, 0, 0, "OTHER");
        insertRecord("甲公司", "Java开发", "2026-11-07 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2026-12-01 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode monthly = body.path("monthly");
        // 11 月：软件 1（不含两条 OTHER）、其他 2；12 月环比基数=11 月软件数 1（不被 OTHER 放大）
        assertThat(monthly.get(1).path("softwareCount").asLong()).isEqualTo(1L);
        assertThat(monthly.get(1).path("otherCount").asLong()).isEqualTo(2L);
        assertThat(monthly.get(2).path("monthOnMonth").path("baseline").asText()).isEqualTo("1");
        assertThat(monthly.get(2).path("monthOnMonth").path("rate").asText()).isEqualTo("0.00%");
        // 三类总量不含 OTHER
        JsonNode totals = body.path("categoryTotals");
        long sum = 0;
        for (int i = 0; i < totals.size(); i++) {
            sum += totals.get(i).path("count").asLong();
        }
        assertThat(sum).isEqualTo(2L);
    }

    @Test
    @DisplayName("[AC-22][REQ-17] 零基期：上月为 0 或去年同区间为 0 时展示本期值和暂无对比，不给 rate")
    void trend_zeroBaseline_shouldShowCurrentValueAndNoComparison() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-12-01 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode monthly = body.path("monthly");
        JsonNode firstMonth = monthly.get(0);
        assertThat(firstMonth.path("softwareRatio").isNull()).isTrue();
        assertThat(firstMonth.path("monthOnMonth").path("current").asText()).isEqualTo("0");
        assertThat(firstMonth.path("monthOnMonth").path("baseline").asText()).isEqualTo("0");
        assertThat(firstMonth.path("monthOnMonth").path("rate").isNull()).isTrue();
        assertThat(firstMonth.path("monthOnMonth").path("comparisonAvailable").asBoolean()).isFalse();
        JsonNode dec = monthly.get(2);
        assertThat(dec.path("monthOnMonth").path("rate").isNull()).isTrue();
        assertThat(dec.path("monthOnMonth").path("comparisonAvailable").asBoolean()).isFalse();
        JsonNode totals = body.path("categoryTotals");
        assertThat(totals.get(0).path("count").asLong()).isEqualTo(1L);
        assertThat(totals.get(0).path("yearOnYear").path("rate").isNull()).isTrue();
        assertThat(totals.get(0).path("yearOnYear").path("comparisonAvailable").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("[INV-01] 重复/废弃/未发布记录不进入趋势统计")
    void trend_shouldExcludeDuplicateDiscardedUnpublished() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-11-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("乙公司", "前端开发", "2026-11-06 10:00:00", "上海", 1, 1, 0, 1, "SOFTWARE_DEV");
        insertRecord("丙公司", "测试工程师", "2026-11-07 10:00:00", "上海", 1, 0, 1, 1, "TEST_OPS");
        insertRecord("丁公司", "Java开发", "2026-11-08 10:00:00", "上海", 0, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode monthly = body.path("monthly");
        assertThat(monthly.get(1).path("softwareCount").asLong()).isEqualTo(1L);
        assertThat(body.path("categoryTotals").get(0).path("count").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[plan.md#3.5] 响应结构与 contracts/software-trend-view.sample.json 同形（契约测试）")
    void trend_shouldMatchContractSampleShape() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-09-10 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2026-10-10 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("丙公司", "运营专员", "2026-10-11 10:00:00", "北京", 1, 0, 0, 0, "OTHER");
        insertRecord("甲公司", "算法工程师", "2026-11-10 10:00:00", "上海", 1, 0, 0, 1, "DATA_AI");
        insertRecord("乙公司", "测试工程师", "2026-12-10 10:00:00", "上海", 1, 0, 0, 1, "TEST_OPS");
        // 去年同区间三类均有数据 → 同比 rate 非空，形状断言不放宽
        insertRecord("甲公司", "Java开发", "2025-10-01 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "算法工程师", "2025-11-01 10:00:00", "上海", 1, 0, 0, 1, "DATA_AI");
        insertRecord("乙公司", "测试工程师", "2025-12-01 10:00:00", "上海", 1, 0, 0, 1, "TEST_OPS");

        ResponseEntity<?> response = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "TEACHER");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "software-trend-view.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "software-trend-view.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    // ================= Unhappy Path 与鉴权 =================

    @Test
    @DisplayName("[plan.md#3.3] months 非法（非 3/12 或缺失）→ 400 显式拒绝")
    void trend_invalidMonths_shouldReturn400() {
        ResponseEntity<?> six = controller.softwareTrend("6", null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        ResponseEntity<?> missing = controller.softwareTrend(null, null, null,
                null, null, null, null, 1L, "DATA_ANALYST");

        assertThat(six.getStatusCodeValue()).isEqualTo(400);
        assertThat(missing.getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员数据范围为系统配置数据 → 403；审计员可查")
    void trend_shouldEnforceRoleGate() throws Exception {
        ResponseEntity<?> unauthenticated = controller.softwareTrend("3", null, null,
                null, null, null, null, null, null);
        ResponseEntity<?> admin = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.softwareTrend("3", null, null,
                null, null, null, null, 1L, "AUDITOR");

        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
    }

    // ================= 契约同形断言工具 =================

    private static void assertSameShape(JsonNode expected, JsonNode actual) {
        assertThat(actual.getNodeType()).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            List<String> expectedNames = new ArrayList<>();
            expected.fieldNames().forEachRemaining(expectedNames::add);
            List<String> actualNames = new ArrayList<>();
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

    // ================= 夹具 =================

    private long insertRecord(String company, String job, String publishTime, String city,
                              int isFormal, int isDuplicate, int isDiscarded, Integer aiCollaborative,
                              String softwareCategory) throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask();
        }
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, publish_time, city, is_formal, is_duplicate, "
                             + "is_discarded, is_ai_collaborative, software_category) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, fixtureTaskId);
            ps.setInt(2, 1);
            ps.setString(3, company);
            ps.setString(4, company);
            ps.setString(5, job);
            ps.setString(6, job);
            ps.setString(7, publishTime);
            ps.setString(8, city);
            ps.setInt(9, isFormal);
            ps.setInt(10, isDuplicate);
            ps.setInt(11, isDiscarded);
            if (aiCollaborative == null) {
                ps.setObject(12, null);
            } else {
                ps.setInt(12, aiCollaborative);
            }
            ps.setString(13, softwareCategory);
            ps.executeUpdate();
            java.sql.ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('TRENDCTRLTEST000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('TRENDCTRLTEST000001', ?, 'COMPLETED')",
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
