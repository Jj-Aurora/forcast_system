package com.jLu.controller;

// Implements: [REQ-29][AC-37] tasks.md T143 — plan.md#3.4 课程服务审计分片内部端点测试
// spec.md#AC-37（Given 用户执行登录或被审计关键操作 / When 审计员查询授权范围日志 / Then 能检索对应登录或操作记录）
// 端点：GET /internal/audit/logs —— 返回授权范围内本地审计（course_db.course_audit_record，ENTITY-28）
// 消费方契约（plan.md#2.6 审计查询/导出：用户服务汇总消费方）：请求 operator/action/targetType/from/to，
//   响应裸数组 snake_case 行；与 data-service 分片共享契约样例
//   contracts/internal-audit-logs.sample.json（同形断言，T143 完成判据）。
// 失败不得返回空成功（plan.md#2.6）：查询故障显式暴露（异常→500），不得伪装 200 空审计。
// 完成判据：采纳/审批等关键课程操作留痕后可检索（plan.md#4.3 与业务事务同提交）。
// 验证含真实 MySQL（SQL 与库结构一致）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.mapper.CourseAuditRecordMapper;
import com.jLu.service.InternalAuditService;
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
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InternalAuditControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private CourseAuditRecordMapper auditMapper;
    private AuditRecorder auditRecorder;
    private InternalAuditController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "course_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "course_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "internal-audit-course-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + TEST_SCHEMA);
            s.execute(sql.replace("course_db", TEST_SCHEMA));
        }
        Configuration configuration = new Configuration(new Environment(
                "internal-audit-course-test", new JdbcTransactionFactory(),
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
        controller = new InternalAuditController(new InternalAuditService(auditMapper));
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 关键课程/审批操作留痕（T143 完成判据） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 专业调整建议生成/采纳等关键操作留痕：AuditRecorder 写入且分片可检索")
    void keyOperations_shouldLeaveAuditTrail_andBeRetrievable() {
        auditRecorder.record(66L, "教师李四", "专业调整建议生成", "MAJOR_SUGGESTION_BATCH", 1001L,
                "{\"batchCode\":\"MSB-1001\"}", LocalDateTime.of(2026, 12, 4, 9, 0, 0));
        auditRecorder.record(77L, "专业负责人王五", "建议采纳", "MAJOR_ADJUSTMENT_SUGGESTION", 11L,
                "{\"suggestionCode\":\"ADJ-11\"}", LocalDateTime.of(2026, 12, 4, 10, 0, 0));
        auditRecorder.record(66L, "教师李四", "课程更新审批", "COURSE_UPDATE_SUGGESTION", 21L,
                "{\"decision\":\"通过\"}", LocalDateTime.of(2026, 12, 4, 11, 20, 30));

        ResponseEntity<List<Map<String, Object>>> resp =
                controller.queryLogs(null, null, null, null, null);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        List<Map<String, Object>> items = resp.getBody();
        assertThat(items).hasSize(3);
        assertThat(items).extracting(row -> row.get("action"))
                .containsExactlyInAnyOrder("专业调整建议生成", "建议采纳", "课程更新审批");
    }

    // ================= 授权范围内本地审计分片（AC-37 / plan.md#2.6） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 按 operator/action/targetType/时间 返回授权范围内本地审计分片")
    void shouldFilterByOperatorActionTargetTypeAndTime() {
        auditRecorder.record(66L, "教师李四", "专业调整建议生成", "MAJOR_SUGGESTION_BATCH", 1001L, "{}",
                LocalDateTime.of(2026, 12, 4, 10, 0, 0));
        auditRecorder.record(66L, "教师李四", "建议采纳", "MAJOR_ADJUSTMENT_SUGGESTION", 11L, "{}",
                LocalDateTime.of(2026, 12, 4, 11, 0, 0));
        auditRecorder.record(77L, "专业负责人王五", "建议采纳", "MAJOR_ADJUSTMENT_SUGGESTION", 12L, "{}",
                LocalDateTime.of(2026, 12, 4, 12, 0, 0));

        assertThat(controller.queryLogs("教师李四", null, null, null, null).getBody()).hasSize(2);
        assertThat(controller.queryLogs(null, "建议采纳", null, null, null).getBody()).hasSize(2);
        assertThat(controller.queryLogs(null, null, "MAJOR_SUGGESTION_BATCH", null, null).getBody()).hasSize(1);
        assertThat(controller.queryLogs(null, null, null,
                LocalDateTime.of(2026, 12, 4, 10, 30, 0), LocalDateTime.of(2026, 12, 4, 12, 30, 0))
                .getBody()).hasSize(2);

        // 组合过滤 + 无匹配返回空数组（区别于故障空成功）
        assertThat(controller.queryLogs("教师李四", "建议采纳", "MAJOR_SUGGESTION_BATCH", null, null).getBody())
                .isEmpty();
    }

    @Test
    @DisplayName("[REQ-29][AC-37] from 不得晚于 to → 显式拒绝（Fail-Fast）")
    void invalidTimeRange_shouldBeRejected() {
        assertThatThrownBy(() -> controller.queryLogs(null, null, null,
                LocalDateTime.of(2026, 12, 4, 12, 0, 0), LocalDateTime.of(2026, 12, 4, 10, 0, 0)))
                .isInstanceOf(RuntimeException.class);
    }

    // ================= 共享契约样例（T143 完成判据：与用户服务汇总消费方共享） =================

    @Test
    @DisplayName("[REQ-29] GET /internal/audit/logs 响应行键与共享样例 contracts/internal-audit-logs.sample.json 同形")
    void responseShape_shouldMatchSharedSample() throws Exception {
        auditRecorder.record(66L, "教师李四", "专业调整建议生成", "MAJOR_SUGGESTION_BATCH", 1001L, "{}",
                LocalDateTime.of(2026, 12, 4, 10, 0, 0));

        List<Map<String, Object>> items = controller.queryLogs(null, null, null, null, null).getBody();
        assertThat(items).isNotEmpty();

        Path samplePath = Paths.get("..", "contracts", "internal-audit-logs.sample.json");
        if (!Files.exists(samplePath)) {
            samplePath = Paths.get("contracts", "internal-audit-logs.sample.json");
        }
        JsonNode sample = new ObjectMapper().readTree(Files.readAllBytes(samplePath));
        Set<String> sampleKeys = new HashSet<String>();
        Iterator<String> it = sample.get(0).fieldNames();
        while (it.hasNext()) {
            sampleKeys.add(it.next());
        }
        for (Map<String, Object> row : items) {
            assertThat(row.keySet()).isEqualTo(sampleKeys);
        }
    }

    // ================= 失败不得返回空成功（plan.md#2.6） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 失败不得返回空成功：分片查询故障显式暴露，不伪装 200 空审计")
    void failure_shouldNotReturnEmptySuccess() {
        CourseAuditRecordMapper failing = mock(CourseAuditRecordMapper.class);
        when(failing.selectFiltered(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("connection refused"));
        InternalAuditController failingController =
                new InternalAuditController(new InternalAuditService(failing));

        assertThatThrownBy(() -> failingController.queryLogs(null, null, null, null, null))
                .isInstanceOf(RuntimeException.class);
    }
}
