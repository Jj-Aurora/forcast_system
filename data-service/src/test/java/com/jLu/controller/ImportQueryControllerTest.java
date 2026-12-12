package com.jLu.controller;

// Implements: [REQ-05][AC-07][AC-40][AC-44] tasks.md T069 — plan.md#3.3/§3.5 确认数据返回与导入任务查询 API
// spec.md#REQ-05 人工确认：展示任务编码、文件表头、首行、待确认记录摘要和预匹配结果（AC-07 未匹配字段不静默忽略）
// GET /imports（六态筛选分页，plan.md#3.5 ImportTaskStatus）、GET /imports/{id}（ImportTaskView+ImportConfirmationData）
// 角色门（2026-12-01 用户裁决）：仅 DATA_ANALYST，未登录 401、越权 403
// firstRow=文件首行（2026-12-01 用户裁决 B）：含未映射列值，零暂存任务同样可展示；mappings[].sourceSample 取同首行
// 验证含真实 MySQL（SQL 与库结构一致）与真实合并文件（LocalFileStorage）
import com.jLu.config.ImportProperties;
import com.jLu.config.LocalFileStorage;
import com.jLu.dto.ImportMappingItem;
import com.jLu.dto.ImportTaskView;
import com.jLu.entity.UploadSession;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.ImportQueryService;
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
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ImportQueryControllerTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportQueryController controller;
    private ImportTaskMapper taskMapper;
    private ImportFieldMappingMapper mappingMapper;
    private RawRecruitmentRecordMapper recordMapper;
    private LocalFileStorage fileStorage;
    private Path storageRoot;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "import-query-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "import-query-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(ImportFieldMappingMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(UploadMapper.class);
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
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_chunk");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession();
        taskMapper = session.getMapper(ImportTaskMapper.class);
        mappingMapper = session.getMapper(ImportFieldMappingMapper.class);
        recordMapper = session.getMapper(RawRecruitmentRecordMapper.class);

        storageRoot = Files.createTempDirectory("import-query-test");
        ImportProperties properties = new ImportProperties();
        properties.setStorageDir(storageRoot.toString());
        properties.setMaxFileSize(DataSize.ofMegabytes(10));
        fileStorage = new LocalFileStorage(properties);

        controller = new ImportQueryController(new ImportQueryService(
                taskMapper, mappingMapper, recordMapper, session.getMapper(UploadMapper.class), fileStorage));
    }

    @AfterEach
    void teardown() throws Exception {
        if (session != null) {
            session.close();
        }
    }

    // ================= helpers =================

    private static final long USER_ID = 7L;
    private static final String ROLES_OK = "DATA_ANALYST";
    private static final String ROLES_NO = "TEACHER";

    private long seedSession(String sessionCode) {
        UploadSession upload = new UploadSession();
        upload.setSessionCode(sessionCode);
        upload.setFileName("jobs.csv");
        upload.setFileSize(100L);
        upload.setChunkSize(50);
        upload.setTotalChunks(2);
        upload.setStatus("UPLOADING");
        upload.setCreatedBy(USER_ID);
        session.getMapper(UploadMapper.class).insertSession(upload);
        session.commit();
        return session.getMapper(UploadMapper.class).findSessionByCode(sessionCode).getId();
    }

    private long seedTask(String taskCode, long sessionId, String status) {
        taskMapper.insertTask(taskCode, sessionId, "jobs.csv", 100L, status);
        session.commit();
        return findTaskIdByCode(taskCode);
    }

    private long findTaskIdByCode(String taskCode) {
        for (Map<String, Object> row : taskMapper.findPageRows(null, 0, 100)) {
            if (taskCode.equals(row.get("task_code"))) {
                return ((Number) row.get("id")).longValue();
            }
        }
        throw new AssertionError("任务未找到: " + taskCode);
    }

    private void mergeCsvFile(String sessionCode, String csv) throws Exception {
        fileStorage.saveChunk(sessionCode, 0, new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
        fileStorage.mergeChunks(sessionCode, 1);
    }

    /** 暂存行（走 insertBatch 生产路径建列，is_formal=0） */
    private void stageRow(long taskId, int rowNo, String company, String position) {
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("task_id", taskId);
        row.put("row_no", rowNo);
        row.put("company_name", company);
        row.put("cleaned_company_name", company);
        row.put("position_name", position);
        row.put("cleaned_position_name", position);
        row.put("is_duplicate", 0);
        row.put("is_discarded", 0);
        row.put("is_formal", 0);
        recordMapper.insertBatch(java.util.Collections.singletonList(row));
    }

    // ================= GET /imports：六态筛选分页 =================

    @Test
    @DisplayName("[REQ-05][AC-07] GET /imports 六态筛选分页：各状态仅返回对应任务（plan.md#3.5 ImportTaskStatus）")
    void listTasks_shouldFilterBySixStates_andPaginate() {
        long sessionId = seedSession("UPT069LIST0000000001");
        for (String state : Arrays.asList("QUEUED", "PENDING", "PROCESSED", "ANALYZING", "COMPLETED", "FAILED")) {
            seedTask("T069LIST" + pad(state), sessionId, state);
        }

        for (String state : Arrays.asList("QUEUED", "PENDING", "PROCESSED", "ANALYZING", "COMPLETED", "FAILED")) {
            ResponseEntity<?> resp = controller.listTasks(state, 1, 10, USER_ID, ROLES_OK);
            assertThat(resp.getStatusCodeValue()).isEqualTo(200);
            Map<String, Object> body = (Map<String, Object>) resp.getBody();
            assertThat((List<?>) body.get("items")).hasSize(1);
            assertThat(((ImportTaskView) ((List<?>) body.get("items")).get(0)).getImportStatus()).isEqualTo(state);
            assertThat(((Number) body.get("total")).longValue()).isEqualTo(1L);
        }

        // 无筛选：全部六态；分页切片 + total 不随页变化
        Map<String, Object> all = (Map<String, Object>) controller.listTasks(null, 1, 2, USER_ID, ROLES_OK).getBody();
        assertThat((List<?>) all.get("items")).hasSize(2);
        assertThat(((Number) all.get("total")).longValue()).isEqualTo(6L);
        Map<String, Object> page4 = (Map<String, Object>) controller.listTasks(null, 4, 2, USER_ID, ROLES_OK).getBody();
        assertThat((List<?>) page4.get("items")).isEmpty();
        assertThat(((Number) page4.get("total")).longValue()).isEqualTo(6L);
    }

    @Test
    @DisplayName("[REQ-05] GET /imports 状态值超出六态词表 → 400 显式失败")
    void listTasks_shouldRejectUnknownStatus() {
        ResponseEntity<?> resp = controller.listTasks("WRONG_STATE", 1, 10, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(400);
    }

    // ================= GET /imports/{id}：确认数据 =================

    @Test
    @DisplayName("[REQ-05][AC-07] GET /imports/{id} 返回任务编码、表头、首行（含未映射列值）、记录摘要、预匹配结果（ImportConfirmationData 结构 plan.md §3.5）")
    void getTaskDetail_shouldReturnConfirmationData() throws Exception {
        long sessionId = seedSession("UPT069DETAIL00000001");
        mergeCsvFile("UPT069DETAIL00000001",
                "公司名称,岗位名称,城市备注\n示例科技,Java开发,北京海淀\n企业B,岗位B,上海\n企业C,岗位C,广州\n");
        long taskId = seedTask("T069DETAIL000000001", sessionId, "QUEUED");
        taskMapper.transitionQueuedToPending(taskId, LocalDateTime.of(2026, 12, 1, 10, 5));
        session.commit();
        mappingMapper.insertRow(taskId, "公司名称", "company_name", "EXACT", null, "PENDING", null);
        mappingMapper.insertRow(taskId, "岗位名称", "position_name", "AI_SEMANTIC", null, "PENDING", null);
        // AC-07 未匹配字段不静默忽略；行级诊断回读（import_field_mapping.diagnostic，用户裁决 2026-12-10）
        mappingMapper.insertRow(taskId, "城市备注", null, null, null, "UNMAPPED", "标准字段未覆盖，待人工确认");
        for (int rowNo = 1; rowNo <= 3; rowNo++) {
            stageRow(taskId, rowNo, "企业" + rowNo, "岗位" + rowNo);
        }
        session.commit();

        ResponseEntity<?> resp = controller.getTaskDetail(taskId, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        ImportTaskView view = (ImportTaskView) resp.getBody();

        // 任务编码、状态、版本（plan.md#3.5 ImportTaskView）
        assertThat(view.getTaskCode()).isEqualTo("T069DETAIL000000001");
        assertThat(view.getFileName()).isEqualTo("jobs.csv");
        assertThat(view.getImportStatus()).isEqualTo("PENDING");
        assertThat(view.getPendingAt()).isNotNull();
        assertThat(view.getVersion()).isEqualTo(1);

        // ImportConfirmationData（plan.md §3.5）
        assertThat(view.getConfirmation()).isNotNull();
        assertThat(view.getConfirmation().getSourceHeaders())
                .containsExactly("公司名称", "岗位名称", "城市备注");   // 表头含未映射列
        // firstRow=文件首行（2026-12-01 用户裁决 B）：含未映射列值
        assertThat(view.getConfirmation().getFirstRow())
                .containsEntry("公司名称", "示例科技")
                .containsEntry("岗位名称", "Java开发")
                .containsEntry("城市备注", "北京海淀");
        assertThat(view.getConfirmation().getRawRecordCount()).isEqualTo(3);   // 记录摘要

        // 预匹配结果（AC-07：五种匹配方式、三态状态；未映射行保留）
        List<ImportMappingItem> mappings = view.getConfirmation().getMappings();
        assertThat(mappings).hasSize(3);
        assertThat(mappings.get(0).getSourceHeader()).isEqualTo("公司名称");
        assertThat(mappings.get(0).getSystemField()).isEqualTo("company_name");
        assertThat(mappings.get(0).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.EXACT);
        assertThat(mappings.get(0).getStatus()).isEqualTo(ImportMappingItem.Status.PENDING_CONFIRMATION);
        assertThat(mappings.get(0).getSourceSample()).isEqualTo("示例科技");
        assertThat(mappings.get(1).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.AI_SEMANTIC);
        assertThat(mappings.get(2).getSystemField()).isNull();
        assertThat(mappings.get(2).getMatchMethod()).isNull();
        assertThat(mappings.get(2).getStatus()).isEqualTo(ImportMappingItem.Status.UNMAPPED);
        assertThat(mappings.get(2).getSourceSample()).isEqualTo("北京海淀");
        assertThat(mappings.get(2).getDiagnostic()).isEqualTo("标准字段未覆盖，待人工确认");   // 行级诊断回读
        assertThat(view.getConfirmation().getDiagnostic()).isNull();
    }

    @Test
    @DisplayName("[REQ-05][AC-44] 预映射失败任务（零暂存）确认数据：诊断返回且首行仍可展示（2026-12-01 用户裁决 B）")
    void getTaskDetail_shouldReturnDiagnostic_whenPreMapFailed() throws Exception {
        long sessionId = seedSession("UPT069NOSTAGE0000001");
        mergeCsvFile("UPT069NOSTAGE0000001", "公司名称,岗位名称\n示例科技,Java开发\n");
        long taskId = seedTask("T069NOSTAGE000000001", sessionId, "QUEUED");
        taskMapper.transitionQueuedToPending(taskId, LocalDateTime.of(2026, 12, 1, 11, 0));
        taskMapper.updateDiagnostic(taskId, "AI 预映射失败：连接超时");
        mappingMapper.insertRow(taskId, "公司名称", null, null, null, "UNMAPPED", null);
        mappingMapper.insertRow(taskId, "岗位名称", null, null, null, "UNMAPPED", null);
        session.commit();

        ResponseEntity<?> resp = controller.getTaskDetail(taskId, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        ImportTaskView view = (ImportTaskView) resp.getBody();

        assertThat(view.getConfirmation().getDiagnostic()).contains("AI 预映射失败");
        assertThat(view.getConfirmation().getRawRecordCount()).isZero();          // 零暂存
        assertThat(view.getConfirmation().getFirstRow())
                .containsEntry("公司名称", "示例科技")
                .containsEntry("岗位名称", "Java开发");                            // 首行来自文件
        assertThat(view.getConfirmation().getMappings()).hasSize(2);
        assertThat(view.getConfirmation().getMappings().get(0).getStatus())
                .isEqualTo(ImportMappingItem.Status.UNMAPPED);
    }

    @Test
    @DisplayName("[REQ-05] GET /imports/{id} 任务不存在 → 404")
    void getTaskDetail_shouldReturn404_whenNotFound() {
        ResponseEntity<?> resp = controller.getTaskDetail(999999L, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(404);
    }

    // ================= 角色门（2026-12-01 用户裁决） =================

    @Test
    @DisplayName("[REQ-05] 未登录 → 401；非 DATA_ANALYST 角色 → 403（GET /imports 与 GET /imports/{id}）")
    void shouldEnforceRoleGate_with401And403() {
        assertThat(controller.listTasks(null, 1, 10, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.listTasks(null, 1, 10, USER_ID, ROLES_NO).getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.getTaskDetail(1L, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.getTaskDetail(1L, USER_ID, ROLES_NO).getStatusCodeValue()).isEqualTo(403);
    }

    private static String pad(String state) {
        StringBuilder sb = new StringBuilder(state);
        while (sb.length() < 12) {
            sb.append('0');
        }
        return sb.toString();
    }
}
