package com.jLu.service;

// Implements: [REQ-18][REQ-19][AC-23][AC-25][AC-45][INV-03] tasks.md T091 — 打标结果落库服务测试
// plan.md#3.4 落库翻译表逐项断言：原始标签原文保留自动生效（存在即生效）、已映射→skill_tag_mapping(mapped_by=AI)
// 自动生效、待映射→不建映射行；标准映射只新增关联不覆盖原文（INV-03）；
// 标签生效与本轮发布状态正交——"生效但未发布"两态分离（AC-23/plan.md#1.3 风险②）。
// spec.md#AC-23（Given AI 成功抽取技能、工具或工程能力原始标签 / When 保存抽取结果 /
//   Then 原始标签自动生效并保留原始表达，但本轮看板仍须等待全部打标与分析成功后自动发布）
// spec.md#AC-25（Given 原始标签已保存且 AI 生成标准标签映射 / When 保存映射结果 /
//   Then 映射自动生效，原始标签仍可追溯且未被覆盖，不以默认标签掩盖失败）
// spec.md#INV-03（原始技能标签必须保留；技能抽取和标准标签映射自动生效，但自动生效不等于本轮分析已经正式发布）
import com.jLu.dto.TagMappingItem;
import com.jLu.mapper.RawSkillTagMapper;
import com.jLu.mapper.SkillTagMappingMapper;
import com.jLu.support.MySqlIntegrationTestBase;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SkillTagResultServiceTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private RawSkillTagMapper rawSkillTagMapper;
    private SkillTagMappingMapper skillTagMappingMapper;
    private SkillTagResultService service;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "skill-tag-result-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "skill-tag-result-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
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
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        rawSkillTagMapper = session.getMapper(RawSkillTagMapper.class);
        skillTagMappingMapper = session.getMapper(SkillTagMappingMapper.class);
        service = new SkillTagResultService(rawSkillTagMapper, skillTagMappingMapper);
    }

    // ================= 原始标签自动生效并保留原文（AC-23/INV-03） =================

    @Test
    @DisplayName("[REQ-18][AC-23][INV-03] 原始标签自动生效并保留原文：不改写/不翻译/不统一大小写")
    void saveSkillExtractionResults_shouldPersistRawTags_withOriginalExpression() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        Map<Long, List<String>> tagsByRecordId = new HashMap<Long, List<String>>();
        tagsByRecordId.put(recordId, Arrays.asList("springboot", "分库分表", "Kubernetes", "性能调优"));

        service.saveSkillExtractionResults(taskId, tagsByRecordId);

        List<Map<String, Object>> rows = rawSkillTagMapper.findByRecordId(recordId);
        assertThat(rows).extracting(row -> row.get("tag_text"))
                .containsExactly("springboot", "分库分表", "Kubernetes", "性能调优");   // 原文即库内值
    }

    @Test
    @DisplayName("[AC-23][INV-03] 标签生效与本轮发布状态正交：生效但未发布两态分离")
    void savedRawTags_shouldBeEffective_whileTaskNotYetPublished() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        Map<Long, List<String>> tagsByRecordId = new HashMap<Long, List<String>>();
        tagsByRecordId.put(recordId, Collections.singletonList("springboot"));

        service.saveSkillExtractionResults(taskId, tagsByRecordId);

        // 生效：原始标签存在即可用（自动生效，无待确认门槛）
        assertThat(rawSkillTagMapper.findByRecordId(recordId)).hasSize(1);
        assertThat(service.findRecordIdsWithRawTags(taskId)).containsExactly(recordId);
        // 未发布：主任务仍在分析中、记录未转正——自动生效不等于本轮分析已正式发布（AC-23/INV-03）
        assertThat(queryTaskStatus(taskId)).isEqualTo("ANALYZING");
        assertThat(queryFormalFlag(recordId)).isEqualTo(0);
    }

    // ================= 映射自动生效与原文保护（AC-25/INV-03） =================

    @Test
    @DisplayName("[REQ-19][AC-25][INV-03] 已映射自动生效（mapped_by=AI），原始标签原文不被覆盖")
    void saveTagMappingResults_withMappedStatus_shouldCreateAiMapping_withoutOverwritingRawTag() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        long standardTagId = insertStandardTag("编程语言", "Java");
        Map<Long, List<String>> tagsByRecordId = new HashMap<Long, List<String>>();
        tagsByRecordId.put(recordId, Collections.singletonList("springboot"));
        service.saveSkillExtractionResults(taskId, tagsByRecordId);
        long rawTagId = queryRawTagId(recordId);

        service.saveTagMappingResults(Collections.singletonList(
                mappedItem(String.valueOf(rawTagId), "springboot", String.valueOf(standardTagId), "Java")));

        List<Map<String, Object>> mappings = skillTagMappingMapper.findByTaskId(taskId);
        assertThat(mappings).hasSize(1);
        assertThat(mappings.get(0).get("mapped_by")).isEqualTo("AI");   // AI 自动映射自动生效
        // INV-03/AC-25：标准映射只新增关联，原文仍可追溯且未被覆盖
        assertThat(rawSkillTagMapper.findByRecordId(recordId))
                .extracting(row -> row.get("tag_text")).containsExactly("springboot");
    }

    @Test
    @DisplayName("[REQ-19][plan.md#3.4] 待映射不建映射行，留待数据分析员映射")
    void saveTagMappingResults_withUnmappedStatus_shouldNotCreateMappingRow() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        Map<Long, List<String>> tagsByRecordId = new HashMap<Long, List<String>>();
        tagsByRecordId.put(recordId, Collections.singletonList("分库分表"));
        service.saveSkillExtractionResults(taskId, tagsByRecordId);
        long rawTagId = queryRawTagId(recordId);

        service.saveTagMappingResults(Collections.singletonList(unmappedItem(String.valueOf(rawTagId), "分库分表")));

        assertThat(skillTagMappingMapper.findByTaskId(taskId)).isEmpty();
        // 原文仍在（待映射留人工，不建映射行也不删原文）
        assertThat(rawSkillTagMapper.findByRecordId(recordId)).hasSize(1);
    }

    // ================= 词表越界与缺字段 Fail-Fast（AC-25 不以默认标签掩盖失败） =================

    @Test
    @DisplayName("[AC-25][Fail-Fast] 标签映射状态词表越界显式失败，不静默丢弃不落库")
    void saveTagMappingResults_withOutOfVocabularyStatus_shouldFailExplicitly() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        long standardTagId = insertStandardTag("编程语言", "Java");
        Map<Long, List<String>> tagsByRecordId = new HashMap<Long, List<String>>();
        tagsByRecordId.put(recordId, Collections.singletonList("springboot"));
        service.saveSkillExtractionResults(taskId, tagsByRecordId);
        long rawTagId = queryRawTagId(recordId);

        TagMappingItem outOfVocabulary = mappedItem(
                String.valueOf(rawTagId), "springboot", String.valueOf(standardTagId), "Java");
        outOfVocabulary.setStatus("已确认");   // 词表外取值

        assertThatThrownBy(() -> service.saveTagMappingResults(Collections.singletonList(outOfVocabulary)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("词表越界");
        assertThat(skillTagMappingMapper.findByTaskId(taskId)).isEmpty();   // 不落库、不以默认标签掩盖
    }

    @Test
    @DisplayName("[AC-25][Fail-Fast] 已映射缺成对 standardTagKey/standardTagValue 显式失败")
    void saveTagMappingResults_withMappedStatusMissingStandardTag_shouldFailExplicitly() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        Map<Long, List<String>> tagsByRecordId = new HashMap<Long, List<String>>();
        tagsByRecordId.put(recordId, Collections.singletonList("springboot"));
        service.saveSkillExtractionResults(taskId, tagsByRecordId);
        long rawTagId = queryRawTagId(recordId);

        TagMappingItem missingPair = unmappedItem(String.valueOf(rawTagId), "springboot");
        missingPair.setStatus("已映射");   // 已映射但未携带标准标签成对值

        assertThatThrownBy(() -> service.saveTagMappingResults(Collections.singletonList(missingPair)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(skillTagMappingMapper.findByTaskId(taskId)).isEmpty();
    }

    // ================= 重试复用成功结果（AC-45） =================

    @Test
    @DisplayName("[AC-45][INV-03] 重试复用成功结果：已有原文标签的记录不重复创建记录")
    void saveSkillExtractionResults_repeated_shouldReuseExistingResults() {
        long taskId = insertTask("ANALYZING");
        long recordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        Map<Long, List<String>> first = new HashMap<Long, List<String>>();
        first.put(recordId, Arrays.asList("springboot", "分库分表"));
        service.saveSkillExtractionResults(taskId, first);

        Map<Long, List<String>> retry = new HashMap<Long, List<String>>();
        retry.put(recordId, Arrays.asList("改写后的标签"));
        service.saveSkillExtractionResults(taskId, retry);

        // 不重复创建、不覆盖既有成功成果
        assertThat(rawSkillTagMapper.findByRecordId(recordId))
                .extracting(row -> row.get("tag_text")).containsExactly("springboot", "分库分表");
    }

    @Test
    @DisplayName("[AC-45] 重试仅补落未完成记录：无成果记录照常落库")
    void saveSkillExtractionResults_shouldOnlySkipAlreadyTaggedRecords() {
        long taskId = insertTask("ANALYZING");
        long doneRecordId = insertRecord(taskId, 1, "示例科技", "Java 开发");
        long pendingRecordId = insertRecord(taskId, 2, "示例科技", "数据分析");
        Map<Long, List<String>> first = new HashMap<Long, List<String>>();
        first.put(doneRecordId, Collections.singletonList("springboot"));
        service.saveSkillExtractionResults(taskId, first);

        Map<Long, List<String>> retry = new HashMap<Long, List<String>>();
        retry.put(doneRecordId, Collections.singletonList("改写后的标签"));
        retry.put(pendingRecordId, Collections.singletonList("SQL"));
        service.saveSkillExtractionResults(taskId, retry);

        assertThat(rawSkillTagMapper.findByRecordId(doneRecordId))
                .extracting(row -> row.get("tag_text")).containsExactly("springboot");
        assertThat(rawSkillTagMapper.findByRecordId(pendingRecordId))
                .extracting(row -> row.get("tag_text")).containsExactly("SQL");
    }

    @Test
    @DisplayName("[Fail-Fast] 抽取结果含空记录 ID 或空标签列表显式失败")
    void saveSkillExtractionResults_withNullRecordOrTags_shouldFailExplicitly() {
        long taskId = insertTask("ANALYZING");
        Map<Long, List<String>> invalid = new HashMap<Long, List<String>>();
        invalid.put(null, Collections.singletonList("springboot"));

        assertThatThrownBy(() -> service.saveSkillExtractionResults(taskId, invalid))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ================= 夹具 =================

    private TagMappingItem mappedItem(String rawTagId, String rawTagText, String standardTagKey, String standardTagValue) {
        TagMappingItem item = new TagMappingItem();
        item.setRawTagId(rawTagId);
        item.setRawTagText(rawTagText);
        item.setStandardTagKey(standardTagKey);
        item.setStandardTagValue(standardTagValue);
        item.setMatchType("AI 语义匹配");
        item.setLevel("95%");
        item.setStatus("已映射");
        return item;
    }

    private TagMappingItem unmappedItem(String rawTagId, String rawTagText) {
        TagMappingItem item = new TagMappingItem();
        item.setRawTagId(rawTagId);
        item.setRawTagText(rawTagText);
        item.setMatchType("待确认");
        item.setLevel("-");
        item.setStatus("待映射");
        return item;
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

    private long insertRecord(long taskId, int rowNo, String company, String position) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, '负责后端开发', 0, 0, 0)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, company.trim().toLowerCase());
            ps.setString(5, position);
            ps.setString(6, position.trim().toLowerCase());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("插入原始记录夹具失败", e);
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

    private long queryRawTagId(long recordId) {
        return ((Number) rawSkillTagMapper.findByRecordId(recordId).get(0).get("id")).longValue();
    }

    private String queryTaskStatus(long taskId) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement("SELECT status FROM import_task WHERE id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询导入任务状态失败", e);
        }
    }

    private int queryFormalFlag(long recordId) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement("SELECT is_formal FROM raw_recruitment_record WHERE id = ?")) {
            ps.setLong(1, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询记录发布标记失败", e);
        }
    }
}
