package com.jLu.controller;

// Implements: [REQ-21][AC-27][INV-12] tasks.md T129 — 课程体系/课程/模块维护 API 测试（红→绿 TDD）
// plan.md#3.3：GET/POST /curricula、GET/POST /curricula/{id}/courses、GET/PUT /courses/{id}、
//   POST /courses/{id}/modules（对外路由套 /api/v1 前缀，对齐 data-service SkillTagController 既有约定）。
// 维护→建议→审批链路（db-design.md#ENTITY-19 R-I 裁决、plan.md#3.3 附注）：
//   基础维护端点不得修改已正式生效内容——新建/修改仅生成课程更新建议
//   （course_update_suggestion status=PENDING + course_update_item INSERT/UPDATE 变更项），
//   专业负责人审批（T141/T142）后才写入正式实体表；本测试以实体表行数/内容不变做负向断言（AC-27/INV-12）。
// 必填校验 422（AC-27"不完整不静默保存为正式内容"负向断言：断言无任何写入）；
// 唯一键重复/重复提交 409（plan.md#3.6；uk_curriculum 三元组、uk_course_code）。
// 角色门（spec.md 用户与角色、INV-15/16）：写=TEACHER；读=TEACHER/PROGRAM_DIRECTOR/AUDITOR（自裁）；
//   未登录 401、SYSTEM_ADMIN→403；错误体 ApiError 契约体（T406-⑧）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.CourseModuleSaveRequest;
import com.jLu.dto.CourseSaveRequest;
import com.jLu.dto.CurriculumSaveRequest;
import com.jLu.mapper.CourseUpdateSuggestionMapper;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.service.CourseUpdateSuggestionService;
import com.jLu.service.CurriculumService;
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
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CurriculumControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private CurriculumController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "curriculum-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS course_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "curriculum-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CurriculumMapper.class);
        configuration.addMapper(CourseUpdateSuggestionMapper.class);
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
            s.execute("DELETE FROM course_update_item");
            s.execute("DELETE FROM course_update_suggestion");
            s.execute("DELETE FROM knowledge_point_tag_rel");
            s.execute("DELETE FROM skill_knowledge_point");
            s.execute("DELETE FROM course_module");
            s.execute("DELETE FROM course");
            s.execute("DELETE FROM curriculum");
        }
        session = sqlSessionFactory.openSession(true);
        CourseUpdateSuggestionService suggestionService =
                new CourseUpdateSuggestionService(session.getMapper(CourseUpdateSuggestionMapper.class));
        controller = new CurriculumController(new CurriculumService(
                session.getMapper(CurriculumMapper.class), suggestionService));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 课程体系（REQ-21、AC-27） =================

    @Test
    @DisplayName("[REQ-21] GET /curricula 查询正式课程体系（按学年+版本号可筛选）")
    void listCurricula_shouldReturnFormalCurricula() throws Exception {
        insertCurriculum("软件工程", "2026-2027", "V1");
        insertCurriculum("数据科学", "2026-2027", "V1");

        ResponseEntity<?> response = controller.list(null, null, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.size()).isEqualTo(2);
        assertThat(body.get(0).path("majorName").asText()).isNotEmpty();
        assertThat(body.get(0).path("academicYear").asText()).isEqualTo("2026-2027");
        assertThat(body.get(0).path("versionNo").asText()).isEqualTo("V1");
        assertThat(body.get(0).path("id").asText()).isNotEmpty();

        ResponseEntity<?> filtered = controller.list("2026-2027", "V2", 1L, "TEACHER");
        assertThat(OBJECT_MAPPER.valueToTree(filtered.getBody()).size()).isZero();
    }

    @Test
    @DisplayName("[REQ-21][AC-27] POST /curricula 新建课程体系=CURRICULUM/INSERT 课程更新建议（PENDING），不触碰正式内容")
    void createCurriculum_shouldCreatePendingSuggestion_withoutTouchingFormalContent() throws Exception {
        ResponseEntity<?> response = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", "备注"), 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("status").asText()).isEqualTo("PENDING");
        assertThat(body.path("suggestionId").asText()).isNotEmpty();
        // 建议（PENDING）+变更项落库
        List<Map<String, Object>> suggestions = queryRows(
                "SELECT id, status, created_by FROM course_update_suggestion");
        assertThat(suggestions).hasSize(1);
        assertThat(String.valueOf(suggestions.get(0).get("status"))).isEqualTo("PENDING");
        assertThat(String.valueOf(suggestions.get(0).get("created_by"))).isEqualTo("7");
        List<Map<String, Object>> items = queryRows(
                "SELECT change_type, target_type, target_id, change_payload FROM course_update_item");
        assertThat(items).hasSize(1);
        assertThat(String.valueOf(items.get(0).get("change_type"))).isEqualTo("INSERT");
        assertThat(String.valueOf(items.get(0).get("target_type"))).isEqualTo("CURRICULUM");
        assertThat(items.get(0).get("target_id")).isNull();
        JsonNode payload = OBJECT_MAPPER.readTree(String.valueOf(items.get(0).get("change_payload")));
        assertThat(payload.path("majorName").asText()).isEqualTo("软件工程");
        assertThat(payload.path("academicYear").asText()).isEqualTo("2026-2027");
        assertThat(payload.path("versionNo").asText()).isEqualTo("V1");
        assertThat(payload.path("remark").asText()).isEqualTo("备注");
        // AC-27/INV-12：未触碰已正式生效内容
        assertThat(countTable("curriculum")).isZero();
    }

    @Test
    @DisplayName("[AC-27] POST /curricula 缺必填 → 422 显式拒绝且无任何写入（不静默保存）")
    void createCurriculum_missingRequired_shouldReturn422_withoutAnyWrite() throws Exception {
        Map<String, Long> baseline = tableCountsSnapshot();
        // 表驱动：专业名称/学年/版本号逐一缺失或空白
        CurriculumSaveRequest[] invalid = new CurriculumSaveRequest[] {
                curriculumRequest(null, "2026-2027", "V1", null),
                curriculumRequest("  ", "2026-2027", "V1", null),
                curriculumRequest("软件工程", null, "V1", null),
                curriculumRequest("软件工程", "", "V1", null),
                curriculumRequest("软件工程", "2026-2027", null, null),
                curriculumRequest("软件工程", "2026-2027", "  ", null),
        };
        for (CurriculumSaveRequest request : invalid) {
            ResponseEntity<?> response = controller.create(request, 7L, "TEACHER");
            JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
            assertThat(response.getStatusCodeValue()).isEqualTo(422);
            assertThat(body.path("message").asText()).isNotEmpty();
        }
        // AC-27 负向断言：不完整内容不得静默保存（正式表与建议表均无写入）
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[REQ-21][AC-27] POST /curricula 唯一组合（专业+学年+版本）已存在 → 409，不产生建议")
    void createCurriculum_duplicateUniqueKey_shouldReturn409() throws Exception {
        insertCurriculum("软件工程", "2026-2027", "V1");

        ResponseEntity<?> response = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(OBJECT_MAPPER.valueToTree(response.getBody()).path("message").asText()).isNotEmpty();
        assertThat(countTable("course_update_suggestion")).isZero();
        assertThat(countTable("course_update_item")).isZero();
        assertThat(countTable("curriculum")).isEqualTo(1);
    }

    @Test
    @DisplayName("[plan.md#3.6] POST /curricula 重复提交（同组合已有 PENDING 建议）→ 409，不产生重复建议")
    void createCurriculum_duplicateSubmission_shouldReturn409() throws Exception {
        controller.create(curriculumRequest("软件工程", "2026-2027", "V1", null), 7L, "TEACHER");

        ResponseEntity<?> response = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(countTable("course_update_suggestion")).isEqualTo(1);
        assertThat(countTable("course_update_item")).isEqualTo(1);
    }

    // ================= 课程（REQ-21、AC-27） =================

    @Test
    @DisplayName("[REQ-21] GET /curricula/{id}/courses 查询课程页；体系不存在 → 404")
    void listCourses_shouldReturnCoursesOfCurriculum_or404() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        insertCourse(curriculumId, "软件测试", "TSE001", "课程定位与能力目标A", "课程大纲B");

        ResponseEntity<?> response = controller.listCourses(curriculumId, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.size()).isEqualTo(1);
        assertThat(body.get(0).path("courseName").asText()).isEqualTo("软件测试");
        assertThat(body.get(0).path("courseCode").asText()).isEqualTo("TSE001");
        // objective（课程定位与能力目标）与 syllabus（课程大纲）分列两字段不合并
        assertThat(body.get(0).path("objective").asText()).isEqualTo("课程定位与能力目标A");
        assertThat(body.get(0).path("syllabus").asText()).isEqualTo("课程大纲B");

        assertThat(controller.listCourses(999L, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("[REQ-21][AC-27] POST /curricula/{id}/courses 新建课程=COURSE/INSERT 建议，不触碰正式内容")
    void createCourse_shouldCreatePendingSuggestion_withoutTouchingFormalContent() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        CourseSaveRequest request = courseRequest("软件测试", "TSE001");
        request.setObjective("课程定位与能力目标");
        request.setSyllabus("课程大纲");
        request.setCredit("3.5");
        request.setHours(48);

        ResponseEntity<?> response = controller.createCourse(curriculumId, request, 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("status").asText()).isEqualTo("PENDING");
        List<Map<String, Object>> items = queryRows(
                "SELECT change_type, target_type, target_id, change_payload FROM course_update_item");
        assertThat(items).hasSize(1);
        assertThat(String.valueOf(items.get(0).get("change_type"))).isEqualTo("INSERT");
        assertThat(String.valueOf(items.get(0).get("target_type"))).isEqualTo("COURSE");
        JsonNode payload = OBJECT_MAPPER.readTree(String.valueOf(items.get(0).get("change_payload")));
        assertThat(payload.path("courseCode").asText()).isEqualTo("TSE001");
        assertThat(payload.path("objective").asText()).isEqualTo("课程定位与能力目标");
        assertThat(payload.path("syllabus").asText()).isEqualTo("课程大纲");
        assertThat(countTable("course")).isZero();
    }

    @Test
    @DisplayName("[AC-27] POST /curricula/{id}/courses 缺必填 → 422 且无任何写入；体系不存在 → 404")
    void createCourse_missingRequired_shouldReturn422_withoutAnyWrite() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        Map<String, Long> baseline = tableCountsSnapshot();
        // 表驱动：课程名称/课程编码逐一缺失或空白
        CourseSaveRequest[] invalid = new CourseSaveRequest[] {
                courseRequest(null, "TSE001"),
                courseRequest("  ", "TSE001"),
                courseRequest("软件测试", null),
                courseRequest("软件测试", ""),
        };
        for (CourseSaveRequest request : invalid) {
            ResponseEntity<?> response = controller.createCourse(curriculumId, request, 7L, "TEACHER");
            assertThat(response.getStatusCodeValue()).isEqualTo(422);
            assertThat(OBJECT_MAPPER.valueToTree(response.getBody()).path("message").asText()).isNotEmpty();
        }
        assertThat(controller.createCourse(999L, courseRequest("软件测试", "TSE002"), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(404);
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[REQ-21] POST /curricula/{id}/courses 课程编码重复（uk_course_code）→ 409")
    void createCourse_duplicateCourseCode_shouldReturn409() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        insertCourse(curriculumId, "软件测试", "TSE001", null, null);

        ResponseEntity<?> response = controller.createCourse(
                curriculumId, courseRequest("测试进阶", "TSE001"), 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(countTable("course_update_suggestion")).isZero();
    }

    @Test
    @DisplayName("[REQ-21] GET /courses/{id} 查看课程详情；不存在 → 404")
    void getCourse_shouldReturnCourseDetail_or404() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", "目标", "大纲");

        ResponseEntity<?> response = controller.getCourse(courseId, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("courseName").asText()).isEqualTo("软件测试");
        assertThat(body.path("objective").asText()).isEqualTo("目标");
        assertThat(body.path("syllabus").asText()).isEqualTo("大纲");
        assertThat(body.path("version").asText()).isNotEmpty();
        assertThat(controller.getCourse(999L, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("[REQ-21][AC-27][INV-12] PUT /courses/{id}=COURSE/UPDATE 建议（target_id 定位对象），不修改正式内容")
    void updateCourse_shouldCreateUpdateSuggestion_withoutTouchingFormalContent() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", "旧目标", "旧大纲");
        String version = OBJECT_MAPPER.valueToTree(controller.getCourse(courseId, 1L, "TEACHER").getBody())
                .path("version").asText();

        CourseSaveRequest request = courseRequest("软件测试", "TSE001");
        request.setObjective("新目标");
        request.setSyllabus("新大纲");
        request.setVersion(version);
        ResponseEntity<?> response = controller.updateCourse(courseId, request, 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        List<Map<String, Object>> items = queryRows(
                "SELECT change_type, target_type, target_id, change_payload FROM course_update_item");
        assertThat(items).hasSize(1);
        assertThat(String.valueOf(items.get(0).get("change_type"))).isEqualTo("UPDATE");
        assertThat(String.valueOf(items.get(0).get("target_type"))).isEqualTo("COURSE");
        assertThat(String.valueOf(items.get(0).get("target_id"))).isEqualTo(String.valueOf(courseId));
        JsonNode payload = OBJECT_MAPPER.readTree(String.valueOf(items.get(0).get("change_payload")));
        assertThat(payload.path("objective").asText()).isEqualTo("新目标");
        assertThat(payload.path("syllabus").asText()).isEqualTo("新大纲");
        // INV-12：正式课程内容保持不变
        List<Map<String, Object>> rows = queryRows(
                "SELECT course_name, objective, syllabus FROM course WHERE id = " + courseId);
        assertThat(String.valueOf(rows.get(0).get("objective"))).isEqualTo("旧目标");
        assertThat(String.valueOf(rows.get(0).get("syllabus"))).isEqualTo("旧大纲");
    }

    @Test
    @DisplayName("[plan.md#3.3] PUT /courses/{id} 版本不匹配 → 409 防覆盖；版本缺失 → 400；缺必填 → 422 无写入")
    void updateCourse_versionMismatch_shouldReturn409() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", null, null);
        Map<String, Long> baseline = tableCountsSnapshot();

        CourseSaveRequest stale = courseRequest("软件测试", "TSE001");
        stale.setVersion("stale-version-token");
        assertThat(controller.updateCourse(courseId, stale, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(409);

        assertThat(controller.updateCourse(courseId, courseRequest("软件测试", "TSE001"), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(400);

        String version = OBJECT_MAPPER.valueToTree(controller.getCourse(courseId, 1L, "TEACHER").getBody())
                .path("version").asText();
        CourseSaveRequest missingName = courseRequest(null, "TSE001");
        missingName.setVersion(version);
        assertThat(controller.updateCourse(courseId, missingName, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(422);

        assertThat(controller.updateCourse(999L, stale, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
        assertNoWrites(baseline);
    }

    // ================= 课程模块（REQ-21、AC-27） =================

    @Test
    @DisplayName("[REQ-21][AC-27] POST /courses/{id}/modules 新建模块=COURSE_MODULE/INSERT 建议（模块为课程内技能知识点分组）")
    void createModule_shouldCreatePendingSuggestion_withoutTouchingFormalContent() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", null, null);
        CourseModuleSaveRequest request = new CourseModuleSaveRequest();
        request.setModuleName("测试设计");
        request.setSortNo(1);

        ResponseEntity<?> response = controller.createModule(courseId, request, 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("status").asText()).isEqualTo("PENDING");
        List<Map<String, Object>> items = queryRows(
                "SELECT change_type, target_type, target_id, change_payload FROM course_update_item");
        assertThat(items).hasSize(1);
        assertThat(String.valueOf(items.get(0).get("change_type"))).isEqualTo("INSERT");
        assertThat(String.valueOf(items.get(0).get("target_type"))).isEqualTo("COURSE_MODULE");
        JsonNode payload = OBJECT_MAPPER.readTree(String.valueOf(items.get(0).get("change_payload")));
        assertThat(payload.path("moduleName").asText()).isEqualTo("测试设计");
        assertThat(payload.path("sortNo").asInt()).isEqualTo(1);
        assertThat(countTable("course_module")).isZero();
    }

    @Test
    @DisplayName("[AC-27] POST /courses/{id}/modules 缺模块名 → 422 无写入；课程不存在 → 404")
    void createModule_missingRequired_shouldReturn422_withoutAnyWrite() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", null, null);
        Map<String, Long> baseline = tableCountsSnapshot();
        CourseModuleSaveRequest blank = new CourseModuleSaveRequest();
        blank.setModuleName("   ");

        assertThat(controller.createModule(courseId, blank, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(422);
        assertThat(controller.createModule(courseId, new CourseModuleSaveRequest(), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(422);
        assertThat(controller.createModule(999L, blank, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
        assertNoWrites(baseline);
    }

    // ================= 角色门（INV-15/16） =================

    @Test
    @DisplayName("[INV-15/16] 未登录 401；SYSTEM_ADMIN 403；PROGRAM_DIRECTOR 不得写入 403")
    void roleGates_shouldEnforceLoginAndRoleDuties() throws Exception {
        Map<String, Long> baseline = tableCountsSnapshot();
        ResponseEntity<?> unauthenticated = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), null, null);
        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);

        ResponseEntity<?> adminWrite = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), 1L, "SYSTEM_ADMIN");
        assertThat(adminWrite.getStatusCodeValue()).isEqualTo(403);

        ResponseEntity<?> directorWrite = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), 2L, "PROGRAM_DIRECTOR");
        assertThat(directorWrite.getStatusCodeValue()).isEqualTo(403);

        ResponseEntity<?> adminRead = controller.list(null, null, 1L, "SYSTEM_ADMIN");
        assertThat(adminRead.getStatusCodeValue()).isEqualTo(403);

        assertNoWrites(baseline);
    }

    // ================= 夹具与断言辅助 =================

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

    /** AC-27 负向断言基线：记录各表当前行数。 */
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

    /** AC-27 负向断言：正式实体表与建议表均无任何写入（与基线行数一致）。 */
    private void assertNoWrites(Map<String, Long> baseline) throws Exception {
        assertThat(tableCountsSnapshot()).isEqualTo(baseline);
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

    private long insertCourse(long curriculumId, String courseName, String courseCode,
                              String objective, String syllabus) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course (curriculum_id, course_name, course_code, objective, syllabus)"
                             + " VALUES (?, ?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, curriculumId);
            ps.setString(2, courseName);
            ps.setString(3, courseCode);
            ps.setString(4, objective);
            ps.setString(5, syllabus);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }
}
