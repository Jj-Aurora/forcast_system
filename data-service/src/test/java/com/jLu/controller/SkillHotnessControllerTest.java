package com.jLu.controller;

// Implements: [REQ-12][AC-17] tasks.md T107 — 技能热度 API 测试
// spec.md#REQ-12/AC-17（三因子按范围内最大值归一化 0-100，50%/30%/20% 加权；负值截 0；
// 因子最大值为 0 全 0；无薪资技能按频次与增速 50:20 放大并标记可比性较弱）、
// plan.md#B-02（薪资溢价：代表值=上下限均值、单边取该边；比较集合=该技能外全部有效岗位）、
// plan.md#3.5 SkillHotnessItem 契约（contracts/skill-hotness-item.sample.json 契约同形断言）、
// INV-13（评分在计算器/Service 出数，Mapper 只聚合）、plan.md#5.3 排序同分固定次级键保证分页稳定。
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

class SkillHotnessControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private SkillHotnessController controller;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "skill-hotness-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "skill-hotness-controller-test", new JdbcTransactionFactory(),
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
        controller = new SkillHotnessController(dashboardService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= Happy Path（AC-17/REQ-12/B-02） =================

    @Test
    @DisplayName("[AC-17][REQ-12][B-02] 三因子归一化 50/30/20 加权；薪资溢价=该技能岗位均薪相对其余有效岗位均薪")
    void hotness_shouldScoreByNormalizedFactors_withBSalaryPremium() throws Exception {
        long tagJava = insertStandardTag("Java");
        long tagPython = insertStandardTag("Python");
        // 2026-03 期间：Java ×2（15000/25000）、Python ×1（20000）、无标签岗 ×1（10000，B-02 比较集合含未提技能要求岗位）
        long r1 = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", 10000, 20000, "SOFTWARE_DEV");
        long r2 = insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", 20000, 30000, "SOFTWARE_DEV");
        long r3 = insertRecord("乙公司", "Python开发", "2026-03-07 10:00:00", 15000, 25000, "SOFTWARE_DEV");
        insertRecord("丙公司", "运营专员", "2026-03-08 10:00:00", 10000, 10000, "OTHER");
        insertTagMapping(r1, "Java", tagJava);
        insertTagMapping(r2, "Java", tagJava);
        insertTagMapping(r3, "Python", tagPython);
        // 去年同区间：Java 需求 1（同比增速=(2-1)/1=100%）；Python 基期 0 → 增速不可用按 0 分
        long lastYear = insertRecord("甲公司", "Java开发", "2025-03-05 10:00:00", 10000, 20000, "SOFTWARE_DEV");
        insertTagMapping(lastYear, "Java", tagJava);

        ResponseEntity<?> response = controller.skillHotness("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("total").asLong()).isEqualTo(2L);
        JsonNode items = body.path("items");
        assertThat(items).hasSize(2);
        // Java：频次 2/2=100、溢价 (20000-15000)/15000=33.33% 为范围内最大=100、增速 100% 为最大=100 → 总分 100
        JsonNode java = items.get(0);
        assertThat(java.path("tagName").asText()).isEqualTo("Java");
        assertThat(java.path("frequencyScore").asText()).isEqualTo("100.00");
        assertThat(java.path("salaryPremiumScore").asText()).isEqualTo("100.00");
        assertThat(java.path("growthScore").asText()).isEqualTo("100.00");
        assertThat(java.path("score").asText()).isEqualTo("100.00");
        assertThat(java.path("salaryFactorAvailable").asBoolean()).isTrue();
        assertThat(java.path("comparabilityWeak").asBoolean()).isFalse();
        // Python：频次 50、溢价 20%/33.33%=60、增速无（基期 0）=0 → 50*0.5+60*0.3+0*0.2=43
        JsonNode python = items.get(1);
        assertThat(python.path("tagName").asText()).isEqualTo("Python");
        assertThat(python.path("frequencyScore").asText()).isEqualTo("50.00");
        assertThat(python.path("salaryPremiumScore").asText()).isEqualTo("60.00");
        assertThat(python.path("growthScore").asText()).isEqualTo("0.00");
        assertThat(python.path("score").asText()).isEqualTo("43.00");
    }

    @Test
    @DisplayName("[AC-17] 无薪资技能：salaryFactorAvailable=false、频次/增速按 50:20 放大、标记可比性较弱")
    void hotness_missingSalary_shouldAmplifyWeightsAndMarkWeakComparability() throws Exception {
        long tagRag = insertStandardTag("RAG工程");
        long tagJava = insertStandardTag("Java");
        long r1 = insertRecord("甲公司", "AI应用开发", "2026-03-05 10:00:00", null, null, "DATA_AI");
        long r2 = insertRecord("甲公司", "Java开发", "2026-03-06 10:00:00", 20000, 40000, "SOFTWARE_DEV");
        insertRecord("丙公司", "运营专员", "2026-03-07 10:00:00", 10000, 10000, "OTHER");
        insertTagMapping(r1, "RAG工程", tagRag);
        insertTagMapping(r2, "Java", tagJava);
        // 未给时间范围 → 统计全部历史且对比不可用（口径 1），增速因子不可用按 0

        ResponseEntity<?> response = controller.skillHotness(null, null,
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode items = body.path("items");
        // Java：频次 100、溢价 (30000-10000)/10000=200% 为最大=100、增速 0 → 50+30+0=80
        JsonNode java = items.get(0);
        assertThat(java.path("tagName").asText()).isEqualTo("Java");
        assertThat(java.path("score").asText()).isEqualTo("80.00");
        // RAG工程：无薪资 → 50:20 放大 = (100*50+0*20)/70=71.43，标记弱可比
        JsonNode rag = items.get(1);
        assertThat(rag.path("tagName").asText()).isEqualTo("RAG工程");
        assertThat(rag.path("frequencyScore").asText()).isEqualTo("100.00");
        assertThat(rag.path("salaryPremiumScore").isNull()).isTrue();
        assertThat(rag.path("salaryFactorAvailable").asBoolean()).isFalse();
        assertThat(rag.path("comparabilityWeak").asBoolean()).isTrue();
        assertThat(rag.path("score").asText()).isEqualTo("71.43");
    }

    @Test
    @DisplayName("[plan.md#5.3] 负溢价截 0 不产生负分；因子最大值为 0 时该因子全 0；同分按名称升序稳定排序")
    void hotness_negativeAndZeroMaxFactors_shouldClipToZero() throws Exception {
        long tagJava = insertStandardTag("Java");
        long tagPython = insertStandardTag("Python");
        long r1 = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", 10000, 10000, "SOFTWARE_DEV");
        long r2 = insertRecord("乙公司", "Python开发", "2026-03-06 10:00:00", 30000, 30000, "SOFTWARE_DEV");
        long r3 = insertRecord("乙公司", "Python开发", "2026-03-07 10:00:00", 30000, 30000, "SOFTWARE_DEV");
        insertTagMapping(r1, "Java", tagJava);
        insertTagMapping(r2, "Python", tagPython);
        insertTagMapping(r3, "Python", tagPython);

        ResponseEntity<?> response = controller.skillHotness("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        JsonNode items = body.path("items");

        // Python：溢价 200%、频次 100 → 50+30=80，得分降序在前
        assertThat(items.get(0).path("tagName").asText()).isEqualTo("Python");
        assertThat(items.get(0).path("score").asText()).isEqualTo("80.00");
        // Java：溢价 (10000-30000)/30000=-66.67% 截 0；频次 1/2=50 → 50*0.5=25
        JsonNode java = items.get(1);
        assertThat(java.path("tagName").asText()).isEqualTo("Java");
        assertThat(java.path("salaryPremiumScore").asText()).isEqualTo("0.00");
        assertThat(java.path("growthScore").asText()).isEqualTo("0.00");
        assertThat(java.path("score").asText()).isEqualTo("25.00");
    }

    @Test
    @DisplayName("[plan.md#5.3] 因子最大值为 0 时该因子全部为 0（不除零）；同分按 tagName 升序稳定排序")
    void hotness_zeroMaxFactor_shouldScoreZeroWithoutDividingByZero() throws Exception {
        long tagJava = insertStandardTag("Java");
        long tagPython = insertStandardTag("Python");
        long r1 = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", 10000, 10000, "SOFTWARE_DEV");
        long r2 = insertRecord("乙公司", "Python开发", "2026-03-06 10:00:00", 10000, 10000, "SOFTWARE_DEV");
        insertTagMapping(r1, "Java", tagJava);
        insertTagMapping(r2, "Python", tagPython);

        ResponseEntity<?> response = controller.skillHotness("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        JsonNode items = body.path("items");

        // 两技能溢价均 0（最大值 0 → 该因子全 0，不除零）；频次同为 100、增速 0 → 总分各 50.00
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("tagName").asText()).isEqualTo("Java");
        assertThat(items.get(1).path("tagName").asText()).isEqualTo("Python");
        assertThat(items.get(0).path("salaryPremiumScore").asText()).isEqualTo("0.00");
        assertThat(items.get(1).path("salaryPremiumScore").asText()).isEqualTo("0.00");
        assertThat(items.get(0).path("score").asText()).isEqualTo("50.00");
        assertThat(items.get(1).path("score").asText()).isEqualTo("50.00");
    }

    @Test
    @DisplayName("[plan.md#3.5] SkillHotnessItem 结构与 contracts/skill-hotness-item.sample.json 同形（契约测试）")
    void hotness_shouldMatchContractSampleShape() throws Exception {
        long tagJava = insertStandardTag("Java");
        long r1 = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", 15000, 25000, "SOFTWARE_DEV");
        insertRecord("丙公司", "运营专员", "2026-03-07 10:00:00", 10000, 10000, "OTHER");
        insertTagMapping(r1, "Java", tagJava);

        ResponseEntity<?> response = controller.skillHotness("2026-03-01", "2026-03-31",
                null, null, null, null, 1, 10, 1L, "TEACHER");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(actual.path("items")).hasSize(1);
        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "skill-hotness-item.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "skill-hotness-item.sample.json")));
        }
        assertSameShape(expected, actual.path("items").get(0));
        // 分页信封（plan.md#3.5 Page）
        assertThat(actual.path("page").asInt()).isEqualTo(1);
        assertThat(actual.path("size").asInt()).isEqualTo(10);
        assertThat(actual.path("total").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[plan.md#5.3] 分页稳定：total 全量、items 为排序后分页切片；page/size 非法 400")
    void hotness_shouldPaginateStably() throws Exception {
        long tagJava = insertStandardTag("Java");
        long tagPython = insertStandardTag("Python");
        long tagRag = insertStandardTag("RAG工程");
        long r1 = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", 30000, 30000, "SOFTWARE_DEV");
        long r2 = insertRecord("乙公司", "Python开发", "2026-03-06 10:00:00", 20000, 20000, "SOFTWARE_DEV");
        long r3 = insertRecord("丙公司", "AI应用开发", "2026-03-07 10:00:00", 10000, 10000, "DATA_AI");
        insertTagMapping(r1, "Java", tagJava);
        insertTagMapping(r2, "Python", tagPython);
        insertTagMapping(r3, "RAG工程", tagRag);

        ResponseEntity<?> page2 = controller.skillHotness("2026-03-01", "2026-03-31",
                null, null, null, null, 2, 2, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(page2.getBody());

        assertThat(body.path("page").asInt()).isEqualTo(2);
        assertThat(body.path("size").asInt()).isEqualTo(2);
        assertThat(body.path("total").asLong()).isEqualTo(3L);
        assertThat(body.path("items")).hasSize(1);
        // 频次相同（各 1）→ 溢价高者在前，切片第 2 页为最后一项
        assertThat(body.path("items").get(0).path("tagName").asText()).isEqualTo("RAG工程");

        ResponseEntity<?> invalid = controller.skillHotness("2026-03-01", "2026-03-31",
                null, null, null, null, 0, 10, 1L, "DATA_ANALYST");
        assertThat(invalid.getStatusCodeValue()).isEqualTo(400);
    }

    // ================= Unhappy Path 与鉴权 =================

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员 403；审计员可查；非法 standardTagIds → 400")
    void hotness_shouldEnforceRoleGateAndValidateFilter() {
        ResponseEntity<?> unauthenticated = controller.skillHotness(null, null,
                null, null, null, null, 1, 10, null, null);
        ResponseEntity<?> admin = controller.skillHotness(null, null,
                null, null, null, null, 1, 10, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> auditor = controller.skillHotness(null, null,
                null, null, null, null, 1, 10, 1L, "AUDITOR");
        ResponseEntity<?> badTag = controller.skillHotness(null, null,
                null, null, null, Arrays.asList("not-a-number"), 1, 10, 1L, "DATA_ANALYST");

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
                              Integer salaryMin, Integer salaryMax, String softwareCategory) throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask();
        }
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, publish_time, city, is_formal, is_duplicate, "
                             + "is_discarded, is_ai_collaborative, software_category, salary_min, salary_max) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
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
            ps.setObject(12, 1);
            ps.setString(13, softwareCategory);
            if (salaryMin == null) {
                ps.setObject(14, null);
            } else {
                ps.setInt(14, salaryMin);
            }
            if (salaryMax == null) {
                ps.setObject(15, null);
            } else {
                ps.setInt(15, salaryMax);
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

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('HOTNESSTEST0000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('HOTNESSTEST0000001', ?, 'COMPLETED')",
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
