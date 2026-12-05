package com.jLu.service;

// Implements: [REQ-02] [AC-03] tasks.md T402 — 数据范围过滤集成测试（测试即规范，红→绿 TDD）
// spec.md#REQ-02（数据范围控制：按本校、区域、公开统计及授权范围限制数据访问；数据范围按记录城市
//   字段归属判定；越权访问必须被拒绝并明确提示）、spec.md#AC-03（结果仅包含其数据范围内的数据，
//   越权操作被拒绝）、spec.md#术语表（本校数据=学校所在城市记录；长三角区域数据=城市属于
//   sys_region_city 清单的记录；公开统计数据=仅聚合口径不含原始记录明细；授权范围=数据分析员
//   职责内全部原始与治理数据不限城市）、spec.md#INV-15（审计员只读）；
// plan.md#B-04（已裁决：按城市归属判定；长三角=独立表 sys_region_city 城市清单，管理员可改；
//   数据分析员授权范围=职责内全部原始与治理数据不限城市）、plan.md#2.5（DataScopePolicy：
//   用户服务提供范围，业务服务执行服务端过滤/拒绝；不信任前端角色或范围参数）、
// plan.md#错误处理（功能或数据范围越权 403，不得降级为空列表）。
// 口径（测试即规范，五类范围逐一断言）：
//   ①教师=本校数据（学校所在城市）+公开统计；②审计员=本校+长三角（参数清单）只读；
//   ③数据分析员=全量（全部城市）；④专业负责人=全校范围；
//   ⑤公开统计=仅聚合（指标卡/图表类查询不得返回原始记录明细）。
// 按记录城市归属判定：city==schoolCity→本校；city∈sys_region_city 清单→长三角；清单外城市两者
//   皆非；学校城市未配置→不猜测本地城市（REQ-13，T109 口径：本校明细显式拒绝，不得按任意城市
//   放行，不得降级为空列表冒充无数据），对齐 user-service DataScopePolicy 既有裁决。
// 测试数据：上海=本校（不在清单内）、苏州/杭州=长三角清单内非本校、北京=清单外。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.controller.AiCollaborationController;
import com.jLu.controller.AnalysisQueryController;
import com.jLu.controller.CourseMatchingController;
import com.jLu.controller.DashboardController;
import com.jLu.controller.JobDemandController;
import com.jLu.controller.RegionController;
import com.jLu.controller.SkillHotnessController;
import com.jLu.controller.SoftwareTrendController;
import com.jLu.controller.TargetEnterpriseController;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisQueryRequest;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.dto.TargetEnterpriseSaveRequest;
import com.jLu.mapper.AnalysisQueryMapper;
import com.jLu.mapper.CourseMatchingMapper;
import com.jLu.mapper.DashboardMetricsMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.CourseMatchingService;
import com.jLu.service.support.QueryResultCache;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class DataScopeIntegrationTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** 原始记录明细字段词表（公开统计口径禁止出现，spec.md#术语表"公开统计数据"）。 */
    private static final Set<String> RAW_RECORD_DETAIL_FIELDS = new HashSet<String>(Arrays.asList(
            "companyName", "company_name", "positionName", "position_name",
            "jdText", "jd_text", "publishTime", "publish_time"));

    private SqlSession session;
    private UserConfigClient userConfigClient;
    private TargetEnterpriseService targetEnterpriseService;
    private AnalysisQueryController analysisQueryController;
    private DashboardController dashboardController;
    private JobDemandController jobDemandController;
    private SkillHotnessController skillHotnessController;
    private SoftwareTrendController softwareTrendController;
    private AiCollaborationController aiCollaborationController;
    private CourseMatchingController courseMatchingController;
    private RegionController regionController;
    private TargetEnterpriseController targetEnterpriseController;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "data-scope-integration-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "data-scope-integration-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        // formalScope/formalPeriod 共享片段先注册（INV-01 唯一维护点，AnalysisQueryMapperTest 同口径）
        configuration.addMapper(FormalRecordQueryMapper.class);
        configuration.addMapper(AnalysisQueryMapper.class);
        configuration.addMapper(DashboardMetricsMapper.class);
        configuration.addMapper(CourseMatchingMapper.class);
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
        CourseCoverageClient courseCoverageClient = Mockito.mock(CourseCoverageClient.class);
        CourseCoverageSnapshot snapshot = new CourseCoverageSnapshot();
        snapshot.setCoveredTagIds(new ArrayList<String>());
        snapshot.setDataSufficient(true);
        Mockito.when(courseCoverageClient.getCoverage(any(CourseCoverageRequest.class))).thenReturn(snapshot);
        QueryResultCache cache = QueryResultCacheStub.empty();
        DashboardService dashboardService = new DashboardService(
                session.getMapper(FormalRecordQueryMapper.class),
                session.getMapper(DashboardMetricsMapper.class),
                session.getMapper(TargetEnterpriseMapper.class),
                session.getMapper(StandardSkillTagMapper.class),
                courseCoverageClient,
                userConfigClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")),
                cache);
        analysisQueryController = new AnalysisQueryController(new AnalysisQueryService(
                session.getMapper(AnalysisQueryMapper.class),
                session.getMapper(FormalRecordQueryMapper.class),
                cache,
                userConfigClient));
        dashboardController = new DashboardController(dashboardService);
        // 其余 6 个消费正式记录的查询入口（[REQ-02] [AC-03] 数据范围接线，tasks.md T402）
        jobDemandController = new JobDemandController(dashboardService);
        skillHotnessController = new SkillHotnessController(dashboardService);
        softwareTrendController = new SoftwareTrendController(dashboardService);
        aiCollaborationController = new AiCollaborationController(dashboardService);
        courseMatchingController = new CourseMatchingController(new CourseMatchingService(
                session.getMapper(CourseMatchingMapper.class), courseCoverageClient, userConfigClient));
        regionController = new RegionController(dashboardService);
        // 越权写探针：403 应在控制器角色门显式拒绝、不触达业务服务（Mockito mock Service，同 TargetEnterpriseControllerTest 权限段）
        targetEnterpriseService = Mockito.mock(TargetEnterpriseService.class);
        targetEnterpriseController = new TargetEnterpriseController(targetEnterpriseService);
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= AC-03 五类范围逐一断言（表驱动） =================

    @ParameterizedTest(name = "[AC-03] 五类范围：{0}")
    @MethodSource("fiveScopeCases")
    @DisplayName("[REQ-02][AC-03] 五类数据范围逐一断言：结果仅含范围内数据（按记录城市归属判定）")
    void ac03_fiveDataScopes_queryResultsOnlyContainDataWithinScope(ScopeCase scope) throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        // ②审计员只读：写操作显式 403（INV-15），不触达业务服务
        if (scope.readOnly) {
            ResponseEntity<?> write = createTargetEnterprise("越权写入企业", scope.roles);
            assertThat(write.getStatusCodeValue()).isEqualTo(403);
            Mockito.verify(targetEnterpriseService, Mockito.never())
                    .createTarget(any(TargetEnterpriseSaveRequest.class), any(Long.class));
        }

        // ①/⑤公开统计：指标卡与图表类查询可用且仅聚合口径，不得返回原始记录明细
        if (scope.aggregateOnly) {
            ResponseEntity<?> metrics = dashboardController.metrics(
                    null, null, null, null, null, null, 1L, scope.roles);
            ResponseEntity<?> chart = analysisQueryController.query(cityRequest(null), 1L, scope.roles);
            assertThat(metrics.getStatusCodeValue()).isEqualTo(200);
            assertThat(chart.getStatusCodeValue()).isEqualTo(200);
            assertAggregatePresentationOnly(OBJECT_MAPPER.valueToTree(metrics.getBody()), "metrics");
            assertAggregatePresentationOnly(OBJECT_MAPPER.valueToTree(chart.getBody()), "chart");
        }

        // ①②③④：查询结果城市集合 = 角色数据范围（上海=本校、苏州/杭州=长三角清单、北京=清单外）
        if (scope.expectedCities != null) {
            ResponseEntity<?> chart = analysisQueryController.query(cityRequest(null), 1L, scope.roles);
            assertThat(chart.getStatusCodeValue()).isEqualTo(200);
            JsonNode body = OBJECT_MAPPER.valueToTree(chart.getBody());
            assertThat(cityKeys(body))
                    .as("AC-03 %s：结果仅含数据范围内城市", scope.name)
                    .containsExactlyInAnyOrderElementsOf(scope.expectedCities);
        }
    }

    static Stream<ScopeCase> fiveScopeCases() {
        return Stream.of(
                // ①教师=本校数据（学校所在城市）+公开统计
                new ScopeCase("①教师→本校数据（学校所在城市）+公开统计", "TEACHER",
                        Arrays.asList("上海"), false, true),
                // ②审计员=本校+长三角（参数清单）只读
                new ScopeCase("②审计员→本校+长三角（参数清单）只读", "AUDITOR",
                        Arrays.asList("上海", "苏州", "杭州"), true, false),
                // ③数据分析员=授权范围内全部原始与治理数据（全量，不限城市，B-04）
                new ScopeCase("③数据分析员→全量（全部城市）", "DATA_ANALYST",
                        Arrays.asList("上海", "苏州", "杭州", "北京"), false, false),
                // ④专业负责人=全校业务数据
                new ScopeCase("④专业负责人→全校范围", "PROGRAM_DIRECTOR",
                        Arrays.asList("上海", "苏州", "杭州", "北京"), false, false),
                // ⑤公开统计=仅聚合：指标卡/图表类查询不得返回原始记录明细（对全部业务角色生效）
                new ScopeCase("⑤公开统计→仅聚合（指标卡/图表类查询不得返回原始记录明细）",
                        "TEACHER,DATA_ANALYST,PROGRAM_DIRECTOR,AUDITOR", null, false, true));
    }

    // ================= 按记录城市归属判定（未配置学校城市 / 清单外城市） =================

    @Test
    @DisplayName("[REQ-02][AC-03][REQ-13] 学校城市未配置：本校明细显式拒绝不猜测，不放行全部、不降级空列表")
    void ac03_cityAttribution_schoolCityUnconfigured_teacherDeniedExplicitlyNotGuessing() throws Exception {
        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        ResponseEntity<?> teacher = analysisQueryController.query(cityRequest(null), 1L, "TEACHER");

        // T109 口径：明确提示（409），不猜测本地城市；既不得 200 放行全部城市，也不得 200 空列表冒充无数据
        assertThat(teacher.getStatusCodeValue()).isEqualTo(409);
        JsonNode body = OBJECT_MAPPER.valueToTree(teacher.getBody());
        assertThat(body.path("message").asText()).contains("学校所在城市");
        assertThat(body.path("items").isMissingNode())
                .as("越权/不可判定不得降级为空列表冒充无结果（plan.md#错误处理）")
                .isTrue();
    }

    @Test
    @DisplayName("[REQ-02][AC-03] 学校城市未配置：审计员范围=长三角清单仍可判定部分，不猜测本校、不放行清单外")
    void ac03_cityAttribution_schoolCityUnconfigured_auditorLimitedToRegionList() throws Exception {
        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        ResponseEntity<?> auditor = analysisQueryController.query(cityRequest(null), 1L, "AUDITOR");

        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
        JsonNode body = OBJECT_MAPPER.valueToTree(auditor.getBody());
        // 口径对齐 user-service DataScopePolicy：学校城市未配置→本校明细不猜测（上海不按本地放行），
        // 长三角清单可判定（苏州/杭州）；清单外城市（北京）不得出现
        assertThat(cityKeys(body)).containsExactlyInAnyOrder("苏州", "杭州");
    }

    // ================= 越权 403 不降级为空列表 =================

    @Test
    @DisplayName("[REQ-02][AC-03] 越权 403 不降级为空列表：功能越权与数据范围越权显式拒绝，不以空数据冒充无结果")
    void ac03_overreachDeniedWith403_neverDegradesToEmptyList() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        // 功能越权：系统管理员数据范围=系统配置数据（INV-15/16）→ 403 契约错误体，不是空指标卡
        ResponseEntity<?> admin = dashboardController.metrics(
                null, null, null, null, null, null, 1L, "SYSTEM_ADMIN");
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        JsonNode adminBody = OBJECT_MAPPER.valueToTree(admin.getBody());
        assertThat(adminBody.path("code").asText()).isEqualTo("FORBIDDEN");
        assertThat(adminBody.path("message").asText()).isNotEmpty();
        assertThat(adminBody.path("items").isMissingNode()).isTrue();

        // 只读越权：审计员写操作 403（INV-15），不触达业务服务
        ResponseEntity<?> auditorWrite = createTargetEnterprise("越权写入企业", "AUDITOR");
        assertThat(auditorWrite.getStatusCodeValue()).isEqualTo(403);
        Mockito.verify(targetEnterpriseService, Mockito.never())
                .createTarget(any(TargetEnterpriseSaveRequest.class), any(Long.class));

        // 数据范围越权：教师显式查询清单外城市（北京）→ 403 明确拒绝，不得 200 空列表冒充无结果
        ResponseEntity<?> teacher = analysisQueryController.query(
                cityRequest(Arrays.asList("北京")), 1L, "TEACHER");
        assertThat(teacher.getStatusCodeValue()).isEqualTo(403);
        JsonNode teacherBody = OBJECT_MAPPER.valueToTree(teacher.getBody());
        assertThat(teacherBody.path("message").asText()).isNotEmpty();
        assertThat(teacherBody.path("items").isMissingNode()).isTrue();

        // 数据范围越权：审计员显式查询清单外城市（北京）→ 403（本校+长三角之外）
        ResponseEntity<?> auditor = analysisQueryController.query(
                cityRequest(Arrays.asList("北京")), 1L, "AUDITOR");
        assertThat(auditor.getStatusCodeValue()).isEqualTo(403);
    }

    // ================= AC-03 其余 6 个查询入口逐一接线断言 =================

    // Implements: [REQ-02] [AC-03] tasks.md T402 — 6 个消费正式记录的查询入口范围过滤（红→绿）：
    // 教师仅本校（学校所在城市）、审计员本校+长三角清单、数据分析员全量；范围外显式城市参数 403
    // 不降级空列表；学校所在城市未配置 → 教师 409 显式拒绝、审计员退化仅长三角（REQ-13 不猜测）。

    @Test
    @DisplayName("[REQ-02][AC-03] jobs 入口：教师仅本校、审计员本校+长三角、分析员全量；范围外城市 403；未配置 409/退化")
    void ac03_jobs_queryResultsOnlyContainDataWithinScope() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        JsonNode teacher = body(jobDemandController.jobs(
                null, null, null, null, null, null, 1, 10, 1L, "TEACHER"));
        assertThat(teacher.path("totalCount").asLong()).as("教师仅本校（上海）").isEqualTo(1L);
        assertThat(jobNames(teacher)).containsExactly("Java开发");

        JsonNode auditor = body(jobDemandController.jobs(
                null, null, null, null, null, null, 1, 10, 1L, "AUDITOR"));
        assertThat(auditor.path("totalCount").asLong()).as("审计员本校+长三角").isEqualTo(3L);
        assertThat(jobNames(auditor)).doesNotContain("算法工程师");

        JsonNode analyst = body(jobDemandController.jobs(
                null, null, null, null, null, null, 1, 10, 1L, "DATA_ANALYST"));
        assertThat(analyst.path("totalCount").asLong()).as("分析员全量").isEqualTo(4L);

        // 范围外显式城市参数 → 403 明确拒绝，不降级为空列表
        ResponseEntity<?> denied = jobDemandController.jobs(
                null, null, null, Arrays.asList("北京"), null, null, 1, 10, 1L, "TEACHER");
        assertThat(denied.getStatusCodeValue()).isEqualTo(403);
        assertThat(body(denied).path("message").asText()).isNotEmpty();

        // 学校城市未配置：教师 409 显式拒绝；审计员退化仅长三角（苏州/杭州）
        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        ResponseEntity<?> teacherUnresolved = jobDemandController.jobs(
                null, null, null, null, null, null, 1, 10, 1L, "TEACHER");
        assertThat(teacherUnresolved.getStatusCodeValue()).isEqualTo(409);
        assertThat(body(teacherUnresolved).path("message").asText()).contains("学校所在城市");
        JsonNode auditorDegraded = body(jobDemandController.jobs(
                null, null, null, null, null, null, 1, 10, 1L, "AUDITOR"));
        assertThat(auditorDegraded.path("totalCount").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[REQ-02][AC-03] skill-hotness 入口：教师仅本校、审计员本校+长三角、分析员全量；范围外城市 403；未配置 409/退化")
    void ac03_skillHotness_queryResultsOnlyContainDataWithinScope() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecordsWithTags();

        JsonNode teacher = body(skillHotnessController.skillHotness(
                null, null, null, null, null, null, 1, 10, 1L, "TEACHER"));
        assertThat(teacher.path("total").asLong()).as("教师仅本校标签（Java）").isEqualTo(1L);
        assertThat(tagNames(teacher.path("items"))).containsExactlyInAnyOrder("Java");

        JsonNode auditor = body(skillHotnessController.skillHotness(
                null, null, null, null, null, null, 1, 10, 1L, "AUDITOR"));
        assertThat(auditor.path("total").asLong()).as("审计员本校+长三角标签").isEqualTo(2L);
        assertThat(tagNames(auditor.path("items"))).containsExactlyInAnyOrder("Java", "MySQL");

        JsonNode analyst = body(skillHotnessController.skillHotness(
                null, null, null, null, null, null, 1, 10, 1L, "DATA_ANALYST"));
        assertThat(analyst.path("total").asLong()).as("分析员全量标签").isEqualTo(3L);

        ResponseEntity<?> denied = skillHotnessController.skillHotness(
                null, null, null, Arrays.asList("北京"), null, null, 1, 10, 1L, "TEACHER");
        assertThat(denied.getStatusCodeValue()).isEqualTo(403);

        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        ResponseEntity<?> teacherUnresolved = skillHotnessController.skillHotness(
                null, null, null, null, null, null, 1, 10, 1L, "TEACHER");
        assertThat(teacherUnresolved.getStatusCodeValue()).isEqualTo(409);
        JsonNode auditorDegraded = body(skillHotnessController.skillHotness(
                null, null, null, null, null, null, 1, 10, 1L, "AUDITOR"));
        // 审计员退化仅长三角（苏州/杭州）：上海记录的 Java 标签不进结果
        assertThat(tagNames(auditorDegraded.path("items"))).containsExactlyInAnyOrder("MySQL");
    }

    @Test
    @DisplayName("[REQ-02][AC-03] software-trend 入口：教师仅本校、审计员本校+长三角、分析员全量；范围外城市 403；未配置 409/退化")
    void ac03_softwareTrend_queryResultsOnlyContainDataWithinScope() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        JsonNode teacher = body(softwareTrendController.softwareTrend(
                "3", null, null, null, null, null, null, 1L, "TEACHER"));
        assertThat(softwareCountAt(teacher, "2026-11")).as("教师仅本校（上海）").isEqualTo(1L);

        JsonNode auditor = body(softwareTrendController.softwareTrend(
                "3", null, null, null, null, null, null, 1L, "AUDITOR"));
        assertThat(softwareCountAt(auditor, "2026-11")).as("审计员本校+长三角").isEqualTo(3L);

        JsonNode analyst = body(softwareTrendController.softwareTrend(
                "3", null, null, null, null, null, null, 1L, "DATA_ANALYST"));
        assertThat(softwareCountAt(analyst, "2026-11")).as("分析员全量").isEqualTo(4L);

        ResponseEntity<?> denied = softwareTrendController.softwareTrend(
                "3", null, null, null, Arrays.asList("北京"), null, null, 1L, "TEACHER");
        assertThat(denied.getStatusCodeValue()).isEqualTo(403);

        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        ResponseEntity<?> teacherUnresolved = softwareTrendController.softwareTrend(
                "3", null, null, null, null, null, null, 1L, "TEACHER");
        assertThat(teacherUnresolved.getStatusCodeValue()).isEqualTo(409);
        JsonNode auditorDegraded = body(softwareTrendController.softwareTrend(
                "3", null, null, null, null, null, null, 1L, "AUDITOR"));
        assertThat(softwareCountAt(auditorDegraded, "2026-11")).isEqualTo(2L);
    }

    @Test
    @DisplayName("[REQ-02][AC-03] ai-collaboration 环形图入口（公开统计聚合也按城市归属过滤）：范围外城市 403；未配置 409/退化")
    void ac03_aiCollaborationRing_aggregatesFilteredByCityAttribution() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        JsonNode teacher = body(aiCollaborationController.aiCollaboration(
                null, null, null, null, null, null, 1L, "TEACHER"));
        assertThat(teacher.path("collaborativeCount").asLong()).as("聚合也按城市归属过滤（教师=本校）").isEqualTo(1L);
        assertThat(teacher.path("nonCollaborativeCount").asLong()).isEqualTo(0L);

        JsonNode auditor = body(aiCollaborationController.aiCollaboration(
                null, null, null, null, null, null, 1L, "AUDITOR"));
        assertThat(auditor.path("collaborativeCount").asLong()).isEqualTo(3L);

        JsonNode analyst = body(aiCollaborationController.aiCollaboration(
                null, null, null, null, null, null, 1L, "DATA_ANALYST"));
        assertThat(analyst.path("collaborativeCount").asLong()).isEqualTo(4L);

        ResponseEntity<?> denied = aiCollaborationController.aiCollaboration(
                null, null, null, Arrays.asList("北京"), null, null, 1L, "TEACHER");
        assertThat(denied.getStatusCodeValue()).isEqualTo(403);

        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        ResponseEntity<?> teacherUnresolved = aiCollaborationController.aiCollaboration(
                null, null, null, null, null, null, 1L, "TEACHER");
        assertThat(teacherUnresolved.getStatusCodeValue()).isEqualTo(409);
        JsonNode auditorDegraded = body(aiCollaborationController.aiCollaboration(
                null, null, null, null, null, null, 1L, "AUDITOR"));
        assertThat(auditorDegraded.path("collaborativeCount").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[REQ-02][AC-03] course-matching 入口：教师仅本校、审计员本校+长三角、分析员全量；范围外城市 403；未配置 409/退化")
    void ac03_courseMatching_queryResultsOnlyContainDataWithinScope() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecordsWithTags();

        JsonNode teacher = body(courseMatchingController.courseMatching(
                null, null, null, null, null, null, null, 1L, "TEACHER"));
        assertThat(teacher.path("dataSufficient").asBoolean()).isTrue();
        assertThat(tagNames(teacher.path("gapTags"))).containsExactlyInAnyOrder("Java");

        JsonNode auditor = body(courseMatchingController.courseMatching(
                null, null, null, null, null, null, null, 1L, "AUDITOR"));
        assertThat(tagNames(auditor.path("gapTags"))).containsExactlyInAnyOrder("Java", "MySQL");

        JsonNode analyst = body(courseMatchingController.courseMatching(
                null, null, null, null, null, null, null, 1L, "DATA_ANALYST"));
        assertThat(tagNames(analyst.path("gapTags"))).containsExactlyInAnyOrder("Java", "MySQL", "Kubernetes");

        ResponseEntity<?> denied = courseMatchingController.courseMatching(
                null, null, null, Arrays.asList("北京"), null, null, null, 1L, "TEACHER");
        assertThat(denied.getStatusCodeValue()).isEqualTo(403);

        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        ResponseEntity<?> teacherUnresolved = courseMatchingController.courseMatching(
                null, null, null, null, null, null, null, 1L, "TEACHER");
        assertThat(teacherUnresolved.getStatusCodeValue()).isEqualTo(409);
        JsonNode auditorDegraded = body(courseMatchingController.courseMatching(
                null, null, null, null, null, null, null, 1L, "AUDITOR"));
        // 审计员退化仅长三角（苏州/杭州）：上海记录的 Java 标签不进结果
        assertThat(tagNames(auditorDegraded.path("gapTags"))).containsExactlyInAnyOrder("MySQL");
    }

    @Test
    @DisplayName("[REQ-02][AC-03] regions 区域对比入口（聚合也按城市归属过滤）：范围外城市 403；未配置 409 显式拒绝")
    void ac03_regionComparison_aggregatesFilteredByCityAttribution() throws Exception {
        givenConfigs("上海", true, Arrays.asList("苏州", "杭州"));
        insertScopeFixtureRecords();

        JsonNode teacher = body(regionController.regions(
                null, null, null, null, null, null, 1L, "TEACHER"));
        assertThat(cityNames(teacher)).as("教师仅本校（上海）").containsExactly("上海");
        // 三范围计数同样按城市归属过滤（公开统计聚合口径）：本校 1、长三角 0、公开 1
        JsonNode teacherRegions = teacher.path("regions");
        assertThat(teacherRegions.get(0).path("count").asLong()).isEqualTo(1L);
        assertThat(teacherRegions.get(1).path("count").asLong()).isEqualTo(0L);
        assertThat(teacherRegions.get(2).path("count").asLong()).isEqualTo(1L);

        JsonNode auditor = body(regionController.regions(
                null, null, null, null, null, null, 1L, "AUDITOR"));
        assertThat(cityNames(auditor)).containsExactlyInAnyOrder("上海", "苏州", "杭州");
        assertThat(auditor.path("regions").get(2).path("count").asLong()).isEqualTo(3L);

        JsonNode analyst = body(regionController.regions(
                null, null, null, null, null, null, 1L, "DATA_ANALYST"));
        assertThat(cityNames(analyst)).containsExactlyInAnyOrder("上海", "苏州", "杭州", "北京");

        ResponseEntity<?> denied = regionController.regions(
                null, null, null, Arrays.asList("北京"), null, null, 1L, "TEACHER");
        assertThat(denied.getStatusCodeValue()).isEqualTo(403);

        // 学校城市未配置 → 409 显式拒绝（T109：区域对比须标记本校，未配置即拒绝，不猜测）；
        // 审计员数据范围虽退化为长三角，本入口仍无法标记本校 → 同 409，不放行不猜测
        givenConfigs(null, false, Arrays.asList("苏州", "杭州"));
        ResponseEntity<?> teacherUnresolved = regionController.regions(
                null, null, null, null, null, null, 1L, "TEACHER");
        assertThat(teacherUnresolved.getStatusCodeValue()).isEqualTo(409);
        ResponseEntity<?> auditorUnresolved = regionController.regions(
                null, null, null, null, null, null, 1L, "AUDITOR");
        assertThat(auditorUnresolved.getStatusCodeValue()).isEqualTo(409);
    }

    // ================= 五类范围表行 =================

    /** AC-03 五类范围表行：名称、X-User-Roles、预期结果城市集合、是否只读、是否公开统计（仅聚合）。 */
    private static final class ScopeCase {
        final String name;
        final String roles;
        final List<String> expectedCities;
        final boolean readOnly;
        final boolean aggregateOnly;

        ScopeCase(String name, String roles, List<String> expectedCities,
                  boolean readOnly, boolean aggregateOnly) {
            this.name = name;
            this.roles = roles;
            this.expectedCities = expectedCities;
            this.readOnly = readOnly;
            this.aggregateOnly = aggregateOnly;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    // ================= 断言与请求工具 =================

    private static AnalysisQueryRequest cityRequest(List<String> cities) {
        AnalysisFilter filter = new AnalysisFilter();
        filter.setCities(cities);
        AnalysisQueryRequest request = new AnalysisQueryRequest();
        request.setDimension("city");
        request.setFilter(filter);
        return request;
    }

    private static List<String> cityKeys(JsonNode body) {
        List<String> keys = new ArrayList<String>();
        for (JsonNode item : body.path("items")) {
            keys.add(item.path("key").asText());
        }
        return keys;
    }

    private static JsonNode body(ResponseEntity<?> response) {
        return OBJECT_MAPPER.valueToTree(response.getBody());
    }

    /** 岗位需求明细条目名（jobs[].name）。 */
    private static List<String> jobNames(JsonNode body) {
        List<String> names = new ArrayList<String>();
        for (JsonNode item : body.path("jobs")) {
            names.add(item.path("name").asText());
        }
        return names;
    }

    /** 标签名（items/gapTags[].tagName）。 */
    private static List<String> tagNames(JsonNode node) {
        List<String> names = new ArrayList<String>();
        for (JsonNode item : node) {
            names.add(item.path("tagName").asText());
        }
        return names;
    }

    /** 区域对比城市行名（cities[].city）。 */
    private static List<String> cityNames(JsonNode body) {
        List<String> names = new ArrayList<String>();
        for (JsonNode item : body.path("cities")) {
            names.add(item.path("city").asText());
        }
        return names;
    }

    /** 软件岗位趋势指定月 softwareCount（monthly[].softwareCount）。 */
    private static long softwareCountAt(JsonNode body, String month) {
        for (JsonNode point : body.path("monthly")) {
            if (month.equals(point.path("month").asText())) {
                return point.path("softwareCount").asLong();
            }
        }
        throw new AssertionError("趋势无该月份：" + month);
    }

    /** 公开统计仅聚合口径（spec.md#术语表）：响应树不得出现原始记录明细字段。 */
    private static void assertAggregatePresentationOnly(JsonNode node, String path) {
        if (node.isObject()) {
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                assertThat(RAW_RECORD_DETAIL_FIELDS)
                        .as("公开统计（指标卡/图表）不得返回原始记录明细字段：%s.%s", path, name)
                        .doesNotContain(name);
                assertAggregatePresentationOnly(node.get(name), path + "." + name);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertAggregatePresentationOnly(node.get(i), path + "[" + i + "]");
            }
        }
    }

    private ResponseEntity<?> createTargetEnterprise(String enterpriseName, String roles) {
        TargetEnterpriseSaveRequest request = new TargetEnterpriseSaveRequest();
        request.setEnterpriseName(enterpriseName);
        return targetEnterpriseController.create(request, 1L, roles);
    }

    // ================= 用户服务配置（school-city / region-cities，B-04） =================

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

    // ================= 夹具：上海=本校、苏州/杭州=清单内、北京=清单外 =================

    private List<Long> insertScopeFixtureRecords() throws Exception {
        List<Long> ids = new ArrayList<Long>();
        ids.add(insertRecord("甲公司", "Java开发", "2026-11-01 10:00:00", "上海"));
        ids.add(insertRecord("乙公司", "前端开发", "2026-11-02 10:00:00", "苏州"));
        ids.add(insertRecord("丙公司", "测试工程师", "2026-11-03 10:00:00", "杭州"));
        ids.add(insertRecord("丁公司", "算法工程师", "2026-11-04 10:00:00", "北京"));
        return ids;
    }

    /** 带标签夹具：上海→Java、苏州→MySQL、北京→Kubernetes（标签随记录城市归属受范围过滤）。 */
    private List<Long> insertScopeFixtureRecordsWithTags() throws Exception {
        List<Long> ids = insertScopeFixtureRecords();
        long tagJava = insertStandardTag("Java");
        long tagMySql = insertStandardTag("MySQL");
        long tagKubernetes = insertStandardTag("Kubernetes");
        insertTagMapping(ids.get(0), "Java", tagJava);
        insertTagMapping(ids.get(1), "MySQL", tagMySql);
        insertTagMapping(ids.get(3), "Kubernetes", tagKubernetes);
        return ids;
    }

    private long insertRecord(String company, String job, String publishTime, String city) throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask();
        }
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, publish_time, city, is_formal, is_duplicate, "
                             + "is_discarded, is_ai_collaborative, software_category) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 0, 0, 1, 'SOFTWARE_DEV')",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, fixtureTaskId);
            ps.setInt(2, 1);
            ps.setString(3, company);
            ps.setString(4, company);
            ps.setString(5, job);
            ps.setString(6, job);
            ps.setString(7, publishTime);
            ps.setString(8, city);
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
                    "INSERT INTO upload_session (session_code, file_name, status) VALUES ('DATASCPTEST00001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                java.sql.ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) VALUES ('DATASCPTEST00001', ?, 'COMPLETED')",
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
