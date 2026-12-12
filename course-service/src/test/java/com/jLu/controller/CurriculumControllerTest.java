package com.jLu.controller;

// Implements: [REQ-21][AC-27] tasks.md T129 — 课程体系/课程/模块维护 API 测试（红→绿 TDD）
// plan.md#3.3：GET/POST /curricula、GET/POST /curricula/{id}/courses、GET/PUT /courses/{id}、
//   POST /courses/{id}/modules（对外路由套 /api/v1 前缀，对齐 data-service SkillTagController 既有约定）。
// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改直接写正式实体表并即时生效（AC-27），
//   不再生成课程更新建议（维护→建议→审批链路裁撤）；本测试以实体表落库内容做正向断言（AC-27），
//   400/409/422 以无任何写入做负向断言（AC-27"不完整不静默保存"）。
// 缓存失效时机④（spec.md#术语表-查询结果缓存）：内容写入成功后失效数据服务查询结果缓存，
//   失效失败只记日志不阻断保存（plan.md#3.4）。
// 唯一键重复 409（plan.md#3.6；uk_curriculum 三元组、uk_course_code）。
// 角色门（spec.md 用户与角色、INV-15/16）：写=TEACHER；读=TEACHER/PROGRAM_DIRECTOR/AUDITOR（自裁）；
//   未登录 401、SYSTEM_ADMIN→403；错误体 ApiError 契约体（T406-⑧）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CacheInvalidateClient;
import com.jLu.dto.CourseModuleSaveRequest;
import com.jLu.dto.CourseSaveRequest;
import com.jLu.dto.CurriculumSaveRequest;
import com.jLu.mapper.CurriculumMapper;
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
import org.mockito.Mockito;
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
    private CacheInvalidateClient cacheInvalidateClient;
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
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "curriculum-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CurriculumMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    private static String courseDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + TEST_SCHEMA + suffix;
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM knowledge_point_tag_rel");
            s.execute("DELETE FROM skill_knowledge_point");
            s.execute("DELETE FROM course_module");
            s.execute("DELETE FROM course");
            s.execute("DELETE FROM curriculum");
        }
        session = sqlSessionFactory.openSession(true);
        cacheInvalidateClient = Mockito.mock(CacheInvalidateClient.class);
        controller = new CurriculumController(new CurriculumService(
                session.getMapper(CurriculumMapper.class), cacheInvalidateClient));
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
    @DisplayName("[REQ-21][AC-27] POST /curricula 新建课程体系保存即生效，直接落 curriculum 正式表")
    void createCurriculum_shouldSaveFormalCurriculumDirectly() throws Exception {
        ResponseEntity<?> response = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", "备注"), 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 返回实体视图（保存即生效，无建议回执）
        assertThat(body.path("id").asText()).isNotEmpty();
        assertThat(body.path("majorName").asText()).isEqualTo("软件工程");
        assertThat(body.path("academicYear").asText()).isEqualTo("2026-2027");
        assertThat(body.path("versionNo").asText()).isEqualTo("V1");
        assertThat(body.path("remark").asText()).isEqualTo("备注");
        // AC-27：正式表直接落库
        List<Map<String, Object>> rows = queryRows(
                "SELECT major_name, academic_year, version_no, remark, created_by FROM curriculum");
        assertThat(rows).hasSize(1);
        assertThat(String.valueOf(rows.get(0).get("major_name"))).isEqualTo("软件工程");
        assertThat(String.valueOf(rows.get(0).get("academic_year"))).isEqualTo("2026-2027");
        assertThat(String.valueOf(rows.get(0).get("version_no"))).isEqualTo("V1");
        assertThat(String.valueOf(rows.get(0).get("remark"))).isEqualTo("备注");
        assertThat(String.valueOf(rows.get(0).get("created_by"))).isEqualTo("7");
        // 缓存失效时机④：内容生效 → 失效查询结果缓存
        Mockito.verify(cacheInvalidateClient).invalidate();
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
        // AC-27 负向断言：不完整内容不得静默保存（正式表无写入）
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[REQ-21][AC-27] POST /curricula 唯一组合（专业+学年+版本）已存在 → 409，不产生写入")
    void createCurriculum_duplicateUniqueKey_shouldReturn409() throws Exception {
        insertCurriculum("软件工程", "2026-2027", "V1");

        ResponseEntity<?> response = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(409);
        assertThat(OBJECT_MAPPER.valueToTree(response.getBody()).path("message").asText()).isNotEmpty();
        assertThat(countTable("curriculum")).isEqualTo(1);
        Mockito.verify(cacheInvalidateClient, Mockito.never()).invalidate();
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
    @DisplayName("[REQ-21][AC-27] POST /curricula/{id}/courses 新建课程保存即生效，直接落 course 正式表（is_new=1）")
    void createCourse_shouldSaveFormalCourseDirectly() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        CourseSaveRequest request = courseRequest("软件测试", "TSE001");
        request.setObjective("课程定位与能力目标");
        request.setSyllabus("课程大纲");
        request.setCredit("3.5");
        request.setHours(48);

        ResponseEntity<?> response = controller.createCourse(curriculumId, request, 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 返回实体视图（保存即生效，无建议回执）
        assertThat(body.path("id").asText()).isNotEmpty();
        assertThat(body.path("courseName").asText()).isEqualTo("软件测试");
        assertThat(body.path("courseCode").asText()).isEqualTo("TSE001");
        assertThat(body.path("objective").asText()).isEqualTo("课程定位与能力目标");
        assertThat(body.path("syllabus").asText()).isEqualTo("课程大纲");
        assertThat(body.path("isNew").asBoolean()).isTrue();
        // AC-27：正式表直接落库（AC-34 新增标记 is_new=1）
        List<Map<String, Object>> rows = queryRows(
                "SELECT course_name, course_code, objective, syllabus, is_new FROM course");
        assertThat(rows).hasSize(1);
        assertThat(String.valueOf(rows.get(0).get("course_code"))).isEqualTo("TSE001");
        assertThat(String.valueOf(rows.get(0).get("objective"))).isEqualTo("课程定位与能力目标");
        assertThat(String.valueOf(rows.get(0).get("syllabus"))).isEqualTo("课程大纲");
        assertThat(flagOf(rows.get(0).get("is_new"))).isTrue();
        Mockito.verify(cacheInvalidateClient).invalidate();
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
        assertThat(countTable("course")).isEqualTo(1);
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
    @DisplayName("[REQ-21][AC-27] PUT /courses/{id} 修改课程保存即生效，直接改 course 正式表（不置 is_new）")
    void updateCourse_shouldApplyFormalCourseUpdateDirectly() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", "旧目标", "旧大纲");
        String version = OBJECT_MAPPER.valueToTree(controller.getCourse(courseId, 1L, "TEACHER").getBody())
                .path("version").asText();

        CourseSaveRequest request = courseRequest("软件测试", "TSE001");
        request.setObjective("新目标");
        request.setSyllabus("新大纲");
        request.setVersion(version);
        ResponseEntity<?> response = controller.updateCourse(courseId, request, 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 返回实体视图（保存即生效）
        assertThat(body.path("objective").asText()).isEqualTo("新目标");
        assertThat(body.path("syllabus").asText()).isEqualTo("新大纲");
        // AC-27：正式表直接更新（AC-34 既有内容不置"已更新"）
        List<Map<String, Object>> rows = queryRows(
                "SELECT course_name, objective, syllabus, is_new FROM course WHERE id = " + courseId);
        assertThat(String.valueOf(rows.get(0).get("objective"))).isEqualTo("新目标");
        assertThat(String.valueOf(rows.get(0).get("syllabus"))).isEqualTo("新大纲");
        assertThat(flagOf(rows.get(0).get("is_new"))).isFalse();
        Mockito.verify(cacheInvalidateClient).invalidate();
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
    @DisplayName("[REQ-21][AC-27] POST /courses/{id}/modules 新建模块保存即生效，直接落 course_module 正式表（is_new=1）")
    void createModule_shouldSaveFormalModuleDirectly() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", null, null);
        CourseModuleSaveRequest request = new CourseModuleSaveRequest();
        request.setModuleName("测试设计");
        request.setSortNo(1);

        ResponseEntity<?> response = controller.createModule(courseId, request, 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 返回实体视图（保存即生效，无建议回执）
        assertThat(body.path("id").asText()).isNotEmpty();
        assertThat(body.path("courseId").asText()).isEqualTo(String.valueOf(courseId));
        assertThat(body.path("moduleName").asText()).isEqualTo("测试设计");
        assertThat(body.path("sortNo").asInt()).isEqualTo(1);
        assertThat(body.path("isNew").asBoolean()).isTrue();
        // AC-27：正式表直接落库（AC-34 新增标记 is_new=1）
        List<Map<String, Object>> rows = queryRows(
                "SELECT module_name, sort_no, is_new FROM course_module");
        assertThat(rows).hasSize(1);
        assertThat(String.valueOf(rows.get(0).get("module_name"))).isEqualTo("测试设计");
        assertThat(flagOf(rows.get(0).get("is_new"))).isTrue();
        Mockito.verify(cacheInvalidateClient).invalidate();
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

    @Test
    @DisplayName("[REQ-21] GET /courses/{id}/modules 查询课程内模块列表（采纳后模块可见性）；课程不存在 → 404")
    void listModules_shouldReturnModulesOfCourse_or404() throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "大模型应用开发", "AI-101", null, null);
        insertCourseModule(courseId, "大模型基础与提示词工程", 1);
        insertCourseModule(courseId, "RAG与Agent应用工程", 2);

        ResponseEntity<?> response = controller.listModules(courseId, 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.size()).isEqualTo(2);
        assertThat(body.get(0).path("moduleName").asText()).isEqualTo("大模型基础与提示词工程");
        assertThat(body.get(0).path("sortNo").asInt()).isEqualTo(1);
        assertThat(body.get(0).path("courseId").asText()).isEqualTo(String.valueOf(courseId));
        assertThat(body.get(1).path("moduleName").asText()).isEqualTo("RAG与Agent应用工程");
        assertThat(body.get(1).path("sortNo").asInt()).isEqualTo(2);

        assertThat(controller.listModules(999L, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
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

    @Test
    @DisplayName("[spec.md#术语表-查询结果缓存-时机④] 缓存失效调用失败只记日志，不阻断保存生效")
    void cacheInvalidateFailure_shouldNotBlockSave() throws Exception {
        Mockito.doThrow(new RuntimeException("data-service connection refused"))
                .when(cacheInvalidateClient).invalidate();

        ResponseEntity<?> response = controller.create(
                curriculumRequest("软件工程", "2026-2027", "V1", null), 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(countTable("curriculum")).isEqualTo(1);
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
                "curriculum", "course", "course_module", "skill_knowledge_point"
        };
        for (String table : tables) {
            counts.put(table, countTable(table));
        }
        return counts;
    }

    /** AC-27 负向断言：正式实体表无任何写入（与基线行数一致）。 */
    private void assertNoWrites(Map<String, Long> baseline) throws Exception {
        assertThat(tableCountsSnapshot()).isEqualTo(baseline);
    }

    private long countTable(String table) throws Exception {
        List<Map<String, Object>> rows = queryRows("SELECT COUNT(*) AS cnt FROM " + table);
        return ((Number) rows.get(0).get("cnt")).longValue();
    }

    /** TINYINT(1) 取值归一（MySQL 驱动可能回 Boolean 或 Number）。 */
    private static boolean flagOf(Object value) {
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        return value != null && ((Number) value).intValue() == 1;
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

    private long insertCourseModule(long courseId, String moduleName, int sortNo) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course_module (course_id, module_name, sort_no, is_new) VALUES (?, ?, ?, 1)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, courseId);
            ps.setString(2, moduleName);
            ps.setInt(3, sortNo);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }
}
