package com.jLu.controller;

// Implements: [REQ-22][AC-27][AC-28][INV-06] tasks.md T131 — 技能知识点 API 测试（红→绿 TDD）
// plan.md#3.3：GET/POST /courses/{id}/knowledge-points、PUT /knowledge-points/{id}
//   （编码、模块、单一名称、目标、tagIds、版本）；对外路由套 /api/v1 前缀。
// spec.md#REQ-22：技能知识点字段为技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签；
//   名称只使用一个字段，不拆分；技能标签独立维护（INV-06 知识点与标签是不同对象，关联经
//   knowledge_point_tag_rel N:M，AC-28 视图中标签以独立 ID 列表表达，不与名称混同）。
// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：新建/修改直接写正式实体表与标签关联并即时生效
//   （AC-27），不再生成课程更新建议（维护→建议→审批链路裁撤）；标签关联按 tagIds 整体替换。
// 缓存失效时机④（spec.md#术语表-查询结果缓存）：内容写入成功后失效数据服务查询结果缓存，
//   失效失败只记日志不阻断保存（plan.md#3.4）。
// 关联标签不存在显式提示（用户裁决 2026-12-04 选项 B，REQ-22/AC-27）：tagIds 经数据服务
//   POST /internal/skills/tags/existence 校验——不存在或已停用 → 422 点名无效 ID；
//   标签服务不可用 → 503 显式报错，不静默保存（plan.md#1.5）。
// 版本=行内容指纹令牌（自裁，ENTITY-22 无 version 列，沿用 T119 先例）；错误体 ApiError 契约体（T406-⑧）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CacheInvalidateClient;
import com.jLu.client.StandardTagExistenceClient;
import com.jLu.dto.KnowledgePointSaveRequest;
import com.jLu.dto.SkillTagExistenceRequest;
import com.jLu.dto.SkillTagExistenceResponse;
import com.jLu.mapper.CurriculumMapper;
import com.jLu.mapper.KnowledgePointMapper;
import com.jLu.service.KnowledgePointService;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class KnowledgePointControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private StandardTagExistenceClient tagExistenceClient;
    private CacheInvalidateClient cacheInvalidateClient;
    private KnowledgePointController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "knowledge-point-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "knowledge-point-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CurriculumMapper.class);
        configuration.addMapper(KnowledgePointMapper.class);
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
        tagExistenceClient = Mockito.mock(StandardTagExistenceClient.class);
        // 默认：请求的标签全部存在且启用
        Mockito.when(tagExistenceClient.checkExistence(any(SkillTagExistenceRequest.class)))
                .thenAnswer(invocation -> {
                    SkillTagExistenceRequest request = invocation.getArgument(0);
                    return existing(request.getTagIds());
                });
        cacheInvalidateClient = Mockito.mock(CacheInvalidateClient.class);
        controller = new KnowledgePointController(new KnowledgePointService(
                session.getMapper(KnowledgePointMapper.class),
                session.getMapper(CurriculumMapper.class),
                tagExistenceClient,
                cacheInvalidateClient));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 查询（REQ-22、AC-28、INV-06） =================

    @Test
    @DisplayName("[REQ-22][AC-28][INV-06] GET /courses/{id}/knowledge-points：知识点与标签为不同对象可追溯（tagIds 独立 ID 列表）")
    void listKnowledgePoints_shouldReturnPointsWithTagIdsSeparately() throws Exception {
        long kpId = insertCourseStructure("SKP-TDD-001", "单元测试用例设计", "能设计并执行单元测试用例");
        insertTagRel(kpId, 9001L);
        insertTagRel(kpId, 9002L);

        ResponseEntity<?> response = controller.list(courseIdOf(kpId), 1L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.size()).isEqualTo(1);
        JsonNode point = body.get(0);
        assertThat(point.path("skillPointCode").asText()).isEqualTo("SKP-TDD-001");
        // 名称单字段，不拆分（REQ-22）
        assertThat(point.path("name").asText()).isEqualTo("单元测试用例设计");
        assertThat(point.has("skillPointName")).isFalse();
        // AC-28/INV-06：标签以独立 ID 列表表达，不与知识点名称混同
        List<String> tagIds = new ArrayList<String>();
        point.path("tagIds").forEach(node -> tagIds.add(node.asText()));
        assertThat(tagIds).containsExactly("9001", "9002");
        assertThat(point.path("abilityGoal").asText()).isEqualTo("能设计并执行单元测试用例");
        assertThat(point.path("version").asText()).isNotEmpty();

        assertThat(controller.list(999L, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("[plan.md#3.3] 知识点视图与 contracts/knowledge-point.sample.json 同形（契约测试，ID/时间戳 String 序列化）")
    void listKnowledgePoints_shouldMatchContractSampleShape() throws Exception {
        long kpId = insertCourseStructure("SKP-TDD-001", "单元测试用例设计", "能设计并执行单元测试用例");
        insertTagRel(kpId, 9001L);
        insertTagRel(kpId, 9002L);

        JsonNode actual = OBJECT_MAPPER.valueToTree(controller.list(courseIdOf(kpId), 1L, "TEACHER").getBody()).get(0);

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "knowledge-point.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "knowledge-point.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    // ================= 新建（REQ-22、AC-27） =================

    @Test
    @DisplayName("[REQ-22][AC-27] POST /courses/{id}/knowledge-points 新建知识点保存即生效，直接落正式表与标签关联")
    void createKnowledgePoint_shouldSaveFormalKnowledgePointWithTagRels() throws Exception {
        long kpId = insertCourseStructure("SKP-OLD-001", "既有知识点", null);
        long courseId = courseIdOf(kpId);
        long moduleId = moduleIdOf(kpId);

        ResponseEntity<?> response = controller.create(courseId,
                kpRequest("SKP-TDD-001", moduleId, "单元测试用例设计", "能设计并执行单元测试用例",
                        "9001", "9002"), 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 返回实体视图（保存即生效，无建议回执）
        assertThat(body.path("id").asText()).isNotEmpty();
        assertThat(body.path("skillPointCode").asText()).isEqualTo("SKP-TDD-001");
        assertThat(body.path("name").asText()).isEqualTo("单元测试用例设计");
        assertThat(body.path("abilityGoal").asText()).isEqualTo("能设计并执行单元测试用例");
        List<String> bodyTagIds = new ArrayList<String>();
        body.path("tagIds").forEach(node -> bodyTagIds.add(node.asText()));
        assertThat(bodyTagIds).containsExactly("9001", "9002");
        // AC-27：正式表直接落库（AC-34 新增标记 is_new=1）
        List<Map<String, Object>> rows = queryRows(
                "SELECT skill_point_code, name, ability_goal, is_new FROM skill_knowledge_point"
                        + " WHERE skill_point_code = 'SKP-TDD-001'");
        assertThat(rows).hasSize(1);
        assertThat(String.valueOf(rows.get(0).get("name"))).isEqualTo("单元测试用例设计");
        assertThat(flagOf(rows.get(0).get("is_new"))).isTrue();
        // AC-28/INV-06：标签关联直接落 knowledge_point_tag_rel
        List<Map<String, Object>> rels = queryRows(
                "SELECT standard_tag_id FROM knowledge_point_tag_rel ORDER BY standard_tag_id");
        assertThat(rels).hasSize(2);
        assertThat(String.valueOf(rels.get(0).get("standard_tag_id"))).isEqualTo("9001");
        assertThat(String.valueOf(rels.get(1).get("standard_tag_id"))).isEqualTo("9002");
        // 缓存失效时机④：内容生效 → 失效查询结果缓存
        Mockito.verify(cacheInvalidateClient).invalidate();
    }

    @Test
    @DisplayName("[AC-27] POST 缺必填（编码/模块/单一名称/tagIds）→ 422 显式拒绝且无任何写入（不静默保存）")
    void createKnowledgePoint_missingRequired_shouldReturn422_withoutAnyWrite() throws Exception {
        long kpId = insertCourseStructure("SKP-OLD-001", "既有知识点", null);
        long courseId = courseIdOf(kpId);
        long moduleId = moduleIdOf(kpId);
        // 另一课程的模块（所属模块不属于该课程用例）
        long otherCourseId = insertCourse(insertCurriculum("数据科学", "2026-2027", "V1"), "数据结构", "DSE001", null, null);
        long otherModuleId = insertModule(otherCourseId, "链表");
        Map<String, Long> baseline = tableCountsSnapshot();

        // 表驱动：技能点编码/所属模块/知识技能点名称/关联技能标签逐一缺失或空白
        KnowledgePointSaveRequest[] invalid = new KnowledgePointSaveRequest[] {
                kpRequest(null, moduleId, "名称", null, "9001"),
                kpRequest("", moduleId, "名称", null, "9001"),
                kpRequest("SKP-TDD-001", null, "名称", null, "9001"),
                kpRequest("SKP-TDD-001", moduleId, null, null, "9001"),
                kpRequest("SKP-TDD-001", moduleId, "  ", null, "9001"),
                kpRequest("SKP-TDD-001", moduleId, "名称", null),
        };
        for (KnowledgePointSaveRequest request : invalid) {
            ResponseEntity<?> response = controller.create(courseId, request, 7L, "TEACHER");
            assertThat(response.getStatusCodeValue()).isEqualTo(422);
            assertThat(OBJECT_MAPPER.valueToTree(response.getBody()).path("message").asText()).isNotEmpty();
        }
        // 所属模块不属于该课程 → 422 显式
        assertThat(controller.create(courseId,
                kpRequest("SKP-TDD-001", otherModuleId, "名称", null, "9001"), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(422);
        // 课程不存在 → 404
        assertThat(controller.create(999L,
                kpRequest("SKP-TDD-001", moduleId, "名称", null, "9001"), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(404);
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[REQ-22][AC-27] 关联标签不存在或已停用 → 422 显式拒绝并点名无效 ID，不静默保存")
    void createKnowledgePoint_unknownOrDisabledTag_shouldReturn422_namingInvalidIds() throws Exception {
        long kpId = insertCourseStructure("SKP-OLD-001", "既有知识点", null);
        long courseId = courseIdOf(kpId);
        long moduleId = moduleIdOf(kpId);
        Map<String, Long> baseline = tableCountsSnapshot();
        // 9003 已停用/9999 不存在：数据服务 existence 只回存在且启用的子集
        Mockito.when(tagExistenceClient.checkExistence(any(SkillTagExistenceRequest.class)))
                .thenReturn(existing("9001"));

        ResponseEntity<?> response = controller.create(courseId,
                kpRequest("SKP-TDD-001", moduleId, "单元测试用例设计", null, "9001", "9003", "9999"), 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(422);
        assertThat(body.path("message").asText()).contains("9003").contains("9999");
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[plan.md#1.5] 标签服务不可用 → 503 显式报错，不静默保存")
    void createKnowledgePoint_tagServiceUnavailable_shouldReturn503_withoutWrite() throws Exception {
        long kpId = insertCourseStructure("SKP-OLD-001", "既有知识点", null);
        long courseId = courseIdOf(kpId);
        long moduleId = moduleIdOf(kpId);
        Map<String, Long> baseline = tableCountsSnapshot();
        Mockito.when(tagExistenceClient.checkExistence(any(SkillTagExistenceRequest.class)))
                .thenThrow(new RuntimeException("data-service connection refused"));

        ResponseEntity<?> response = controller.create(courseId,
                kpRequest("SKP-TDD-001", moduleId, "单元测试用例设计", null, "9001"), 7L, "TEACHER");

        assertThat(response.getStatusCodeValue()).isEqualTo(503);
        assertThat(OBJECT_MAPPER.valueToTree(response.getBody()).path("message").asText()).isNotEmpty();
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[REQ-22] POST 技能点编码重复（uk_skp_code）→ 409，不产生写入")
    void createKnowledgePoint_duplicateSkillPointCode_shouldReturn409() throws Exception {
        long kpId = insertCourseStructure("SKP-TDD-001", "既有知识点", null);
        long courseId = courseIdOf(kpId);
        long moduleId = moduleIdOf(kpId);
        Map<String, Long> baseline = tableCountsSnapshot();

        ResponseEntity<?> formalDuplicate = controller.create(courseId,
                kpRequest("SKP-TDD-001", moduleId, "单元测试用例设计", null, "9001"), 7L, "TEACHER");
        assertThat(formalDuplicate.getStatusCodeValue()).isEqualTo(409);
        assertNoWrites(baseline);
    }

    // ================= 修改（REQ-22、AC-27） =================

    @Test
    @DisplayName("[REQ-22][AC-27] PUT /knowledge-points/{id} 修改知识点保存即生效，直接改正式表且标签关联整体替换")
    void updateKnowledgePoint_shouldApplyFormalUpdateWithTagRelReplacement() throws Exception {
        long kpId = insertCourseStructure("SKP-TDD-001", "旧名称", "旧目标");
        insertTagRel(kpId, 9001L);
        long courseId = courseIdOf(kpId);
        String version = OBJECT_MAPPER.valueToTree(controller.list(courseId, 1L, "TEACHER").getBody())
                .get(0).path("version").asText();

        KnowledgePointSaveRequest request = kpRequest(null, null, "新名称", "新目标", "9005");
        request.setVersion(version);
        ResponseEntity<?> response = controller.update(kpId, request, 7L, "TEACHER");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 返回实体视图（保存即生效）
        assertThat(body.path("name").asText()).isEqualTo("新名称");
        assertThat(body.path("abilityGoal").asText()).isEqualTo("新目标");
        List<String> bodyTagIds = new ArrayList<String>();
        body.path("tagIds").forEach(node -> bodyTagIds.add(node.asText()));
        assertThat(bodyTagIds).containsExactly("9005");
        // AC-27：正式表直接更新（AC-34 既有内容不置 is_new）
        List<Map<String, Object>> rows = queryRows(
                "SELECT name, ability_goal, is_new FROM skill_knowledge_point WHERE id = " + kpId);
        assertThat(String.valueOf(rows.get(0).get("name"))).isEqualTo("新名称");
        assertThat(String.valueOf(rows.get(0).get("ability_goal"))).isEqualTo("新目标");
        assertThat(flagOf(rows.get(0).get("is_new"))).isFalse();
        // AC-28/INV-06：标签关联按 tagIds 整体替换（9001 → 9005）
        List<Map<String, Object>> rels = queryRows(
                "SELECT standard_tag_id FROM knowledge_point_tag_rel");
        assertThat(rels).hasSize(1);
        assertThat(String.valueOf(rels.get(0).get("standard_tag_id"))).isEqualTo("9005");
        Mockito.verify(cacheInvalidateClient).invalidate();
    }

    @Test
    @DisplayName("[plan.md#3.3] PUT 版本不匹配 → 409 防覆盖；版本缺失 → 400；缺名称/tagIds → 422 无写入")
    void updateKnowledgePoint_versionMismatch_shouldReturn409() throws Exception {
        long kpId = insertCourseStructure("SKP-TDD-001", "旧名称", null);
        long courseId = courseIdOf(kpId);
        Map<String, Long> baseline = tableCountsSnapshot();

        KnowledgePointSaveRequest stale = kpRequest(null, null, "新名称", null, "9001");
        stale.setVersion("stale-version-token");
        assertThat(controller.update(kpId, stale, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(409);

        assertThat(controller.update(kpId, kpRequest(null, null, "新名称", null, "9001"), 7L, "TEACHER")
                .getStatusCodeValue()).isEqualTo(400);

        String version = OBJECT_MAPPER.valueToTree(controller.list(courseId, 1L, "TEACHER").getBody())
                .get(0).path("version").asText();
        KnowledgePointSaveRequest missingName = kpRequest(null, null, null, null, "9001");
        missingName.setVersion(version);
        assertThat(controller.update(kpId, missingName, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(422);

        KnowledgePointSaveRequest missingTags = kpRequest(null, null, "新名称", null);
        missingTags.setVersion(version);
        assertThat(controller.update(kpId, missingTags, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(422);

        assertThat(controller.update(999L, stale, 7L, "TEACHER").getStatusCodeValue()).isEqualTo(404);
        assertNoWrites(baseline);
    }

    // ================= 角色门（INV-15/16） =================

    @Test
    @DisplayName("[INV-15/16] 未登录 401；SYSTEM_ADMIN/PROGRAM_DIRECTOR 不得维护 403")
    void roleGates_shouldEnforceLoginAndRoleDuties() throws Exception {
        long kpId = insertCourseStructure("SKP-OLD-001", "既有知识点", null);
        long courseId = courseIdOf(kpId);
        long moduleId = moduleIdOf(kpId);
        Map<String, Long> baseline = tableCountsSnapshot();
        KnowledgePointSaveRequest request =
                kpRequest("SKP-TDD-001", moduleId, "单元测试用例设计", null, "9001");

        assertThat(controller.create(courseId, request, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.create(courseId, request, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.create(courseId, request, 2L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.update(kpId, request, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.list(courseId, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertNoWrites(baseline);
    }

    @Test
    @DisplayName("[spec.md#用户与角色 2026-12-08 裁决] SUPER_ADMIN 豁免角色门：维护/查询放行（200），未登录仍 401")
    void superAdmin_shouldBeExemptedFromRoleGates() {
        KnowledgePointService mockedService = Mockito.mock(KnowledgePointService.class);
        KnowledgePointController c = new KnowledgePointController(mockedService);
        KnowledgePointSaveRequest saveRequest =
                kpRequest("SKP-TDD-002", 1L, "单元测试用例设计", null, "9001");

        assertThat(c.create(1L, saveRequest, null, "SUPER_ADMIN").getStatusCodeValue())
                .as("未登录 401 不因 SUPER_ADMIN 豁免").isEqualTo(401);
        assertThat(c.create(1L, saveRequest, 2L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.update(9L, saveRequest, 2L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
        assertThat(c.list(1L, 2L, "SUPER_ADMIN").getStatusCodeValue()).isEqualTo(200);
    }

    // ================= 夹具与断言辅助 =================

    private static KnowledgePointSaveRequest kpRequest(String skillPointCode, Long moduleId, String name,
                                                       String abilityGoal, String... tagIds) {
        KnowledgePointSaveRequest request = new KnowledgePointSaveRequest();
        request.setSkillPointCode(skillPointCode);
        request.setModuleId(moduleId == null ? null : String.valueOf(moduleId));
        request.setName(name);
        request.setAbilityGoal(abilityGoal);
        request.setTagIds(Arrays.asList(tagIds));
        return request;
    }

    private static SkillTagExistenceResponse existing(String... tagIds) {
        SkillTagExistenceResponse response = new SkillTagExistenceResponse();
        response.setExistingTagIds(Arrays.asList(tagIds));
        return response;
    }

    private static SkillTagExistenceResponse existing(List<String> tagIds) {
        SkillTagExistenceResponse response = new SkillTagExistenceResponse();
        response.setExistingTagIds(tagIds);
        return response;
    }

    /** AC-27 负向断言基线：记录各表当前行数。 */
    private Map<String, Long> tableCountsSnapshot() throws Exception {
        Map<String, Long> counts = new LinkedHashMap<String, Long>();
        String[] tables = new String[] {
                "curriculum", "course", "course_module", "skill_knowledge_point", "knowledge_point_tag_rel"
        };
        for (String table : tables) {
            counts.put(table, countTable(table));
        }
        return counts;
    }

    /** AC-27 负向断言：正式实体表与关联表无任何写入（与基线行数一致）。 */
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

    /** 插入课程体系/课程/模块/技能知识点链路，返回知识点 ID。 */
    private long insertCourseStructure(String skillPointCode, String name, String abilityGoal) throws Exception {
        long curriculumId = insertCurriculum("软件工程", "2026-2027", "V1");
        long courseId = insertCourse(curriculumId, "软件测试", "TSE001", null, null);
        long moduleId = insertModule(courseId, "测试设计");
        return insertKnowledgePoint(moduleId, skillPointCode, name, abilityGoal);
    }

    private long courseIdOf(long knowledgePointId) throws Exception {
        List<Map<String, Object>> rows = queryRows(
                "SELECT m.course_id FROM skill_knowledge_point kp"
                        + " JOIN course_module m ON m.id = kp.module_id WHERE kp.id = " + knowledgePointId);
        return ((Number) rows.get(0).get("course_id")).longValue();
    }

    private long moduleIdOf(long knowledgePointId) throws Exception {
        List<Map<String, Object>> rows = queryRows(
                "SELECT module_id FROM skill_knowledge_point WHERE id = " + knowledgePointId);
        return ((Number) rows.get(0).get("module_id")).longValue();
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

    private long insertModule(long courseId, String moduleName) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO course_module (course_id, module_name) VALUES (?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, courseId);
            ps.setString(2, moduleName);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private long insertKnowledgePoint(long moduleId, String skillPointCode, String name, String abilityGoal)
            throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO skill_knowledge_point (module_id, skill_point_code, name, ability_goal)"
                             + " VALUES (?, ?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, moduleId);
            ps.setString(2, skillPointCode);
            ps.setString(3, name);
            ps.setString(4, abilityGoal);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return keys.getLong(1);
        }
    }

    private void insertTagRel(long knowledgePointId, long standardTagId) throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id) VALUES (?, ?)")) {
            ps.setLong(1, knowledgePointId);
            ps.setLong(2, standardTagId);
            ps.executeUpdate();
        }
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
