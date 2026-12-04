package com.jLu.service;

// Implements: [REQ-26][AC-32][AC-33][AC-34][INV-12] tasks.md T141/T142 — 课程更新建议提交/审批服务测试（红→绿 TDD）
// plan.md#2.7 建议采纳与课程审批：审批通过单事务校验状态→应用正式课程变更→追加审计→版本条件更新，
//   版本号防丢失更新；spec.md#REQ-26/INV-12：仅最终审批完成后生效，驳回/放弃不触碰正式课程。
// AC-34：审批生效后新增内容显示新增标记 is_new=1（course/course_module/skill_knowledge_point；
//   curriculum 无 is_new 列，不改表结构）；既有内容 UPDATE 不置 is_new（不显示"已更新"）。
// 变更项按 course_update_item INSERT/UPDATE × 四类对象表达（changeType 与 recommendedType 解绑）；
//   应用逻辑与维护链路 change_payload 严格对称（T129~T132 创建链路 payload 可回放为实体写入）。
// 失败显式（plan.md#3.6）：非法状态转移/版本失配 → 409；payload.target_id 悬空 → 404；
//   payload 缺必填 → 422；均状态不变、正式实体零写入、无审计写入。
// JDBC 造数（SuggestionReviewServiceTest 范式），真实 MySQL 验证 SQL 与库结构一致。
import com.jLu.client.CacheInvalidateClient;
import com.jLu.client.StandardTagExistenceClient;
import com.jLu.dto.CourseModuleSaveRequest;
import com.jLu.dto.CourseSaveRequest;
import com.jLu.dto.CourseUpdateActionRequest;
import com.jLu.dto.CourseUpdateApprovalRequest;
import com.jLu.dto.CourseUpdateItemRequest;
import com.jLu.dto.CourseUpdateSaveRequest;
import com.jLu.dto.CourseUpdateSuggestionDetail;
import com.jLu.dto.CurriculumSaveRequest;
import com.jLu.dto.KnowledgePointSaveRequest;
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.dto.SkillTagExistenceResponse;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.CourseAuditRecordMapper;
import com.jLu.mapper.CourseUpdateSuggestionMapper;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.support.FixedClock;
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
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;

class CourseUpdateServiceTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private CourseUpdateService service;
    private CacheInvalidateClient cacheInvalidateClient;
    private CurriculumService curriculumService;
    private KnowledgePointService knowledgePointService;
    private long curriculumId;
    private long courseId;
    private long moduleId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "course-update-service-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS course_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "course-update-service-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CurriculumMapper.class);
        configuration.addMapper(KnowledgePointMapper.class);
        configuration.addMapper(CourseUpdateSuggestionMapper.class);
        configuration.addMapper(CourseAuditRecordMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    private static String courseDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "course_db" + suffix;
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM course_audit_record");
            s.execute("DELETE FROM knowledge_point_tag_rel");
            s.execute("DELETE FROM skill_knowledge_point");
            s.execute("DELETE FROM course_module");
            s.execute("DELETE FROM course");
            s.execute("DELETE FROM curriculum");
            s.execute("DELETE FROM course_update_item");
            s.execute("DELETE FROM course_update_suggestion");
        }
        curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        courseId = insertCourse(curriculumId, "既有课程", "TSE900");
        moduleId = insertModule(courseId, "既有模块", 1);

        session = sqlSessionFactory.openSession(true);
        CourseUpdateSuggestionMapper suggestionMapper = session.getMapper(CourseUpdateSuggestionMapper.class);
        CourseUpdateSuggestionService suggestionService = new CourseUpdateSuggestionService(suggestionMapper);
        AuditRecorder auditRecorder = new AuditRecorder(session.getMapper(CourseAuditRecordMapper.class));
        cacheInvalidateClient = Mockito.mock(CacheInvalidateClient.class);
        service = new CourseUpdateService(suggestionMapper,
                session.getMapper(CurriculumMapper.class),
                session.getMapper(KnowledgePointMapper.class),
                suggestionService, auditRecorder,
                FixedClock.at(Instant.parse("2026-12-04T02:00:00Z")), cacheInvalidateClient);
        curriculumService = new CurriculumService(session.getMapper(CurriculumMapper.class), suggestionService);
        StandardTagExistenceClient tagExistenceClient = Mockito.mock(StandardTagExistenceClient.class);
        Mockito.when(tagExistenceClient.checkExistence(any(SkillTagExistenceRequest.class)))
                .thenAnswer(invocation -> {
                    SkillTagExistenceRequest request = invocation.getArgument(0);
                    SkillTagExistenceResponse response = new SkillTagExistenceResponse();
                    response.setExistingTagIds(new ArrayList<String>(request.getTagIds()));
                    return response;
                });
        knowledgePointService = new KnowledgePointService(session.getMapper(KnowledgePointMapper.class),
                session.getMapper(CurriculumMapper.class), suggestionService, tagExistenceClient);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 审批通过=单事务生效+审计（AC-32/INV-12、plan.md#2.7） =================

    @Test
    @DisplayName("[AC-32][INV-12][plan.md#2.7] 审批通过=应用正式变更+状态 EFFECTIVE+审计“课程更新审批通过”同事务；未审批零写入")
    void approve_shouldApplyFormalChangesWithAudit() throws Exception {
        long suggestionId = submitSuggestion(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V9"))), 7L);
        assertThat(countTable("curriculum")).isEqualTo(1);

        CourseUpdateSuggestionDetail detail = service.approveSuggestion(
                suggestionId, approval("通过", "同意", 1), 66L);

        assertThat(detail.getStatus()).isEqualTo("EFFECTIVE");
        assertThat(detail.getReviewedBy()).isEqualTo("66");
        // 固定时钟 2026-12-04T02:00:00Z = 业务时区 2026-12-04T10:00:00
        assertThat(detail.getReviewedAt()).isEqualTo("2026-12-04T10:00:00");
        assertThat(detail.getVersion()).isEqualTo(2);
        List<Map<String, Object>> rows = queryRows("SELECT version_no FROM curriculum WHERE version_no = 'V9'");
        assertThat(rows).hasSize(1);
        List<Map<String, Object>> audits = queryRows(
                "SELECT user_id, action, target_type, target_id, detail FROM course_audit_record");
        assertThat(audits).hasSize(1);
        assertThat(String.valueOf(audits.get(0).get("user_id"))).isEqualTo("66");
        assertThat(String.valueOf(audits.get(0).get("action"))).isEqualTo("课程更新审批通过");
        assertThat(String.valueOf(audits.get(0).get("target_type"))).isEqualTo("COURSE_UPDATE_SUGGESTION");
        assertThat(String.valueOf(audits.get(0).get("target_id"))).isEqualTo(String.valueOf(suggestionId));
        assertThat(String.valueOf(audits.get(0).get("detail"))).contains("通过");
    }

    // ================= AC-34：INSERT 落实体行 is_new=1 =================

    @Test
    @DisplayName("[AC-34] INSERT×四类对象落实体行：course/course_module/skill_knowledge_point is_new=1、知识点写 knowledge_point_tag_rel")
    void approve_insertItems_shouldMarkNewRowsWithIsNew() throws Exception {
        long suggestionId = submitSuggestion(save(null,
                item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V2")),
                item("INSERT", "COURSE", null, courseInsertPayload()),
                item("INSERT", "COURSE_MODULE", null, moduleInsertPayload()),
                item("INSERT", "SKILL_KNOWLEDGE_POINT", null, skpInsertPayload())),
                7L);

        service.approveSuggestion(suggestionId, approval("通过", null, 1), 66L);

        List<Map<String, Object>> courses = queryRows(
                "SELECT is_new FROM course WHERE course_code = 'TSE001'");
        assertThat(courses).hasSize(1);
        assertThat(isFlag(courses.get(0).get("is_new"))).isTrue();
        List<Map<String, Object>> modules = queryRows(
                "SELECT is_new FROM course_module WHERE module_name = '测试设计'");
        assertThat(modules).hasSize(1);
        assertThat(isFlag(modules.get(0).get("is_new"))).isTrue();
        List<Map<String, Object>> skps = queryRows(
                "SELECT is_new, name FROM skill_knowledge_point WHERE skill_point_code = 'SKP-001'");
        assertThat(skps).hasSize(1);
        assertThat(isFlag(skps.get(0).get("is_new"))).isTrue();
        assertThat(String.valueOf(skps.get(0).get("name"))).isEqualTo("测试用例设计");
        List<Map<String, Object>> rels = queryRows(
                "SELECT standard_tag_id FROM knowledge_point_tag_rel ORDER BY standard_tag_id");
        assertThat(rels).hasSize(2);
        assertThat(String.valueOf(rels.get(0).get("standard_tag_id"))).isEqualTo("201");
        assertThat(String.valueOf(rels.get(1).get("standard_tag_id"))).isEqualTo("202");
    }

    // ================= AC-34：UPDATE 不置 is_new =================

    @Test
    @DisplayName("[AC-34] UPDATE×四类对象按 target_id 修改既有行且不置 is_new（既有内容不显示“已更新”）；知识点标签关联按 tagIds 替换")
    void approve_updateItems_shouldNotMarkExistingRowsAsNew() throws Exception {
        long skpId = insertKnowledgePoint(moduleId, "SKP-900", "旧知识点", "旧目标");
        insertTagRel(skpId, 999L);
        long suggestionId = submitSuggestion(save(null,
                item("UPDATE", "CURRICULUM", String.valueOf(curriculumId), curriculumInsertPayload("V3")),
                item("UPDATE", "COURSE", String.valueOf(courseId), courseUpdatePayload()),
                item("UPDATE", "COURSE_MODULE", String.valueOf(moduleId), moduleUpdatePayload()),
                item("UPDATE", "SKILL_KNOWLEDGE_POINT", String.valueOf(skpId), skpUpdatePayload())),
                7L);

        service.approveSuggestion(suggestionId, approval("通过", null, 1), 66L);

        assertThat(isFlag(queryRows("SELECT is_new FROM course WHERE id = " + courseId).get(0).get("is_new")))
                .isFalse();
        assertThat(isFlag(queryRows("SELECT is_new FROM course_module WHERE id = " + moduleId).get(0).get("is_new")))
                .isFalse();
        assertThat(isFlag(queryRows("SELECT is_new FROM skill_knowledge_point WHERE id = " + skpId).get(0).get("is_new")))
                .isFalse();
        assertThat(String.valueOf(queryRows("SELECT course_name FROM course WHERE id = " + courseId)
                .get(0).get("course_name"))).isEqualTo("软件测试（修订）");
        assertThat(String.valueOf(queryRows("SELECT version_no FROM curriculum WHERE id = " + curriculumId)
                .get(0).get("version_no"))).isEqualTo("V3");
        List<Map<String, Object>> rels = queryRows(
                "SELECT standard_tag_id FROM knowledge_point_tag_rel WHERE knowledge_point_id = " + skpId
                        + " ORDER BY standard_tag_id");
        assertThat(rels).hasSize(2);
        assertThat(String.valueOf(rels.get(0).get("standard_tag_id"))).isEqualTo("201");
    }

    // ================= 维护链路 payload 回放对称（REQ-26） =================

    @Test
    @DisplayName("[REQ-26][INV-12] 维护链路 change_payload 与应用逻辑严格对称：创建链路建议可回放为实体写入")
    void approve_chainPayloads_shouldReplayIntoFormalEntities() throws Exception {
        // 课程体系/课程/模块/知识点（新建与修改）均由维护链路生成建议（T129~T132 payload schema）
        long curriculumSuggestionId = parseSuggestionId(
                curriculumService.createCurriculum(curriculumRequest("数据科学", "2026-2027", "V1", "新体系"), 7L));
        long courseSuggestionId = parseSuggestionId(
                curriculumService.createCourse(curriculumId, courseRequest("软件测试", "TSE001"), 7L));
        long moduleSuggestionId = parseSuggestionId(
                curriculumService.createModule(courseId, moduleRequest("测试设计", 1), 7L));
        long skpSuggestionId = parseSuggestionId(
                knowledgePointService.createKnowledgePoint(courseId, skpRequest("SKP-001", "测试用例设计"), 7L));

        service.approveSuggestion(curriculumSuggestionId, approval("通过", null, 1), 66L);
        service.approveSuggestion(courseSuggestionId, approval("通过", null, 1), 66L);
        service.approveSuggestion(moduleSuggestionId, approval("通过", null, 1), 66L);
        service.approveSuggestion(skpSuggestionId, approval("通过", null, 1), 66L);

        assertThat(countTable("curriculum")).isEqualTo(2);
        List<Map<String, Object>> course = queryRows(
                "SELECT curriculum_id, course_name, course_code, is_new FROM course WHERE course_code = 'TSE001'");
        assertThat(course).hasSize(1);
        assertThat(String.valueOf(((Number) course.get(0).get("curriculum_id")).longValue()))
                .isEqualTo(String.valueOf(curriculumId));
        assertThat(isFlag(course.get(0).get("is_new"))).isTrue();
        List<Map<String, Object>> module = queryRows(
                "SELECT course_id, module_name, sort_no FROM course_module WHERE module_name = '测试设计'");
        assertThat(module).hasSize(1);
        assertThat(String.valueOf(((Number) module.get(0).get("course_id")).longValue()))
                .isEqualTo(String.valueOf(courseId));
        List<Map<String, Object>> skp = queryRows(
                "SELECT module_id, skill_point_code, name FROM skill_knowledge_point WHERE skill_point_code = 'SKP-001'");
        assertThat(skp).hasSize(1);
        assertThat(String.valueOf(((Number) skp.get(0).get("module_id")).longValue()))
                .isEqualTo(String.valueOf(moduleId));
        assertThat(countTable("knowledge_point_tag_rel")).isEqualTo(2);

        // 修改链路同样可回放：既有课程/知识点 UPDATE 落库且不置 is_new
        String courseVersion = curriculumService.getCourse(courseId).getVersion();
        long courseUpdateId = parseSuggestionId(
                curriculumService.updateCourse(courseId, courseUpdateRequest(courseVersion), 7L));
        long skpId = ((Number) queryRows("SELECT id FROM skill_knowledge_point WHERE skill_point_code = 'SKP-001'")
                .get(0).get("id")).longValue();
        KnowledgePointSaveRequest kpUpdate = skpRequest(null, "知识点（修订）");
        kpUpdate.setTagIds(Arrays.asList("201"));
        kpUpdate.setVersion(knowledgePointService.listKnowledgePoints(courseId).get(0).getVersion());
        long skpUpdateId = parseSuggestionId(
                knowledgePointService.updateKnowledgePoint(skpId, kpUpdate, 7L));
        service.approveSuggestion(courseUpdateId, approval("通过", null, 1), 66L);
        service.approveSuggestion(skpUpdateId, approval("通过", null, 1), 66L);

        List<Map<String, Object>> updated = queryRows(
                "SELECT objective, is_new FROM course WHERE id = " + courseId);
        assertThat(String.valueOf(updated.get(0).get("objective"))).isEqualTo("新课程定位与能力目标");
        assertThat(isFlag(updated.get(0).get("is_new"))).isFalse();
    }

    // ================= 驳回/放弃不触碰实体（AC-33/INV-12） =================

    @Test
    @DisplayName("[AC-33][INV-12] 驳回/放弃不触碰正式内容；仅 PENDING 可审批（非法状态 409 显式）")
    void rejectOrAbandon_shouldNotTouchFormalContent() throws Exception {
        long suggestionId = submitSuggestion(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V9"))), 7L);

        CourseUpdateSuggestionDetail rejected = service.approveSuggestion(
                suggestionId, approval("驳回", "依据不足", 1), 66L);
        assertThat(rejected.getStatus()).isEqualTo("REJECTED");
        assertThat(rejected.getReviewComment()).isEqualTo("依据不足");
        assertThat(countTable("curriculum")).isEqualTo(1);
        assertThat(countTable("course_audit_record")).isZero();

        assertThatThrownBy(() -> service.approveSuggestion(suggestionId, approval("通过", null, 2), 66L))
                .isInstanceOf(StateConflictException.class)
                .hasMessageContaining("仅待审批");

        CourseUpdateSuggestionDetail abandoned = service.abandonSuggestion(suggestionId, action(2));
        assertThat(abandoned.getStatus()).isEqualTo("ABANDONED");
        assertThat(countTable("curriculum")).isEqualTo(1);
    }

    // ================= 失败显式（plan.md#3.6） =================

    @Test
    @DisplayName("[plan.md#3.6] payload.target_id 悬空 → 404、payload 缺必填 → 422，状态不变零写入无审计；版本失配 409")
    void approve_failures_shouldBeExplicit_withoutAnyWrite() throws Exception {
        // JDBC 造数绕过提交校验，验证审批时点的显式失败（悬空 target_id / 内容不完整）
        long danglingId = insertSuggestionRow("PENDING", 1);
        insertItemRow(danglingId, "UPDATE", "COURSE", "999", toJson(courseUpdatePayload()));
        assertThatThrownBy(() -> service.approveSuggestion(danglingId, approval("通过", null, 1), 66L))
                .isInstanceOf(ResourceNotFoundException.class);

        Map<String, Object> incomplete = new LinkedHashMap<String, Object>();
        incomplete.put("academicYear", "2026-2027");
        incomplete.put("versionNo", "V1");
        long incompleteId = insertSuggestionRow("PENDING", 1);
        insertItemRow(incompleteId, "INSERT", "CURRICULUM", null, toJson(incomplete));
        assertThatThrownBy(() -> service.approveSuggestion(incompleteId, approval("通过", null, 1), 66L))
                .isInstanceOf(BusinessValidationException.class);

        long versionId = submitSuggestion(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V9"))), 7L);
        assertThatThrownBy(() -> service.approveSuggestion(versionId, approval("通过", null, 2), 66L))
                .isInstanceOf(StateConflictException.class)
                .hasMessageContaining("版本");

        // 失败显式：状态不变、正式内容零写入、无审计写入
        assertThat(countTable("curriculum")).isEqualTo(1);
        assertThat(countTable("course")).isEqualTo(1);
        assertThat(countTable("course_audit_record")).isZero();
        for (String status : new String[] {String.valueOf(danglingId), String.valueOf(incompleteId),
                String.valueOf(versionId)}) {
            List<Map<String, Object>> rows = queryRows(
                    "SELECT status, version FROM course_update_suggestion WHERE id = " + status);
            assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("PENDING");
            assertThat(((Number) rows.get(0).get("version")).intValue()).isEqualTo(1);
        }
    }

    // ================= 夹具与断言辅助 =================

    private static CourseUpdateItemRequest item(String changeType, String targetType, String targetId,
                                                Map<String, Object> payload) {
        CourseUpdateItemRequest request = new CourseUpdateItemRequest();
        request.setChangeType(changeType);
        request.setTargetType(targetType);
        request.setTargetId(targetId);
        request.setChangePayload(payload);
        return request;
    }

    // ================= 课程内容/建议生效 → 失效数据服务查询结果缓存（T147 失效时机④，plan.md#3.4） =================

    @Test
    @DisplayName("[AC-32][REQ-09~15] 审批通过生效后调用数据服务失效查询结果缓存（失效时机④，plan.md#3.4）")
    void approve_shouldInvalidateQueryResultCache() throws Exception {
        long suggestionId = submitSuggestion(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V9"))), 7L);

        service.approveSuggestion(suggestionId, approval("通过", "同意", 1), 66L);

        Mockito.verify(cacheInvalidateClient, Mockito.times(1)).invalidate();
    }

    @Test
    @DisplayName("[AC-32][REQ-09~15] 驳回不生效不触发缓存失效（spec.md#术语表-查询结果缓存：仅生效变更失效）")
    void reject_shouldNotInvalidateQueryResultCache() throws Exception {
        long suggestionId = submitSuggestion(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V9"))), 7L);

        service.approveSuggestion(suggestionId, approval("驳回", "需补充依据", 1), 66L);

        Mockito.verify(cacheInvalidateClient, Mockito.never()).invalidate();
    }

    @Test
    @DisplayName("[AC-32][REQ-09~15] 缓存失效调用失败只记日志不阻断课程生效，下次查询回源（plan.md#3.4）")
    void approve_cacheInvalidateFailure_shouldLogAndNotBlockEffect() throws Exception {
        long suggestionId = submitSuggestion(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload("V9"))), 7L);
        Mockito.doThrow(new RuntimeException("data-service 不可用（模拟）")).when(cacheInvalidateClient).invalidate();
        Logger logger = (Logger) LoggerFactory.getLogger(CourseUpdateService.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        try {
            CourseUpdateSuggestionDetail detail = service.approveSuggestion(
                    suggestionId, approval("通过", "同意", 1), 66L);
            assertThat(detail.getStatus())
                    .as("缓存失效失败不得阻断课程生效（plan.md#3.4：调用失败记录日志并下次查询回源）")
                    .isEqualTo("EFFECTIVE");
        } finally {
            logger.detachAppender(logs);
        }
        boolean warned = false;
        for (ILoggingEvent event : logs.list) {
            if (event.getFormattedMessage().contains("查询结果缓存失效调用失败")) {
                warned = true;
            }
        }
        assertThat(warned).as("失效调用失败必须显式记录日志（失败显式原则）").isTrue();
    }

    private static CourseUpdateSaveRequest save(Integer version, CourseUpdateItemRequest... items) {
        CourseUpdateSaveRequest request = new CourseUpdateSaveRequest();
        request.setVersion(version);
        List<CourseUpdateItemRequest> list = new ArrayList<CourseUpdateItemRequest>();
        for (CourseUpdateItemRequest item : items) {
            list.add(item);
        }
        request.setItems(list);
        return request;
    }

    private static CourseUpdateActionRequest action(Integer version) {
        CourseUpdateActionRequest request = new CourseUpdateActionRequest();
        request.setVersion(version);
        return request;
    }

    private static CourseUpdateApprovalRequest approval(String decision, String comment, Integer version) {
        CourseUpdateApprovalRequest request = new CourseUpdateApprovalRequest();
        request.setDecision(decision);
        request.setComment(comment);
        request.setVersion(version);
        return request;
    }

    private Map<String, Object> curriculumInsertPayload(String versionNo) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("majorName", "软件工程");
        payload.put("academicYear", "2026-2027");
        payload.put("versionNo", versionNo);
        payload.put("remark", "备注");
        return payload;
    }

    private Map<String, Object> courseInsertPayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("curriculumId", String.valueOf(curriculumId));
        payload.put("courseName", "软件测试");
        payload.put("courseCode", "TSE001");
        payload.put("catalog", "软件测试类");
        payload.put("semester", "2026-2027-1");
        payload.put("credit", "3.5");
        payload.put("hours", 48);
        payload.put("ownerUserId", "7");
        payload.put("objective", "课程定位与能力目标");
        payload.put("syllabus", "课程大纲");
        return payload;
    }

    private Map<String, Object> courseUpdatePayload() {
        Map<String, Object> payload = courseInsertPayload();
        payload.remove("curriculumId");
        payload.put("courseName", "软件测试（修订）");
        return payload;
    }

    private Map<String, Object> moduleInsertPayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("courseId", String.valueOf(courseId));
        payload.put("moduleName", "测试设计");
        payload.put("sortNo", 1);
        return payload;
    }

    private Map<String, Object> moduleUpdatePayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("moduleName", "测试设计（修订）");
        payload.put("sortNo", 2);
        return payload;
    }

    private Map<String, Object> skpInsertPayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("skillPointCode", "SKP-001");
        payload.put("moduleId", String.valueOf(moduleId));
        payload.put("name", "测试用例设计");
        payload.put("abilityGoal", "能设计等价类与边界值用例");
        payload.put("tagIds", Arrays.asList("201", "202"));
        return payload;
    }

    private Map<String, Object> skpUpdatePayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("name", "测试用例设计（修订）");
        payload.put("abilityGoal", "能独立设计测试方案");
        payload.put("tagIds", Arrays.asList("201", "202"));
        return payload;
    }

    private static CurriculumSaveRequest curriculumRequest(String majorName, String academicYear,
                                                           String versionNo, String remark) {
        CurriculumSaveRequest request = new CurriculumSaveRequest();
        request.setMajorName(majorName);
        request.setAcademicYear(academicYear);
        request.setVersionNo(versionNo);
        request.setRemark(remark);
        return request;
    }

    private static CourseSaveRequest courseRequest(String courseName, String courseCode) {
        CourseSaveRequest request = new CourseSaveRequest();
        request.setCourseName(courseName);
        request.setCourseCode(courseCode);
        return request;
    }

    private static CourseSaveRequest courseUpdateRequest(String version) {
        CourseSaveRequest request = new CourseSaveRequest();
        request.setCourseName("既有课程");
        request.setCourseCode("TSE900");
        request.setObjective("新课程定位与能力目标");
        request.setVersion(version);
        return request;
    }

    private static CourseModuleSaveRequest moduleRequest(String moduleName, Integer sortNo) {
        CourseModuleSaveRequest request = new CourseModuleSaveRequest();
        request.setModuleName(moduleName);
        request.setSortNo(sortNo);
        return request;
    }

    private KnowledgePointSaveRequest skpRequest(String skillPointCode, String name) {
        KnowledgePointSaveRequest request = new KnowledgePointSaveRequest();
        request.setSkillPointCode(skillPointCode);
        request.setModuleId(String.valueOf(moduleId));
        request.setName(name);
        request.setTagIds(Arrays.asList("201", "202"));
        return request;
    }

    /** 教师提交建议（创建即提交→PENDING），返回建议 ID。 */
    private long submitSuggestion(CourseUpdateSaveRequest request, Long userId) {
        return Long.parseLong(service.createSuggestion(request, userId).getId());
    }

    private static long parseSuggestionId(com.jLu.dto.CourseUpdateSuggestionView view) {
        return Long.parseLong(view.getSuggestionId());
    }

    private static boolean isFlag(Object value) {
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        return value != null && ((Number) value).intValue() == 1;
    }

    private long countTable(String table) throws Exception {
        List<Map<String, Object>> rows = queryRows("SELECT COUNT(*) AS cnt FROM " + table);
        return ((Number) rows.get(0).get("cnt")).longValue();
    }

    private List<Map<String, Object>> queryRows(String sql) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                for (int i = 1; i <= columns; i++) {
                    row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private long insertCurriculum(String majorName, String academicYear, String versionNo) throws Exception {
        return insert("INSERT INTO curriculum (major_name, academic_year, version_no, created_by)"
                + " VALUES ('" + majorName + "', '" + academicYear + "', '" + versionNo + "', 7)");
    }

    private long insertCourse(long curriculumId, String courseName, String courseCode) throws Exception {
        return insert("INSERT INTO course (curriculum_id, course_name, course_code)"
                + " VALUES (" + curriculumId + ", '" + courseName + "', '" + courseCode + "')");
    }

    private long insertModule(long courseId, String moduleName, int sortNo) throws Exception {
        return insert("INSERT INTO course_module (course_id, module_name, sort_no)"
                + " VALUES (" + courseId + ", '" + moduleName + "', " + sortNo + ")");
    }

    private long insertKnowledgePoint(long moduleId, String skillPointCode, String name, String abilityGoal)
            throws Exception {
        return insert("INSERT INTO skill_knowledge_point (module_id, skill_point_code, name, ability_goal)"
                + " VALUES (" + moduleId + ", '" + skillPointCode + "', '" + name + "', '" + abilityGoal + "')");
    }

    private void insertTagRel(long knowledgePointId, long standardTagId) throws Exception {
        insert("INSERT INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id)"
                + " VALUES (" + knowledgePointId + ", " + standardTagId + ")");
    }

    private long insert(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private static String toJson(Map<String, Object> payload) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("测试夹具序列化失败", e);
        }
    }

    private long insertSuggestionRow(String status, int version) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course_update_suggestion (status, created_by, version) VALUES (?, 7, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, status);
            ps.setInt(2, version);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertItemRow(long suggestionId, String changeType, String targetType,
                               String targetId, String changePayload) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course_update_item (suggestion_id, change_type, target_type, target_id, change_payload)"
                             + " VALUES (?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, suggestionId);
            ps.setString(2, changeType);
            ps.setString(3, targetType);
            ps.setString(4, targetId);
            ps.setString(5, changePayload);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }
}
