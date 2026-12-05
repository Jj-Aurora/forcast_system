package com.jLu.controller;

// Implements: [REQ-10][AC-15][INV-04][AC-03] tasks.md T123 — 目标企业清单 API 测试（红→绿 TDD）
// spec.md#REQ-10/术语表"目标企业清单"（数据分析员手工增删或 Excel 批量导入维护，保存后生效并保留
//   审计记录；清单内企业软数智云归属由 AI 自动判定，自动生效、不可人工修正）；
// spec.md#AC-15（清单维护保存后生效且留有审计记录）、外部约束 7（软数智云目标企业清单维护）；
// spec.md#INV-04（软数智云归属自动生效不可人工修正：接口不得提供修改归属字段的途径）、
//   INV-07（AI 失败显式暴露诊断、已保存成果保留并允许重试）、INV-09（AI 判定异步执行）；
// spec.md#AC-03/INV-15/16（写操作仅数据分析员服务端校验：SYSTEM_ADMIN→403、未登录 401）。
// plan.md#3.3：GET/POST /enterprises/targets（查询/手工新增）、DELETE /enterprises/targets/{id}
//   （删除目标企业并留审计，版本不匹配 → 409）、POST /enterprises/targets/imports
//   （Excel 批量维护：保存结果、失败明细；400/403/413/415/422）；错误体 ApiError 契约体（T406-⑧）；路由 /api/v1 约定。
// plan.md#2.7：目标企业清单保存单事务应用增删并写本地审计；软数智云归属由 AI 异步判定后单独更新，
//   判定前为未判定（plan.md#1.5：判定失败归属保持未判定、显式暴露诊断并允许重试，不影响清单保存与审计）。
// Controller 范式：POJO 直接 new Controller，不开 Spring（严格模仿 SkillTagControllerTest/DashboardMetricsControllerTest）；
//   权限段用 Mockito mock Service 断言服务端校验与不触达 Service；
//   业务段用真实 TargetEnterpriseService + MySQL（MySqlIntegrationTestBase）+ mock AiCapabilityClient。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.AiCapabilityClient;
import com.jLu.dto.EnterpriseMarkingRequest;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.TargetEnterpriseSaveRequest;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.TargetEnterpriseService;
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
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;

class TargetEnterpriseControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SqlSession session;
    private TargetEnterpriseMapper targetEnterpriseMapper;
    private DataAuditRecordMapper auditRecordMapper;
    private AiCapabilityClient aiCapabilityClient;
    private TargetEnterpriseService service;
    private TargetEnterpriseController controller;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "target-enterprise-controller-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "target-enterprise-controller-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        // formalScope/formalPeriod 共享片段先注册（INV-01 唯一维护点，DashboardMetricsControllerTest 同口径）
        configuration.addMapper(FormalRecordQueryMapper.class);
        configuration.addMapper(TargetEnterpriseMapper.class);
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
            s.execute("DELETE FROM target_enterprise");
        }
        session = sqlSessionFactory.openSession(true);
        targetEnterpriseMapper = session.getMapper(TargetEnterpriseMapper.class);
        auditRecordMapper = session.getMapper(DataAuditRecordMapper.class);
        aiCapabilityClient = Mockito.mock(AiCapabilityClient.class);
        service = new TargetEnterpriseService(
                targetEnterpriseMapper, auditRecordMapper, aiCapabilityClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")), QueryResultCacheStub.empty());
        controller = new TargetEnterpriseController(service);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 权限门（AC-03/INV-15/16，写操作仅数据分析员） =================

    @Test
    @DisplayName("[AC-03] 写操作仅数据分析员服务端校验：未登录 401 且不触达 Service；SYSTEM_ADMIN/教师 403")
    void writes_shouldEnforceDataAnalystOnly_andNotTouchService() throws Exception {
        TargetEnterpriseService mockService = Mockito.mock(TargetEnterpriseService.class);
        TargetEnterpriseController c = new TargetEnterpriseController(mockService);

        ResponseEntity<?> unauthenticatedCreate = c.create(request("甲公司"), null, null);
        ResponseEntity<?> adminCreate = c.create(request("甲公司"), 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> teacherCreate = c.create(request("甲公司"), 1L, "TEACHER");
        ResponseEntity<?> unauthenticatedDelete = c.delete(1L, "1", null, null);
        ResponseEntity<?> adminDelete = c.delete(1L, "1", 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> adminImport = c.importExcel(xlsxFile("目标企业", "甲公司"), 1L, "SYSTEM_ADMIN");

        assertThat(unauthenticatedCreate.getStatusCodeValue()).isEqualTo(401);
        assertThat(adminCreate.getStatusCodeValue()).isEqualTo(403);
        assertThat(teacherCreate.getStatusCodeValue()).isEqualTo(403);
        assertThat(unauthenticatedDelete.getStatusCodeValue()).isEqualTo(401);
        assertThat(adminDelete.getStatusCodeValue()).isEqualTo(403);
        assertThat(adminImport.getStatusCodeValue()).isEqualTo(403);
        Mockito.verifyNoInteractions(mockService);
    }

    @Test
    @DisplayName("[INV-15/16] 清单查询角色门：未登录 401；SYSTEM_ADMIN 数据范围为系统配置数据 → 403；教师可查")
    void list_shouldEnforceRoleGate() {
        TargetEnterpriseService mockService = Mockito.mock(TargetEnterpriseService.class);
        TargetEnterpriseController c = new TargetEnterpriseController(mockService);

        assertThat(c.list(null, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(c.list(null, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        Mockito.verifyNoInteractions(mockService);
        assertThat(c.list(null, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(200);
    }

    // ================= 新增与查询（REQ-10/AC-15：保存生效并留审计） =================

    @Test
    @DisplayName("[AC-15] 新增目标企业：保存后立即生效并保留审计记录")
    void create_shouldApplyImmediately_andKeepAudit() {
        ResponseEntity<?> response = controller.create(request("甲公司"), 66L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.path("id").isTextual()).isTrue();
        assertThat(body.path("enterpriseName").asText()).isEqualTo("甲公司");
        assertThat(body.path("source").asText()).isEqualTo("MANUAL");
        assertThat(body.path("version").isTextual()).isTrue();
        // 保存立即生效：清单查询可见（AC-15）
        ResponseEntity<?> list = controller.list(null, 66L, "DATA_ANALYST");
        JsonNode items = OBJECT_MAPPER.valueToTree(list.getBody());
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("enterpriseName").asText()).isEqualTo("甲公司");
        // 审计记录（AC-15）
        List<Map<String, Object>> audits =
                auditRecordMapper.selectFiltered(null, "目标企业新增", "TARGET_ENTERPRISE", null, null);
        assertThat(audits).hasSize(1);
        assertThat(String.valueOf(audits.get(0).get("detail"))).contains("甲公司");
    }

    @Test
    @DisplayName("[plan.md#3.3] 新增重名 → 409；企业名称为空 → 422 显式拒绝，不静默落库")
    void create_duplicateOrBlank_shouldFailExplicitly() {
        controller.create(request("甲公司"), 1L, "DATA_ANALYST");

        ResponseEntity<?> duplicate = controller.create(request("甲公司"), 1L, "DATA_ANALYST");
        ResponseEntity<?> blank = controller.create(request("  "), 1L, "DATA_ANALYST");

        assertThat(duplicate.getStatusCodeValue()).isEqualTo(409);
        assertThat(blank.getStatusCodeValue()).isEqualTo(422);
        assertThat(targetEnterpriseMapper.findTargets(null)).hasSize(1);
    }

    @Test
    @DisplayName("[plan.md#3.3] GET /enterprises/targets 清单查询：keyword 过滤")
    void list_shouldFilterByKeyword() {
        controller.create(request("甲公司"), 1L, "DATA_ANALYST");
        controller.create(request("乙科技"), 1L, "DATA_ANALYST");

        JsonNode all = OBJECT_MAPPER.valueToTree(bodyOf(controller.list(null, 1L, "DATA_ANALYST")));
        JsonNode byKeyword = OBJECT_MAPPER.valueToTree(bodyOf(controller.list("甲", 1L, "TEACHER")));

        assertThat(all).hasSize(2);
        assertThat(byKeyword).hasSize(1);
        assertThat(byKeyword.get(0).path("enterpriseName").asText()).isEqualTo("甲公司");
    }

    // ================= 删除（plan.md#3.3：带版本删除、409、留审计） =================

    @Test
    @DisplayName("[plan.md#3.3][AC-15] DELETE 带版本：版本匹配 204 删除生效并留审计；版本不匹配 409 且不删")
    void delete_shouldRequireMatchingVersion_andKeepAudit() {
        ResponseEntity<?> created = controller.create(request("甲公司"), 66L, "DATA_ANALYST");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());
        String version = OBJECT_MAPPER.valueToTree(created.getBody()).path("version").asText();

        ResponseEntity<?> stale = controller.delete(id, "999", 66L, "DATA_ANALYST");

        assertThat(stale.getStatusCodeValue()).isEqualTo(409);
        assertThat(errorBodyOf(stale)).contains("版本");
        // 版本不匹配不删
        assertThat(targetEnterpriseMapper.findTargets(null)).hasSize(1);

        ResponseEntity<?> ok = controller.delete(id, version, 66L, "DATA_ANALYST");

        assertThat(ok.getStatusCodeValue()).isEqualTo(204);
        assertThat(targetEnterpriseMapper.findTargets(null)).isEmpty();
        // 删除留审计（AC-15）
        List<Map<String, Object>> audits =
                auditRecordMapper.selectFiltered(null, "目标企业删除", "TARGET_ENTERPRISE", null, null);
        assertThat(audits).hasSize(1);
        assertThat(String.valueOf(audits.get(0).get("target_id"))).isEqualTo(String.valueOf(id));
    }

    @Test
    @DisplayName("[plan.md#3.3] 删除不存在 → 404；删除未带版本 → 400 显式拒绝")
    void delete_unknownOrMissingVersion_shouldFailExplicitly() {
        ResponseEntity<?> unknown = controller.delete(9999L, "1", 1L, "DATA_ANALYST");
        ResponseEntity<?> created = controller.create(request("甲公司"), 1L, "DATA_ANALYST");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());
        ResponseEntity<?> missingVersion = controller.delete(id, null, 1L, "DATA_ANALYST");

        assertThat(unknown.getStatusCodeValue()).isEqualTo(404);
        assertThat(missingVersion.getStatusCodeValue()).isEqualTo(400);
        assertThat(targetEnterpriseMapper.findTargets(null)).hasSize(1);
    }

    // ================= Excel 批量导入（REQ-10/外部约束 7：成功/失败明细逐行原因） =================

    @Test
    @DisplayName("[REQ-10][AC-15] Excel 批量导入：成功/失败明细逐行给出原因，成功行生效并留审计")
    void importExcel_shouldReturnSuccessAndFailureDetails_rowByRow() throws Exception {
        controller.create(request("甲公司"), 66L, "DATA_ANALYST");
        MultipartFile file = xlsxFile("目标企业",
                "乙公司",      // 第 2 行：成功
                "甲公司",      // 第 3 行：清单已存在
                "   ",        // 第 4 行：名称为空
                "乙公司",      // 第 5 行：文件内重复
                "丙公司");     // 第 6 行：成功

        ResponseEntity<?> response = controller.importExcel(file, 66L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.path("total").asInt()).isEqualTo(5);
        assertThat(body.path("successCount").asInt()).isEqualTo(2);
        assertThat(body.path("failureCount").asInt()).isEqualTo(3);
        assertThat(body.path("successes")).hasSize(2);
        // 失败明细逐行给出原因
        JsonNode failures = body.path("failures");
        assertThat(failures).hasSize(3);
        assertThat(failures.get(0).path("row").asInt()).isEqualTo(3);
        assertThat(failures.get(0).path("reason").asText()).contains("已存在");
        assertThat(failures.get(1).path("row").asInt()).isEqualTo(4);
        assertThat(failures.get(1).path("reason").asText()).contains("为空");
        assertThat(failures.get(2).path("row").asInt()).isEqualTo(5);
        assertThat(failures.get(2).path("reason").asText()).contains("重复");
        // 成功行生效（AC-15）：清单 3 家、导入来源、归属=未判定
        List<Map<String, Object>> rows = targetEnterpriseMapper.findTargets(null);
        assertThat(rows).hasSize(3);
        for (Map<String, Object> row : rows) {
            assertThat(String.valueOf(row.get("enterprise_name"))).isIn("甲公司", "乙公司", "丙公司");
            if (!"甲公司".equals(row.get("enterprise_name"))) {
                assertThat(String.valueOf(row.get("source"))).isEqualTo("IMPORT");
            }
            assertThat(row.get("is_soft_data_intel_cloud")).isNull();
        }
        // 导入操作留审计（AC-15）
        List<Map<String, Object>> audits =
                auditRecordMapper.selectFiltered(null, "目标企业导入", "TARGET_ENTERPRISE", null, null);
        assertThat(audits).hasSize(1);
    }

    @Test
    @DisplayName("[plan.md#3.3] Excel 导入文件校验：非 Excel 415、空文件 400、无数据行 422、坏文件解析失败 422 显式诊断")
    void importExcel_invalidFile_shouldFailExplicitly() throws Exception {
        ResponseEntity<?> wrongType = controller.importExcel(
                new MockMultipartFile("file", "targets.csv", "text/csv", "a,b".getBytes(StandardCharsets.UTF_8)),
                1L, "DATA_ANALYST");
        ResponseEntity<?> empty = controller.importExcel(
                new MockMultipartFile("file", "targets.xlsx", "application/octet-stream", new byte[0]),
                1L, "DATA_ANALYST");
        ResponseEntity<?> headerOnly = controller.importExcel(xlsxFile("目标企业"), 1L, "DATA_ANALYST");
        ResponseEntity<?> broken = controller.importExcel(
                new MockMultipartFile("file", "targets.xlsx", "application/octet-stream",
                        "not-an-xlsx".getBytes(StandardCharsets.UTF_8)),
                1L, "DATA_ANALYST");

        assertThat(wrongType.getStatusCodeValue()).isEqualTo(415);
        assertThat(empty.getStatusCodeValue()).isEqualTo(400);
        assertThat(headerOnly.getStatusCodeValue()).isEqualTo(422);
        assertThat(errorBodyOf(headerOnly)).contains("数据行");
        assertThat(broken.getStatusCodeValue()).isEqualTo(422);
        assertThat(errorBodyOf(broken)).contains("解析失败");
        assertThat(targetEnterpriseMapper.findTargets(null)).isEmpty();
    }

    // ================= INV-04：软数智云归属无任何人工修正入口 =================

    @Test
    @DisplayName("[INV-04] 软数智云归属无任何人工修正入口：请求体归属字段被拒绝或忽略，保存后归属保持未判定")
    void ownership_shouldHaveNoManualCorrectionEntryPoint() throws Exception {
        // 1) 保存请求 DTO 不含归属字段（无修正入口，反射断言）
        for (Method method : TargetEnterpriseSaveRequest.class.getMethods()) {
            assertThat(method.getName().toLowerCase())
                    .as("保存请求不得暴露软数智云归属修正入口")
                    .doesNotContain("softdataintelcloud");
        }
        // 2) 严格解析带归属字段的请求体 → 拒绝（未知字段）
        ObjectMapper strict = new ObjectMapper();
        assertThatThrownBy(() -> strict.readValue(
                "{\"enterpriseName\":\"丁公司\",\"isSoftDataIntelCloud\":1}", TargetEnterpriseSaveRequest.class))
                .isInstanceOf(JsonProcessingException.class);
        // 3) 即使宽松解析忽略该字段，保存后归属仍为未判定（NULL，不以 0 冒充）
        ObjectMapper lenient = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        TargetEnterpriseSaveRequest ignored = lenient.readValue(
                "{\"enterpriseName\":\"丁公司\",\"isSoftDataIntelCloud\":1}", TargetEnterpriseSaveRequest.class);
        ResponseEntity<?> created = controller.create(ignored, 1L, "DATA_ANALYST");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());

        assertThat(created.getStatusCodeValue()).isEqualTo(200);
        assertThat(softFlagOf(id)).isNull();
    }

    // ================= 归属 AI 异步判定（INV-04/INV-07/INV-09、plan.md#2.7） =================

    @Test
    @DisplayName("[INV-04][INV-09] 归属 AI 异步判定：判定前未判定，判定成功自动生效（无人工入口参与）")
    void softDataIntelCloud_shouldBeJudgedAsyncAndTakeEffectAutomatically() {
        ResponseEntity<?> created = controller.create(request("甲公司"), 66L, "DATA_ANALYST");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());
        // 判定前：未判定（NULL）
        assertThat(softFlagOf(id)).isNull();

        Mockito.when(aiCapabilityClient.markEnterprises(any(EnterpriseMarkingRequest.class)))
                .thenReturn(Collections.singletonList(marked(String.valueOf(id), 1)));
        int judged = service.judgePendingSoftDataIntelCloud();

        assertThat(judged).isEqualTo(1);
        assertThat(softFlagOf(id)).isEqualTo(1);
    }

    @Test
    @DisplayName("[INV-07][plan.md#1.5] AI 判定失败：归属保持未判定、显式暴露诊断、允许重试，不影响清单保存与审计")
    void softDataIntelCloud_judgementFailure_shouldStayPending_exposeDiagnosis_allowRetry() {
        ResponseEntity<?> created = controller.create(request("甲公司"), 66L, "DATA_ANALYST");
        long id = Long.parseLong(OBJECT_MAPPER.valueToTree(created.getBody()).path("id").asText());

        Mockito.when(aiCapabilityClient.markEnterprises(any(EnterpriseMarkingRequest.class)))
                .thenThrow(new RuntimeException("connect timeout"));

        RuntimeException failure = org.junit.jupiter.api.Assertions.assertThrows(
                RuntimeException.class, () -> service.judgePendingSoftDataIntelCloud());

        // 显式诊断：保留服务、请求 ID、摘要（plan.md#1.6），不吞错
        assertThat(failure.getMessage()).contains("ai-service");
        assertThat(failure.getMessage()).contains("摘要");
        // 归属保持未判定；清单保存与审计不受影响（plan.md#1.5）
        assertThat(softFlagOf(id)).isNull();
        assertThat(targetEnterpriseMapper.findTargets(null)).hasSize(1);
        assertThat(auditRecordMapper.selectFiltered(null, "目标企业新增", "TARGET_ENTERPRISE", null, null)).hasSize(1);

        // 允许重试：再次异步判定成功后自动生效
        Mockito.when(aiCapabilityClient.markEnterprises(any(EnterpriseMarkingRequest.class)))
                .thenReturn(Collections.singletonList(marked(String.valueOf(id), 0)));
        assertThat(service.judgePendingSoftDataIntelCloud()).isEqualTo(1);
        assertThat(softFlagOf(id)).isEqualTo(0);
    }

    // ================= 夹具与断言工具 =================

    private static TargetEnterpriseSaveRequest request(String enterpriseName) {
        TargetEnterpriseSaveRequest request = new TargetEnterpriseSaveRequest();
        request.setEnterpriseName(enterpriseName);
        return request;
    }

    private static MarkedCompany marked(String id, int aiFlag) {
        MarkedCompany company = new MarkedCompany();
        company.setId(id);
        company.setCompanyName("甲公司");
        company.setAiFlag(aiFlag);
        return company;
    }

    private static MultipartFile xlsxFile(String header, String... names) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("目标企业");
            Row headerRow = sheet.createRow(0);
            headerRow.createCell(0).setCellValue(header);
            for (int i = 0; i < names.length; i++) {
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(names[i]);
            }
            workbook.write(out);
            return new MockMultipartFile("file", "targets.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }

    private static Integer softFlagOf(long id) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT is_soft_data_intel_cloud FROM target_enterprise WHERE id = ?")) {
            ps.setLong(1, id);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            int flag = rs.getInt(1);
            return rs.wasNull() ? null : Integer.valueOf(flag);
        } catch (Exception e) {
            throw new IllegalStateException("读取软数智云归属失败", e);
        }
    }

    private static String errorBodyOf(ResponseEntity<?> response) {
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.has("message")).as("错误体必须为 ApiError 契约体（T406-⑧）").isTrue();
        return body.path("message").asText();
    }

    private static Object bodyOf(ResponseEntity<?> response) {
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        return response.getBody();
    }
}
