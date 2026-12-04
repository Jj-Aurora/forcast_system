package com.jLu.mapper;

// Implements: [REQ-18][REQ-19][AC-23][AC-25][AC-45][INV-03] tasks.md T091 — raw_skill_tag/skill_tag_mapping 持久化
// db-design.md#ENTITY-13/16：原始标签按记录保存、不去重、原文保留；多对一裁决 uk_tag_mapping_raw
// （一原始标签只映射一标准标签）；mapped_by=AI/MANUAL（REQ-19）。
import com.jLu.support.MySqlIntegrationTestBase;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.exceptions.PersistenceException;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SkillTagMapperTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private RawSkillTagMapper rawSkillTagMapper;
    private SkillTagMappingMapper skillTagMappingMapper;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "skill-tag-mapper-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "skill-tag-mapper-test", new JdbcTransactionFactory(),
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
    }

    // ---------- raw_skill_tag（ENTITY-13，REQ-18/INV-03） ----------

    @Test
    @DisplayName("[REQ-18][AC-23][INV-03] 原始标签批量落库并按记录回读：原文保留（不改写/不翻译/不统一大小写）")
    void insertBatch_shouldRoundTripOriginalTagText_perRecord() {
        long taskId = insertTask();
        long recordId = insertRecord(taskId, 1);

        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(tagRow(recordId, "springboot"));
        rows.add(tagRow(recordId, "分库分表"));
        rows.add(tagRow(recordId, "Kubernetes"));
        rawSkillTagMapper.insertBatch(rows);

        List<Map<String, Object>> loaded = rawSkillTagMapper.findByRecordId(recordId);
        assertThat(loaded).extracting(row -> row.get("tag_text"))
                .containsExactly("springboot", "分库分表", "Kubernetes");
    }

    @Test
    @DisplayName("[AC-45] 已有原始标签成果的记录查询（重试复用成功结果依据）")
    void findRecordIdsWithRawTags_shouldReturnTaggedRecordsOnly() {
        long taskId = insertTask();
        long taggedRecordId = insertRecord(taskId, 1);
        long untaggedRecordId = insertRecord(taskId, 2);
        rawSkillTagMapper.insertBatch(Collections.singletonList(tagRow(taggedRecordId, "SQL")));

        assertThat(rawSkillTagMapper.findRecordIdsWithRawTags(taskId))
                .containsExactly(taggedRecordId);
        assertThat(rawSkillTagMapper.findRecordIdsWithRawTags(taskId))
                .doesNotContain(untaggedRecordId);
    }

    @Test
    @DisplayName("[REQ-19][AC-45] 尚无标准映射的原始标签查询：待映射留人工，已映射不再进入")
    void findRawTagsWithoutMapping_shouldReturnOnlyUnmappedRawTags() {
        long taskId = insertTask();
        long recordId = insertRecord(taskId, 1);
        long standardTagId = insertStandardTag("编程语言", "Java");
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(tagRow(recordId, "springboot"));
        rows.add(tagRow(recordId, "分库分表"));
        rawSkillTagMapper.insertBatch(rows);
        long mappedRawTagId = ((Number) rawSkillTagMapper.findByRecordId(recordId).get(0).get("id")).longValue();
        skillTagMappingMapper.insertMapping(mappedRawTagId, standardTagId, "AI");

        List<Map<String, Object>> unmapped = rawSkillTagMapper.findRawTagsWithoutMapping(taskId);
        assertThat(unmapped).extracting(row -> row.get("tag_text")).containsExactly("分库分表");
    }

    // ---------- skill_tag_mapping（ENTITY-16，REQ-19/AC-25） ----------

    @Test
    @DisplayName("[REQ-19][AC-25] 标签映射落库回读：mapped_by=AI 自动映射")
    void insertMapping_shouldRoundTripMappedByAi() {
        long taskId = insertTask();
        long recordId = insertRecord(taskId, 1);
        long standardTagId = insertStandardTag("编程语言", "Java");
        rawSkillTagMapper.insertBatch(Collections.singletonList(tagRow(recordId, "springboot")));
        long rawTagId = ((Number) rawSkillTagMapper.findByRecordId(recordId).get(0).get("id")).longValue();

        skillTagMappingMapper.insertMapping(rawTagId, standardTagId, "AI");

        List<Map<String, Object>> mappings = skillTagMappingMapper.findByTaskId(taskId);
        assertThat(mappings).hasSize(1);
        assertThat(mappings.get(0).get("mapped_by")).isEqualTo("AI");
        assertThat(((Number) mappings.get(0).get("raw_tag_id")).longValue()).isEqualTo(rawTagId);
        assertThat(((Number) mappings.get(0).get("standard_tag_id")).longValue()).isEqualTo(standardTagId);
    }

    @Test
    @DisplayName("[REQ-19][INV-03] 多对一裁决：一原始标签只映射一标准标签（uk_tag_mapping_raw），重复映射显式失败")
    void insertMapping_duplicateRawTag_shouldFailExplicitly() {
        long taskId = insertTask();
        long recordId = insertRecord(taskId, 1);
        long standardTagId = insertStandardTag("编程语言", "Java");
        long otherStandardTagId = insertStandardTag("框架", "Spring Boot");
        rawSkillTagMapper.insertBatch(Collections.singletonList(tagRow(recordId, "springboot")));
        long rawTagId = ((Number) rawSkillTagMapper.findByRecordId(recordId).get(0).get("id")).longValue();
        skillTagMappingMapper.insertMapping(rawTagId, standardTagId, "AI");

        assertThatThrownBy(() -> skillTagMappingMapper.insertMapping(rawTagId, otherStandardTagId, "MANUAL"))
                .isInstanceOf(PersistenceException.class)
                .hasMessageContaining("Duplicate");
    }

    // ================= 夹具 =================

    private Map<String, Object> tagRow(long recordId, String tagText) {
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("record_id", recordId);
        row.put("tag_text", tagText);
        return row;
    }

    private long insertTask() {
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
                                    + "VALUES (?, ?, 'jobs.xlsx', 'ANALYZING', 1)", Statement.RETURN_GENERATED_KEYS)) {
                        ps2.setString(1, "T" + System.nanoTime() % 10000000000L);
                        ps2.setLong(2, sessionId);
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

    private long insertRecord(long taskId, int rowNo) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, '示例科技', '示例科技', 'Java 开发', 'java 开发', '负责后端开发', 0, 0, 0)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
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
}
