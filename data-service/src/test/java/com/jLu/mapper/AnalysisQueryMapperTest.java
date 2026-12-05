package com.jLu.mapper;

// Implements: [REQ-09][AC-11][INV-01] tasks.md T115 — 多维查询 Mapper 测试
// spec.md#REQ-09（组合条件查询与报告）、spec.md#AC-11（查询结果符合筛选条件且不包含重复记录；
// 报告内容取自以往全部导入数据汇总且与所选范围一致）、spec.md#INV-01（重复/废弃/未发布记录
// 不进入正式查询统计）—— 表驱动断言（AGENTS.md#4）。
// 组合条件（时间/企业/区域/岗位/技能）过滤有效正式数据、排除重复记录；
// 报告数据取自以往全部导入数据汇总、可按条件收窄（tasks.md T115）。
// 聚合在 SQL 层完成，禁止 10 万行载入 JVM（plan.md#4.4）；共享条件片段复用
// FormalRecordQueryMapper.formalPeriod（INV-01 唯一维护点）。
// POST /analysis/query 响应形状（自裁，plan.md 未细化）：{dimension, items:[{key,count}], totalCount}，
// dimension=jobName|city|company|standardTag，items 按 count 降序、totalCount=命中记录总数；
// 契约同形断言对齐 contracts/analysis-query-view.sample.json。角色门/错误体同 DashboardController。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.UserConfigClient;
import com.jLu.controller.AnalysisQueryController;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisQueryRequest;
import com.jLu.service.AnalysisQueryService;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisQueryMapperTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private FormalRecordQueryMapper formalRecordQueryMapper;
    private AnalysisQueryMapper analysisQueryMapper;
    private AnalysisQueryController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "analysis-query-mapper-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "analysis-query-mapper-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(FormalRecordQueryMapper.class);
        configuration.addMapper(AnalysisQueryMapper.class);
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
        formalRecordQueryMapper = session.getMapper(FormalRecordQueryMapper.class);
        analysisQueryMapper = session.getMapper(AnalysisQueryMapper.class);
        controller = new AnalysisQueryController(
                new AnalysisQueryService(analysisQueryMapper, formalRecordQueryMapper,
                        QueryResultCacheStub.empty(), Mockito.mock(UserConfigClient.class)));
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= INV-01：每种组合都排除非正式/重复/废弃记录（表驱动） =================

    @ParameterizedTest(name = "[{index}] dimension={0} is_formal={1} is_duplicate={2} is_discarded={3} → 计入={4}")
    @CsvSource({
            // dimension, is_formal, is_duplicate, is_discarded, expected
            "jobName,     1, 0, 0, 1",
            "jobName,     1, 1, 0, 0",
            "jobName,     1, 0, 1, 0",
            "jobName,     0, 0, 0, 0",
            "jobName,     0, 1, 0, 0",
            "jobName,     0, 0, 1, 0",
            "jobName,     1, 1, 1, 0",
            "jobName,     0, 1, 1, 0",
            "city,        1, 0, 0, 1",
            "city,        1, 1, 0, 0",
            "city,        1, 0, 1, 0",
            "city,        0, 0, 0, 0",
            "city,        0, 1, 0, 0",
            "city,        0, 0, 1, 0",
            "city,        1, 1, 1, 0",
            "city,        0, 1, 1, 0",
            "company,     1, 0, 0, 1",
            "company,     1, 1, 0, 0",
            "company,     1, 0, 1, 0",
            "company,     0, 0, 0, 0",
            "company,     0, 1, 0, 0",
            "company,     0, 0, 1, 0",
            "company,     1, 1, 1, 0",
            "company,     0, 1, 1, 0",
            "standardTag, 1, 0, 0, 1",
            "standardTag, 1, 1, 0, 0",
            "standardTag, 1, 0, 1, 0",
            "standardTag, 0, 0, 0, 0",
            "standardTag, 0, 1, 0, 0",
            "standardTag, 0, 0, 1, 0",
            "standardTag, 1, 1, 1, 0",
            "standardTag, 0, 1, 1, 0"
    })
    @DisplayName("[INV-01][AC-11] 多维聚合：四种维度均仅统计正式、有效、非重复记录（重复/废弃/未发布排除）")
    void aggregateBy_shouldExcludeNonFormalDuplicateDiscarded_records(String dimension, int isFormal,
                                                                      int isDuplicate, int isDiscarded,
                                                                      int expected) throws Exception {
        long recordId = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海",
                isFormal, isDuplicate, isDiscarded);
        long tagId = insertStandardTag("大模型应用开发");
        insertTagMapping(recordId, "大模型应用开发", tagId);

        long total = sumOfCounts(analysisQueryMapper.aggregateBy(period(null, null), dimension));

        assertThat(total).isEqualTo(expected);
    }

    // ================= AC-11：组合条件过滤有效正式数据 =================

    @Test
    @DisplayName("[REQ-09][AC-11] 组合条件（时间/企业/区域/岗位/技能）叠加过滤有效正式数据，各维度聚合一致")
    void aggregateBy_shouldCombineTimeEnterpriseCityJobSkillFilters() throws Exception {
        long tagT1 = insertStandardTag("大模型应用开发");
        long tagT2 = insertStandardTag("智能体开发");
        long hit = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0);
        long otherCompany = insertRecord("乙公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0);
        long otherJob = insertRecord("甲公司", "前端开发", "2026-03-05 10:00:00", "上海", 1, 0, 0);
        long otherCity = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "北京", 1, 0, 0);
        long otherTime = insertRecord("甲公司", "Java开发", "2026-02-05 10:00:00", "上海", 1, 0, 0);
        long otherTag = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0);
        insertTagMapping(hit, "大模型应用开发", tagT1);
        insertTagMapping(otherCompany, "大模型应用开发", tagT1);
        insertTagMapping(otherJob, "大模型应用开发", tagT1);
        insertTagMapping(otherCity, "大模型应用开发", tagT1);
        insertTagMapping(otherTime, "大模型应用开发", tagT1);
        insertTagMapping(otherTag, "智能体开发", tagT2);

        AnalysisFilter filter = period("2026-03-01", "2026-03-31");
        filter.setEnterpriseNames(Collections.singletonList("甲公司"));
        filter.setCities(Collections.singletonList("上海"));
        filter.setJobNames(Collections.singletonList("Java开发"));
        filter.setStandardTagIds(Collections.singletonList(String.valueOf(tagT1)));

        // 仅命中记录进入各维度聚合；企业/区域/岗位/技能/时间逐一收窄
        for (String dimension : Arrays.asList("jobName", "city", "company", "standardTag")) {
            List<Map<String, Object>> rows = analysisQueryMapper.aggregateBy(filter, dimension);
            assertThat(rows).as("dimension=%s 应仅命中 1 组", dimension).hasSize(1);
            assertThat(((Number) rows.get(0).get("cnt")).longValue()).isEqualTo(1L);
        }
        assertThat(formalRecordQueryMapper.countFormal(filter)).isEqualTo(1L);
    }

    @Test
    @DisplayName("[REQ-09][AC-11] 报告数据取自以往全部导入数据汇总，可按条件收窄")
    void aggregateBy_withoutFilter_shouldSummarizeAllImportedData_andNarrowWithFilter() throws Exception {
        long firstTask = ensureTask("ANALYSISQMAPTEST001");
        long secondTask = ensureTask("ANALYSISQMAPTEST002");
        insertRecord(firstTask, "甲公司", "Java开发", "2025-03-05 10:00:00", "上海");
        insertRecord(firstTask, "乙公司", "Java开发", "2025-03-06 10:00:00", "上海");
        insertRecord(secondTask, "甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord(secondTask, "丙公司", "前端开发", "2026-03-06 10:00:00", "北京");

        // 无筛选=以往全部导入数据汇总（跨导入任务、跨年份）
        List<Map<String, Object>> all = analysisQueryMapper.aggregateBy(period(null, null), "jobName");
        assertThat(sumOfCounts(all)).isEqualTo(4L);
        // 按条件收窄：2026-03 起
        AnalysisFilter narrowed = period("2026-03-01", "2027-01-01");
        assertThat(sumOfCounts(analysisQueryMapper.aggregateBy(narrowed, "jobName"))).isEqualTo(2L);
        // 按条件收窄：企业维度
        AnalysisFilter byCompany = period(null, null);
        byCompany.setEnterpriseNames(Collections.singletonList("甲公司"));
        List<Map<String, Object>> companies = analysisQueryMapper.aggregateBy(byCompany, "company");
        assertThat(companies).hasSize(1);
        assertThat(String.valueOf(companies.get(0).get("item_key"))).isEqualTo("甲公司");
        assertThat(((Number) companies.get(0).get("cnt")).longValue()).isEqualTo(2L);
    }

    // ================= POST /analysis/query（自裁形状）：契约与排序 =================

    @Test
    @DisplayName("[自裁 plan.md 未细化] 响应结构与 contracts/analysis-query-view.sample.json 同形（契约测试）")
    void analysisQueryView_shouldMatchContractSampleShape() throws Exception {
        // 可选字段需完整夹具取值，形状断言不放宽；单组单条路径覆盖 items/totalCount 形状
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", "上海");
        insertRecord("乙公司", "Java开发", "2026-03-07 10:00:00", "上海");

        ResponseEntity<?> response = controller.query(request("jobName", period("2026-03-01", "2026-03-31")),
                1L, "DATA_ANALYST");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "analysis-query-view.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "analysis-query-view.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[自裁] 多维查询：items 按 count 降序（次级 key 升序稳定），totalCount=命中记录总数")
    void analysisQuery_shouldSortItemsByCountDesc_andReportHitTotal() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海");
        insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", "上海");
        insertRecord("乙公司", "Beta开发", "2026-03-05 10:00:00", "北京");
        insertRecord("丙公司", "Alpha开发", "2026-03-06 10:00:00", "广州");

        ResponseEntity<?> response = controller.query(request("jobName", period(null, null)), 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode items = body.path("items");
        assertThat(items).hasSize(3);
        assertThat(items.get(0).path("key").asText()).isEqualTo("Java开发");
        assertThat(items.get(0).path("count").asLong()).isEqualTo(2L);
        // 同分（Alpha/Beta 各 1）按 key 升序稳定排序
        assertThat(items.get(1).path("key").asText()).isEqualTo("Alpha开发");
        assertThat(items.get(2).path("key").asText()).isEqualTo("Beta开发");
        assertThat(body.path("dimension").asText()).isEqualTo("jobName");
        assertThat(body.path("totalCount").asLong()).isEqualTo(4L);
    }

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员数据范围为系统配置数据 → 403")
    void query_shouldEnforceRoleGate() throws Exception {
        ResponseEntity<?> unauthenticated = controller.query(request("jobName", period(null, null)), null, null);
        ResponseEntity<?> admin = controller.query(request("jobName", period(null, null)), 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.query(request("jobName", period(null, null)), 1L, "AUDITOR");

        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("[plan.md#3.3] 非法参数：dimension 不支持、请求体为空、standardTagIds 非数字 → 400 显式拒绝")
    void query_invalidDimensionOrTagIds_shouldReturn400() {
        ResponseEntity<?> badDimension = controller.query(request("unknown", period(null, null)), 1L, "DATA_ANALYST");
        ResponseEntity<?> nullBody = controller.query(null, 1L, "DATA_ANALYST");
        AnalysisFilter badFilter = period(null, null);
        badFilter.setStandardTagIds(Collections.singletonList("not-a-number"));
        ResponseEntity<?> badTagIds = controller.query(request("jobName", badFilter), 1L, "DATA_ANALYST");

        assertThat(badDimension.getStatusCodeValue()).isEqualTo(400);
        assertThat(nullBody.getStatusCodeValue()).isEqualTo(400);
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

    private static long sumOfCounts(List<Map<String, Object>> rows) {
        long total = 0L;
        for (Map<String, Object> row : rows) {
            total += ((Number) row.get("cnt")).longValue();
        }
        return total;
    }

    private static AnalysisFilter period(String from, String toExclusive) {
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(from);
        filter.setTo(toExclusive);
        return filter;
    }

    private static AnalysisQueryRequest request(String dimension, AnalysisFilter filter) {
        AnalysisQueryRequest request = new AnalysisQueryRequest();
        request.setDimension(dimension);
        request.setFilter(filter);
        return request;
    }

    private long insertRecord(String company, String job, String publishTime, String city) throws Exception {
        return insertRecord(company, job, publishTime, city, 1, 0, 0);
    }

    private long insertRecord(String company, String job, String publishTime, String city,
                              int isFormal, int isDuplicate, int isDiscarded) throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask("ANALYSISQMAPTEST000");
        }
        return insertRecord(fixtureTaskId, company, job, publishTime, city, isFormal, isDuplicate, isDiscarded);
    }

    private long insertRecord(long taskId, String company, String job, String publishTime,
                              String city) throws Exception {
        return insertRecord(taskId, company, job, publishTime, city, 1, 0, 0);
    }

    private long insertRecord(long taskId, String company, String job, String publishTime, String city,
                              int isFormal, int isDuplicate, int isDiscarded) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, publish_time, city, is_formal, is_duplicate, "
                             + "is_discarded, is_ai_collaborative, software_category) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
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
            return keys.getLong(1);
        }
    }

    private long insertStandardTag(String tagName) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId = ensureCategory(c);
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

    private long ensureCategory(Connection c) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM skill_tag_category WHERE category_name = 'AI 工程'")) {
            java.sql.ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getLong(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO skill_tag_category (category_name) VALUES ('AI 工程')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.executeUpdate();
            java.sql.ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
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

    private static long ensureTask(String code) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES (?, 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, code);
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES (?, ?, 'COMPLETED')",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps2.setString(1, code);
                    ps2.setLong(2, sessionId);
                    ps2.executeUpdate();
                    java.sql.ResultSet keys2 = ps2.getGeneratedKeys();
                    keys2.next();
                    return keys2.getLong(1);
                }
            }
        }
    }
}
