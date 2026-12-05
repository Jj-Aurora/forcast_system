package com.jLu.controller;

// Implements: [REQ-26][AC-32][AC-33][AC-34][INV-12] tasks.md T141 — 课程更新建议 API/状态测试（红→绿 TDD）
// plan.md#3.3：GET/POST /course-updates、GET/PUT /course-updates/{id}、POST .../submission、
//   POST .../abandonment、POST .../{id}/approval（请求含决定=通过/驳回、意见、version）；对外路由套 /api/v1 前缀。
// spec.md#REQ-26/AC-32/33/34、INV-12：未审批不得生效（正式课程零写入负向断言）；驳回后原正式课程不变，
//   教师可 PUT 修改后 submission 重提或 abandonment 放弃；生效后新增内容显示新增标记 is_new=1，
//   既有内容不显示"已更新"（无此标记列，断言既有行 is_new 不被置 1 且视图无额外标记字段）。
// 状态机（plan.md#2.3 权威）：PENDING/EFFECTIVE/REJECTED/ABANDONED；创建即提交→PENDING；
//   approval 仅 PENDING（通过→EFFECTIVE 单事务生效/驳回→REJECTED）；submission/abandonment 仅 REJECTED
//   （重提→PENDING/放弃→ABANDONED）；非法转移（EFFECTIVE 再审批、PENDING 放弃等）409 显式。
// 版本防丢失更新（plan.md#2.7）：PUT/submission/abandonment/approval 均带 version，失配 409、缺失 400。
// 角色门（spec.md 用户与角色、INV-15/16）：创建/修改/提交/放弃=TEACHER；审批=仅 PROGRAM_DIRECTOR；
//   读=TEACHER/PROGRAM_DIRECTOR/AUDITOR；SYSTEM_ADMIN→403；未登录 401；错误体 ApiError 契约体（T406-⑧）（plan.md#3.6）。
// Controller 范式：POJO 直接 new Controller（不开 Spring）；AC 断言含实体零写入/is_new 标记，
//   需真实落库（CurriculumControllerTest 真库范式）；Controller 不得直访 Mapper/Client（PackageDependencyTest）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CacheInvalidateClient;
import com.jLu.dto.CourseUpdateActionRequest;
import com.jLu.dto.CourseUpdateApprovalRequest;
import com.jLu.dto.CourseUpdateItemRequest;
import com.jLu.dto.CourseUpdateSaveRequest;
import com.jLu.mapper.CourseAuditRecordMapper;
import com.jLu.mapper.CourseUpdateSuggestionMapper;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import com.jLu.service.CourseUpdateService;
import com.jLu.service.CourseUpdateSuggestionService;
import com.jLu.service.CurriculumService;
import com.jLu.service.support.AuditRecorder;
import com.jLu.support.FixedClock;
import com.jLu.support.MySqlIntegrationTestBase;
import org.mockito.Mockito;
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
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class CourseUpdateControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private CourseUpdateController controller;
    private CurriculumController curriculumController;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "course-update-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS course_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "course-update-controller-test", new JdbcTransactionFactory(),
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
        session = sqlSessionFactory.openSession(true);
        CourseUpdateSuggestionMapper suggestionMapper = session.getMapper(CourseUpdateSuggestionMapper.class);
        CourseUpdateSuggestionService suggestionService = new CourseUpdateSuggestionService(suggestionMapper);
        CourseUpdateService service = new CourseUpdateService(
                suggestionMapper,
                session.getMapper(CurriculumMapper.class),
                session.getMapper(KnowledgePointMapper.class),
                suggestionService,
                new AuditRecorder(session.getMapper(CourseAuditRecordMapper.class)),
                FixedClock.at(Instant.parse("2026-12-04T02:00:00Z")),
                Mockito.mock(CacheInvalidateClient.class));
        controller = new CourseUpdateController(service);
        curriculumController = new CurriculumController(new CurriculumService(
                session.getMapper(CurriculumMapper.class), suggestionService));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 查询（REQ-26） =================

    @Test
    @DisplayName("[REQ-26] GET /course-updates 查询建议列表（状态可筛选）；GET /course-updates/{id} 详情含变更项；不存在 → 404")
    void listAndDetail_shouldReturnSuggestionsWithItems_or404() throws Exception {
        long pendingId = insertSuggestion("PENDING", 1);
        insertItem(pendingId, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));
        insertSuggestion("REJECTED", 1);

        ResponseEntity<?> response = controller.list(null, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.size()).isEqualTo(2);
        assertThat(body.get(0).path("status").asText()).isEqualTo("PENDING");
        assertThat(body.get(0).path("items")).hasSize(1);

        JsonNode filtered = OBJECT_MAPPER.valueToTree(controller.list("PENDING", 1L, "TEACHER").getBody());
        assertThat(filtered.size()).isEqualTo(1);
        assertThat(controller.list("待审批", 1L, "TEACHER").getStatusCodeValue()).isEqualTo(400);

        JsonNode detail = OBJECT_MAPPER.valueToTree(controller.detail(pendingId, 1L, "PROGRAM_DIRECTOR").getBody());
        assertThat(detail.path("items").get(0).path("changeType").asText()).isEqualTo("INSERT");
        assertThat(detail.path("items").get(0).path("targetType").asText()).isEqualTo("CURRICULUM");
        assertThat(detail.path("items").get(0).path("changePayload").path("majorName").asText()).isEqualTo("软件工程");
        assertThat(detail.path("createdAt").asText()).isNotEmpty();

        ResponseEntity<?> missing = controller.detail(999L, 1L, "TEACHER");
        assertThat(missing.getStatusCodeValue()).isEqualTo(404);
        assertThat(errorOf(missing)).isNotEmpty();
    }

    // ================= 创建即提交（REQ-26、AC-32） =================

    @Test
    @DisplayName("[REQ-26][AC-32][INV-12] POST /course-updates 教师提交创建即提交（PENDING）+变更项；未审批前正式课程零写入")
    void create_shouldRecordPendingSuggestion_withoutTouchingFormalContent() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long existingCourseId = insertCourseId(curriculumId);
        Map<String, Long> baseline = tableCountsSnapshot();

        ResponseEntity<?> response = controller.create(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload()),
                        item("UPDATE", "COURSE", String.valueOf(existingCourseId), courseUpdatePayload())),
                7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("status").asText()).isEqualTo("PENDING");
        assertThat(body.path("createdBy").asText()).isEqualTo("7");
        assertThat(body.path("items")).hasSize(2);
        List<Map<String, Object>> suggestions = queryRows(
                "SELECT status, created_by, version FROM course_update_suggestion");
        assertThat(suggestions).hasSize(1);
        assertThat(String.valueOf(suggestions.get(0).get("status"))).isEqualTo("PENDING");
        assertThat(String.valueOf(suggestions.get(0).get("created_by"))).isEqualTo("7");
        assertThat(countTable("course_update_item")).isEqualTo(2);
        // AC-32/INV-12：未审批不得生效，正式内容与既有课程零变化
        assertThat(countTable("curriculum")).isEqualTo(1);
        assertNoFormalWrites(baseline);
    }

    @Test
    @DisplayName("[AC-27] POST /course-updates 变更项非法（缺变更项/非法枚举/UPDATE 缺 targetId/INSERT 带 targetId）→ 422 且无任何写入")
    void create_invalidItems_shouldReturn422_withoutAnyWrite() throws Exception {
        Map<String, Long> baseline = tableCountsSnapshot();
        Map<String, Object> payload = curriculumInsertPayload();
        CourseUpdateSaveRequest[] invalid = new CourseUpdateSaveRequest[] {
                save(null),
                save(null, item("DELETE", "CURRICULUM", null, payload)),
                save(null, item("INSERT", "十类建议类型", null, payload)),
                save(null, item("UPDATE", "CURRICULUM", null, payload)),
                save(null, item("INSERT", "CURRICULUM", "1", payload)),
                save(null, item("INSERT", "CURRICULUM", null, null)),
                save(null, item("INSERT", "CURRICULUM", null, new LinkedHashMap<String, Object>())),
        };
        for (CourseUpdateSaveRequest request : invalid) {
            ResponseEntity<?> response = controller.create(request, 7L, "TEACHER");
            assertThat(response.getStatusCodeValue()).isEqualTo(422);
            assertThat(errorOf(response)).isNotEmpty();
        }
        assertThat(controller.create(
                save(null, item("UPDATE", "COURSE", "999", courseUpdatePayload())), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(404);
        assertNoWrites(baseline);
    }

    // ================= AC-32：未审批不得生效 =================

    @Test
    @DisplayName("[AC-32][INV-12] 未审批建议不得生效：PENDING 期间正式课程零写入；对 REJECTED/ABANDONED/EFFECTIVE 审批 → 409 阻止生效")
    void approval_onNonPending_shouldBeBlocked_withoutTouchingFormalContent() throws Exception {
        long pendingId = insertSuggestion("PENDING", 1);
        insertItem(pendingId, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));
        assertThat(countTable("curriculum")).isZero();

        for (String status : new String[] {"REJECTED", "ABANDONED", "EFFECTIVE"}) {
            long id = insertSuggestion(status, 1);
            insertItem(id, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));
            ResponseEntity<?> response = controller.approve(
                    id, approval("通过", "同意", 1), 66L, "PROGRAM_DIRECTOR");
            assertThat(response.getStatusCodeValue()).isEqualTo(409);
            assertThat(errorOf(response)).isNotEmpty();
        }
        // AC-32/INV-12：被阻止的建议一律未生效，正式课程零写入
        assertThat(countTable("curriculum")).isZero();
    }

    // ================= AC-33：驳回→修改重提/放弃 =================

    @Test
    @DisplayName("[AC-33][INV-12] 驳回后原正式课程不变；教师可 PUT 修改后 submission 重提（REJECTED→PENDING）或 abandonment 放弃（→ABANDONED）")
    void resubmitOrAbandon_afterRejection_shouldFollowStateMachine() throws Exception {
        ResponseEntity<?> created = controller.create(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload())), 7L, "TEACHER");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());

        ResponseEntity<?> rejected = controller.approve(
                id, approval("驳回", "依据不足，退回修改", 1), 66L, "PROGRAM_DIRECTOR");
        JsonNode rejectedBody = OBJECT_MAPPER.valueToTree(rejected.getBody());
        assertThat(rejected.getStatusCodeValue()).isEqualTo(200);
        assertThat(rejectedBody.path("status").asText()).isEqualTo("REJECTED");
        assertThat(rejectedBody.path("reviewComment").asText()).isEqualTo("依据不足，退回修改");
        // AC-33/INV-12：驳回后原正式课程保持不变
        assertThat(countTable("curriculum")).isZero();

        // 修改后重新提交：PUT 修改变更项（版本防覆盖）→ submission（REJECTED→PENDING）
        Map<String, Object> revised = curriculumInsertPayload();
        revised.put("versionNo", "V2");
        ResponseEntity<?> edited = controller.update(
                id, save(2, item("INSERT", "CURRICULUM", null, revised)), 7L, "TEACHER");
        assertThat(edited.getStatusCodeValue()).isEqualTo(200);
        assertThat(OBJECT_MAPPER.valueToTree(edited.getBody()).path("status").asText()).isEqualTo("REJECTED");
        assertThat(countTable("course_update_item")).isEqualTo(1);

        ResponseEntity<?> resubmitted = controller.submit(id, action(3), 7L, "TEACHER");
        assertThat(resubmitted.getStatusCodeValue()).isEqualTo(200);
        assertThat(OBJECT_MAPPER.valueToTree(resubmitted.getBody()).path("status").asText()).isEqualTo("PENDING");
        // 审批通过前更新不生效
        assertThat(countTable("curriculum")).isZero();

        ResponseEntity<?> approved = controller.approve(
                id, approval("通过", "同意修改后内容", 4), 66L, "PROGRAM_DIRECTOR");
        assertThat(approved.getStatusCodeValue()).isEqualTo(200);
        assertThat(OBJECT_MAPPER.valueToTree(approved.getBody()).path("status").asText()).isEqualTo("EFFECTIVE");
        List<Map<String, Object>> rows = queryRows("SELECT version_no FROM curriculum");
        assertThat(rows).hasSize(1);
        assertThat(String.valueOf(rows.get(0).get("version_no"))).isEqualTo("V2");

        // 放弃路径：驳回后教师放弃（REJECTED→ABANDONED），正式课程不变
        long abandonedId = insertSuggestion("REJECTED", 1);
        insertItem(abandonedId, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));
        ResponseEntity<?> abandoned = controller.abandon(abandonedId, action(1), 7L, "TEACHER");
        assertThat(abandoned.getStatusCodeValue()).isEqualTo(200);
        assertThat(OBJECT_MAPPER.valueToTree(abandoned.getBody()).path("status").asText()).isEqualTo("ABANDONED");
        assertThat(countTable("curriculum")).isEqualTo(1);
    }

    // ================= AC-34：新增标记与"已更新"标记 =================

    @Test
    @DisplayName("[AC-34] 审批通过生效后新增内容显示新增标记 is_new=1；被修改既有内容不显示“已更新”（is_new 保持 0 且无额外标记字段）")
    void effective_shouldMarkNewContent_withoutUpdateMarkerOnExistingContent() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long existingCourseId = insertCourseId(curriculumId);
        ResponseEntity<?> created = controller.create(
                save(null,
                        item("INSERT", "COURSE", null, courseInsertPayload(curriculumId)),
                        item("UPDATE", "COURSE", String.valueOf(existingCourseId), courseUpdatePayload())),
                7L, "TEACHER");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());

        ResponseEntity<?> approved = controller.approve(
                id, approval("通过", "同意", 1), 66L, "PROGRAM_DIRECTOR");
        assertThat(approved.getStatusCodeValue()).isEqualTo(200);

        // 新增内容显示新增标记 is_new=1
        List<Map<String, Object>> inserted = queryRows(
                "SELECT is_new FROM course WHERE course_code = 'TSE001'");
        assertThat(inserted).hasSize(1);
        assertThat(isFlag(inserted.get(0).get("is_new"))).isTrue();
        // 既有内容不显示"已更新"：is_new 不被置 1，且视图无额外标记字段（无此标记列）
        List<Map<String, Object>> updated = queryRows(
                "SELECT is_new, objective FROM course WHERE id = " + existingCourseId);
        assertThat(isFlag(updated.get(0).get("is_new"))).isFalse();
        assertThat(String.valueOf(updated.get(0).get("objective"))).isEqualTo("课程定位与能力目标（修订）");
        JsonNode courseView = OBJECT_MAPPER.valueToTree(
                curriculumController.getCourse(existingCourseId, 1L, "TEACHER").getBody());
        assertThat(courseView.path("isNew").asBoolean()).isFalse();
        assertThat(courseView.has("isUpdated")).isFalse();
    }

    // ================= 状态机全路径（plan.md#2.3） =================

    static Stream<Arguments> stateTransitions() {
        return Stream.of(
                Arguments.of("PENDING", "PUT", 200),
                Arguments.of("REJECTED", "PUT", 200),
                Arguments.of("EFFECTIVE", "PUT", 409),
                Arguments.of("ABANDONED", "PUT", 409),
                Arguments.of("PENDING", "SUBMIT", 409),
                Arguments.of("REJECTED", "SUBMIT", 200),
                Arguments.of("EFFECTIVE", "SUBMIT", 409),
                Arguments.of("ABANDONED", "SUBMIT", 409),
                Arguments.of("PENDING", "ABANDON", 409),
                Arguments.of("REJECTED", "ABANDON", 200),
                Arguments.of("EFFECTIVE", "ABANDON", 409),
                Arguments.of("ABANDONED", "ABANDON", 409),
                Arguments.of("PENDING", "APPROVE", 200),
                Arguments.of("REJECTED", "APPROVE", 409),
                Arguments.of("EFFECTIVE", "APPROVE", 409),
                Arguments.of("ABANDONED", "APPROVE", 409));
    }

    @ParameterizedTest(name = "[{index}] 初始状态={0} 操作={1} 期望={2}")
    @MethodSource("stateTransitions")
    @DisplayName("[REQ-26][AC-33] 状态机全路径表驱动：合法转移 200，非法转移 409 显式（plan.md#2.3）")
    void stateMachine_shouldEnforceTransitions(String initialStatus, String action, int expectedCode) throws Exception {
        long id = insertSuggestion(initialStatus, 1);
        insertItem(id, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));

        ResponseEntity<?> response = perform(action, id, 1);

        assertThat(response.getStatusCodeValue()).isEqualTo(expectedCode);
        if (expectedCode == 409) {
            assertThat(errorOf(response)).isNotEmpty();
        }
    }

    // ================= 版本防丢失更新（plan.md#2.7） =================

    @Test
    @DisplayName("[plan.md#2.7] 版本防丢失更新：PUT/submission/abandonment/approval 版本失配 → 409 且状态不变；版本缺失 → 400")
    void versionGuard_shouldPreventLostUpdates() throws Exception {
        long rejectedId = insertSuggestion("REJECTED", 1);
        insertItem(rejectedId, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));

        ResponseEntity<?> staleEdit = controller.update(
                rejectedId, save(2, item("INSERT", "CURRICULUM", null, curriculumInsertPayload())), 7L, "TEACHER");
        assertThat(staleEdit.getStatusCodeValue()).isEqualTo(409);
        assertThat(errorOf(staleEdit)).contains("版本");
        assertThat(controller.submit(rejectedId, action(2), 7L, "TEACHER").getStatusCodeValue()).isEqualTo(409);
        assertThat(controller.abandon(rejectedId, action(2), 7L, "TEACHER").getStatusCodeValue()).isEqualTo(409);
        assertThat(controller.approve(rejectedId, approval("通过", null, 2), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(409);

        long pendingId = insertSuggestion("PENDING", 1);
        insertItem(pendingId, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));
        assertThat(controller.approve(pendingId, approval("通过", null, 2), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(409);
        assertThat(controller.approve(pendingId, approval("通过", null, null), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.submit(pendingId, action(null), 7L, "TEACHER").getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.abandon(pendingId, action(null), 7L, "TEACHER").getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.update(pendingId, save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload())),
                7L, "TEACHER").getStatusCodeValue()).isEqualTo(400);

        // 版本失配后状态与版本不变（防丢失更新）
        List<Map<String, Object>> rows = queryRows(
                "SELECT status, version FROM course_update_suggestion WHERE id = " + rejectedId);
        assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("REJECTED");
        assertThat(((Number) rows.get(0).get("version")).intValue()).isEqualTo(1);
    }

    // ================= 审批请求校验（plan.md#3.6） =================

    @Test
    @DisplayName("[plan.md#3.6] 审批请求非法（决定非法/驳回缺意见/请求体缺失）→ 400 显式，状态不变")
    void approval_invalidRequest_shouldFailExplicitly() throws Exception {
        long id = insertSuggestion("PENDING", 1);
        insertItem(id, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));

        assertThat(controller.approve(id, approval("考虑下", null, 1), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.approve(id, approval("驳回", "  ", 1), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(400);
        assertThat(controller.approve(id, null, 66L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(400);

        List<Map<String, Object>> rows = queryRows("SELECT status FROM course_update_suggestion WHERE id = " + id);
        assertThat(String.valueOf(rows.get(0).get("status"))).isEqualTo("PENDING");
    }

    // ================= 角色门（INV-15/16） =================

    @Test
    @DisplayName("[INV-15/16] 创建/修改/提交/放弃=TEACHER；审批=仅 PROGRAM_DIRECTOR；GET=TEACHER/PROGRAM_DIRECTOR/AUDITOR；SYSTEM_ADMIN 403、未登录 401")
    void roleGates_shouldEnforceLoginAndRoleDuties() throws Exception {
        long id = insertSuggestion("REJECTED", 1);
        insertItem(id, "INSERT", "CURRICULUM", null, toJson(curriculumInsertPayload()));
        CourseUpdateSaveRequest saveRequest = save(1, item("INSERT", "CURRICULUM", null, curriculumInsertPayload()));
        CourseUpdateActionRequest actionRequest = action(1);
        CourseUpdateApprovalRequest approvalRequest = approval("通过", null, 1);
        Map<String, Long> baseline = tableCountsSnapshot();

        assertThat(controller.create(saveRequest, null, "TEACHER").getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.create(saveRequest, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.create(saveRequest, 2L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.update(id, saveRequest, 2L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.submit(id, actionRequest, 2L, "AUDITOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.abandon(id, actionRequest, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);

        assertThat(controller.approve(id, approvalRequest, 2L, "TEACHER").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.approve(id, approvalRequest, 2L, "AUDITOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.approve(id, approvalRequest, 2L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.approve(id, approvalRequest, null, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(401);

        assertThat(controller.list(null, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.list(null, 1L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.list(null, 1L, "AUDITOR").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.list(null, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.detail(id, null, "TEACHER").getStatusCodeValue()).isEqualTo(401);
        assertNoWrites(baseline);
    }

    // ================= 契约（plan.md#3.3） =================

    @Test
    @DisplayName("[plan.md#3.3] 课程更新建议视图与 contracts/course-update-suggestion-view.sample.json 同形（ID/时间戳 String 序列化）")
    void detail_shouldMatchContractSampleShape() throws Exception {
        ResponseEntity<?> created = controller.create(
                save(null, item("INSERT", "CURRICULUM", null, curriculumInsertPayload())), 7L, "TEACHER");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());

        JsonNode actual = OBJECT_MAPPER.valueToTree(controller.detail(id, 1L, "TEACHER").getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "course-update-suggestion-view.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "course-update-suggestion-view.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    // ================= 夹具与断言辅助 =================

    private ResponseEntity<?> perform(String action, long id, int version) {
        if ("PUT".equals(action)) {
            return controller.update(id,
                    save(version, item("INSERT", "CURRICULUM", null, curriculumInsertPayload())), 7L, "TEACHER");
        }
        if ("SUBMIT".equals(action)) {
            return controller.submit(id, action(version), 7L, "TEACHER");
        }
        if ("ABANDON".equals(action)) {
            return controller.abandon(id, action(version), 7L, "TEACHER");
        }
        return controller.approve(id, approval("驳回", "内容不完整，退回修改", version), 66L, "PROGRAM_DIRECTOR");
    }

    private static Map<String, Object> curriculumInsertPayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("majorName", "软件工程");
        payload.put("academicYear", "2026-2027");
        payload.put("versionNo", "V1");
        payload.put("remark", "新增 2026 版");
        return payload;
    }

    private static Map<String, Object> courseInsertPayload(long curriculumId) {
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

    private static Map<String, Object> courseUpdatePayload() {
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("courseName", "软件测试");
        payload.put("courseCode", "TSE901");
        payload.put("catalog", "软件测试类");
        payload.put("semester", "2026-2027-2");
        payload.put("credit", "4.0");
        payload.put("hours", 64);
        payload.put("ownerUserId", "7");
        payload.put("objective", "课程定位与能力目标（修订）");
        payload.put("syllabus", "课程大纲（修订）");
        return payload;
    }

    private static CourseUpdateItemRequest item(String changeType, String targetType, String targetId,
                                                Map<String, Object> payload) {
        CourseUpdateItemRequest request = new CourseUpdateItemRequest();
        request.setChangeType(changeType);
        request.setTargetType(targetType);
        request.setTargetId(targetId);
        request.setChangePayload(payload);
        return request;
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

    private static String toJson(Map<String, Object> payload) {
        try {
            return OBJECT_MAPPER.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("测试夹具序列化失败", e);
        }
    }

    private static boolean isFlag(Object value) {
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        return value != null && ((Number) value).intValue() == 1;
    }

    /** AC-32 负向断言基线：正式实体表 + 课程更新建议表行数。 */
    private Map<String, Long> tableCountsSnapshot() throws Exception {
        Map<String, Long> counts = new LinkedHashMap<String, Long>();
        String[] tables = new String[] {
                "course_update_suggestion", "course_update_item", "curriculum",
                "course", "course_module", "skill_knowledge_point"
        };
        for (String table : tables) {
            counts.put(table, countTable(table));
        }
        return counts;
    }

    private void assertNoWrites(Map<String, Long> baseline) throws Exception {
        assertThat(tableCountsSnapshot()).isEqualTo(baseline);
    }

    /** AC-32/INV-12：正式实体表行数与基线一致（建议表允许新增）。 */
    private void assertNoFormalWrites(Map<String, Long> baseline) throws Exception {
        for (String table : new String[] {"curriculum", "course", "course_module", "skill_knowledge_point"}) {
            assertThat(countTable(table)).isEqualTo(baseline.get(table));
        }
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

    private long insertSuggestion(String status, int version) throws Exception {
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

    private long insertItem(long suggestionId, String changeType, String targetType,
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

    private long insertCurriculum(String majorName, String academicYear, String versionNo) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO curriculum (major_name, academic_year, version_no, created_by) VALUES (?, ?, ?, 7)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, majorName);
            ps.setString(2, academicYear);
            ps.setString(3, versionNo);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertCourseId(long curriculumId) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course (curriculum_id, course_name, course_code, objective)"
                             + " VALUES (?, '既有课程', 'TSE900', '既有目标')",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, curriculumId);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    @SuppressWarnings("unchecked")
    private static String errorOf(ResponseEntity<?> response) {
        Object body = response.getBody();
        return String.valueOf(((Map<String, Object>) body).get("message")); // T406-⑧ ApiError 契约体
    }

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
}
