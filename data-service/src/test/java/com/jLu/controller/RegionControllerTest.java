package com.jLu.controller;

// Implements: [REQ-13][AC-18] tasks.md T109 — 区域对比 API 测试
// spec.md#REQ-13/AC-18（按城市汇总→排序展示；本地样本、长三角区域样本、公开统计三范围标识；
// 不渲染地图；城市岗位数量极差=最大值-最小值，不展示倍数）、plan.md#B-04（长三角城市清单存 user_db.sys_region_city）、
// INV-01（重复/废弃/未发布不出现在任何统计）、INV-15/16（授权）。
// 口径（2026-12-03 裁决）：样本城市归属 本校=city==schoolCity、长三角=city∈清单、公开=全部；
// 视图=regions（3 行 本校/长三角/公开，count）+ cities（city/count/local/yangtzeDelta）+
// regionExtremum（城市计数 max−min，spec 术语表口径）+ schoolCityConfigured；
// 未配置本地城市 → 409 明确提示不猜测（T109 完成判据）；远程不可用 → 503 显式失败（T110 完成判据）；
// 空结果返回有效结构（空数组）。视图字段布局自裁定型（tasks.md 未列契约，仍建 contracts/region-comparison.sample.json）。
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

class RegionControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private UserConfigClient userConfigClient;
    private RegionController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "region-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "region-controller-test", new JdbcTransactionFactory(),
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
        userConfigClient = Mockito.mock(UserConfigClient.class);
        DashboardService dashboardService = new DashboardService(
                session.getMapper(FormalRecordQueryMapper.class),
                session.getMapper(DashboardMetricsMapper.class),
                session.getMapper(TargetEnterpriseMapper.class),
                session.getMapper(StandardSkillTagMapper.class),
                Mockito.mock(CourseCoverageClient.class),
                userConfigClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")),
                QueryResultCacheStub.empty());
        controller = new RegionController(dashboardService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    private void givenConfigs(String schoolCity, boolean schoolCityConfigured, List<String> regionCities) {
        SchoolCityConfigView school = new SchoolCityConfigView();
        school.setKey("school-city");
        school.setConfigured(schoolCityConfigured);
        school.setValue(schoolCity);
        school.setVersion(1L);
        RegionCitiesConfigView regions = new RegionCitiesConfigView();
        regions.setKey("region-cities");
        regions.setConfigured(Boolean.TRUE);
        regions.setValue(regionCities);
        regions.setVersion(1L);
        Mockito.when(userConfigClient.getSchoolCity()).thenReturn(school);
        Mockito.when(userConfigClient.getRegionCities()).thenReturn(regions);
    }

    // ================= Happy Path（AC-18/REQ-13） =================

    @Test
    @DisplayName("[AC-18][REQ-13] 城市岗位数、本地标签、区域归属、极差=最大值-最小值（不展示倍数）")
    void regions_shouldAggregateByCity_withLocalAndDeltaFlagsAndExtremum() throws Exception {
        givenConfigs("上海", true, Arrays.asList("上海", "苏州"));
        insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "上海", 1, 0, 0);
        insertRecord("乙公司", "前端开发", "2026-11-02 10:00:00", "上海", 1, 0, 0);
        insertRecord("甲公司", "测试工程师", "2026-11-03 10:00:00", "上海", 1, 0, 0);
        insertRecord("丙公司", "Java开发", "2026-11-04 10:00:00", "苏州", 1, 0, 0);
        insertRecord("丁公司", "算法工程师", "2026-11-05 10:00:00", "苏州", 1, 0, 0);
        insertRecord("戊公司", "运营专员", "2026-11-06 10:00:00", "北京", 1, 0, 0);

        ResponseEntity<?> response = controller.regions(null, null,
                null, null, null, null, 1L, "PROGRAM_DIRECTOR");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("schoolCityConfigured").asBoolean()).isTrue();
        // 三范围（可重叠）：本校=city==上海 → 3；长三角=上海+苏州 → 5；公开=全部 → 6
        JsonNode regions = body.path("regions");
        assertThat(regions).hasSize(3);
        assertThat(regions.get(0).path("name").asText()).isEqualTo("本校");
        assertThat(regions.get(0).path("count").asLong()).isEqualTo(3L);
        assertThat(regions.get(1).path("name").asText()).isEqualTo("长三角");
        assertThat(regions.get(1).path("count").asLong()).isEqualTo(5L);
        assertThat(regions.get(2).path("name").asText()).isEqualTo("公开");
        assertThat(regions.get(2).path("count").asLong()).isEqualTo(6L);
        // 城市行按岗位数降序；本地/长三角标签
        JsonNode cities = body.path("cities");
        assertThat(cities).hasSize(3);
        assertThat(cities.get(0).path("city").asText()).isEqualTo("上海");
        assertThat(cities.get(0).path("count").asLong()).isEqualTo(3L);
        assertThat(cities.get(0).path("local").asBoolean()).isTrue();
        assertThat(cities.get(0).path("yangtzeDelta").asBoolean()).isTrue();
        assertThat(cities.get(1).path("city").asText()).isEqualTo("苏州");
        assertThat(cities.get(1).path("local").asBoolean()).isFalse();
        assertThat(cities.get(1).path("yangtzeDelta").asBoolean()).isTrue();
        assertThat(cities.get(2).path("city").asText()).isEqualTo("北京");
        assertThat(cities.get(2).path("yangtzeDelta").asBoolean()).isFalse();
        // 极差=3-1=2（spec 术语表-区域极差；不展示倍数）
        assertThat(body.path("regionExtremum").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[plan.md#3.5] 响应结构与 contracts/region-comparison.sample.json 同形（契约测试，不展示倍数）")
    void regions_shouldMatchContractSampleShape() throws Exception {
        givenConfigs("上海", true, Arrays.asList("上海", "苏州"));
        insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "上海", 1, 0, 0);
        insertRecord("乙公司", "前端开发", "2026-11-02 10:00:00", "上海", 1, 0, 0);
        insertRecord("丙公司", "Java开发", "2026-11-04 10:00:00", "苏州", 1, 0, 0);
        insertRecord("戊公司", "运营专员", "2026-11-06 10:00:00", "北京", 1, 0, 0);

        // 数据范围接线（[REQ-02] [AC-03]）：契约形状断言不涉数据范围，改用不限城市角色（教师=本校过滤见 DataScopeIntegrationTest）
        ResponseEntity<?> response = controller.regions(null, null,
                null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "region-comparison.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "region-comparison.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("空结果返回有效结构（空数组）：cities 为空数组、regions 仍 3 行、极差为空态不冒充 0")
    void regions_emptyResult_shouldReturnValidStructure() throws Exception {
        givenConfigs("上海", true, Arrays.asList("上海", "苏州"));

        ResponseEntity<?> response = controller.regions(null, null,
                null, null, null, null, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("cities").isArray()).isTrue();
        assertThat(body.path("cities")).hasSize(0);
        assertThat(body.path("regions")).hasSize(3);
        assertThat(body.path("regions").get(2).path("count").asLong()).isEqualTo(0L);
        assertThat(body.path("regionExtremum").isNull()).isTrue();
    }

    // ================= Unhappy Path 与鉴权 =================

    @Test
    @DisplayName("[T109 完成判据][REQ-13] 学校城市未配置 → 409 明确提示，不猜测本地城市")
    void regions_schoolCityUnconfigured_shouldReturn409WithoutGuessing() throws Exception {
        givenConfigs(null, false, Arrays.asList("上海", "苏州"));
        insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "上海", 1, 0, 0);

        ResponseEntity<?> response = controller.regions(null, null,
                null, null, null, null, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(body.path("message").asText()).contains("学校所在城市");
    }

    @Test
    @DisplayName("[T110 完成判据] 用户服务不可用 → 503 显式失败，不猜默认城市")
    void regions_userServiceUnavailable_shouldReturn503() {
        givenConfigs("上海", true, Arrays.asList("上海", "苏州"));
        Mockito.when(userConfigClient.getSchoolCity()).thenThrow(new RuntimeException("connect refused"));

        ResponseEntity<?> response = controller.regions(null, null,
                null, null, null, null, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(503);
        assertThat(body.path("message").asText()).contains("connect refused");
    }

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员 403；审计员可查；非法 standardTagIds → 400")
    void regions_shouldEnforceRoleGateAndValidateFilter() {
        givenConfigs("上海", true, Arrays.asList("上海"));
        ResponseEntity<?> unauthenticated = controller.regions(null, null,
                null, null, null, null, null, null);
        ResponseEntity<?> admin = controller.regions(null, null,
                null, null, null, null, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.regions(null, null,
                null, null, null, null, 1L, "AUDITOR");
        ResponseEntity<?> badTag = controller.regions(null, null,
                null, null, null, Arrays.asList("not-a-number"), 1L, "DATA_ANALYST");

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

    private long insertRecord(String company, String job, String publishTime, String city,
                              int isFormal, int isDuplicate, int isDiscarded) throws Exception {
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
            ps.setObject(12, 1);
            ps.setString(13, "SOFTWARE_DEV");
            ps.executeUpdate();
            java.sql.ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('REGIONCTRLTEST00001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('REGIONCTRLTEST00001', ?, 'COMPLETED')",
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
