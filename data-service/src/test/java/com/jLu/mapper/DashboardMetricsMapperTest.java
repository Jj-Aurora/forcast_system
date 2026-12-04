package com.jLu.mapper;

// Implements: [REQ-10][AC-12][AC-22][INV-01][INV-13] tasks.md T102 — 看板 Mapper 聚合测试
// spec.md#REQ-10（岗位需求总量=去重记录数）、spec.md#AC-12（本期数量、同比和环比符合 REQ-17）、
// spec.md#AC-22（零基期展示本期值和"暂无对比"）。
// INV-01：重复/废弃/未发布（未正式导入）记录不出现在任何统计 —— 表驱动断言（AGENTS.md#4）。
// 同比/环比经 ComparisonCalculator（plan.md#5.3 对比、零基期与指标分母表；REQ-17 口径）。
// 期间语义（自裁）：from 含、to 不含；同比基期=去年同区间，环比基期=紧邻等长区间。
import com.jLu.dto.AnalysisFilter;
import com.jLu.service.support.ComparisonCalculator;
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
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DashboardMetricsMapperTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private FormalRecordQueryMapper formalRecordQueryMapper;
    private DashboardMetricsMapper dashboardMetricsMapper;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "dashboard-metrics-mapper-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "dashboard-metrics-mapper-test", new JdbcTransactionFactory(),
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
        formalRecordQueryMapper = session.getMapper(FormalRecordQueryMapper.class);
        dashboardMetricsMapper = session.getMapper(DashboardMetricsMapper.class);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= INV-01：重复/废弃/未发布记录不出现在任何统计（表驱动） =================

    @ParameterizedTest(name = "[{index}] is_formal={0} is_duplicate={1} is_discarded={2} → 计入统计={3}")
    @CsvSource({
            // is_formal, is_duplicate, is_discarded, expected
            "1, 0, 0, 1",
            "1, 1, 0, 0",
            "1, 0, 1, 0",
            "0, 0, 0, 0",
            "0, 1, 0, 0",
            "0, 0, 1, 0",
            "1, 1, 1, 0",
            "0, 1, 1, 0"
    })
    @DisplayName("[INV-01][AC-12] 岗位需求总量去重计数：仅正式、有效、非重复记录计入（重复/废弃/未发布排除）")
    void countFormal_shouldCountOnlyFormalValidNonDuplicate_records(int isFormal, int isDuplicate,
                                                                    int isDiscarded, int expected) throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海",
                isFormal, isDuplicate, isDiscarded, null, "SOFTWARE_DEV");

        long count = formalRecordQueryMapper.countFormal(period(null, null));

        assertThat(count).isEqualTo(expected);
    }

    @Test
    @DisplayName("[INV-01] 去重标签数聚合：重复/废弃/未发布记录关联的标签不计入")
    void countDistinctTags_shouldExcludeTagsFromDuplicateDiscardedUnpublished_records() throws Exception {
        long kept = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        long duplicated = insertRecord("乙公司", "前端开发", "2026-03-06 10:00:00", "北京", 1, 1, 0, 0, "SOFTWARE_DEV");
        long unpublished = insertRecord("丙公司", "测试工程师", "2026-03-07 10:00:00", "上海", 0, 0, 0, 0, "TEST_OPS");
        long tagJava = insertStandardTag("大模型应用开发");
        long tagReact = insertStandardTag("智能体开发");
        long tagK8s = insertStandardTag("云原生架构");
        insertTagMapping(kept, "大模型应用开发", tagJava);
        insertTagMapping(duplicated, "智能体开发", tagReact);
        insertTagMapping(unpublished, "云原生架构", tagK8s);

        long distinctTags = dashboardMetricsMapper.countDistinctTags(period(null, null));
        List<Long> tagIds = dashboardMetricsMapper.findDistinctTagIds(period(null, null));

        assertThat(distinctTags).isEqualTo(1L);
        assertThat(tagIds).containsExactly(tagJava);
    }

    // ================= AC-12/AC-22：同比、环比经 ComparisonCalculator =================

    @Test
    @DisplayName("[AC-12][REQ-17] 岗位需求总量：本期/上期/去年同期计数经 ComparisonCalculator 得同比与环比")
    void countFormal_periods_shouldFeedComparisonCalculator_forYearOnYearAndMonthOnMonth() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        insertRecord("乙公司", "Java开发", "2026-03-06 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        insertRecord("丙公司", "前端开发", "2026-03-07 10:00:00", "北京", 1, 0, 0, null, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2026-02-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2025-03-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2025-03-06 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");

        long current = formalRecordQueryMapper.countFormal(period("2026-03-01", "2026-04-01"));
        long lastYear = formalRecordQueryMapper.countFormal(period("2025-03-01", "2025-04-01"));
        long previous = formalRecordQueryMapper.countFormal(period("2026-02-01", "2026-03-01"));

        ComparisonCalculator.Value yearOnYear = ComparisonCalculator.absolute((double) lastYear, (double) current);
        ComparisonCalculator.Value monthOnMonth = ComparisonCalculator.absolute((double) previous, (double) current);

        // 本期 3、去年同期 2 → 同比 (3-2)/2 = 50%；上期 1 → 环比 (3-1)/1 = 200%（plan.md#5.3 对比表）
        assertThat(current).isEqualTo(3L);
        assertThat(yearOnYear.comparisonAvailable()).isTrue();
        assertThat(yearOnYear.rate()).isEqualTo(50.0);
        assertThat(monthOnMonth.comparisonAvailable()).isTrue();
        assertThat(monthOnMonth.rate()).isEqualTo(200.0);
    }

    @Test
    @DisplayName("[AC-22][REQ-17] 零基期：去年同期为 0 时 ComparisonCalculator 标记不可用，不给百分比")
    void countFormal_zeroBaseline_shouldMarkComparisonUnavailable() throws Exception {
        insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");

        long current = formalRecordQueryMapper.countFormal(period("2026-03-01", "2026-04-01"));
        long lastYear = formalRecordQueryMapper.countFormal(period("2025-03-01", "2025-04-01"));

        ComparisonCalculator.Value yearOnYear = ComparisonCalculator.absolute((double) lastYear, (double) current);

        assertThat(current).isEqualTo(1L);
        assertThat(lastYear).isZero();
        assertThat(yearOnYear.comparisonAvailable()).isFalse();
        assertThat(yearOnYear.rate()).isNull();
        assertThat(yearOnYear.current()).isEqualTo(1.0);
    }

    // ================= 统一筛选条件（企业/城市/岗位/标准标签）经 formalScope 施加 =================

    @Test
    @DisplayName("[REQ-10][INV-01] 筛选条件：企业/城市/岗位/标准标签条件与正式有效非重复条件叠加生效")
    void countFormal_shouldApplyFilterConditions_onTopOfFormalScope() throws Exception {
        long target = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("乙公司", "Java开发", "2026-03-06 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "前端开发", "2026-03-07 10:00:00", "上海", 1, 0, 0, 1, "SOFTWARE_DEV");
        insertRecord("甲公司", "Java开发", "2026-03-08 10:00:00", "北京", 1, 0, 0, 1, "SOFTWARE_DEV");
        long duplicated = insertRecord("甲公司", "Java开发", "2026-03-09 10:00:00", "上海", 1, 1, 0, 1, "SOFTWARE_DEV");
        long tagId = insertStandardTag("RAG 工程");
        insertTagMapping(target, "RAG 工程", tagId);
        insertTagMapping(duplicated, "RAG 工程", tagId);

        AnalysisFilter filter = period("2026-03-01", "2026-04-01");
        filter.setEnterpriseNames(Collections.singletonList("甲公司"));
        filter.setCities(Collections.singletonList("上海"));
        filter.setJobNames(Collections.singletonList("Java开发"));
        filter.setStandardTagIds(Collections.singletonList(String.valueOf(tagId)));

        // 命中目标记录；乙公司/前端/北京被筛选排除；重复记录被 INV-01 条件排除
        assertThat(formalRecordQueryMapper.countFormal(filter)).isEqualTo(1L);
        assertThat(dashboardMetricsMapper.findDistinctTagIds(filter)).containsExactly(tagId);
    }

    @Test
    @DisplayName("[AC-13] 按月柱状图聚合：各月去重标签数，缺发布时间记录不进月度")
    void monthlyTagCounts_shouldCountDistinctTagsPerMonth() throws Exception {
        long march = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        long march2 = insertRecord("乙公司", "Java开发", "2026-03-20 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        long feb = insertRecord("甲公司", "Java开发", "2026-02-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        long noPublish = insertRecord("丙公司", "测试工程师", null, "上海", 1, 0, 0, null, "TEST_OPS");
        long tagA = insertStandardTag("大模型应用开发");
        long tagB = insertStandardTag("智能体开发");
        insertTagMapping(march, "大模型应用开发", tagA);
        insertTagMapping(march2, "智能体开发", tagB);
        insertTagMapping(feb, "大模型应用开发", tagA);
        insertTagMapping(noPublish, "大模型应用开发", tagA);

        List<Map<String, Object>> monthly = dashboardMetricsMapper.monthlyTagCounts(period(null, null));

        assertThat(monthly).hasSize(2);
        assertThat(String.valueOf(monthly.get(0).get("month"))).isEqualTo("2026-02");
        assertThat(((Number) monthly.get(0).get("tag_count")).longValue()).isEqualTo(1L);
        assertThat(String.valueOf(monthly.get(1).get("month"))).isEqualTo("2026-03");
        assertThat(((Number) monthly.get(1).get("tag_count")).longValue()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[AC-13] 新增标签数：本期首次出现（相对全部历史正式数据）的标签计入")
    void countNewTags_shouldCountTagsFirstAppearingInPeriod() throws Exception {
        long march = insertRecord("甲公司", "Java开发", "2026-03-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        long feb = insertRecord("甲公司", "Java开发", "2026-02-05 10:00:00", "上海", 1, 0, 0, null, "SOFTWARE_DEV");
        long tagNew = insertStandardTag("大模型应用开发");
        long tagOld = insertStandardTag("智能体开发");
        insertTagMapping(march, "大模型应用开发", tagNew);
        insertTagMapping(march, "智能体开发", tagOld);
        insertTagMapping(feb, "智能体开发", tagOld);

        long newCount = dashboardMetricsMapper.countNewTags(period("2026-03-01", "2026-04-01"));

        // 大模型应用开发 3 月首次出现 → 新增；智能体开发 2 月已出现 → 不计
        assertThat(newCount).isEqualTo(1L);
    }

    // ================= 夹具 =================

    private static AnalysisFilter period(String from, String toExclusive) {
        AnalysisFilter filter = new AnalysisFilter();
        filter.setFrom(from);
        filter.setTo(toExclusive);
        return filter;
    }

    private long insertRecord(String company, String job, String publishTime, String city,
                              int isFormal, int isDuplicate, int isDiscarded, Integer aiCollaborative,
                              String softwareCategory) throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask();
        }
        long taskId = fixtureTaskId;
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

    private static long ensureTask() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('DASHMAPTEST000000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('DASHMAPTEST000000001', ?, 'COMPLETED')",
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
