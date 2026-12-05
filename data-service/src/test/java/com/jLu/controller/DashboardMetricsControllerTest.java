package com.jLu.controller;

// Implements: [REQ-10][AC-12][AC-13][AC-14][AC-15][AC-22] tasks.md T103/T104 — 看板四指标卡 API
// spec.md#AC-12（本期数量、同比和环比符合 REQ-17）、AC-13（去重标签数/新增数/课程未覆盖标签数/按月柱状图）、
// AC-14（AI 协同占比分母为全部岗位）、AC-15（企业去重/季度新增/覆盖城市/目标企业覆盖率）、
// AC-22（零基期展示本期值和"暂无对比"）；响应结构逐字段对齐 plan.md#3.5 DashboardMetrics
// 与 contracts/dashboard-metrics.sample.json（契约同形断言）。
// "课程未覆盖标签"口径（2026-12-03 用户裁决）：课程技能知识点关联的标准标签中未出现在筛选范围岗位数据中的数量；
// 课程服务不可用 → 显式 503，不以 0 冒充（plan.md#1.5）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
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
import static org.mockito.ArgumentMatchers.any;

class DashboardMetricsControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private CourseCoverageClient courseCoverageClient;
    private DashboardController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "dashboard-metrics-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "dashboard-metrics-controller-test", new JdbcTransactionFactory(),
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
            s.execute("DELETE FROM target_enterprise");
            s.execute("DELETE FROM skill_tag_mapping");
            s.execute("DELETE FROM raw_skill_tag");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        courseCoverageClient = Mockito.mock(CourseCoverageClient.class);
        // 默认覆盖快照：课程关联标签 C（不在岗位数据中），数据充分
        CourseCoverageSnapshot snapshot = new CourseCoverageSnapshot();
        snapshot.setCoveredTagIds(new ArrayList<String>());
        snapshot.setDataSufficient(true);
        Mockito.when(courseCoverageClient.getCoverage(any(CourseCoverageRequest.class))).thenReturn(snapshot);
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
                courseCoverageClient,
                userConfigClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")),
                QueryResultCacheStub.empty());
        controller = new DashboardController(dashboardService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= Happy Path：四指标卡口径（AC-12/13/14/15） =================

    @Test
    @DisplayName("[AC-12][AC-13][AC-14][AC-15] 四指标卡：本期数量、同比/环比、标签卡、AI 协同卡、企业卡符合 REQ-17 口径")
    void metrics_shouldComputeFourCards_withComparisonAndCoverageRate() throws Exception {
        long march1 = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        long march2 = insertRecord("乙公司", "前端开发", "2026-03-06 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        long march3 = insertRecord("丙公司", "测试工程师", "2026-03-07 10:00:00", "北京", 1, 0, 0, 0, "TEST_OPS");
        long feb = insertRecord("甲公司", "Java开发", "2026-02-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        long lastYear = insertRecord("甲公司", "Java开发", "2025-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        // 季度新增企业：丁公司最早发布于 2026 年 Q4（固定时钟 2026-12-03）
        insertRecord("丁公司", "Java开发", "2026-11-20 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        long tagA = insertStandardTag("大模型应用开发");
        long tagB = insertStandardTag("智能体开发");
        insertTagMapping(march1, "大模型应用开发", tagA);
        insertTagMapping(march2, "大模型应用开发", tagA);
        insertTagMapping(march3, "智能体开发", tagB);
        insertTagMapping(feb, "大模型应用开发", tagA);
        insertTagMapping(lastYear, "大模型应用开发", tagA);
        insertTarget("甲公司");
        insertTarget("未现公司");
        // 课程覆盖标签 C：不在岗位数据中 → 课程未覆盖标签数
        long tagC = insertStandardTag("RAG 工程");
        Mockito.when(courseCoverageClient.getCoverage(any(CourseCoverageRequest.class)))
                .thenReturn(coverageSnapshot(Arrays.asList(String.valueOf(tagB), String.valueOf(tagC))));

        ResponseEntity<?> response = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // AC-12：本期 3；去年同期 1 → 同比 +200.00%；上期（2026-01-29~2026-03-01）1 → 环比 +200.00%
        assertThat(body.path("jobDemandTotal").path("count").asLong()).isEqualTo(3L);
        assertThat(body.path("jobDemandTotal").path("yearOnYear").path("baseline").asText()).isEqualTo("1");
        assertThat(body.path("jobDemandTotal").path("yearOnYear").path("rate").asText()).isEqualTo("200.00%");
        assertThat(body.path("jobDemandTotal").path("yearOnYear").path("comparisonAvailable").asBoolean()).isTrue();
        assertThat(body.path("jobDemandTotal").path("monthOnMonth").path("rate").asText()).isEqualTo("200.00%");
        // AC-13：去重标签数=2（A/B 本期出现）；新增数=1（B 本期首次出现，A 于 2 月已出现）；
        // 课程未覆盖=1（课程关联 C 未出现在岗位数据）；按月=2026-03 去重 2
        assertThat(body.path("skillTags").path("distinctCount").asLong()).isEqualTo(2L);
        assertThat(body.path("skillTags").path("newCount").asLong()).isEqualTo(1L);
        assertThat(body.path("skillTags").path("courseUncoveredCount").asLong()).isEqualTo(1L);
        assertThat(body.path("skillTags").path("monthly")).hasSize(1);
        assertThat(body.path("skillTags").path("monthly").get(0).path("month").asText()).isEqualTo("2026-03");
        assertThat(body.path("skillTags").path("monthly").get(0).path("count").asLong()).isEqualTo(2L);
        // AC-14：分子=AI 协同 2、分母=全部岗位 3（INV-14 与环形图口径隔离）；PP=66.67%-100%=-33.33 个百分点
        assertThat(body.path("aiCollaboration").path("numerator").asLong()).isEqualTo(2L);
        assertThat(body.path("aiCollaboration").path("denominator").asLong()).isEqualTo(3L);
        assertThat(body.path("aiCollaboration").path("ratio").asText()).isEqualTo("66.67%");
        assertThat(body.path("aiCollaboration").path("ppToLastYear").asText()).isEqualTo("-33.33个百分点");
        assertThat(body.path("aiCollaboration").path("comparisonAvailable").asBoolean()).isTrue();
        // AC-15：企业精确去重 3、覆盖城市 2、Q4 新增企业 1、目标企业覆盖率=1/2
        assertThat(body.path("enterprises").path("distinctCount").asLong()).isEqualTo(3L);
        assertThat(body.path("enterprises").path("cityCount").asLong()).isEqualTo(2L);
        assertThat(body.path("enterprises").path("quarterlyNewCount").asLong()).isEqualTo(1L);
        assertThat(body.path("enterprises").path("targetCoverageRate").asText()).isEqualTo("50.00%");
        assertThat(body.path("enterprises").path("targetCoverageAvailable").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("[plan.md#3.5] 响应结构与 contracts/dashboard-metrics.sample.json 同形（契约测试）")
    void metrics_shouldMatchContractSampleShape() throws Exception {
        long march = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        // 可选字段（rate?/ppToLastYear?/targetCoverageRate?）需完整夹具取值，形状断言不放宽
        long lastYear = insertRecord("甲公司", "Java开发", "2025-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2026-01-10 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        long tagId = insertStandardTag("大模型应用开发");
        insertTagMapping(march, "大模型应用开发", tagId);
        insertTagMapping(lastYear, "大模型应用开发", tagId);
        insertTarget("甲公司");

        ResponseEntity<?> response = controller.metrics("2026-02-01", "2026-03-31",
                null, null, null, null, 1L, "TEACHER");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "dashboard-metrics.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "dashboard-metrics.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    // ================= Unhappy Path 与业务不变量 =================

    @Test
    @DisplayName("[AC-22][REQ-17] 零基期：去年同期为 0 时展示本期值和暂无对比，不给 rate/PP")
    void metrics_zeroBaseline_shouldShowCurrentValueAndNoComparison() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode yearOnYear = body.path("jobDemandTotal").path("yearOnYear");
        assertThat(yearOnYear.path("current").asText()).isEqualTo("1");
        assertThat(yearOnYear.path("comparisonAvailable").asBoolean()).isFalse();
        assertThat(yearOnYear.path("rate").isNull()).isTrue();
        assertThat(body.path("aiCollaboration").path("comparisonAvailable").asBoolean()).isFalse();
        assertThat(body.path("aiCollaboration").path("ppToLastYear").isNull()).isTrue();
    }

    @Test
    @DisplayName("[AC-15] 目标企业清单为空：显示暂无覆盖率（available=false 不给数值）")
    void metrics_emptyTargetList_shouldMarkCoverageUnavailable() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(body.path("enterprises").path("targetCoverageAvailable").asBoolean()).isFalse();
        assertThat(body.path("enterprises").path("targetCoverageRate").isNull()).isTrue();
    }

    @Test
    @DisplayName("[INV-01] 重复/废弃/未发布记录不进入任何指标卡统计")
    void metrics_shouldExcludeDuplicateDiscardedUnpublished_records() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("乙公司", "前端开发", "2026-03-06 10:00:00", "上海", 1, 1, 0, 1, "SOFTWARE_DEV");
        insertRecord("丙公司", "测试工程师", "2026-03-07 10:00:00", "上海", 1, 0, 1, 1, "TEST_OPS");
        insertRecord("丁公司", "Java开发", "2026-03-08 10:00:00", "上海", 0, 0, 0, 1, "SOFTWARE_DEV");

        ResponseEntity<?> response = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(body.path("jobDemandTotal").path("count").asLong()).isEqualTo(1L);
        assertThat(body.path("enterprises").path("distinctCount").asLong()).isEqualTo(1L);
        assertThat(body.path("aiCollaboration").path("denominator").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[plan.md#1.5] 课程服务不可用：显式 503，不以 0 冒充课程未覆盖标签数")
    void metrics_courseCoverageUnavailable_shouldFailExplicitlyWith503() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertStandardTag("大模型应用开发");
        Mockito.when(courseCoverageClient.getCoverage(any(CourseCoverageRequest.class)))
                .thenThrow(new RuntimeException("connect timeout"));

        ResponseEntity<?> response = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(503);
    }

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员数据范围为系统配置数据 → 403")
    void metrics_shouldEnforceRoleGate() throws Exception {
        ResponseEntity<?> unauthenticated = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, null, null);
        ResponseEntity<?> admin = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, null, 1L, "AUDITOR");

        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("[plan.md#3.3] 非法筛选参数：standardTagIds 非数字 → 400 显式拒绝")
    void metrics_invalidStandardTagIds_shouldReturn400() {
        ResponseEntity<?> response = controller.metrics("2026-03-01", "2026-03-31",
                null, null, null, Arrays.asList("not-a-number"), 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(400);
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

    private CourseCoverageSnapshot coverageSnapshot(List<String> coveredTagIds) {
        CourseCoverageSnapshot snapshot = new CourseCoverageSnapshot();
        snapshot.setCoveredTagIds(new ArrayList<>(coveredTagIds));
        snapshot.setDataSufficient(true);
        return snapshot;
    }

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

    private long insertStandardTag(String tagName) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM skill_tag_category WHERE category_name = 'AI 工程'")) {
                java.sql.ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    categoryId = rs.getLong(1);
                } else {
                    try (PreparedStatement ins = c.prepareStatement(
                            "INSERT INTO skill_tag_category (category_name) VALUES ('AI 工程')",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ins.executeUpdate();
                        java.sql.ResultSet keys = ins.getGeneratedKeys();
                        keys.next();
                        categoryId = keys.getLong(1);
                    }
                }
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

    private void insertTarget(String enterpriseName) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO target_enterprise (enterprise_name, source, status) VALUES (?, 'MANUAL', 'ACTIVE')")) {
            ps.setString(1, enterpriseName);
            ps.executeUpdate();
        }
    }

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('DASHCTRLTEST00000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('DASHCTRLTEST00000001', ?, 'COMPLETED')",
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
