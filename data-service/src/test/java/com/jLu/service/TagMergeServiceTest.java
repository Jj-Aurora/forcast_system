package com.jLu.service;

// Implements: [REQ-19][AC-46][INV-18] tasks.md T121 — 标签合并编排测试（红→绿 TDD，Mock 课程客户端）
// spec.md#AC-46（Given 两个标准技能标签已关联岗位映射和课程技能知识点 / When 数据分析员合并为一个保留标签 /
//   Then 岗位映射和课程关联迁移到保留标签，源标签停用，原始技能标签文本和合并审计记录保留）；
// spec.md#INV-18（合并必须保留审计记录和原始技能标签文本；被合并标签停用，已有岗位映射和课程关联迁移）；
// plan.md#2.6 标签合并（数据服务创建合并单 → 课程服务幂等迁移课程关联 → 数据服务本地迁移岗位映射并停用源标签；
//   最终步骤成功才报告完成；失败可重试，源标签最终提交前保持启用）；
// plan.md#2.7（课程关联迁移和数据服务最终提交分别为本地事务；合并单持久化进度，接口按 mergeId 幂等）；
// plan.md#5.3 发布表"合并失败/重试"两行：
//   ① 课程关联迁移失败 | 执行标签合并 | 合并可重试失败，源标签不停用；
//   ② 数据服务最终提交失败 | 重试同一mergeId | 课程步骤不重复，最终只提交一次。
// 契约样例 contracts/tag-merge-result.sample.json（ID/时间戳 String 序列化，assertSameShape）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CourseTagMergeClient;
import com.jLu.dto.SkillTagSaveRequest;
import com.jLu.dto.TagMergeOrderView;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.mapper.TagMergeOrderMapper;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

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
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

class TagMergeServiceTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private SkillTagAdminMapper skillTagAdminMapper;
    private TagMergeOrderMapper tagMergeOrderMapper;
    private DataAuditRecordMapper auditRecordMapper;
    private CourseTagMergeClient courseTagMergeClient;
    private SkillTagAdminService adminService;
    private TagMergeService service;
    private Long fixtureTaskId;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "tag-merge-service-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "tag-merge-service-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(SkillTagAdminMapper.class);
        configuration.addMapper(TagMergeOrderMapper.class);
        configuration.addMapper(DataAuditRecordMapper.class);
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
            s.execute("DELETE FROM data_audit_record");
            s.execute("DELETE FROM skill_tag_mapping");
            s.execute("DELETE FROM raw_skill_tag");
            s.execute("DELETE FROM tag_merge_order");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        skillTagAdminMapper = session.getMapper(SkillTagAdminMapper.class);
        tagMergeOrderMapper = session.getMapper(TagMergeOrderMapper.class);
        auditRecordMapper = session.getMapper(DataAuditRecordMapper.class);
        courseTagMergeClient = Mockito.mock(CourseTagMergeClient.class);
        stubCourseStepSuccess();
        adminService = new SkillTagAdminService(skillTagAdminMapper, auditRecordMapper,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")), QueryResultCacheStub.empty());
        service = new TagMergeService(tagMergeOrderMapper, skillTagAdminMapper, adminService, courseTagMergeClient,
                QueryResultCacheStub.empty());
        fixtureTaskId = null;
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 完整编排链（AC-46/INV-18） =================

    @Test
    @DisplayName("[AC-46][INV-18] 完整编排链：创建合并单→课程服务幂等迁移→本地迁移岗位映射→最终提交停用源标签")
    void createMerge_shouldRunFullOrchestrationChain() throws Exception {
        long source1 = createTag("SpringBoot", "AI 工程");
        long source2 = createTag("Spring", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");
        long record1 = insertRecord();
        long record2 = insertRecord();
        insertTagMapping(record1, "SpringBoot", source1);
        insertTagMapping(record2, "Spring", source2);

        TagMergeOrderView view = service.createMerge(mergeRequest(target, source1, source2), 66L);

        // 合并单结果：全部步骤成功才报告完成
        assertThat(view.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(view.getCourseStep()).isEqualTo("SUCCEEDED");
        assertThat(view.getLocalStep()).isEqualTo("SUCCEEDED");
        assertThat(view.getDiagnostic()).isNull();
        // 契约同形（contracts/tag-merge-result.sample.json，ID/时间戳 String 序列化）
        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "tag-merge-result.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "tag-merge-result.sample.json")));
        }
        assertSameShape(expected, OBJECT_MAPPER.valueToTree(view));
        // 课程服务按 mergeId 幂等迁移（调用参数=合并单与标签）
        ArgumentCaptor<TagMergeRequest> captor = ArgumentCaptor.forClass(TagMergeRequest.class);
        Mockito.verify(courseTagMergeClient, Mockito.times(1))
                .migrateTagRelations(Mockito.eq(view.getMergeId()), captor.capture());
        assertThat(captor.getValue().getSourceTagIds())
                .containsExactly(String.valueOf(source1), String.valueOf(source2));
        assertThat(captor.getValue().getTargetTagId()).isEqualTo(String.valueOf(target));
        // 合并单持久化进度可查
        Map<String, Object> order = findOrder(view.getMergeId());
        assertThat(order.get("status")).isEqualTo("SUCCEEDED");
        assertThat(order.get("course_step")).isEqualTo("SUCCEEDED");
        assertThat(order.get("local_step")).isEqualTo("SUCCEEDED");
        assertThat(service.getMerge(view.getMergeId()).getStatus()).isEqualTo("SUCCEEDED");
        // 岗位映射归并到保留标签（skill_tag_mapping 迁移）
        assertThat(mappingTargets()).containsExactly(String.valueOf(target), String.valueOf(target));
        // 最终提交才停用源标签：源 DISABLED、目标 ACTIVE
        assertThat(tagStatus(source1)).isEqualTo("DISABLED");
        assertThat(tagStatus(source2)).isEqualTo("DISABLED");
        assertThat(tagStatus(target)).isEqualTo("ACTIVE");
        // 原始技能标签文本保留（INV-18）
        assertThat(rawTagTexts()).containsExactly("SpringBoot", "Spring");
        // 合并审计记录保留（INV-18）
        List<Map<String, Object>> audits =
                auditRecordMapper.selectFiltered(null, "标签合并", "SKILL_TAG", null, null);
        assertThat(audits).hasSize(1);
        assertThat(String.valueOf(audits.get(0).get("detail"))).contains(view.getMergeId());
    }

    @Test
    @DisplayName("[plan.md#2.7] 接口按 mergeId 幂等：重复创建返回同一合并单结果（uk_tag_merge_code）")
    void createMerge_duplicateCreate_shouldReturnSameOrder() throws Exception {
        long source = createTag("SpringBoot", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");

        TagMergeOrderView first = service.createMerge(mergeRequest(target, source), 66L);
        TagMergeOrderView second = service.createMerge(mergeRequest(target, source), 66L);

        assertThat(second.getMergeId()).isEqualTo(first.getMergeId());
        assertThat(second.getStatus()).isEqualTo(first.getStatus());
        assertThat(queryLong("SELECT COUNT(*) FROM tag_merge_order")).isEqualTo(1L);
        Mockito.verify(courseTagMergeClient, Mockito.times(1))
                .migrateTagRelations(anyString(), any(TagMergeRequest.class));
    }

    // ================= 失败分支与重试（plan.md#5.3 发布表"合并失败/重试"两行） =================

    @Test
    @DisplayName("[plan.md#5.3] 课程关联迁移失败→合并可重试失败、源标签不停用；重试同一 mergeId 完成合并")
    void createMerge_courseStepFailure_shouldBeRetryable_sourceTagsStayActive() throws Exception {
        long source = createTag("SpringBoot", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");
        long record = insertRecord();
        insertTagMapping(record, "SpringBoot", source);
        Mockito.when(courseTagMergeClient.migrateTagRelations(anyString(), any(TagMergeRequest.class)))
                .thenThrow(new RemoteServiceUnavailableException("course-service", "connect timeout"));

        TagMergeOrderView failed = service.createMerge(mergeRequest(target, source), 66L);

        // 合并单为可重试失败、不报告完成（INV-18/AC-46）
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getStatus()).isNotEqualTo("SUCCEEDED");
        assertThat(failed.getCourseStep()).isEqualTo("PENDING");
        assertThat(failed.getDiagnostic()).contains("课程关联迁移失败").contains("connect timeout");
        // 源标签保持启用，岗位映射未迁移（最终提交前不停用）
        assertThat(tagStatus(source)).isEqualTo("ACTIVE");
        assertThat(mappingTargets()).containsExactly(String.valueOf(source));
        assertThat(service.getMerge(failed.getMergeId()).getStatus()).isEqualTo("FAILED");

        // 重试：课程步骤恢复执行 → 合并完成
        stubCourseStepSuccess();
        TagMergeOrderView retried = service.retryMerge(failed.getMergeId(), failed.getVersion(), 66L);

        assertThat(retried.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(tagStatus(source)).isEqualTo("DISABLED");
        assertThat(mappingTargets()).containsExactly(String.valueOf(target));
    }

    @Test
    @DisplayName("[plan.md#5.3] 数据服务最终提交失败→重试同一 mergeId：课程步骤不重复，最终只提交一次")
    void retry_afterFinalCommitFailure_shouldNotRepeatCourseStep_commitOnce() throws Exception {
        long source = createTag("SpringBoot", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");
        long record = insertRecord();
        insertTagMapping(record, "SpringBoot", source);
        SkillTagAdminService failingAdmin = Mockito.mock(SkillTagAdminService.class);
        Mockito.doThrow(new IllegalStateException("本地最终提交失败"))
                .when(failingAdmin).applyMergeFinalCommit(any(List.class), any(Long.class), anyString(), any(Long.class));
        TagMergeService failingService = new TagMergeService(
                tagMergeOrderMapper, skillTagAdminMapper, failingAdmin, courseTagMergeClient,
                QueryResultCacheStub.empty());

        TagMergeOrderView failed = failingService.createMerge(mergeRequest(target, source), 66L);

        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getCourseStep()).isEqualTo("SUCCEEDED");
        assertThat(failed.getLocalStep()).isEqualTo("PENDING");
        assertThat(failed.getDiagnostic()).contains("最终提交");
        assertThat(tagStatus(source)).isEqualTo("ACTIVE");
        assertThat(mappingTargets()).containsExactly(String.valueOf(source));
        Mockito.verify(courseTagMergeClient, Mockito.times(1))
                .migrateTagRelations(anyString(), any(TagMergeRequest.class));

        // 重试同一 mergeId（真实最终提交）：课程步骤不重复，最终只提交一次
        TagMergeOrderView retried = service.retryMerge(failed.getMergeId(), failed.getVersion(), 66L);

        assertThat(retried.getStatus()).isEqualTo("SUCCEEDED");
        Mockito.verify(courseTagMergeClient, Mockito.times(1))
                .migrateTagRelations(anyString(), any(TagMergeRequest.class));
        assertThat(mappingTargets()).containsExactly(String.valueOf(target));
        assertThat(tagStatus(source)).isEqualTo("DISABLED");
        assertThat(auditRecordMapper.selectFiltered(null, "标签合并", "SKILL_TAG", null, null)).hasSize(1);
    }

    @Test
    @DisplayName("[plan.md#2.7][plan.md#3.3] retry 乐观锁与幂等：版本不匹配 → 409；已成功合并单重试不重跑")
    void retry_versionMismatch_shouldConflict_andSucceededRetryIsIdempotent() throws Exception {
        long source = createTag("SpringBoot", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");
        Mockito.when(courseTagMergeClient.migrateTagRelations(anyString(), any(TagMergeRequest.class)))
                .thenThrow(new RemoteServiceUnavailableException("course-service", "connect timeout"));
        TagMergeOrderView failed = service.createMerge(mergeRequest(target, source), 66L);
        assertThat(failed.getStatus()).isEqualTo("FAILED");

        // 版本不匹配 → 409 冲突
        assertThatThrownBy(() -> service.retryMerge(failed.getMergeId(), failed.getVersion() + 99, 66L))
                .isInstanceOf(StateConflictException.class)
                .hasMessageContaining("版本");

        // 版本匹配 → 重试成功；再次重试幂等返回，不重复迁移
        stubCourseStepSuccess();
        TagMergeOrderView retried = service.retryMerge(failed.getMergeId(), failed.getVersion(), 66L);
        assertThat(retried.getStatus()).isEqualTo("SUCCEEDED");
        TagMergeOrderView again = service.retryMerge(retried.getMergeId(), retried.getVersion(), 66L);
        assertThat(again.getStatus()).isEqualTo("SUCCEEDED");
        Mockito.verify(courseTagMergeClient, Mockito.times(2))
                .migrateTagRelations(anyString(), any(TagMergeRequest.class));
    }

    // ================= 校验与查询（plan.md#3.3 400/404/409） =================

    @Test
    @DisplayName("[plan.md#3.3] 合并校验显式失败：源标签含目标 409、标签不存在 404、ID 非数字 400")
    void createMerge_validationShouldFailExplicitly() throws Exception {
        long source = createTag("SpringBoot", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");

        assertThatThrownBy(() -> service.createMerge(mergeRequest(target, source, target), 66L))
                .isInstanceOf(StateConflictException.class);
        assertThatThrownBy(() -> service.createMerge(mergeRequest(target, 99999L), 66L))
                .isInstanceOf(ResourceNotFoundException.class);
        TagMergeRequest invalid = new TagMergeRequest();
        invalid.setSourceTagIds(Arrays.asList("not-a-number"));
        invalid.setTargetTagId(String.valueOf(target));
        assertThatThrownBy(() -> service.createMerge(invalid, 66L))
                .isInstanceOf(IllegalArgumentException.class);
        TagMergeRequest empty = new TagMergeRequest();
        empty.setTargetTagId(String.valueOf(target));
        assertThatThrownBy(() -> service.createMerge(empty, 66L))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> service.getMerge("M-UNKNOWN"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(queryLong("SELECT COUNT(*) FROM tag_merge_order")).isEqualTo(0L);
    }

    // ================= 夹具与断言工具 =================

    private void stubCourseStepSuccess() {
        Mockito.when(courseTagMergeClient.migrateTagRelations(anyString(), any(TagMergeRequest.class)))
                .thenAnswer(invocation -> {
                    TagMergeStepResult result = new TagMergeStepResult();
                    result.setMergeId(invocation.getArgument(0));
                    result.setMigratedCount(2);
                    return result;
                });
    }

    private long createTag(String tagName, String categoryName) {
        SkillTagSaveRequest request = new SkillTagSaveRequest();
        request.setTagName(tagName);
        request.setCategoryName(categoryName);
        return Long.parseLong(adminService.createTag(request, 66L).getId());
    }

    /** 合并请求（plan.md#3.3：sourceIds、targetId；ID 字符串序列化）。 */
    private static TagMergeRequest mergeRequest(long targetTagId, long... sourceTagIds) {
        TagMergeRequest request = new TagMergeRequest();
        List<String> ids = new ArrayList<String>();
        for (long sourceTagId : sourceTagIds) {
            ids.add(String.valueOf(sourceTagId));
        }
        request.setSourceTagIds(ids);
        request.setTargetTagId(String.valueOf(targetTagId));
        return request;
    }

    private Map<String, Object> findOrder(String mergeCode) {
        Map<String, Object> order = tagMergeOrderMapper.findByMergeCode(mergeCode);
        assertThat(order).as("合并单必须持久化：" + mergeCode).isNotNull();
        return order;
    }

    private List<String> mappingTargets() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT standard_tag_id FROM skill_tag_mapping ORDER BY id")) {
            List<String> targets = new ArrayList<String>();
            while (rs.next()) {
                targets.add(String.valueOf(rs.getLong(1)));
            }
            return targets;
        }
    }

    private String tagStatus(long tagId) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT status FROM standard_skill_tag WHERE id = ?")) {
            ps.setLong(1, tagId);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            return rs.getString(1);
        }
    }

    private List<String> rawTagTexts() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT tag_text FROM raw_skill_tag ORDER BY id")) {
            List<String> texts = new ArrayList<String>();
            while (rs.next()) {
                texts.add(rs.getString(1));
            }
            return texts;
        }
    }

    private long queryLong(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long insertRecord() throws Exception {
        if (fixtureTaskId == null) {
            fixtureTaskId = ensureTask();
        }
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, is_formal) VALUES (?, 1, '甲公司', '甲公司', "
                             + "'Java开发', 'Java开发', 1)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, fixtureTaskId);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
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
                ResultSet keys = ps.getGeneratedKeys();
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
                    "INSERT INTO upload_session (session_code, file_name, status) "
                            + "VALUES ('TAGMERGETEST00000001', 'f.csv', 'COMPLETED')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                keys.next();
                long sessionId = keys.getLong(1);
                try (PreparedStatement ps2 = c.prepareStatement(
                        "INSERT INTO import_task (task_code, upload_session_id, status) "
                                + "VALUES ('TAGMERGETEST00000001', ?, 'COMPLETED')",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps2.setLong(1, sessionId);
                    ps2.executeUpdate();
                    ResultSet keys2 = ps2.getGeneratedKeys();
                    keys2.next();
                    return keys2.getLong(1);
                }
            }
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
