package com.jLu.controller;

// Implements: [AC-19][REQ-14] tasks.md T111 — 软件岗位 AI 协同占比环形图 API 测试
// spec.md#AC-19（环形图展示软件相关岗位中 AI 协同类占比；其他岗位不计入该图）、
// spec.md#术语表-软件岗位 AI 协同占比（环形图）=当期 AI 协同类软件岗位数 ÷ 当期全部软件岗位需求数量、
// spec.md#术语表-AI 协同岗位（JD 信息不足判断不出按非协同计，is_ai_collaborative NULL=未判定入非协同）、
// INV-01（重复/废弃/未发布不出现在任何统计）、INV-13（服务端出数，前端不重算）、INV-14（口径隔离）。
// 口径（2026-12-03 裁决）：分子=AI 协同且软件相关、分母=全部软件相关岗位（三类并集）；
// 与指标卡"分母=全部岗位"口径隔离（INV-14）；分母 0 → ratio=null（无匹配数据不算 0%，前端空态）。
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

class AiCollaborationControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private AiCollaborationController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "ai-collaboration-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "ai-collaboration-controller-test", new JdbcTransactionFactory(),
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
        controller = new AiCollaborationController(dashboardService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= Happy Path（AC-19/REQ-14/INV-14） =================

    @Test
    @DisplayName("[AC-19][INV-14] 分子=AI 协同且软件相关、分母=全部软件岗位；其他岗位不计入该图；与指标卡口径隔离")
    void ring_shouldUseSoftwareDenominator_isolatedFromMetricsCard() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "SOFTWARE_DEV", 1);
        insertRecord("乙公司", "算法工程师", "2026-11-02 10:00:00", "DATA_AI", 0);
        insertRecord("丙公司", "测试工程师", "2026-11-03 10:00:00", "TEST_OPS", null);
        // 其他岗位：一条 AI 协同 + 一条非协同（AC-19 其他岗位不计入该图）
        insertRecord("丁公司", "运营专员", "2026-11-04 10:00:00", "OTHER", 1);
        insertRecord("戊公司", "销售顾问", "2026-11-05 10:00:00", "OTHER", 0);

        ResponseEntity<?> response = controller.aiCollaboration(null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 软件三类并集=3：AI 协同 1（仅 SOFTWARE_DEV 且协同），非协同 2（含未判定 NULL 按非协同计）
        assertThat(body.path("collaborativeCount").asLong()).isEqualTo(1L);
        assertThat(body.path("nonCollaborativeCount").asLong()).isEqualTo(2L);
        assertThat(body.path("ratio").asText()).isEqualTo("33.33%");
        // INV-14 口径隔离：指标卡口径分子含 OTHER 协同岗、分母=全部岗位 → 2/5；环形图 1/3
        com.jLu.dto.AnalysisFilter noFilter = new com.jLu.dto.AnalysisFilter();
        long cardNumerator = session.getMapper(DashboardMetricsMapper.class).countAiCollaborative(noFilter);
        long cardDenominator = session.getMapper(FormalRecordQueryMapper.class).countFormal(noFilter);
        assertThat(cardNumerator).isEqualTo(2L);
        assertThat(cardDenominator).isEqualTo(5L);
    }

    @Test
    @DisplayName("[AC-19] 无软件岗位：无匹配数据不算 0%（ratio=null，前端空态）")
    void ring_noSoftwareJobs_shouldReturnNullRatioNotZeroPercent() throws Exception {
        insertRecord("丁公司", "运营专员", "2026-11-04 10:00:00", "OTHER", 1);
        insertRecord("戊公司", "销售顾问", "2026-11-05 10:00:00", "OTHER", 0);

        ResponseEntity<?> response = controller.aiCollaboration(null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("collaborativeCount").asLong()).isEqualTo(0L);
        assertThat(body.path("nonCollaborativeCount").asLong()).isEqualTo(0L);
        assertThat(body.path("ratio").isNull()).isTrue();
    }

    @Test
    @DisplayName("[plan.md#3.5] 响应结构与 contracts/ai-collaboration-ring.sample.json 同形（契约测试）")
    void ring_shouldMatchContractSampleShape() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "SOFTWARE_DEV", 1);
        insertRecord("乙公司", "算法工程师", "2026-11-02 10:00:00", "DATA_AI", 0);

        ResponseEntity<?> response = controller.aiCollaboration(null, null,
                null, null, null, null, 1L, "TEACHER");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "ai-collaboration-ring.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "ai-collaboration-ring.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[INV-01] 重复/废弃/未发布记录不进入环形图统计")
    void ring_shouldExcludeDuplicateDiscardedUnpublished() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "SOFTWARE_DEV", 1);
        insertRecord("乙公司", "前端开发", "2026-11-02 10:00:00", "SOFTWARE_DEV", 1);
        insertRecord("乙公司", "前端开发", "2026-11-03 10:00:00", "SOFTWARE_DEV", 1);
        insertRecord("丙公司", "测试工程师", "2026-11-04 10:00:00", "TEST_OPS", 0);
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("UPDATE raw_recruitment_record SET is_duplicate = 1 WHERE position_name = '前端开发' AND publish_time = '2026-11-02 10:00:00'");
            s.execute("UPDATE raw_recruitment_record SET is_discarded = 1 WHERE position_name = '前端开发' AND publish_time = '2026-11-03 10:00:00'");
        }

        ResponseEntity<?> response = controller.aiCollaboration(null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(body.path("collaborativeCount").asLong()).isEqualTo(1L);
        assertThat(body.path("nonCollaborativeCount").asLong()).isEqualTo(1L);
        assertThat(body.path("ratio").asText()).isEqualTo("50.00%");
    }

    // ================= Unhappy Path 与鉴权 =================

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员 403；审计员可查；非法 standardTagIds → 400")
    void ring_shouldEnforceRoleGateAndValidateFilter() {
        ResponseEntity<?> unauthenticated = controller.aiCollaboration(null, null,
                null, null, null, null, null, null);
        ResponseEntity<?> admin = controller.aiCollaboration(null, null,
                null, null, null, null, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.aiCollaboration(null, null,
                null, null, null, null, 1L, "AUDITOR");
        ResponseEntity<?> badTag = controller.aiCollaboration(null, null,
                null, null, null, java.util.Arrays.asList("not-a-number"), 1L, "DATA_ANALYST");

        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
        assertThat(badTag.getStatusCodeValue()).isEqualTo(400);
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

    private long insertRecord(String company, String job, String publishTime,
                              String softwareCategory, Integer aiCollaborative) throws Exception {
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
            ps.setString(8, "上海");
            ps.setInt(9, 1);
            ps.setInt(10, 0);
            ps.setInt(11, 0);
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
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('AIRINGTEST000000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('AIRINGTEST000000001', ?, 'COMPLETED')",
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
