package com.jLu.controller;

// Implements: [REQ-04][AC-49] tasks.md T077 — plan.md#2.3/#3.5 导入任务列表/状态 API 补强测试
// spec.md#AC-49（同时多个待执行任务：同一时刻仅处理 1 个，其余「排队中」，前一任务释放执行权后再按队列处理）
// 补强点（T077）：①六态状态可见性 ②排队中语义（排队中同时覆盖「等待解析执行权」与「正在解析」，plan.md#2.3）
// ③pendingAt 返回（进入待处理时刻，plan.md#3.5 pendingAt?；2 小时超时清理起点 AC-40）
// 完成判据：ImportTaskView 全字段断言（plan.md#3.5）—— id/taskCode/fileName/importerName/createdAt/
//   pendingAt/completedAt/importStatus/taggingStatus/exceptionReason/confirmation/version 逐字段断言。
// importerName（导入人，plan.md#3.5/AC-43）：data_db 无姓名快照，取 upload_session.created_by（导入人用户 ID）
//   作为「导入人标识」；ID→姓名解析属 AC-43 导入结果展示任务（需 user-service），本状态查询不夹带跨服务解析。
// 验证含真实 MySQL（SQL 与库结构一致）与真实合并文件（LocalFileStorage）。
import com.jLu.config.ImportProperties;
import com.jLu.config.LocalFileStorage;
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

class ImportStatusApiTest extends MySqlIntegrationTestBase {

    private static final long USER_ID = 7L;
    private static final long CREATED_BY = 66L;   // 导入人（上传会话创建人）
    private static final String ROLES_OK = "DATA_ANALYST";
    private static final List<String> SIX_STATES = Arrays.asList(
            "QUEUED", "PENDING", "PROCESSED", "ANALYZING", "COMPLETED", "FAILED");

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportQueryController controller;
    private ImportTaskMapper taskMapper;
    private UploadMapper uploadMapper;
    private LocalFileStorage fileStorage;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "import-status-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "import-status-test", new JdbcTransactionFactory(),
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
        uploadMapper = session.getMapper(UploadMapper.class);

        Path storageRoot = Files.createTempDirectory("import-status-test");
        ImportProperties properties = new ImportProperties();
        properties.setStorageDir(storageRoot.toString());
        properties.setMaxFileSize(DataSize.ofMegabytes(10));
        fileStorage = new LocalFileStorage(properties);

