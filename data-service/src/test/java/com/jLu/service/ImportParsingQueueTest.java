package com.jLu.service;

// Implements: [REQ-04][AC-48][AC-49][AC-06][AC-44] tasks.md T065 — 解析队列测试
// spec.md#REQ-04/SCN-02（单任务串行解析、其余排队；大文件分批入库；解析失败不产生看似成功的空任务）
// plan.md#2.7 串行解析与大文件入库、plan.md#5.3"三个任务同时待执行"/"文件超过配置的大文件阈值"行
// plan.md#ADR-05：Redis 分布式锁（键前缀 lock:import-parsing:）故障显式失败不降级并发
// 备注（2026-12-01 用户裁决）：暂存=预映射建列（is_formal=0）；预映射失败零暂存+诊断、任务仍转待处理（AC-44）；
// 发布日期填写但格式不正确→暂存即标记 is_discarded=1+discarded_at；Redis 基建沿用 jedismock
import com.github.fppt.jedismock.RedisServer;
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.dto.ImportMappingItem;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.support.ImportParseLock;
import com.jLu.support.MySqlIntegrationTestBase;
import com.jLu.entity.UploadSession;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.unit.DataSize;

import redis.clients.jedis.Jedis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImportParsingQueueTest extends MySqlIntegrationTestBase {

    /** 真实 MySQL 集成（plan.md#1065 AC-48"解析集成测试"）：验证队列所依赖 SQL 与库结构一致 */
    private static SqlSessionFactory sqlSessionFactory;

    @org.junit.jupiter.api.BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        java.nio.file.Path path = java.nio.file.Paths.get("..", "db", "migrations", "data_db.sql");
        if (!java.nio.file.Files.exists(path)) {
            path = java.nio.file.Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(java.nio.file.Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "import-queue-test-password");
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             java.sql.Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "import-queue-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(UploadMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    /** 连接 data_db 逻辑库（迁移脚本内 USE data_db 不作用于后续独立连接） */
    private static String dataDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "data_db" + suffix;
    }

    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-01T02:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime FIXED_NOW = LocalDateTime.ofInstant(FIXED_INSTANT, ZONE);

    private RedisServer redisServer;
    private JedisConnectionFactory connectionFactory;
    private StringRedisTemplate template;

    private ImportTaskMapper importTaskMapper;
    private UploadMapper uploadMapper;
    private FileStorage fileStorage;
    private FieldMappingService fieldMappingService;
    private RawRecruitmentRecordMapper recordMapper;
    private ImportProperties properties;
    private Clock clock;

    /** 内存任务表：模拟持久化队列（status 随原子状态迁移变化） */
    private final List<Map<String, Object>> tasks = Collections.synchronizedList(new ArrayList<Map<String, Object>>());

    @BeforeEach
    void setup() throws IOException, InterruptedException {
        int port = freePort();
        redisServer = RedisServer.newRedisServer(port);
        redisServer.start();

        boolean ready = false;
        for (int i = 0; i < 40; i++) {
            try (Jedis jedis = new Jedis("127.0.0.1", port)) {
                if ("PONG".equals(jedis.ping())) { ready = true; break; }
            } catch (Exception ignored) {}
            Thread.sleep(50);
        }
        if (!ready) throw new AssertionError("redis not ready");

        connectionFactory = new JedisConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", port));
        connectionFactory.afterPropertiesSet();
        template = new StringRedisTemplate(connectionFactory);
        template.afterPropertiesSet();

        importTaskMapper = mock(ImportTaskMapper.class);
        uploadMapper = mock(UploadMapper.class);
        fileStorage = mock(FileStorage.class);
        fieldMappingService = mock(FieldMappingService.class);
        recordMapper = mock(RawRecruitmentRecordMapper.class);
        properties = new ImportProperties();
        properties.setLargeFileThreshold(DataSize.ofBytes(20));
        clock = Clock.fixed(FIXED_INSTANT, ZONE);

        // findNextQueued：按创建顺序取首个 QUEUED 任务（plan.md#2.7 按创建顺序领取）
        when(importTaskMapper.findNextQueued()).thenAnswer(inv -> {
            synchronized (tasks) {
                for (Map<String, Object> row : tasks) {
                    if ("QUEUED".equals(row.get("status"))) return row;
                }
            }
            return null;
        });
        // transitionQueuedToPending：原子 QUEUED→PENDING 并记录 pendingAt（INV-17）
        when(importTaskMapper.transitionQueuedToPending(anyLong(), any())).thenAnswer(inv -> {
            long id = inv.getArgument(0);
            synchronized (tasks) {
                for (Map<String, Object> row : tasks) {
                    if (id == ((Number) row.get("id")).longValue() && "QUEUED".equals(row.get("status"))) {
                        row.put("status", "PENDING");
                        row.put("pending_at", inv.getArgument(1));
                        return 1;
                    }
                }
            }
            return 0;
        });

        UploadSession session = new UploadSession();
        session.setSessionCode("UPTESTSESSION000001");
        when(uploadMapper.findSessionById(anyLong())).thenReturn(session);
    }

    @AfterEach
    void teardown() throws IOException {
        if (connectionFactory != null) connectionFactory.destroy();
        if (redisServer != null) {
            try { redisServer.stop(); } catch (NullPointerException ignored) {}
        }
    }

    // ================= helpers =================

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    private void addTask(long id, String taskCode) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("task_code", taskCode);
        row.put("upload_session_id", 100L);
        row.put("file_name", "jobs.csv");
        row.put("status", "QUEUED");
        tasks.add(row);
    }

    private ImportParsingQueue newQueue() {
        return new ImportParsingQueue(importTaskMapper, uploadMapper, fileStorage,
                fieldMappingService, recordMapper, new ImportParseLock(template), properties, clock);
    }

    private ImportParsingQueue newQueue(ImportParseLock lock) {
        return new ImportParsingQueue(importTaskMapper, uploadMapper, fileStorage,
                fieldMappingService, recordMapper, lock, properties, clock);
    }

    private static ImportMappingItem item(String sourceHeader, String systemField) {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader(sourceHeader);
        item.setSystemField(systemField);
        item.setMatchMethod(ImportMappingItem.MatchMethod.EXACT);
        item.setStatus(ImportMappingItem.Status.PENDING_CONFIRMATION);
        return item;
    }

    /** 三列表头的标准预映射结果：公司名称/岗位/发布日期 → company_name/position_name/publish_time */
    private void stubPreMapOk() {
        when(fieldMappingService.preMap(anyLong(), anyList())).thenReturn(
                new FieldMappingService.PreMapResult(
                        java.util.Arrays.asList(
                                item("公司名称", "company_name"),
                                item("岗位", "position_name"),
                                item("发布日期", "publish_time")),
                        null, true));
    }

    private void stubMergedCsv(String content) {
        when(fileStorage.openMerged(anyString()))
                .thenAnswer(inv -> new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static final String CSV_3_ROWS =
            "公司名称,岗位,发布日期\n"
                    + "  某公司  ,岗位A,2024-01-05\n"
                    + "企业B,岗位B,2024-02-06\n"
                    + "企业C,岗位C,2024-03-07\n";

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> capturedBatch(int index) {
        return getAllBatches().get(index);
    }

    @SuppressWarnings("unchecked")
    private List<List<Map<String, Object>>> getAllBatches() {
        List<List<Map<String, Object>>> result = new ArrayList<>();
        org.mockito.ArgumentCaptor<List<Map<String, Object>>> captor =
                org.mockito.ArgumentCaptor.forClass((Class) List.class);
        verify(recordMapper, org.mockito.Mockito.atLeast(0)).insertBatch(captor.capture());
        for (List<Map<String, Object>> batch : captor.getAllValues()) {
            result.add(batch);
        }
        return result;
    }

    // ================= 用例 =================

    @Test
    @DisplayName("[REQ-04] 空队列：无待执行任务 → false（不抢锁、不入库）")
    void shouldReturnFalse_whenQueueEmpty() {
        assertThat(newQueue().processNext()).isFalse();
        verify(recordMapper, never()).insertBatch(anyList());
    }

    @Test
    @DisplayName("[REQ-04][AC-48] 解析/暂存/预映射完成 → 原子转待处理、记录 pendingAt、释放执行权与锁")
    void shouldStageByPremappedColumns_andTransitionToPending_andReleaseLock() {
        properties.setLargeFileThreshold(DataSize.ofBytes(10_000_000));   // 单批：断言建列明细
        addTask(1L, "TASKCODE00000000001");
        stubPreMapOk();
        stubMergedCsv(CSV_3_ROWS);

        ImportParseLock lock = new ImportParseLock(template);
        assertThat(newQueue(lock).processNext()).isTrue();

        // 预映射建列暂存（2026-12-01 用户裁决：is_formal=0；清洗值派生；行序连续）
        List<Map<String, Object>> rows = capturedBatch(0);
        assertThat(rows).hasSize(3);
        Map<String, Object> first = rows.get(0);
        assertThat(first.get("task_id")).isEqualTo(1L);
        assertThat(first.get("row_no")).isEqualTo(1);
        assertThat(first.get("company_name")).isEqualTo("  某公司  ");      // 原值保留
        assertThat(first.get("cleaned_company_name")).isEqualTo("某公司");   // 基础清洗派生（REQ-06）
        assertThat(first.get("position_name")).isEqualTo("岗位A");
        assertThat(first.get("cleaned_position_name")).isEqualTo("岗位a");
        assertThat(first.get("publish_time")).isEqualTo(LocalDateTime.of(2024, 1, 5, 0, 0));
        assertThat(first.get("is_formal")).isEqualTo(0);
        assertThat(first.get("is_duplicate")).isEqualTo(0);
        assertThat(first.get("is_discarded")).isEqualTo(0);
        assertThat(first.get("city")).isNull();                             // 未映射列显式为 null
        assertThat(rows.get(2).get("row_no")).isEqualTo(3);

        // 原子转待处理 + pendingAt（AC-48/49；plan.md#5.3"文件超过阈值"行"状态从排队中到待处理"）
        verify(importTaskMapper).transitionQueuedToPending(eq(1L), eq(FIXED_NOW));
        Map<String, Object> taskRow = tasks.get(0);
        assertThat(taskRow.get("status")).isEqualTo("PENDING");
        assertThat(taskRow.get("pending_at")).isEqualTo(FIXED_NOW);

        // 锁已释放：同任务可再次领取执行权
        assertThat(lock.tryAcquire("TASKCODE00000000001", null)).isNotNull();
    }

    @Test
    @DisplayName("[REQ-04][AC-48] 超过阈值切割分批入库：insertBatch 多次、行序连续（plan.md#5.3 文件超过阈值行）")
    void shouldInsertInBatches_whenOverThreshold() {
        addTask(1L, "TASKCODE00000000001");
        stubPreMapOk();
        stubMergedCsv(CSV_3_ROWS);   // 阈值 20 字节 → 3 行必然切割成多批

        assertThat(newQueue().processNext()).isTrue();

        List<List<Map<String, Object>>> batches = getAllBatches();
        assertThat(batches.size()).isGreaterThanOrEqualTo(2);
        List<Map<String, Object>> allRows = new ArrayList<>();
        for (List<Map<String, Object>> batch : batches) {
            assertThat(batch).isNotEmpty();
            allRows.addAll(batch);
        }
        assertThat(allRows).hasSize(3);
        for (int i = 0; i < 3; i++) {
            assertThat(allRows.get(i).get("row_no")).isEqualTo(i + 1);   // 行序跨批连续
        }
    }

    @Test
    @DisplayName("[REQ-07] 发布时间填写但格式不正确 → 暂存即废弃标记；空值=缺失不废弃（2026-12-01 用户裁决）")
    void shouldMarkDiscardedAtStaging_whenPublishTimeFormatInvalid() {
        properties.setLargeFileThreshold(DataSize.ofBytes(10_000_000));   // 单批：断言逐行裁决
        addTask(1L, "TASKCODE00000000001");
        stubPreMapOk();
        stubMergedCsv("公司名称,岗位,发布日期\n"
                + "企业A,岗位A,2024-01-05\n"
                + "企业B,岗位B,不是日期\n"
                + "企业C,岗位C,\n");

        assertThat(newQueue().processNext()).isTrue();

        List<Map<String, Object>> rows = getAllBatches().get(0);
        assertThat(rows).hasSize(3);
        // 合法 → 解析入库
        assertThat(rows.get(0).get("publish_time")).isEqualTo(LocalDateTime.of(2024, 1, 5, 0, 0));
        assertThat(rows.get(0).get("is_discarded")).isEqualTo(0);
        // 填写但格式不正确 → 保留暂存区并标记废弃（spec.md#SCN-02 数据校验），publish_time 置 null
        assertThat(rows.get(1).get("publish_time")).isNull();
        assertThat(rows.get(1).get("is_discarded")).isEqualTo(1);
        assertThat(rows.get(1).get("discarded_at")).isEqualTo(FIXED_NOW);
        // 空值=缺失 → null 不废弃
        assertThat(rows.get(2).get("publish_time")).isNull();
        assertThat(rows.get(2).get("is_discarded")).isEqualTo(0);
        assertThat(rows.get(2).get("discarded_at")).isNull();
    }

    @Test
    @DisplayName("[AC-44] 预映射失败 → 零暂存 + 诊断已存，任务仍转待处理（允许人工全量映射）")
    void shouldStageNothing_butStillTransition_whenPreMapFails() {
        addTask(1L, "TASKCODE00000000001");
        when(fieldMappingService.preMap(anyLong(), anyList())).thenReturn(
                new FieldMappingService.PreMapResult(
                        java.util.Collections.<ImportMappingItem>emptyList(),
                        "AI 预映射失败：连接超时", false));
        stubMergedCsv(CSV_3_ROWS);

        assertThat(newQueue().processNext()).isTrue();

        verify(recordMapper, never()).insertBatch(anyList());               // 零暂存
        verify(importTaskMapper).transitionQueuedToPending(eq(1L), eq(FIXED_NOW));  // 仍转待处理
    }

    @Test
    @DisplayName("[AC-06] 解析失败 → 显式抛出并转 FAILED 保留诊断，锁一致释放")
    void shouldMarkFailedWithDiagnostic_whenParseFails() {
        addTask(1L, "TASKCODE00000000001");
        stubPreMapOk();
        stubMergedCsv("公司名称,岗位,发布日期\n\"引号未闭合,岗位\n");

        ImportParseLock lock = new ImportParseLock(template);
        assertThatThrownBy(() -> newQueue(lock).processNext()).isInstanceOf(Exception.class);

        verify(importTaskMapper).markFailedById(eq(1L), anyString());       // 失败显式保留诊断
        verify(importTaskMapper, never()).transitionQueuedToPending(anyLong(), any());
        // 锁与任务状态一致释放
        assertThat(lock.tryAcquire("TASKCODE00000000001", null)).isNotNull();
    }

    @Test
    @DisplayName("[AC-49] 锁不可得（他人持有执行权）→ 显式排队返回 false，不静默并发")
    void shouldReturnFalseExplicitly_whenLockUnavailable() {
        addTask(1L, "TASKCODE00000000001");
        stubPreMapOk();
        stubMergedCsv(CSV_3_ROWS);

        ImportParseLock other = new ImportParseLock(template);
        assertThat(other.tryAcquire("TASKCODE00000000001", null)).isNotNull();  // 另一实例持锁

        assertThat(newQueue().processNext()).isFalse();

        verify(recordMapper, never()).insertBatch(anyList());
        verify(importTaskMapper, never()).transitionQueuedToPending(anyLong(), any());
    }

    @Test
    @DisplayName("[AC-49][plan.md#5.3] 三个任务同时待执行（多实例）→ 活跃解析数始终为 1，其余排队中")
    void shouldKeepSingleActiveParser_whenThreeTasksPending() throws Exception {
        addTask(1L, "TASKCODE00000000001");
        addTask(2L, "TASKCODE00000000002");
        addTask(3L, "TASKCODE00000000003");
        stubPreMapOk();
        stubMergedCsv(CSV_3_ROWS);

        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        when(recordMapper.insertBatch(anyList())).thenAnswer(inv -> {
            int now = active.incrementAndGet();
            maxActive.accumulateAndGet(now, Math::max);
            Thread.sleep(80);   // 模拟大文件分批入库耗时
            active.decrementAndGet();
            return 1;
        });

        ImportParsingQueue instanceA = newQueue(new ImportParseLock(template));
        ImportParsingQueue instanceB = newQueue(new ImportParseLock(template));

        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Boolean> resultA = new AtomicReference<>();
        AtomicReference<Boolean> resultB = new AtomicReference<>();
        Thread ta = new Thread(() -> { await(start); resultA.set(instanceA.processNext()); });
        Thread tb = new Thread(() -> { await(start); resultB.set(instanceB.processNext()); });
        ta.start(); tb.start();
        start.countDown();
        ta.join(10_000); tb.join(10_000);

        // 同一时刻仅 1 个任务持有执行权：一个领取成功，另一个显式排队
        assertThat(resultA.get() || resultB.get()).isTrue();
        assertThat(resultA.get() && resultB.get()).isFalse();

        // 前一任务释放执行权后按队列处理下一任务，直至全部完成
        while (instanceA.processNext() || instanceB.processNext()) {
            // drain
        }
        assertThat(maxActive.get()).isEqualTo(1);            // 活跃解析数始终为 1
        synchronized (tasks) {
            for (Map<String, Object> row : tasks) {
                assertThat(row.get("status")).isEqualTo("PENDING");
            }
        }
    }

    @Test
    @DisplayName("[ADR-05] Redis 故障 → 显式失败不降级并发（不入库、不迁移状态）")
    void shouldFailExplicitly_whenRedisUnavailable() throws IOException {
        addTask(1L, "TASKCODE00000000001");
        stubPreMapOk();
        stubMergedCsv(CSV_3_ROWS);

        // 指向未监听端口的 Redis → 连接失败
        int deadPort = freePort();
        JedisConnectionFactory deadFactory = new JedisConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", deadPort));
        deadFactory.afterPropertiesSet();
        try {
            ImportParsingQueue queue = newQueue(new ImportParseLock(new StringRedisTemplate(deadFactory)));
            assertThatThrownBy(queue::processNext).isInstanceOf(RuntimeException.class);

            verify(recordMapper, never()).insertBatch(anyList());
            verify(importTaskMapper, never()).transitionQueuedToPending(anyLong(), any());
            verify(importTaskMapper, never()).markFailedById(anyLong(), anyString());
        } finally {
            deadFactory.destroy();
        }
    }

    @Test
    @DisplayName("[REQ-04][AC-48][AC-06] 解析集成（真实 MySQL）：findNextQueued/insertBatch/状态迁移 SQL 与库结构一致")
    void integration_queueLifecycle_onRealMySql() throws Exception {
        // 清表（FK 级联：删任务连带映射/暂存记录）
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             java.sql.Statement s = c.createStatement()) {
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_chunk");
            s.execute("DELETE FROM upload_session");
        }

        try (SqlSession session = sqlSessionFactory.openSession()) {
            UploadMapper realUploadMapper = session.getMapper(UploadMapper.class);
            ImportTaskMapper realTaskMapper = session.getMapper(ImportTaskMapper.class);
            RawRecruitmentRecordMapper realRecordMapper = session.getMapper(RawRecruitmentRecordMapper.class);

            UploadSession upload = new UploadSession();
            upload.setSessionCode("UPTESTINTEGRATION001");
            upload.setFileName("jobs.csv");
            upload.setFileSize(100L);
            upload.setChunkSize(50);
            upload.setTotalChunks(2);
            upload.setStatus("UPLOADING");
            upload.setCreatedBy(7L);
            realUploadMapper.insertSession(upload);
            UploadSession loaded = realUploadMapper.findSessionByCode("UPTESTINTEGRATION001");

            realTaskMapper.insertTask("TASKINTEGRATION00001", loaded.getId(), "jobs.csv", 100L, "QUEUED");
            session.commit();

            // 领取：持久化队列按创建顺序返回排队中任务（SQL 真实执行）
            Map<String, Object> next = realTaskMapper.findNextQueued();
            assertThat(next).isNotNull();
            assertThat(next.get("task_code")).isEqualTo("TASKINTEGRATION00001");

            stubPreMapOk();
            stubMergedCsv(CSV_3_ROWS);
            ImportParsingQueue queue = new ImportParsingQueue(realTaskMapper, realUploadMapper, fileStorage,
                    fieldMappingService, realRecordMapper, new ImportParseLock(template), properties, clock);
            assertThat(queue.processNext()).isTrue();
            session.commit();

            // 暂存入库（insertBatch SQL）+ 原子转待处理（transition SQL）
            Map<String, Object> taskRow = realTaskMapper.findTaskBySessionId(loaded.getId());
            assertThat(taskRow.get("status")).isEqualTo("PENDING");
            assertThat(taskRow.get("pending_at")).isNotNull();
            long taskId = ((Number) taskRow.get("id")).longValue();

            List<Map<String, Object>> staged = realRecordMapper.findPendingConfirmByTask(taskId, 10);
            assertThat(staged).hasSize(3);
            assertThat(staged.get(0).get("cleaned_company_name")).isEqualTo("某公司");
            assertThat(realTaskMapper.findNextQueued()).isNull();   // 已无排队中任务

            // 解析失败 → markFailedById SQL：FAILED + 诊断
            realTaskMapper.insertTask("TASKINTEGRATION00002", loaded.getId(), "jobs.csv", 100L, "QUEUED");
            session.commit();
            Map<String, Object> next2 = realTaskMapper.findNextQueued();
            assertThat(next2).isNotNull();
            long failedTaskId = ((Number) next2.get("id")).longValue();
            stubMergedCsv("公司名称,岗位,发布日期\n\"引号未闭合,岗位\n");
            assertThatThrownBy(queue::processNext).isInstanceOf(Exception.class);
            session.commit();

            Map<String, Object> failedRow = realTaskMapper.findTaskRowById(failedTaskId);
            assertThat(failedRow.get("status")).isEqualTo("FAILED");
            assertThat(String.valueOf(failedRow.get("diagnostic"))).contains("引号未闭合");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
