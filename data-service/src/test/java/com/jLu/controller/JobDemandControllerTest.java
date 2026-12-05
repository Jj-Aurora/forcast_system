package com.jLu.controller;

// Implements: [REQ-15][AC-20][AC-22][AC-16][INV-01] tasks.md T113 — 岗位需求明细 API 测试
// spec.md#REQ-15（查看不同岗位的需求数量和同比）、spec.md#AC-20（按精确分组后的岗位数量降序展示并给出同比，
// 不进行同义合并或别名归并，不出现紧缺指数或状态）、spec.md#AC-22（零基期展示本期数量和"暂无对比"）、
// spec.md#AC-16（缺发布时间记录不进期间统计，但可进入其他适用统计）。
// 响应结构逐字段对齐 contracts/job-demand-view.sample.json（契约同形断言）。
// 口径（tasks.md T113 与已定口径裁决）：岗位名称仅基础清洗精确分组（不合并同义/别名）、降序 + 名称升序稳定分页；
// count=命中记录数（非招聘人数）、total=企业命中数（组内去重企业数）、latest=最新发布时间；
// 分页 page/size（size 默认 10），totalCount=查询命中记录总数（不是页大小），hasMore=还有下一页（jobs 为当前页条目）；
// 期间 from 含、to 不含（服务层归一化）；同比基期=去年同区间（REQ-17）。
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

class JobDemandControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private JobDemandController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "job-demand-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "job-demand-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(FormalRecordQueryMapper.class);
        configuration.addMapper(DashboardMetricsMapper.class);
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
                Mockito.mock(TargetEnterpriseMapper.class),
                Mockito.mock(StandardSkillTagMapper.class),
                Mockito.mock(CourseCoverageClient.class),
                userConfigClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")),
                QueryResultCacheStub.empty());
        controller = new JobDemandController(dashboardService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= Happy Path：精确分组、降序、同比（AC-20/REQ-15） =================

    @Test
    @DisplayName("[REQ-15][AC-20] 岗位需求明细：岗位名精确分组、数量降序、稳定次级排序、同比与最新发布时间")
    void jobs_shouldGroupByCleanedJobName_descWithStableTieBreak_andYearOnYear() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", "上海");
        insertRecord("乙公司", "Java开发", "2026-03-07 10:00:00", "上海");
        insertRecord("甲公司", "Alpha开发", "2026-03-05 10:00:00", "北京");
        insertRecord("乙公司", "Beta开发", "2026-03-06 10:00:00", "北京");
        // 去年同区间基期：Java开发 2 条（同比 50.00%）；Alpha/Beta 无基期（零基期 AC-22）
        insertRecord("甲公司", "Java开发", "2025-03-05 10:00:00", "上海");
        insertRecord("丙公司", "Java开发", "2025-03-06 10:00:00", "上海");

        ResponseEntity<?> response = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode jobs = body.path("jobs");
        assertThat(jobs).hasSize(3);
        // count 降序；同分（Alpha/Beta 各 1）按名称升序稳定排序（T114 完成判据）
        assertThat(jobs.get(0).path("name").asText()).isEqualTo("Java开发");
        assertThat(jobs.get(1).path("name").asText()).isEqualTo("Alpha开发");
        assertThat(jobs.get(2).path("name").asText()).isEqualTo("Beta开发");
        // count=命中记录数（非招聘人数）；total=企业命中数（甲/乙去重 2）；latest=最新发布时间
        assertThat(jobs.get(0).path("count").asLong()).isEqualTo(3L);
        assertThat(jobs.get(0).path("total").asLong()).isEqualTo(2L);
        assertThat(jobs.get(0).path("latest").asText()).isEqualTo("2026-03-07 10:00:00");
        // 同比：3 vs 去年同区间 2 → +50.00%（REQ-17）
        assertThat(jobs.get(0).path("yearOnYear").path("current").asText()).isEqualTo("3");
        assertThat(jobs.get(0).path("yearOnYear").path("baseline").asText()).isEqualTo("2");
        assertThat(jobs.get(0).path("yearOnYear").path("rate").asText()).isEqualTo("50.00%");
        assertThat(jobs.get(0).path("yearOnYear").path("comparisonAvailable").asBoolean()).isTrue();
        // totalCount=查询命中记录总数（5，不是页大小）；1 页装下 → 无下一页
        assertThat(body.path("totalCount").asLong()).isEqualTo(5L);
        assertThat(body.path("hasMore").asBoolean()).isFalse();
        assertThat(body.path("page").asInt()).isEqualTo(1);
        assertThat(body.path("size").asInt()).isEqualTo(10);
    }

    @Test
    @DisplayName("[plan.md#3.5] 响应结构与 contracts/job-demand-view.sample.json 同形（契约测试）")
    void jobs_shouldMatchContractSampleShape() throws Exception {
        // 可选字段（total?/latest?/rate?）需完整夹具取值，形状断言不放宽
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", "上海");
        insertRecord("乙公司", "Java开发", "2026-03-07 10:00:00", "上海");
        insertRecord("甲公司", "Java开发", "2025-03-05 10:00:00", "上海");
        insertRecord("丙公司", "Java开发", "2025-03-06 10:00:00", "上海");

        ResponseEntity<?> response = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "TEACHER");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "job-demand-view.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "job-demand-view.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    // ================= Unhappy Path 与业务不变量 =================

    @Test
    @DisplayName("[AC-22][REQ-17] 零基期：去年同期为 0 时展示本期数量和暂无对比，不给 rate")
    void jobs_zeroBaseline_shouldShowCurrentCountAndNoComparison() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");

        ResponseEntity<?> response = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode yearOnYear = body.path("jobs").get(0).path("yearOnYear");
        assertThat(yearOnYear.path("current").asText()).isEqualTo("1");
        assertThat(yearOnYear.path("baseline").asText()).isEqualTo("0");
        assertThat(yearOnYear.path("comparisonAvailable").asBoolean()).isFalse();
        assertThat(yearOnYear.path("rate").isNull()).isTrue();
    }

    @Test
    @DisplayName("[REQ-15][AC-20] 分页稳定排序：跨页不重不漏、totalCount=命中记录总数、hasMore 标记下一页")
    void jobs_shouldPaginateStably_withHitTotalCountAndHasMore() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", "上海");
        insertRecord("乙公司", "Java开发", "2026-03-07 10:00:00", "上海");
        insertRecord("甲公司", "Alpha开发", "2026-03-05 10:00:00", "北京");
        insertRecord("乙公司", "Alpha开发", "2026-03-06 10:00:00", "北京");
        insertRecord("甲公司", "Beta开发", "2026-03-05 10:00:00", "北京");
        insertRecord("乙公司", "Beta开发", "2026-03-06 10:00:00", "北京");
        insertRecord("甲公司", "Gamma开发", "2026-03-07 10:00:00", "广州");

        ResponseEntity<?> first = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 2, 1L, "DATA_ANALYST");
        ResponseEntity<?> second = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 2, 2, 1L, "DATA_ANALYST");
        ResponseEntity<?> firstAgain = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 2, 1L, "DATA_ANALYST");
        JsonNode page1 = OBJECT_MAPPER.valueToTree(first.getBody());
        JsonNode page2 = OBJECT_MAPPER.valueToTree(second.getBody());

        // 同分稳定排序：Alpha(2)/Beta(2) 跨页边界不重不漏；重复请求顺序一致（T114 分页稳定排序）
        assertThat(page1.path("jobs").get(0).path("name").asText()).isEqualTo("Java开发");
        assertThat(page1.path("jobs").get(1).path("name").asText()).isEqualTo("Alpha开发");
        assertThat(page2.path("jobs").get(0).path("name").asText()).isEqualTo("Beta开发");
        assertThat(page2.path("jobs").get(1).path("name").asText()).isEqualTo("Gamma开发");
        JsonNode firstNames = OBJECT_MAPPER.valueToTree(firstAgain.getBody()).path("jobs");
        assertThat(firstNames.get(0).path("name").asText()).isEqualTo("Java开发");
        assertThat(firstNames.get(1).path("name").asText()).isEqualTo("Alpha开发");
        // totalCount=查询命中记录总数（8 条记录，不是页大小 2 也不是岗位行数 4）
        assertThat(page1.path("totalCount").asLong()).isEqualTo(8L);
        assertThat(page2.path("totalCount").asLong()).isEqualTo(8L);
        assertThat(page1.path("hasMore").asBoolean()).isTrue();
        assertThat(page2.path("hasMore").asBoolean()).isFalse();
        assertThat(page2.path("page").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("[AC-20] 负向断言：同义岗位不合并/不建别名，响应不出现紧缺指数或紧缺状态字段")
    void jobs_shouldNotMergeSynonymsOrExposeShortageFields() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("乙公司", "后端开发", "2026-03-06 10:00:00", "上海");

        ResponseEntity<?> response = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        JsonNode jobs = body.path("jobs");

        // 不进行同义合并或别名归并："Java开发"与"后端开发"保持各自独立分组
        assertThat(jobs).hasSize(2);
        assertThat(jobs.get(0).path("name").asText()).isEqualTo("Java开发");
        assertThat(jobs.get(0).path("count").asLong()).isEqualTo(1L);
        assertThat(jobs.get(1).path("name").asText()).isEqualTo("后端开发");
        // 不出现紧缺指数或紧缺状态（spec.md#REQ-15 负向断言）
        for (int i = 0; i < jobs.size(); i++) {
            List<String> fields = new ArrayList<String>();
            jobs.get(i).fieldNames().forEachRemaining(fields::add);
            assertThat(fields).noneMatch(name ->
                    name.contains("紧缺") || name.toLowerCase().contains("shortage")
                            || name.toLowerCase().contains("tightness"));
        }
    }

    @Test
    @DisplayName("[AC-16] 缺发布时间记录：不进期间统计，可进其他适用统计（无时间范围时计入）")
    void jobs_missingPublishTime_shouldEnterNonPeriodStatsButNotPeriodStats() throws Exception {
        insertRecord("甲公司", "Java开发", null, "上海");
        insertRecord("乙公司", "Java开发", "2026-03-05 10:00:00", "上海");

        ResponseEntity<?> inPeriod = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        ResponseEntity<?> allHistory = controller.jobs(null, null,
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode periodBody = OBJECT_MAPPER.valueToTree(inPeriod.getBody());
        JsonNode allBody = OBJECT_MAPPER.valueToTree(allHistory.getBody());

        // 期间统计：缺发布时间记录被排除
        assertThat(periodBody.path("jobs").get(0).path("count").asLong()).isEqualTo(1L);
        // 其他适用统计：无时间范围=全部历史，缺发布时间记录计入，latest 取非空最新发布时间
        assertThat(allBody.path("jobs").get(0).path("count").asLong()).isEqualTo(2L);
        assertThat(allBody.path("jobs").get(0).path("latest").asText()).isEqualTo("2026-03-05 10:00:00");
    }

    @Test
    @DisplayName("[INV-01] 重复/废弃/未发布记录不进入岗位需求明细统计")
    void jobs_shouldExcludeDuplicateDiscardedUnpublished_records() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("乙公司", "Java开发", "2026-03-06 10:00:00", "上海", 1, 1, 0);
        insertRecord("丙公司", "Java开发", "2026-03-07 10:00:00", "上海", 1, 0, 1);
        insertRecord("丁公司", "Java开发", "2026-03-08 10:00:00", "上海", 0, 0, 0);

        ResponseEntity<?> response = controller.jobs("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(body.path("jobs")).hasSize(1);
        assertThat(body.path("jobs").get(0).path("count").asLong()).isEqualTo(1L);
        assertThat(body.path("jobs").get(0).path("total").asLong()).isEqualTo(1L);
        assertThat(body.path("totalCount").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员数据范围为系统配置数据 → 403")
    void jobs_shouldEnforceRoleGate() throws Exception {
        ResponseEntity<?> unauthenticated = controller.jobs(null, null,
                null, null, null, null, 1, 10, null, null);
        ResponseEntity<?> admin = controller.jobs(null, null,
                null, null, null, null, 1, 10, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.jobs(null, null,
                null, null, null, null, 1, 10, 1L, "AUDITOR");

        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("[plan.md#3.3] 非法参数：page/size 非正整数或 standardTagIds 非数字 → 400 显式拒绝")
    void jobs_invalidPagingOrTagIds_shouldReturn400() {
        ResponseEntity<?> badPage = controller.jobs(null, null,
                null, null, null, null, 0, 10, 1L, "DATA_ANALYST");
        ResponseEntity<?> badSize = controller.jobs(null, null,
                null, null, null, null, 1, 0, 1L, "DATA_ANALYST");
        ResponseEntity<?> badTagIds = controller.jobs(null, null,
                null, null, null, Arrays.asList("not-a-number"), 1, 10, 1L, "DATA_ANALYST");

        assertThat(badPage.getStatusCodeValue()).isEqualTo(400);
        assertThat(badSize.getStatusCodeValue()).isEqualTo(400);
        assertThat(badTagIds.getStatusCodeValue()).isEqualTo(400);
    }

    // ================= 契约同形断言工具 =================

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

    // ================= 夹具 =================

    private void insertRecord(String company, String job, String publishTime, String city) throws Exception {
        insertRecord(company, job, publishTime, city, 1, 0, 0);
    }

    private void insertRecord(String company, String job, String publishTime, String city,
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
            ps.setObject(12, null);
            ps.setString(13, "SOFTWARE_DEV");
            ps.executeUpdate();
            java.sql.ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            keys.getLong(1);
        }
    }

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('JOBDEMANDCTRL0000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('JOBDEMANDCTRL0000001', ?, 'COMPLETED')",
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
