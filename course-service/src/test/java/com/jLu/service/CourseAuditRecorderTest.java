package com.jLu.service;

// Implements: [REQ-29][AC-37] tasks.md T143 — 课程审计写入器测试（course_db.course_audit_record，ENTITY-28）
// spec.md#AC-37（Given 用户执行登录或被审计关键操作 / When 审计员查询授权范围日志 / Then 能检索对应登录或操作记录）
// db-design.md#ENTITY-28：user_id/username/action/target_type/target_id/detail JSON/created_at。
// plan.md#4.3：用户/数据/课程服务分别将关键业务审计与本地事务一并提交；审计失败不吞（显式暴露）。
// 写法参考 data-service service/support/AuditRecorder.java（T080 已验收先例）。
// 验证含真实 MySQL（SQL 与库结构一致）。
import com.jLu.mapper.CourseAuditRecordMapper;
import com.jLu.service.support.AuditRecorder;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class CourseAuditRecorderTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private CourseAuditRecordMapper auditMapper;
    private AuditRecorder auditRecorder;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "course-audit-recorder-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "course-audit-recorder-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", courseDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CourseAuditRecordMapper.class);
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
            s.execute("DELETE FROM course_audit_record");
        }
        session = sqlSessionFactory.openSession(true);
        auditMapper = session.getMapper(CourseAuditRecordMapper.class);
        auditRecorder = new AuditRecorder(auditMapper);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= ENTITY-28 字段完整落库（AC-37 可检索） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 关键课程/审批操作留痕：写入 course_audit_record 全部 ENTITY-28 字段且可检索")
    void record_shouldPersistAllEntity28Fields() throws Exception {
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 4, 10, 0, 0);
        auditRecorder.record(66L, "教师李四", "专业调整建议生成", "MAJOR_SUGGESTION_BATCH", 1001L,
                "{\"batchCode\":\"MSB-1001\",\"suggestionCount\":10}", createdAt);

        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT user_id, username, action, target_type, target_id, detail, created_at"
                             + " FROM course_audit_record")) {
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong("user_id")).isEqualTo(66L);
            assertThat(rs.getString("username")).isEqualTo("教师李四");
            assertThat(rs.getString("action")).isEqualTo("专业调整建议生成");
            assertThat(rs.getString("target_type")).isEqualTo("MAJOR_SUGGESTION_BATCH");
            assertThat(rs.getLong("target_id")).isEqualTo(1001L);
            assertThat(rs.getString("detail")).contains("MSB-1001");
            assertThat(rs.getTimestamp("created_at").toLocalDateTime()).isEqualTo(createdAt);
            assertThat(rs.next()).isFalse();
        }
    }

    // ================= plan.md#4.3 审计写入与业务事务同提交 =================

    @Test
    @DisplayName("[plan.md#4.3] 审计写入与本地事务同提交：业务事务回滚则审计一并回滚，提交则落库")
    void record_shouldJoinCallerTransaction() throws Exception {
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 4, 11, 0, 0);
        // 业务事务回滚（会话未提交即关闭）→ 审计同回滚，不残留
        SqlSession rollbackSession = sqlSessionFactory.openSession(false);
        new AuditRecorder(rollbackSession.getMapper(CourseAuditRecordMapper.class))
                .record(66L, "教师李四", "建议采纳", "MAJOR_ADJUSTMENT_SUGGESTION", 9L, "{}", createdAt);
        rollbackSession.close();
        assertThat(countAuditRows()).isZero();

        // 业务事务提交 → 审计同提交
        SqlSession commitSession = sqlSessionFactory.openSession(false);
        new AuditRecorder(commitSession.getMapper(CourseAuditRecordMapper.class))
                .record(66L, "教师李四", "建议采纳", "MAJOR_ADJUSTMENT_SUGGESTION", 9L, "{}", createdAt);
        commitSession.commit();
        commitSession.close();
        assertThat(countAuditRows()).isEqualTo(1L);
    }

    // ================= 失败显式（plan.md#1.5/6 失败显式原则） =================

    @Test
    @DisplayName("[plan.md#4.3] 审计失败不吞：必填缺失显式拒绝，写入故障显式抛出")
    void record_failure_shouldPropagateExplicitly() {
        // 必填缺失（Fail-Fast）：action / createdAt
        assertThatThrownBy(() -> auditRecorder.record(66L, "教师李四", null, "COURSE", 1L, "{}",
                LocalDateTime.of(2026, 12, 4, 10, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> auditRecorder.record(66L, "教师李四", " ", "COURSE", 1L, "{}",
                LocalDateTime.of(2026, 12, 4, 10, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> auditRecorder.record(66L, "教师李四", "课程更新审批", "COURSE", 1L, "{}", null))
                .isInstanceOf(IllegalArgumentException.class);

        // 写入故障显式抛出，不吞、不静默降级
        CourseAuditRecordMapper failing = mock(CourseAuditRecordMapper.class);
        doThrow(new IllegalStateException("connection refused"))
                .when(failing).insert(anyLong(), anyString(), anyString(), anyString(), anyLong(), anyString(), any());
        assertThatThrownBy(() -> new AuditRecorder(failing).record(66L, "教师李四", "课程更新审批", "COURSE", 1L,
                "{}", LocalDateTime.of(2026, 12, 4, 10, 0, 0)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("connection refused");
    }

    private long countAuditRows() throws Exception {
        try (Connection c = DriverManager.getConnection(courseDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM course_audit_record")) {
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getLong(1);
        }
    }
}