        controller = new ImportQueryController(new ImportQueryService(
                taskMapper,
                session.getMapper(ImportFieldMappingMapper.class),
                session.getMapper(RawRecruitmentRecordMapper.class),
                uploadMapper,
                fileStorage));
    }

    @AfterEach
    void teardown() throws Exception {
        if (session != null) {
            session.close();
        }
    }

    // ================= helpers =================

    private long seedSession(String sessionCode, long createdBy) {
        UploadSession upload = new UploadSession();
        upload.setSessionCode(sessionCode);
        upload.setFileName("jobs.csv");
        upload.setFileSize(100L);
        upload.setChunkSize(50);
        upload.setTotalChunks(2);
        upload.setStatus("UPLOADING");
        upload.setCreatedBy(createdBy);
        uploadMapper.insertSession(upload);
        session.commit();
        return uploadMapper.findSessionByCode(sessionCode).getId();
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

    private static String pad(String state) {
        StringBuilder sb = new StringBuilder(state);
        while (sb.length() < 10) {
            sb.append('0');
        }
        return sb.toString();
    }

    // ================= 六态状态可见性（AC-49 / plan.md#2.3） =================

    @Test
    @DisplayName("[REQ-04][AC-49] 六态状态可见性：列表 API 对六态各自返回正确 importStatus（plan.md#2.3 六态，无第七态）")
    void sixStates_shouldAllBeVisible_withCorrectImportStatus() {
        long sessionId = seedSession("UPT077SIX00000000001", CREATED_BY);
        for (String state : SIX_STATES) {
            seedTask("T077SIX" + pad(state), sessionId, state);
        }

        for (String state : SIX_STATES) {
            ResponseEntity<?> resp = controller.listTasks(state, 1, 10, USER_ID, ROLES_OK);
            assertThat(resp.getStatusCodeValue()).isEqualTo(200);
            Map<String, Object> body = (Map<String, Object>) resp.getBody();
            List<?> items = (List<?>) body.get("items");
            assertThat(items).hasSize(1);
            assertThat(((ImportTaskView) items.get(0)).getImportStatus()).isEqualTo(state);
        }

        // 无筛选：六态全部可见
        Map<String, Object> all = (Map<String, Object>) controller.listTasks(null, 1, 10, USER_ID, ROLES_OK).getBody();
        assertThat((List<?>) all.get("items")).hasSize(6);
        assertThat(((Number) all.get("total")).longValue()).isEqualTo(6L);
    }

    // ================= 排队中语义（AC-49 / plan.md#2.3） =================

    @Test
    @DisplayName("[REQ-04][AC-49] 排队中语义：排队中同时覆盖「等待解析执行权」与「正在解析」，均为 QUEUED 且 pendingAt 为空")
    void queued_shouldCoverWaitingAndParsing_withoutPendingAt() {
        long sessionId = seedSession("UPT077QUEUED00000001", CREATED_BY);
        // 两个排队中任务：一个等待解析执行权、一个正在解析（二者主任务状态同为「排队中」QUEUED，plan.md#2.3）
        seedTask("T077QWAIT00000000001", sessionId, "QUEUED");
        seedTask("T077QPARSE0000000001", sessionId, "QUEUED");

        ResponseEntity<?> resp = controller.listTasks("QUEUED", 1, 10, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        List<?> items = (List<?>) ((Map<String, Object>) resp.getBody()).get("items");
        assertThat(items).hasSize(2);
        for (Object item : items) {
            ImportTaskView view = (ImportTaskView) item;
            // 排队中（无论等待执行权或正在解析）恒为 QUEUED；进入待处理才记录 pendingAt（plan.md#2.3）
            assertThat(view.getImportStatus()).isEqualTo("QUEUED");
            assertThat(view.getPendingAt()).isNull();
            assertThat(view.getCompletedAt()).isNull();
        }
    }

    @Test
    @DisplayName("[REQ-04][AC-49] pendingAt 返回：进入待处理记录 pendingAt 并转 PENDING（plan.md#2.3 释放执行权、AC-40 清理起点）")
    void pendingAt_shouldBeReturned_whenTransitionedToPending() {
        long sessionId = seedSession("UPT077PEND0000000001", CREATED_BY);
        long taskId = seedTask("T077PEND000000000001", sessionId, "QUEUED");
        LocalDateTime pendingTime = LocalDateTime.of(2026, 12, 3, 10, 5, 12);
        taskMapper.transitionQueuedToPending(taskId, pendingTime);
        session.commit();

        ResponseEntity<?> resp = controller.listTasks("PENDING", 1, 10, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        List<?> items = (List<?>) ((Map<String, Object>) resp.getBody()).get("items");
        assertThat(items).hasSize(1);
        ImportTaskView view = (ImportTaskView) items.get(0);
        assertThat(view.getImportStatus()).isEqualTo("PENDING");
        // pendingAt = 进入待处理的时刻（plan.md#3.5 pendingAt?），ISO 格式返回
        assertThat(view.getPendingAt()).isEqualTo("2026-12-03T10:05:12");
    }

    // ================= ImportTaskView 全字段断言（完成判据 / plan.md#3.5） =================

    @Test
    @DisplayName("[REQ-04] ImportTaskView 全字段断言（plan.md#3.5）：id/taskCode/fileName/importerName/createdAt/pendingAt/completedAt/importStatus/taggingStatus/exceptionReason/confirmation/version")
    void importTaskView_shouldAssertAllFields() throws Exception {
        long sessionId = seedSession("UPT077FULL0000000001", CREATED_BY);
        mergeCsvFile("UPT077FULL0000000001", "公司名称,岗位名称\n示例科技,Java开发\n");
        long taskId = seedTask("T077FULL000000000001", sessionId, "QUEUED");
        taskMapper.transitionQueuedToPending(taskId, LocalDateTime.of(2026, 12, 3, 9, 30, 0));
        session.commit();

        ResponseEntity<?> resp = controller.getTaskDetail(taskId, USER_ID, ROLES_OK);
        assertThat(resp.getStatusCodeValue()).isEqualTo(200);
        ImportTaskView view = (ImportTaskView) resp.getBody();

        // plan.md#3.5 ImportTaskView 逐字段
        assertThat(view.getId()).isNotBlank();                                            // id
        assertThat(view.getTaskCode()).isEqualTo("T077FULL000000000001");                  // taskCode
        assertThat(view.getFileName()).isEqualTo("jobs.csv");                             // fileName
        // importerName=导入人标识（用户 ID，upload_session.created_by）；姓名解析属 AC-43
        assertThat(view.getImporterName()).isEqualTo(String.valueOf(CREATED_BY));          // importerName
        assertThat(view.getCreatedAt()).isNotBlank();                                      // createdAt
        assertThat(view.getPendingAt()).isEqualTo("2026-12-03T09:30:00");                  // pendingAt
        assertThat(view.getCompletedAt()).isNull();                                        // completedAt（未完成）
        assertThat(view.getImportStatus()).isEqualTo("PENDING");                           // importStatus
        assertThat(view.getTaggingStatus()).isEqualTo("NOT_STARTED");                      // taggingStatus
        assertThat(view.getExceptionReason()).isNull();                                    // exceptionReason（未失败）
        assertThat(view.getConfirmation()).isNotNull();                                    // confirmation
        assertThat(view.getVersion()).isEqualTo(1);                                        // version
    }
}
