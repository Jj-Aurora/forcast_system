package com.jLu.service;

// Implements: [ARCH-ADR-05][INV-17][INV-18] tasks.md T404 — 事务与并发补强测试（data-service）
// plan.md#2.7 事务边界与并发控制表逐行"验证重点"：
//   人工确认与校验判重 → 与超时清理竞争至多一方生效（AC-40/41，条件状态迁移，不双写、不误删）；
//   全部成功后的自动正式发布 → 并发完成回调最多发布一次（AC-09/36/42/45，INV-17 不部分发布）；
//   待处理超时清理 → 以 pendingAt 为起点条件删除，排队/上传/解析及其他状态不被该规则删除（AC-40）；
//   标签合并 → 合并单按 mergeId 幂等（uk_tag_merge_code），重试不重复迁移课程关联/不重复停用源标签（AC-46/INV-18）。
// spec.md#AC-40（任务进入"待处理"后 2 小时仍未人工确认 → 超时清理直接删除任务/临时文件/未发布暂存记录，
//   其他状态任务不被该规则删除）；spec.md#INV-17（重复执行幂等，不重复正式导入）；
// spec.md#INV-18（合并保留审计与原始标签文本，被合并标签停用、映射迁移）。
// 并发确定性手段：CyclicBarrier 打开竞争窗口 + 固定 2/4 线程 + 真实行锁/条件更新（禁 sleep 碰运气）；
// 真实 MySQL（SQL 与库结构一致），Mapper/Service 只读复用；断言对任意交错均成立。
import com.jLu.client.CourseTagMergeClient;
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.dto.ImportMappingItem;
import com.jLu.dto.SkillTagSaveRequest;
import com.jLu.dto.TagMergeOrderView;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.mapper.TagMergeOrderMapper;
import com.jLu.mapper.UploadMapper;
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
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConcurrencyIntegrationTest extends MySqlIntegrationTestBase {

    private static final Clock CLOCK = FixedClock.at(Instant.parse("2026-12-03T10:00:00Z"));

    private static final String CSV = "公司名称,岗位名称,待遇,发布时间\n甲公司,Java开发,10K,2026-01-01\n";
    private static final List<String> CSV_HEADERS =
            Arrays.asList("公司名称", "岗位名称", "待遇", "发布时间");

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ImportTaskMapper importTaskMapper;
    private AiTaggingTaskMapper taggingTaskMapper;
    private RawRecruitmentRecordMapper recordMapper;
    private SkillTagAdminMapper skillTagAdminMapper;
    private TagMergeOrderMapper tagMergeOrderMapper;
    private DataAuditRecordMapper auditRecordMapper;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        Path path = Paths.get("..", "db", "migrations", "data_db.sql");
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", "data_db.sql");
        }
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "concurrency-integration-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
        Configuration configuration = new Configuration(new Environment(
                "concurrency-integration-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(AiTaggingTaskMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(ImportFieldMappingMapper.class);
        configuration.addMapper(UploadMapper.class);
        configuration.addMapper(SkillTagAdminMapper.class);
        configuration.addMapper(TagMergeOrderMapper.class);
        configuration.addMapper(DataAuditRecordMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void setup() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM data_audit_record");
            s.execute("DELETE FROM skill_tag_mapping");
            s.execute("DELETE FROM raw_skill_tag");
            s.execute("DELETE FROM tag_merge_order");
            s.execute("DELETE FROM ai_tagging_task");
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_field_mapping");
            s.execute("DELETE FROM standard_skill_tag");
            s.execute("DELETE FROM skill_tag_category");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
        session = sqlSessionFactory.openSession(true);
        importTaskMapper = session.getMapper(ImportTaskMapper.class);
        taggingTaskMapper = session.getMapper(AiTaggingTaskMapper.class);
        recordMapper = session.getMapper(RawRecruitmentRecordMapper.class);
        skillTagAdminMapper = session.getMapper(SkillTagAdminMapper.class);
        tagMergeOrderMapper = session.getMapper(TagMergeOrderMapper.class);
        auditRecordMapper = session.getMapper(DataAuditRecordMapper.class);
    }

    @AfterEach
    void teardown() {
        if (session != null) {
            session.close();
        }
    }

    // ================= 人工确认 × 超时清理竞争（AC-40/INV-02/INV-17，plan.md#2.7） =================

    @Test
    @DisplayName("[AC-40][INV-02][plan.md#2.7] 人工确认与超时清理竞争：条件状态迁移至多一方生效，不双写、不误删（多轮竞争窗口）")
    void confirmVersusTimeoutCleanupRace_atMostOneSideEffect() throws Exception {
        for (int round = 0; round < 5; round++) {
            long taskId = seedPendingTask(3);   // pending_at=3h 前：已满足 2 小时未确认清理条件
            seedStagedRecord(taskId, 1, "暂存公司", "暂存岗位");
            assertThat(queryTimedOutIds(taskId)).as("前置：任务满足超时清理条件").contains(taskId);

            final Object[] confirmOutcome = new Object[1];   // ConfirmationOutcome 或异常
            final int[] deleted = new int[]{-1};
            final CyclicBarrier start = new CyclicBarrier(2);

            Thread confirmThread = new Thread(() -> {
                try (SqlSession tx = sqlSessionFactory.openSession()) {
                    await(start);
                    try {
                        confirmOutcome[0] = newConfirmService(tx)
                                .confirmImport(taskId, CSV_HEADERS, manualItems(), null, 777L, "DATA_ANALYST");
                        tx.commit();
                    } catch (RuntimeException e) {
                        confirmOutcome[0] = e;
                        tx.rollback();
                    }
                }
            });
            Thread cleanupThread = new Thread(() -> {
                try (SqlSession tx = sqlSessionFactory.openSession()) {
                    await(start);
                    deleted[0] = tx.getMapper(ImportTaskMapper.class).deleteIfPending(taskId);   // 条件删除
                    tx.commit();
                }
            });
            confirmThread.start();
            cleanupThread.start();
            confirmThread.join(30000);
            cleanupThread.join(30000);

            // 至多一方生效（不双写）：确认成功 ⇔ 清理 0 行；清理生效 ⇔ 确认显式失败（404/409，不吞错）
            boolean confirmWon = confirmOutcome[0]
                    == ImportConfirmationService.ConfirmationOutcome.PROCESSED;
            if (confirmWon) {
                assertThat(deleted[0]).as("第 %d 轮：确认成功后清理不得生效", round).isZero();
                assertThat(queryTaskStatus(taskId)).isEqualTo("PROCESSED");
                assertThat(countRecords(taskId))
                        .as("第 %d 轮：确认重建记录完整保留（不部分写入）", round)
                        .isEqualTo(1);
            } else {
                assertThat(confirmOutcome[0])
                        .as("第 %d 轮：败方必须显式失败（404/409），不吞错", round)
                        .isInstanceOfAny(ResourceNotFoundException.class, StateConflictException.class);
                assertThat(deleted[0]).as("第 %d 轮：清理是唯一生效方", round).isEqualTo(1);
                // 误删防护反向断言：清理生效方删除任务与未发布暂存记录（INV-02 级联）
                assertThat(queryTaskStatus(taskId)).isNull();
                assertThat(countRecords(taskId)).isZero();
            }
        }
    }

    @Test
    @DisplayName("[AC-40] 超时清理条件：仅待处理且超时任务被清理，排队/分析中/已完成任务不被误删")
    void timeoutCleanup_shouldOnlyDeleteOverduePendingTasks() throws Exception {
        long overdue = seedPendingTask(3);            // 超时待处理 → 应清理
        seedStagedRecord(overdue, 1, "暂存公司", "暂存岗位");
        long freshPending = seedPendingTask(0);       // 刚进入待处理（<2h）→ 不清理
        long queued = seedTaskInStatus("QUEUED", 0);  // 排队中 → 不清理（AC-40）
        long analyzing = seedTaskInStatus("ANALYZING", 3);
        long completed = seedTaskInStatus("COMPLETED", 3);

        List<Long> timedOut = queryTimedOutIds(overdue);

        // 2 小时条件（以 pendingAt 为起点）：仅超时待处理入选
        assertThat(timedOut).containsExactly(overdue);
        // 其他状态不被该规则删除（AC-40：排队、上传、后台解析及其他状态任务不被删除）
        try (SqlSession tx = sqlSessionFactory.openSession()) {
            ImportTaskMapper mapper = tx.getMapper(ImportTaskMapper.class);
            assertThat(mapper.deleteIfPending(queued)).isZero();
            assertThat(mapper.deleteIfPending(analyzing)).isZero();
            assertThat(mapper.deleteIfPending(completed)).isZero();
            tx.commit();
        }
        assertThat(queryTaskStatus(queued)).isEqualTo("QUEUED");
        assertThat(queryTaskStatus(analyzing)).isEqualTo("ANALYZING");
        assertThat(queryTaskStatus(completed)).isEqualTo("COMPLETED");
        assertThat(queryTaskStatus(freshPending)).isEqualTo("PENDING");

        // 超时待处理：任务与未发布暂存记录直接删除（INV-02）
        try (SqlSession tx = sqlSessionFactory.openSession()) {
            assertThat(tx.getMapper(ImportTaskMapper.class).deleteIfPending(overdue)).isEqualTo(1);
            tx.commit();
        }
        assertThat(queryTaskStatus(overdue)).isNull();
        assertThat(countRecords(overdue)).isZero();
    }

    // ================= 并发完成回调单次发布（AC-36/AC-42/INV-17，plan.md#2.7） =================

    @Test
    @DisplayName("[AC-36][AC-42][INV-17] 并发完成回调最多发布一次：不部分发布、不重复导入，败方幂等返回既有结果")
    void concurrentCompletionCallbacks_publishAtMostOnce_withoutPartialPublish() throws Exception {
        long taskId = seedTaskInStatus("ANALYZING", 0);
        long valid1 = seedStagedRecord(taskId, 1, "甲公司", "Java开发");
        long valid2 = seedStagedRecord(taskId, 2, "乙公司", "前端开发");
        long duplicate = seedStagedRecord(taskId, 3, "甲公司", "Java开发");
        long discarded = seedStagedRecord(taskId, 4, "丙公司", "测试工程师");
        execute("UPDATE raw_recruitment_record SET is_duplicate = 1 WHERE id = " + duplicate);
        execute("UPDATE raw_recruitment_record SET is_discarded = 1 WHERE id = " + discarded);
        for (String tagType : Arrays.asList("SKILL_EXTRACT_MAP", "AI_COLLABORATIVE",
                "ENTERPRISE_TRACK", "JOB_FAMILY")) {
            taggingTaskMapper.insertIfAbsent(taskId, tagType, "SUCCESS");
        }

        final int threads = 4;
        final List<Map<String, Object>> results =
                Collections.synchronizedList(new ArrayList<Map<String, Object>>());
        final List<Throwable> errors = Collections.synchronizedList(new ArrayList<Throwable>());
        final CyclicBarrier start = new CyclicBarrier(threads);
        List<Thread> workers = new ArrayList<Thread>();
        for (int i = 0; i < threads; i++) {
            workers.add(new Thread(() -> {
                try (SqlSession own = sqlSessionFactory.openSession()) {   // 手动提交边界（模拟 @Transactional）
                    await(start);
                    AutoPublishService service = new AutoPublishService(
                            own.getMapper(ImportTaskMapper.class), own.getMapper(AiTaggingTaskMapper.class),
                            own.getMapper(RawRecruitmentRecordMapper.class), CLOCK, QueryResultCacheStub.empty());
                    results.add(service.tryPublish(taskId));
                    own.commit();
                } catch (Throwable t) {
                    errors.add(t);
                }
            }));
        }
        for (Thread worker : workers) {
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join(30000);
        }

        assertThat(errors).isEmpty();
        assertThat(results).hasSize(threads);
        long publishCount = 0;
        for (Map<String, Object> result : results) {
            if (Boolean.TRUE.equals(result.get("published"))) {
                publishCount++;
            } else {
                // 败方/重复回调幂等返回既有结果（AC-45），不伪装失败
                assertThat(result.get("taskStatus")).isEqualTo("COMPLETED");
            }
        }
        assertThat(publishCount).as("并发完成回调最多发布一次（INV-17）").isEqualTo(1);
        // 不部分发布（AC-36/AC-42）：任务已完成 ⇔ 全部有效记录转正，重复/废弃不转正
        assertThat(queryTaskStatus(taskId)).isEqualTo("COMPLETED");
        assertThat(queryFormalFlag(valid1)).isEqualTo(1);
        assertThat(queryFormalFlag(valid2)).isEqualTo(1);
        assertThat(queryFormalFlag(duplicate)).isZero();
        assertThat(queryFormalFlag(discarded)).isZero();
        // 不重复导入：记录行数不变
        assertThat(countRecords(taskId)).isEqualTo(4);
    }

    // ================= 标签合并重试幂等（AC-46/INV-18，plan.md#2.7 按 mergeId 幂等） =================

    @Test
    @DisplayName("[AC-46][INV-18][plan.md#2.7] 合并重试幂等：重试不重复迁移课程关联、不重复停用源标签、审计仅一条")
    void tagMergeRetry_shouldNotRepeatMigrationOrDeactivation() throws Exception {
        long source = createTag("SpringBoot", "AI 工程");
        long target = createTag("Spring Boot 框架", "AI 工程");
        long record = seedMergeRecord();
        insertTagMapping(record, "SpringBoot", source);
        final AtomicInteger courseCalls = new AtomicInteger();
        CourseTagMergeClient client = Mockito.mock(CourseTagMergeClient.class);
        Mockito.when(client.migrateTagRelations(anyString(), any(TagMergeRequest.class)))
                .thenAnswer(invocation -> {
                    courseCalls.incrementAndGet();
                    TagMergeStepResult result = new TagMergeStepResult();
                    result.setMergeId(invocation.getArgument(0));
                    result.setMigratedCount(1);
                    return result;
                });
        // 步骤②最终提交先失败（plan.md#5.3 第②行：可重试，课程步骤不重复）
        SkillTagAdminService failingAdmin = Mockito.mock(SkillTagAdminService.class);
        Mockito.doThrow(new IllegalStateException("本地最终提交失败"))
                .when(failingAdmin).applyMergeFinalCommit(any(List.class), any(Long.class),
                        anyString(), any(Long.class));
        TagMergeService failingService = new TagMergeService(tagMergeOrderMapper, skillTagAdminMapper,
                failingAdmin, client, QueryResultCacheStub.empty());

        TagMergeOrderView failed = failingService.createMerge(mergeRequest(target, source), 66L);

        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getCourseStep()).isEqualTo("SUCCEEDED");
        assertThat(courseCalls.get()).isEqualTo(1);
        assertThat(tagStatus(source)).as("源标签最终提交前保持启用（INV-18）").isEqualTo("ACTIVE");

        // 重试同一 mergeId：课程步骤不重复，最终提交只执行一次
        SkillTagAdminService adminService = new SkillTagAdminService(skillTagAdminMapper, auditRecordMapper,
                CLOCK, QueryResultCacheStub.empty());
        TagMergeService service = new TagMergeService(tagMergeOrderMapper, skillTagAdminMapper,
                adminService, client, QueryResultCacheStub.empty());
        TagMergeOrderView retried = service.retryMerge(failed.getMergeId(), failed.getVersion(), 66L);

        assertThat(retried.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(courseCalls.get()).as("重试不重复迁移课程关联（mergeId 幂等）").isEqualTo(1);
        assertThat(tagStatus(source)).isEqualTo("DISABLED");
        assertThat(mappingTargets()).containsExactly(String.valueOf(target));
        assertThat(auditRows()).as("合并审计仅一条（不重复停用留痕）").isEqualTo(1);

        // 已成功合并单再次重试：幂等返回，不重复迁移/不重复停用
        TagMergeOrderView again = service.retryMerge(retried.getMergeId(), retried.getVersion(), 66L);
        assertThat(again.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(courseCalls.get()).isEqualTo(1);
        assertThat(auditRows()).isEqualTo(1);
        assertThat(queryLong("SELECT COUNT(*) FROM skill_tag_mapping")).isEqualTo(1L);
    }

    @Test
    @DisplayName("[INV-18][plan.md#2.7] 并发重试合并：版本 CAS 仅一次生效，不重复迁移/不重复停用，败方显式 409 或幂等返回")
    void concurrentTagMergeRetry_onlyOneExecutes() throws Exception {
        long source = createTag("Kubernetes", "基础架构与云服务");
        long target = createTag("K8s 容器编排", "基础架构与云服务");
        long record = seedMergeRecord();
        insertTagMapping(record, "Kubernetes", source);
        final AtomicInteger courseCalls = new AtomicInteger();
        CourseTagMergeClient client = Mockito.mock(CourseTagMergeClient.class);
        Mockito.when(client.migrateTagRelations(anyString(), any(TagMergeRequest.class)))
                .thenAnswer(invocation -> {
                    courseCalls.incrementAndGet();
                    throw new RemoteServiceUnavailableException("course-service", "connect timeout");
                });
        SkillTagAdminService adminService = new SkillTagAdminService(skillTagAdminMapper, auditRecordMapper,
                CLOCK, QueryResultCacheStub.empty());
        TagMergeService service = new TagMergeService(tagMergeOrderMapper, skillTagAdminMapper,
                adminService, client, QueryResultCacheStub.empty());
        TagMergeOrderView failed = service.createMerge(mergeRequest(target, source), 66L);
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(courseCalls.get()).isEqualTo(1);
        // 课程服务恢复
        Mockito.when(client.migrateTagRelations(anyString(), any(TagMergeRequest.class)))
                .thenAnswer(invocation -> {
                    courseCalls.incrementAndGet();
                    TagMergeStepResult result = new TagMergeStepResult();
                    result.setMergeId(invocation.getArgument(0));
                    result.setMigratedCount(1);
                    return result;
                });

        final int threads = 2;
        final List<TagMergeOrderView> results =
                Collections.synchronizedList(new ArrayList<TagMergeOrderView>());
        final List<Throwable> errors = Collections.synchronizedList(new ArrayList<Throwable>());
        final CyclicBarrier start = new CyclicBarrier(threads);
        List<Thread> workers = new ArrayList<Thread>();
        for (int i = 0; i < threads; i++) {
            workers.add(new Thread(() -> {
                try (SqlSession own = sqlSessionFactory.openSession()) {
                    await(start);
                    TagMergeService ownService = new TagMergeService(
                            own.getMapper(TagMergeOrderMapper.class), own.getMapper(SkillTagAdminMapper.class),
                            new SkillTagAdminService(own.getMapper(SkillTagAdminMapper.class),
                                    own.getMapper(DataAuditRecordMapper.class), CLOCK, QueryResultCacheStub.empty()),
                            client, QueryResultCacheStub.empty());
                    results.add(ownService.retryMerge(failed.getMergeId(), failed.getVersion(), 66L));
                    own.commit();
                } catch (Throwable t) {
                    errors.add(t);
                }
            }));
        }
        for (Thread worker : workers) {
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join(30000);
        }

        // 败方仅允许显式 409（版本/状态 CAS 失败），不允许其他静默错误
        assertThat(errors).allMatch(t -> t instanceof StateConflictException);
        assertThat(results).hasSize(threads - errors.size());
        // 仅一次生效（INV-18）：课程迁移 2 次=创建 1 次+重试生效 1 次；审计仅一条；最终只提交一次
        assertThat(courseCalls.get()).as("并发重试不重复迁移课程关联").isEqualTo(2);
        assertThat(auditRows()).as("不重复停用留痕").isEqualTo(1);
        assertThat(tagStatus(source)).isEqualTo("DISABLED");
        assertThat(mappingTargets()).containsExactly(String.valueOf(target));
        // 直连 JDBC 避开主会话一级缓存陈旧快照；终态由生效方置为 SUCCEEDED
        assertThat(queryOne("SELECT status FROM tag_merge_order WHERE merge_code = '"
                + failed.getMergeId() + "'")).isEqualTo("SUCCEEDED");
    }

    // ================= 夹具：任务/记录 =================

    /** 建待处理任务（pending_at = 固定时钟 - hoursBefore，AC-40 起算点） */
    private long seedPendingTask(int hoursBefore) throws Exception {
        LocalDateTime pendingAt = LocalDateTime.now(CLOCK).minusHours(hoursBefore);
        return insertTask("PENDING", pendingAt);
    }

    private long seedTaskInStatus(String status, int hoursBefore) throws Exception {
        return insertTask(status, hoursBefore <= 0 ? null : LocalDateTime.now(CLOCK).minusHours(hoursBefore));
    }

    private long insertTask(String status, LocalDateTime pendingAt) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (session_code, file_name, status) "
                            + "VALUES (?, 'jobs.csv', 'COMPLETED')", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "S" + System.nanoTime() % 10000000000L);
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    long sessionId = rs.getLong(1);
                    try (PreparedStatement ps2 = c.prepareStatement(
                            "INSERT INTO import_task (task_code, upload_session_id, file_name, status, pending_at, version) "
                                    + "VALUES (?, ?, 'jobs.csv', ?, ?, 1)", Statement.RETURN_GENERATED_KEYS)) {
                        ps2.setString(1, "T" + System.nanoTime() % 10000000000L);
                        ps2.setLong(2, sessionId);
                        ps2.setString(3, status);
                        if (pendingAt == null) {
                            ps2.setTimestamp(4, null);
                        } else {
                            ps2.setTimestamp(4, java.sql.Timestamp.valueOf(pendingAt));
                        }
                        ps2.executeUpdate();
                        try (ResultSet rs2 = ps2.getGeneratedKeys()) {
                            rs2.next();
                            return rs2.getLong(1);
                        }
                    }
                }
            }
        }
    }

    /** 暂存/原始记录（未发布暂存记录，INV-02） */
    private long seedStagedRecord(long taskId, int rowNo, String company, String position) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, jd_text, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, 'jd', 0, 0, 0)", Statement.RETURN_GENERATED_KEYS)) {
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
        }
    }

    /** 确认服务（单事务手动提交；映射缓存写入不在本竞争焦点，FieldMappingService 给 mock） */
    private static ImportConfirmationService newConfirmService(SqlSession tx) {
        ImportProperties props = new ImportProperties();
        props.setLargeFileThreshold(org.springframework.util.unit.DataSize.ofMegabytes(1));
        FileStorage storage = mock(FileStorage.class);
        when(storage.openMerged(anyString())).thenAnswer(
                inv -> new ByteArrayInputStream(CSV.getBytes(StandardCharsets.UTF_8)));
        return new ImportConfirmationService(
                tx.getMapper(ImportTaskMapper.class), tx.getMapper(RawRecruitmentRecordMapper.class),
                tx.getMapper(UploadMapper.class), storage, props,
                mock(FieldMappingService.class), CLOCK);
    }

    private static List<ImportMappingItem> manualItems() {
        return Arrays.asList(mapped("公司名称", "company_name"),
                mapped("岗位名称", "position_name"),
                mapped("待遇", "salary_text"),
                mapped("发布时间", "publish_time"));
    }

    private static ImportMappingItem mapped(String sourceHeader, String systemField) {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader(sourceHeader);
        item.setSystemField(systemField);
        item.setMatchMethod(ImportMappingItem.MatchMethod.MANUAL);
        item.setStatus(ImportMappingItem.Status.CONFIRMED);
        return item;
    }

    // ================= 夹具：标签合并 =================

    private long createTag(String tagName, String categoryName) {
        SkillTagSaveRequest request = new SkillTagSaveRequest();
        request.setTagName(tagName);
        request.setCategoryName(categoryName);
        SkillTagAdminService adminService = new SkillTagAdminService(skillTagAdminMapper, auditRecordMapper,
                CLOCK, QueryResultCacheStub.empty());
        return Long.parseLong(adminService.createTag(request, 66L).getId());
    }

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

    private long seedMergeRecord() throws Exception {
        long taskId = insertTask("COMPLETED", null);
        return seedStagedRecord(taskId, 1, "甲公司", "Java开发");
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
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    rawTagId = rs.getLong(1);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO skill_tag_mapping (raw_tag_id, standard_tag_id, mapped_by) VALUES (?, ?, 'AI')")) {
                ps.setLong(1, rawTagId);
                ps.setLong(2, standardTagId);
                ps.executeUpdate();
            }
        }
    }

    private String tagStatus(long tagId) {
        return (String) queryOne("SELECT status FROM standard_skill_tag WHERE id = " + tagId);
    }

    private List<String> mappingTargets() {
        List<String> targets = new ArrayList<String>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT standard_tag_id FROM skill_tag_mapping ORDER BY id")) {
            while (rs.next()) {
                targets.add(String.valueOf(rs.getLong(1)));
            }
            return targets;
        } catch (Exception e) {
            throw new IllegalStateException("查询岗位映射失败", e);
        }
    }

    private long auditRows() {
        return queryLong("SELECT COUNT(*) FROM data_audit_record WHERE action = '标签合并'");
    }

    // ================= 断言查询 =================

    private List<Long> queryTimedOutIds(long taskId) {
        List<Long> ids = importTaskMapper.findPendingTimedOutIds(LocalDateTime.now(CLOCK).minusHours(2));
        session.clearCache();
        assertThat(ids).contains(taskId);
        return ids;
    }

    private static String queryTaskStatus(Long taskId) {
        Object value = queryOne("SELECT status FROM import_task WHERE id = " + taskId);
        return value == null ? null : String.valueOf(value);
    }

    private static int queryFormalFlag(long recordId) {
        Object value = queryOne("SELECT is_formal FROM raw_recruitment_record WHERE id = " + recordId);
        if (Boolean.TRUE.equals(value)) {
            return 1;
        }
        return value instanceof Number && ((Number) value).intValue() == 1 ? 1 : 0;
    }

    private static long countRecords(long taskId) {
        return queryLong("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = " + taskId);
    }

    private static long queryLong(String sql) {
        Object value = queryOne(sql);
        return value instanceof Number ? ((Number) value).longValue() : Long.parseLong(String.valueOf(value));
    }

    private static Object queryOne(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getObject(1) : null;
        } catch (Exception e) {
            throw new IllegalStateException("查询失败：" + sql, e);
        }
    }

    private static void execute(String sql) {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        } catch (Exception e) {
            throw new IllegalStateException("执行失败：" + sql, e);
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发夹具等待被中断", e);
        }
    }

    private static String dataDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "data_db" + suffix;
    }
}
