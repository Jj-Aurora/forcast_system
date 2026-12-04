package com.jLu.controller;

// Implements: [REQ-29][AC-37] tasks.md T079 — plan.md#3.4/#2.6 数据服务审计分片内部端点测试
// spec.md#AC-37（Given 用户执行登录或被审计关键操作 / When 审计员查询授权范围日志 / Then 能检索对应登录或操作记录）
// 端点：GET /internal/audit/logs —— 返回授权范围内本地审计（data_db.data_audit_record，ENTITY-18）
// 消费方契约（T059，已验收）：AuditShardClient / AuditServiceTest —— 请求 operator/action/targetType/from/to，
//   响应裸数组 snake_case 行（id/user_id/username/audit_type/action/target_type/target_id/detail/created_at）。
// 共享样例：contracts/internal-audit-logs.sample.json（与用户服务消费方共享，tasks.md T079 完成判据）。
// 失败不得返回空成功（plan.md#2.6）：查询故障显式暴露（异常→500），不得伪装 200 空审计。
// 完成判据：判重/合并/目标企业等关键操作留痕（db-design ENTITY-18、plan.md#4.3 审计与业务事务同提交）。
// 验证含真实 MySQL（SQL 与库结构一致）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.mapper.DataAuditRecordMapper;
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
    private DataAuditRecordMapper auditMapper;
    private AuditRecorder auditRecorder;
    private InternalAuditController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "internal-audit-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "internal-audit-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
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
        }
        session = sqlSessionFactory.openSession();
        auditMapper = session.getMapper(DataAuditRecordMapper.class);
        auditRecorder = new AuditRecorder(auditMapper);
        controller = new InternalAuditController(new InternalAuditService(auditMapper));
    }

    @AfterEach
    void teardown() throws Exception {
        if (session != null) {
            session.close();
        }
    }

    // ================= 判重/合并/目标企业等关键操作留痕（完成判据） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 判重/合并/目标企业等关键操作留痕：AuditRecorder 写入 data_audit_record 且可检索（plan.md#4.3 同事务）")
    void keyOperations_shouldLeaveAuditTrail_andBeRetrievable() {
        auditRecorder.record(66L, "数据分析员张三", "判重", "IMPORT_TASK", 1001L,
                "{\"duplicateCount\":3}", LocalDateTime.of(2026, 12, 3, 9, 0, 0));
        auditRecorder.record(66L, "数据分析员张三", "标签合并", "SKILL_TAG", 101L,
                "{\"mergeId\":\"M20261203001\"}", LocalDateTime.of(2026, 12, 3, 10, 0, 0));
        auditRecorder.record(66L, "数据分析员张三", "目标企业维护", "TARGET_ENTERPRISE", 202L,
                "{\"added\":[\"示例科技\"]}", LocalDateTime.of(2026, 12, 3, 11, 20, 30));
        session.commit();

        ResponseEntity<List<Map<String, Object>>> resp =
                controller.queryLogs(null, null, null, null, null);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        List<Map<String, Object>> items = resp.getBody();
        assertThat(items).hasSize(3);
        assertThat(items).extracting(row -> row.get("action"))
                .containsExactlyInAnyOrder("判重", "标签合并", "目标企业维护");
    }

    // ================= 授权范围内本地审计（AC-37 / plan.md#2.6） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 按 operator/action/targetType/时间 返回授权范围内本地审计分片")
    void shouldFilterByOperatorActionTargetTypeAndTime() {
        auditRecorder.record(66L, "张三", "标签合并", "SKILL_TAG", 101L, "{}", LocalDateTime.of(2026, 12, 3, 10, 0, 0));
        auditRecorder.record(66L, "张三", "目标企业维护", "TARGET_ENTERPRISE", 202L, "{}", LocalDateTime.of(2026, 12, 3, 11, 0, 0));
        auditRecorder.record(77L, "李四", "标签合并", "SKILL_TAG", 102L, "{}", LocalDateTime.of(2026, 12, 3, 12, 0, 0));
        session.commit();

        // operator 过滤
        List<Map<String, Object>> byOperator = controller.queryLogs("张三", null, null, null, null).getBody();
        assertThat(byOperator).hasSize(2);

        // action 过滤
        List<Map<String, Object>> byAction = controller.queryLogs(null, "标签合并", null, null, null).getBody();
        assertThat(byAction).hasSize(2);

        // targetType 过滤
        List<Map<String, Object>> byTargetType = controller.queryLogs(null, null, "TARGET_ENTERPRISE", null, null).getBody();
        assertThat(byTargetType).hasSize(1);

        // 时间范围过滤（from <= created_at <= to）
        List<Map<String, Object>> byTime = controller.queryLogs(null, null, null,
                LocalDateTime.of(2026, 12, 3, 10, 30, 0), LocalDateTime.of(2026, 12, 3, 12, 30, 0)).getBody();
        assertThat(byTime).hasSize(2);

        // 组合过滤 + 无匹配返回空数组（区别于故障空成功）
        List<Map<String, Object>> none = controller.queryLogs("张三", "标签合并", "TARGET_ENTERPRISE", null, null).getBody();
        assertThat(none).isEmpty();
    }

    @Test
    @DisplayName("[REQ-29][AC-37] from 不得晚于 to → 显式拒绝（Fail-Fast）")
    void invalidTimeRange_shouldBeRejected() {
        assertThatThrownBy(() -> controller.queryLogs(null, null, null,
                LocalDateTime.of(2026, 12, 3, 12, 0, 0), LocalDateTime.of(2026, 12, 3, 10, 0, 0)))
                .isInstanceOf(RuntimeException.class);
    }

    // ================= 响应契约与共享样例（T079 完成判据） =================

    @Test
    @DisplayName("[REQ-29] GET /internal/audit/logs 响应行键与共享样例 contracts/internal-audit-logs.sample.json 同形")
    void responseShape_shouldMatchSharedSample() throws Exception {
        auditRecorder.record(66L, "数据分析员张三", "标签合并", "SKILL_TAG", 101L, "{}", LocalDateTime.of(2026, 12, 3, 10, 0, 0));
        session.commit();

        List<Map<String, Object>> items = controller.queryLogs(null, null, null, null, null).getBody();
        assertThat(items).isNotEmpty();

        Path samplePath = Paths.get("..", "contracts", "internal-audit-logs.sample.json");
        if (!Files.exists(samplePath)) {
            samplePath = Paths.get("contracts", "internal-audit-logs.sample.json");
        }
        JsonNode sample = new ObjectMapper().readTree(Files.readAllBytes(samplePath));
        Set<String> sampleKeys = new HashSet<>();
        Iterator<String> it = sample.get(0).fieldNames();
        while (it.hasNext()) {
            sampleKeys.add(it.next());
        }
        assertThat(items.get(0).keySet()).isEqualTo(sampleKeys);
    }

    // ================= 失败不得返回空成功（plan.md#2.6） =================

    @Test
    @DisplayName("[REQ-29][AC-37] 失败不得返回空成功：查询故障显式暴露（异常），不伪装 200 空审计")
    void failure_shouldNotReturnEmptySuccess() {
        DataAuditRecordMapper failing = mock(DataAuditRecordMapper.class);
        when(failing.selectFiltered(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("connection refused"));
        InternalAuditController failingController =
                new InternalAuditController(new InternalAuditService(failing));

        // 查询故障必须显式失败（异常→500），不得返回 200 + 空数组冒充完整审计
        assertThatThrownBy(() -> failingController.queryLogs(null, null, null, null, null))
                .isInstanceOf(RuntimeException.class);
    }
}
