package com.jLu.controller;

// Implements: [REQ-07][REQ-08][AC-42][AC-50] tasks.md T093 — 打标任务独立查询 API 测试
// plan.md#3.3 GET /imports/{id}/tagging-tasks（打标任务列表，401/403/404）+ plan.md#3.5 TaggingTaskView 契约。
// spec.md#AC-42（Then 导入任务保持"分析中"或转为"失败"，不得自动正式导入，并分别展示导入任务与打标子任务状态）
// spec.md#AC-50（Then 系统不因处理时长终止或判定失败，任务数据状态和异步结果持续可见）
// 视图口径（2026-12-03 裁决）：5 行视图 ← 4 存储子任务（SKILL_EXTRACT_MAP 拆 SKILL_EXTRACTION/TAG_MAPPING
// 两相位行，同 id/状态/诊断）；status SUCCESS→SUCCEEDED；counts 派生（无计数列）：
//   total = 条目数（技能抽取/岗位分类/AI 协同=有效记录数；标签映射=原始标签行数；企业标记=有效记录企业去重数）；
//   succeeded = 已持久化成果数（子任务 SUCCESS 时补全为 total）；failed = FAILED 时 total−succeeded 否则 0。
// 角色门（2026-12-01 用户裁决）：导入链仅 DATA_ANALYST，未登录 401、越权 403。
// 验证含真实 MySQL（SQL 与库结构一致）；契约同形断言 contracts/tagging-task-view.sample.json。
import com.jLu.dto.TaggingTaskView;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import com.jLu.service.support.TaggingTaskViewBuilder;
import com.jLu.support.MySqlIntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaggingTaskControllerTest extends MySqlIntegrationTestBase {

    private static final long USER_ID = 7L;
    private static final String ROLES_OK = "DATA_ANALYST";
    private static final String ROLES_NO = "TEACHER";

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private TaggingTaskController controller;
    private AiTaggingTaskMapper taggingTaskMapper;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "tagging-task-view-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "tagging-task-view-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(AiTaggingTaskMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(RawSkillTagMapper.class);
        configuration.addMapper(SkillTagMappingMapper.class);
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
            s.execute("DELETE FROM ai_tagging_task");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        taggingTaskMapper = session.getMapper(AiTaggingTaskMapper.class);
        TaggingTaskViewBuilder builder = new TaggingTaskViewBuilder(
                session.getMapper(ImportTaskMapper.class), taggingTaskMapper,
                session.getMapper(RawRecruitmentRecordMapper.class),
                session.getMapper(RawSkillTagMapper.class),
                session.getMapper(SkillTagMappingMapper.class));
        controller = new TaggingTaskController(builder);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 5 行视图 ← 4 存储子任务（plan.md#3.5 TaggingTaskView） =================

    @Test
    @DisplayName("[REQ-08][AC-42] GET /imports/{id}/tagging-tasks：4 存储子任务返回 5 行视图（技能抽取/标签映射两相位拆行，同 id/状态/诊断）")
    void listTaggingTasks_shouldReturnFivePhaseRows_fromFourStoredSubTasks() {
        long taskId = insertTask("ANALYZING");
        long skillExtractMapId = insertSubTask(taskId, "SKILL_EXTRACT_MAP", "RUNNING", null);
        long jobFamilyId = insertSubTask(taskId, "JOB_FAMILY", "SUCCESS", null);
        long aiCollaborativeId = insertSubTask(taskId, "AI_COLLABORATIVE", "FAILED",
                "AI 服务调用超时（ai-service，requestId=abc123，read timeout 120s）");
        long enterpriseTrackId = insertSubTask(taskId, "ENTERPRISE_TRACK", "PENDING", null);

        List<TaggingTaskView> rows = listRows(taskId, USER_ID, ROLES_OK);

        assertThat(rows).hasSize(5);
        assertThat(rows).extracting(TaggingTaskView::getType)
                .containsExactly("SKILL_EXTRACTION", "TAG_MAPPING", "JOB_CLASSIFICATION",
                        "AI_COLLABORATION", "ENTERPRISE_MARKING");
        // 状态映射：存储 SUCCESS → 视图 SUCCEEDED（plan.md#3.5 状态词表）
        assertThat(rows).extracting(TaggingTaskView::getStatus)
                .containsExactly("RUNNING", "RUNNING", "SUCCEEDED", "FAILED", "PENDING");
        // 两相位行共享同一存储子任务：同 id（ai_tagging_task.id 字符串）/同状态/同诊断
        assertThat(rows.get(0).getId()).isEqualTo(String.valueOf(skillExtractMapId));
        assertThat(rows.get(1).getId()).isEqualTo(String.valueOf(skillExtractMapId));
        assertThat(rows.get(0).getDiagnostic()).isNull();
        assertThat(rows.get(1).getDiagnostic()).isNull();
        assertThat(rows.get(2).getId()).isEqualTo(String.valueOf(jobFamilyId));
        assertThat(rows.get(3).getId()).isEqualTo(String.valueOf(aiCollaborativeId));
        assertThat(rows.get(3).getDiagnostic())
                .isEqualTo("AI 服务调用超时（ai-service，requestId=abc123，read timeout 120s）");
        assertThat(rows.get(4).getId()).isEqualTo(String.valueOf(enterpriseTrackId));
    }

    // ================= 计数派生（无计数列，2026-12-03 裁决口径） =================

    @Test
    @DisplayName("[REQ-08][AC-42] 计数派生：total=条目数、succeeded=已持久化成果数（SUCCESS 补全）、failed=FAILED 时 total−succeeded")
    void listTaggingTasks_shouldDeriveCountsFromStoredResults() {
        long taskId = insertTask("ANALYZING");
        long r1 = insertRecord(taskId, 1, "企业甲", "Java 开发", 0, 0);
        long r2 = insertRecord(taskId, 2, "企业甲", "数据分析", 0, 0);
        long r3 = insertRecord(taskId, 3, "企业乙", "测试工程师", 0, 0);
        insertRecord(taskId, 4, "企业甲", "Java 开发", 1, 0);   // 重复：不计入
        insertRecord(taskId, 5, "企业丙", "运维工程师", 0, 1);   // 废弃：不计入
        // 原始标签 3 行（r1 两条、r2 一条），其中 1 条已映射
        long tag1 = insertRawTag(r1, "springboot");
        insertRawTag(r1, "分库分表");
        long tag3 = insertRawTag(r2, "SQL");
        long standardTagId = insertStandardTag("编程语言", "Java");
        insertMapping(tag1, standardTagId);
        // 成果回填：岗位族 2/3、AI 协同 1/3、企业标记 1/2（企业甲已判定）
        updateSoftwareCategory(r1, "SOFTWARE_DEV");
        updateSoftwareCategory(r2, "DATA_AI");
        updateAiCollaborative(r1, 1);
        updateEnterpriseTrack(r1, 1);
        updateEnterpriseTrack(r2, 1);
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "RUNNING", null);
        insertSubTask(taskId, "JOB_FAMILY", "FAILED", "岗位分类失败");
        insertSubTask(taskId, "AI_COLLABORATIVE", "SUCCESS", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "RUNNING", null);

        List<TaggingTaskView> rows = listRows(taskId, USER_ID, ROLES_OK);

        // SKILL_EXTRACTION：total=有效记录 3、succeeded=有原始标签记录 2、非终态 failed=0（保守下界）
        assertCounts(rows.get(0), 3, 2, 0);
        // TAG_MAPPING：total=原始标签行 3、succeeded=有映射行 1
        assertCounts(rows.get(1), 3, 1, 0);
        // JOB_CLASSIFICATION：FAILED → failed=total−succeeded=1
        assertCounts(rows.get(2), 3, 2, 1);
        // AI_COLLABORATION：SUCCESS → succeeded 补全为 total（保守下界在终态修正）
        assertCounts(rows.get(3), 3, 3, 0);
        // ENTERPRISE_MARKING：total=有效记录企业去重 2、succeeded=已判定企业 1
        assertCounts(rows.get(4), 2, 1, 0);
    }

    // ================= 与导入主任务状态独立、长运行不隐藏（AC-42/AC-50） =================

    @Test
    @DisplayName("[AC-42] 导入任务与打标子任务状态独立展示：主任务转失败不影响子任务状态呈现")
    void listTaggingTasks_shouldShowSubTaskStatus_independentOfMainTaskStatus() {
        long taskId = insertTask("FAILED");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "SUCCESS", null);
        insertSubTask(taskId, "JOB_FAMILY", "SUCCESS", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "SUCCESS", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "PENDING", null);

        List<TaggingTaskView> rows = listRows(taskId, USER_ID, ROLES_OK);

        assertThat(rows).extracting(TaggingTaskView::getStatus)
                .containsExactly("SUCCEEDED", "SUCCEEDED", "SUCCEEDED", "SUCCEEDED", "PENDING");
    }

    @Test
    @DisplayName("[AC-50] 长运行不隐藏状态：RUNNING 子任务持续可见，不因处理时长判定失败")
    void listTaggingTasks_shouldKeepLongRunningSubTaskVisible() {
        long taskId = insertTask("ANALYZING");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "RUNNING", null);
        insertSubTask(taskId, "JOB_FAMILY", "RUNNING", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "RUNNING", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "RUNNING", null);
        // started_at 为久远时刻（长运行）
        execute("UPDATE ai_tagging_task SET started_at = '2026-01-01 00:00:00'");

        List<TaggingTaskView> rows = listRows(taskId, USER_ID, ROLES_OK);

        assertThat(rows).hasSize(5);
        assertThat(rows).extracting(TaggingTaskView::getStatus).containsOnly("RUNNING");
    }

    @Test
    @DisplayName("[REQ-08] 尚未启动分析：任务存在但无打标子任务 → 空数组（不虚构 PENDING 行）")
    void listTaggingTasks_shouldReturnEmptyList_whenNoSubTasks() {
        long taskId = insertTask("PROCESSED");

        List<TaggingTaskView> rows = listRows(taskId, USER_ID, ROLES_OK);

        assertThat(rows).isEmpty();
    }

    @Test
    @DisplayName("[INV-17][Fail-Fast] 存储子任务缺失（非 0 非 4 的不一致状态）显式失败，不拼凑残缺视图")
    void listTaggingTasks_shouldFailExplicitly_whenSubTaskSetIncomplete() {
        long taskId = insertTask("ANALYZING");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "RUNNING", null);
        insertSubTask(taskId, "JOB_FAMILY", "RUNNING", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "RUNNING", null);
        // ENTERPRISE_TRACK 缺失

        assertThatThrownBy(() -> controller.listTaggingTasks(taskId, USER_ID, ROLES_OK))
                .isInstanceOf(IllegalStateException.class);
    }

    // ================= 状态码矩阵（plan.md#3.3/§3.6） =================

    @Test
    @DisplayName("[REQ-07] 任务不存在 → 404（显式失败，不返回空数组冒充无子任务）")
    void listTaggingTasks_shouldReturn404_whenTaskNotFound() {
        ResponseEntity<?> response = controller.listTaggingTasks(999999L, USER_ID, ROLES_OK);

        assertThat(response.getStatusCodeValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("[REQ-07] 未登录 → 401；非 DATA_ANALYST 角色 → 403（导入链角色门，2026-12-01 用户裁决）")
    void listTaggingTasks_shouldEnforceRoleGate_with401And403() {
        long taskId = insertTask("ANALYZING");

        assertThat(controller.listTaggingTasks(taskId, null, ROLES_OK).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.listTaggingTasks(taskId, USER_ID, ROLES_NO).getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.listTaggingTasks(taskId, USER_ID, null).getStatusCodeValue()).isEqualTo(403);
    }

    // ================= 响应契约与共享样例 =================

    @Test
    @DisplayName("[REQ-08] 响应行键与契约样例 contracts/tagging-task-view.sample.json 同形")
    void responseShape_shouldMatchSample() {
        long taskId = insertTask("ANALYZING");
        insertSubTask(taskId, "SKILL_EXTRACT_MAP", "RUNNING", null);
        insertSubTask(taskId, "JOB_FAMILY", "RUNNING", null);
        insertSubTask(taskId, "AI_COLLABORATIVE", "RUNNING", null);
        insertSubTask(taskId, "ENTERPRISE_TRACK", "RUNNING", null);

        List<TaggingTaskView> rows = listRows(taskId, USER_ID, ROLES_OK);
        assertThat(rows).isNotEmpty();

        JsonNode sample = readSample();
        Set<String> sampleKeys = new HashSet<>();
        Iterator<String> it = sample.get(0).fieldNames();
        while (it.hasNext()) {
            sampleKeys.add(it.next());
        }
        JsonNode first = new ObjectMapper().valueToTree(rows.get(0));
        Set<String> rowKeys = new HashSet<>();
        Iterator<String> rit = first.fieldNames();
        while (rit.hasNext()) {
            rowKeys.add(rit.next());
        }
        assertThat(rowKeys).isEqualTo(sampleKeys);
    }

    // ================= helpers =================

    @SuppressWarnings("unchecked")
    private List<TaggingTaskView> listRows(Long taskId, Long userId, String roles) {
        return (List<TaggingTaskView>) controller.listTaggingTasks(taskId, userId, roles).getBody();
    }

    private void assertCounts(TaggingTaskView row, long total, long succeeded, long failed) {
        assertThat(row.getTotal()).isEqualTo(total);
        assertThat(row.getSucceeded()).isEqualTo(succeeded);
        assertThat(row.getFailed()).isEqualTo(failed);
    }

    private JsonNode readSample() {
        try {
            Path samplePath = Paths.get("..", "contracts", "tagging-task-view.sample.json");
            if (!Files.exists(samplePath)) {
                samplePath = Paths.get("contracts", "tagging-task-view.sample.json");
            }
            return new ObjectMapper().readTree(Files.readAllBytes(samplePath));
        } catch (Exception e) {
            throw new IllegalStateException("读取契约样例失败：contracts/tagging-task-view.sample.json", e);
        }
    }

    private long insertTask(String status) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, total_chunks, status, created_by) "
                            + "VALUES (?, 'jobs.xlsx', 1, 'COMPLETED', 66)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "S" + System.nanoTime());
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    long sessionId = rs.getLong(1);
                    try (PreparedStatement ps2 = c.prepareStatement(
                            "INSERT INTO import_task (task_code, upload_session_id, file_name, status, version) "
                                    + "VALUES (?, ?, 'jobs.xlsx', ?, 1)", Statement.RETURN_GENERATED_KEYS)) {
                        ps2.setString(1, "T" + System.nanoTime() % 10000000000L);
                        ps2.setLong(2, sessionId);
                        ps2.setString(3, status);
                        ps2.executeUpdate();
                        try (ResultSet rs2 = ps2.getGeneratedKeys()) {
                            rs2.next();
                            return rs2.getLong(1);
                        }
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入导入任务夹具失败", e);
        }
    }

    private long insertSubTask(long taskId, String tagType, String status, String diagnostic) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO ai_tagging_task (task_id, tag_type, status, diagnostic, retry_count) "
                             + "VALUES (?, ?, ?, ?, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setString(2, tagType);
            ps.setString(3, status);
            ps.setString(4, diagnostic);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入打标子任务夹具失败", e);
        }
    }

    private long insertRecord(long taskId, int rowNo, String company, String position,
                              int isDuplicate, int isDiscarded) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, '负责后端开发', ?, ?, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, company.trim().toLowerCase());
            ps.setString(5, position);
            ps.setString(6, position.trim().toLowerCase());
            ps.setInt(7, isDuplicate);
            ps.setInt(8, isDiscarded);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始记录夹具失败", e);
        }
    }

    private long insertRawTag(long recordId, String tagText) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_skill_tag (record_id, tag_text) VALUES (?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, recordId);
            ps.setString(2, tagText);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始标签夹具失败", e);
        }
    }

    private long insertStandardTag(String category, String tagName) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            long categoryId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_tag_category (category_name) VALUES (?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, category);
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    categoryId = rs.getLong(1);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO standard_skill_tag (tag_name, category_id, status) VALUES (?, ?, 'ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, tagName);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入标准技能标签夹具失败", e);
        }
    }

    private void insertMapping(long rawTagId, long standardTagId) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO skill_tag_mapping (raw_tag_id, standard_tag_id, mapped_by) VALUES (?, ?, 'AI')")) {
            ps.setLong(1, rawTagId);
            ps.setLong(2, standardTagId);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("插入标签映射夹具失败", e);
        }
    }

    private void updateSoftwareCategory(long recordId, String category) {
        execute("UPDATE raw_recruitment_record SET software_category = '" + category + "' WHERE id = " + recordId);
    }

    private void updateAiCollaborative(long recordId, int flag) {
        execute("UPDATE raw_recruitment_record SET is_ai_collaborative = " + flag + " WHERE id = " + recordId);
    }

    private void updateEnterpriseTrack(long recordId, int flag) {
        execute("UPDATE raw_recruitment_record SET enterprise_track = " + flag + " WHERE id = " + recordId);
    }

    private void execute(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (Exception e) {
            throw new IllegalStateException("执行夹具 SQL 失败：" + sql, e);
        }
    }
}
