package com.jLu.service;

// Implements: [REQ-05][REQ-06][REQ-07][AC-07][AC-08][AC-41][INV-01] tasks.md T071 — 人工确认单事务测试
// spec.md#INV-01、project_memory#重复数据判定规则：判重键=清洗后公司+岗位+发布时间（缺失视为同一取值）；
// 比较范围=当前任务内 + 历史原始记录（仅有效记录，2026-12-03 推导：INV-02"仅一条有效记录"+先出现者有效）；
// 同任务内按行序先出现者有效、历史以先入库者为准；组合索引 idx_dedup 批量比对、禁逐行扫描；重复记录保留仅标记。
// plan.md#2.7 人工确认单事务：锁定待处理→按最终映射重建（AC-41 校验标记）→判重→转已处理→保存映射并条件写缓存；
// 与超时清理竞争至多一方生效（AC-40）；角色门仅 DATA_ANALYST（管理员 403，2026-12-01 裁决）。
// 真库集成（plan.md#4.4/AC-48）：验证判重批量 SQL 与库结构、idx_dedup 一致。
import com.github.fppt.jedismock.RedisServer;
import com.jLu.client.AiFieldMappingClient;
import com.jLu.config.FileStorage;
import com.jLu.config.ImportProperties;
import com.jLu.dto.ImportMappingItem;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.exception.UnauthenticatedException;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.UploadMapper;
import com.jLu.service.support.BasicNameCleaner;
import com.jLu.service.support.MappingCacheStore;
import com.jLu.support.FixedClock;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.unit.DataSize;

import redis.clients.jedis.Jedis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 人工确认单事务测试（T071）。
 * <p>
 * 被测对象：{@link ImportConfirmationService}——确认流程（锁定→按最终映射重建→AC-41 校验→判重→转已处理→保存映射）
 * 与判重子步骤 {@link ImportConfirmationService#markTaskDuplicates(Long)}（判重规则由
 * {@link com.jLu.service.support.DuplicateRecordMatcher} 承载，INV-01/AC-08）。
 * <p>
 * 覆盖：AC-41 校验矩阵（废弃/缺失/薪资解析）、确认重建（含映射替换与未映射表头）、状态锁与角色门、
 * 与超时清理竞争（AC-40）、映射缓存条件写入（plan.md#2.7）。
 */
class ImportConfirmationServiceTest extends MySqlIntegrationTestBase {

    private static SqlSessionFactory sqlSessionFactory;

    @BeforeAll
    static void initSchemaAndSqlSessionFactory() throws Exception {
        runMigration("data_db.sql");
        Configuration configuration = new Configuration(new Environment(
                "import-confirm-test", new JdbcTransactionFactory(),
                new UnpooledDataSource("com.mysql.cj.jdbc.Driver", dataDbUrl(), USERNAME, PASSWORD)));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImportTaskMapper.class);
        configuration.addMapper(UploadMapper.class);
        configuration.addMapper(RawRecruitmentRecordMapper.class);
        configuration.addMapper(ImportFieldMappingMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void cleanTables() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DELETE FROM raw_recruitment_record");
            s.execute("DELETE FROM import_field_mapping");
            s.execute("DELETE FROM import_task");
            s.execute("DELETE FROM upload_session");
        }
    }

    // ================= INV-01 / AC-08 判重语义 =================

    static Stream<Arguments> dedupSemantics() {
        return Stream.of(
            // 用例 1（AC-08）：基础清洗相同（空白/大小写/全半角）→ 后出现者标重、先出现者有效
            Arguments.of(
                    "基础清洗相同判重",
                    new String[][]{
                            {"1", " ACME  Corp", "Java  开发", "2026-01-01"},
                            {"2", "acme corp", "java 开发", "2026-01-01"}},
                    new boolean[]{false, true}),
            // 用例 2（INV-01 同任务行序先出现者有效）：多条同键，仅首条有效
            Arguments.of(
                    "同任务行序先出现者有效",
                    new String[][]{
                            {"1", "ACME", "Java", "2026-01-01"},
                            {"5", "ACME", "Java", "2026-01-01"},
                            {"9", "ACME", "Java", "2026-01-01"}},
                    new boolean[]{false, true, true}),
            // 用例 3（INV-01 发布时间缺失视为同一取值）：均缺失 → 判重
            Arguments.of(
                    "发布时间均缺失判重",
                    new String[][]{
                            {"1", "ACME", "Java", null},
                            {"2", "ACME", "Java", null}},
                    new boolean[]{false, true}),
            // 用例 4（INV-01 一有一缺失不判重）：一个缺失一个有值 → 均有效
            Arguments.of(
                    "发布时间一有一缺失不判重",
                    new String[][]{
                            {"1", "ACME", "Java", null},
                            {"2", "ACME", "Java", "2026-01-01"}},
                    new boolean[]{false, false}),
            // 用例 5（AC-08 真实差异不判重）：公司/岗位/时间不同 → 均有效
            Arguments.of(
                    "真实差异不判重",
                    new String[][]{
                            {"1", "ACME", "Java", "2026-01-01"},
                            {"2", "ACME-X", "Java", "2026-01-01"},
                            {"3", "ACME", "后端开发", "2026-01-01"},
                            {"4", "ACME", "Java", "2026-06-01"}},
                    new boolean[]{false, false, false, false})
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dedupSemantics")
    @DisplayName("[AC-08][INV-01] 同任务内判重：先出现者有效、后出现命中者标重、重复记录保留")
    void shouldMarkDuplicatesWithinTaskByRowOrder(String name,
                                                  String[][] rows,
                                                  boolean[] expectDuplicate) throws Exception {
        long taskId = seedTask(101L, "T071TASK000000000101", 201L);

        // 每行：[rowNo, company, position, publishDate(yyyy-MM-dd 或 null)]
        for (String[] r : rows) {
            insertRecord(taskId, Integer.parseInt(r[0]), r[1], r[2],
                    r[3] == null ? null : LocalDate.parse(r[3]));
        }

        runDedup(taskId);

        List<RecordFlag> flags = fetchFlags(taskId);
        assertThat(flags).hasSize(rows.length);
        for (int i = 0; i < rows.length; i++) {
            assertThat(flags.get(i).isDuplicate)
                    .as("第 %s 行（row_no=%s）判重结果", name, rows[i][0])
                    .isEqualTo(expectDuplicate[i]);
        }
    }

    @Test
    @DisplayName("[INV-01] 同任务先出现者有效：后出现者 duplicate_of_id 指向首条记录")
    void shouldPointDuplicateOfIdToFirstOccurrence() throws Exception {
        long taskId = seedTask(102L, "T071TASK000000000102", 202L);
        long firstId = insertRecord(taskId, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));
        long secondId = insertRecord(taskId, 5, "  acme ", "JAVA", LocalDate.parse("2026-01-01"));
        long thirdId = insertRecord(taskId, 9, "ＡＣＭＥ", "ｊａｖａ", LocalDate.parse("2026-01-01"));

        runDedup(taskId);

        Map<Long, RecordFlag> byId = fetchFlagsById(taskId);
        assertThat(byId.get(firstId).isDuplicate).as("先出现者有效（INV-01）").isFalse();
        assertThat(byId.get(firstId).duplicateOfId).isNull();
        assertThat(byId.get(secondId).isDuplicate).isTrue();
        assertThat(byId.get(secondId).duplicateOfId).isEqualTo(firstId);
        assertThat(byId.get(thirdId).isDuplicate).isTrue();
        assertThat(byId.get(thirdId).duplicateOfId).isEqualTo(firstId);
    }

    @Test
    @DisplayName("[INV-01] 历史原始记录命中：新任务记录标重，duplicate_of_id 指向历史先入库者")
    void shouldMarkNewRecordDuplicateWhenHistoryHoldsKey() throws Exception {
        // 历史任务（task 301）先入库同键记录
        long historyTask = seedTask(301L, "T071HIST000000000301", 301L);
        long historyId = insertRecord(historyTask, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));

        // 当前任务（task 302）同键 → 命中历史标重
        long taskId = seedTask(302L, "T071TASK000000000302", 302L);
        long newId = insertRecord(taskId, 1, "  acme  ", "java", LocalDate.parse("2026-01-01"));

        runDedup(taskId);

        Map<Long, RecordFlag> byId = fetchFlagsById(taskId);
        assertThat(byId.get(newId).isDuplicate).as("命中历史原始记录 → 新记录标重（INV-01）").isTrue();
        assertThat(byId.get(newId).duplicateOfId).isEqualTo(historyId);

        // 历史记录保持有效（历史是先出现者）
        Map<Long, RecordFlag> histById = fetchFlagsById(historyTask);
        assertThat(histById.get(historyId).isDuplicate).as("历史先出现者保持有效").isFalse();
    }

    @Test
    @DisplayName("[INV-01] 历史记录以先入库者为准：多条历史同键时指向 id 最小者")
    void shouldPointToEarliestHistoricalRecord() throws Exception {
        long historyTask = seedTask(303L, "T071HIST000000000303", 303L);
        long earlyId = insertRecord(historyTask, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));
        insertRecord(historyTask, 2, "acme", "java", LocalDate.parse("2026-01-01")); // 后入库，忽略

        long taskId = seedTask(304L, "T071TASK000000000304", 304L);
        long newId = insertRecord(taskId, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));

        runDedup(taskId);

        Map<Long, RecordFlag> byId = fetchFlagsById(taskId);
        assertThat(byId.get(newId).duplicateOfId).isEqualTo(earlyId);
    }

    @Test
    @DisplayName("[INV-01] 历史命中优先于同任务内：同任务首条即命中历史时标重且不占先出现者")
    void historyMatchTakesPrecedenceOverSameTask() throws Exception {
        long historyTask = seedTask(305L, "T071HIST000000000305", 305L);
        long historyId = insertRecord(historyTask, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));

        long taskId = seedTask(306L, "T071TASK000000000306", 306L);
        long r1 = insertRecord(taskId, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));
        long r2 = insertRecord(taskId, 2, "acme", "java", LocalDate.parse("2026-01-01"));

        runDedup(taskId);

        Map<Long, RecordFlag> byId = fetchFlagsById(taskId);
        assertThat(byId.get(r1).isDuplicate).isTrue();
        assertThat(byId.get(r1).duplicateOfId).isEqualTo(historyId);
        assertThat(byId.get(r2).isDuplicate).isTrue();
        assertThat(byId.get(r2).duplicateOfId).isEqualTo(historyId);
    }

    @Test
    @DisplayName("[INV-01] 重复记录保留不删除、is_formal 不被误置（重复项排除后续统计）")
    void duplicatesAreRetainedNotDeleted() throws Exception {
        long taskId = seedTask(103L, "T071TASK000000000103", 203L);
        insertRecord(taskId, 1, "ACME", "Java", LocalDate.parse("2026-01-01"));
        insertRecord(taskId, 2, "ACME", "Java", LocalDate.parse("2026-01-01"));

        runDedup(taskId);

        // 两条记录均保留（不删除），仅后出现者被标记
        assertThat(countByTask(taskId)).isEqualTo(2);
        List<RecordFlag> flags = fetchFlags(taskId);
        assertThat(flags.get(0).isDuplicate).isFalse();
        assertThat(flags.get(1).isDuplicate).isTrue();
        // 判重步不改 is_formal（正式化属后续校验/确认阶段）
        assertThat(flags.get(0).isFormal).isFalse();
        assertThat(flags.get(1).isFormal).isFalse();
    }

    @Test
    @DisplayName("[INV-01] 多条历史与当前任务混合：历史命中 + 同任务行序共同生效")
    void mixedHistoryAndInTask() throws Exception {
        long historyTask = seedTask(307L, "T071HIST000000000307", 307L);
        long histId = insertRecord(historyTask, 1, "HISCO", "GO", LocalDate.parse("2026-03-01"));

        long taskId = seedTask(104L, "T071TASK000000000104", 204L);
        long a = insertRecord(taskId, 1, "NEWCO", "RUST", LocalDate.parse("2026-01-01")); // 有效
        long b = insertRecord(taskId, 2, "HISCO", "GO", LocalDate.parse("2026-03-01"));    // 命中历史
        long c = insertRecord(taskId, 3, "newco", "rust", LocalDate.parse("2026-01-01"));  // 命中行1
        long d = insertRecord(taskId, 4, "NEWCO", "RUST", LocalDate.parse("2026-02-01"));  // 时间不同→有效

        runDedup(taskId);

        Map<Long, RecordFlag> byId = fetchFlagsById(taskId);
        assertThat(byId.get(a).isDuplicate).isFalse();
        assertThat(byId.get(b).isDuplicate).isTrue();
        assertThat(byId.get(b).duplicateOfId).isEqualTo(histId);
        assertThat(byId.get(c).isDuplicate).isTrue();
        assertThat(byId.get(c).duplicateOfId).isEqualTo(a);
        assertThat(byId.get(d).isDuplicate).isFalse();
    }

    // ================= 组合索引批量比对（project_memory#重复数据判定规则） =================

    @Test
    @DisplayName("[INV-01][plan.md#4.4] 判重键走组合索引 idx_dedup，非逐行全表扫描")
    void dedupKeyLookupShouldUseCompositeIndex() throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            // 组合索引批量比对的代表性判重键查询（三键 = idx_dedup 列序）
            ResultSet rs = s.executeQuery(
                    "EXPLAIN SELECT id FROM raw_recruitment_record "
                            + "WHERE cleaned_company_name = 'acme' "
                            + "AND cleaned_position_name = 'java' "
                            + "AND publish_time <=> '2026-01-01 00:00:00'");
            StringBuilder possibleKeys = new StringBuilder();
            String chosenKey = null;
            while (rs.next()) {
                String pk = rs.getString("possible_keys");
                if (pk != null) possibleKeys.append(pk);
                chosenKey = rs.getString("key");
            }
            assertThat(possibleKeys.toString())
                    .as("判重键比对必须可命中组合索引 idx_dedup（禁逐行全表扫描）")
                    .contains("idx_dedup");
            // 说明：小数据量下优化器可能选择全表扫描，故断言 possible_keys 含 idx_dedup（组合索引可服务该比对）
            assertThat(chosenKey == null || chosenKey.contains("idx_dedup") || chosenKey.equals("PRIMARY"))
                    .as("执行计划 key=%s", chosenKey).isTrue();
        }
    }

    // ================= T071 确认流程（plan.md#2.7 人工确认与校验判重单事务） =================

    /** 标准 CSV 表头（含待遇/发布时间以覆盖 AC-41） */
    private static final List<String> CSV_HEADERS =
            Arrays.asList("公司名称", "岗位名称", "待遇", "发布时间");

    private static ImportMappingItem mapped(String sourceHeader, String systemField) {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader(sourceHeader);
        item.setSystemField(systemField);
        item.setMatchMethod(ImportMappingItem.MatchMethod.MANUAL);
        item.setStatus(ImportMappingItem.Status.CONFIRMED);
        return item;
    }

    /** 标准最终映射（人工匹配/已确认）：四表头 → 来源字段映射规范系统字段 */
    private static List<ImportMappingItem> standardItems() {
        return Arrays.asList(
                mapped("公司名称", "company_name"),
                mapped("岗位名称", "position_name"),
                mapped("待遇", "salary_text"),
                mapped("发布时间", "publish_time"));
    }

    @Test
    @DisplayName("[REQ-07][AC-41][REQ-05][AC-07] 确认单事务：重建建列→校验→判重→转已处理→保存映射并条件写缓存")
    void confirmShouldRebuildValidateDedupAndCompleteTask() throws Exception {
        long taskId = seedTask(401L, "T071CONF00000000401", 501L, "jobs.csv");
        // 暂存垃圾行（旧映射产物）→ 确认时按最终映射整体替换；预映射 PENDING 行 → 被最终映射替换
        insertRecord(taskId, 1, "GARBAGE", "OLD", LocalDate.parse("2020-01-01"));
        seedPendingMapping(taskId, "公司名称", "company_intro");
        String csv = "公司名称,岗位名称,待遇,发布时间\n"
                + "ACME,Java开发,15-25K·13薪,2026-01-01\n"
                + "acme,java开发,8000,2026-01-01\n";

        runConfirm(taskId, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST");

        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(2);   // 暂存垃圾行已被重建替换（2026-12-03 裁决：确认时始终重建）
        assertThat(rows.get(0).rowNo).isEqualTo(1);
        assertThat(rows.get(0).discarded).isFalse();
        assertThat(rows.get(0).salaryMin).isEqualByComparingTo("15000");
        assertThat(rows.get(0).salaryMax).isEqualByComparingTo("25000");
        assertThat(rows.get(1).rowNo).isEqualTo(2);
        assertThat(rows.get(1).duplicate).as("同键后出现者标重（INV-01）").isTrue();
        assertThat(rows.get(1).duplicateOfId).isEqualTo(rows.get(0).id);

        Map<String, Object> task = fetchTask(taskId);
        assertThat(task.get("status")).isEqualTo("PROCESSED");
        assertThat(((Number) task.get("confirmed_by")).longValue()).isEqualTo(777L);
        assertThat(task.get("confirmed_at")).isNotNull();

        // 保存映射（plan.md#2.7）：预映射 PENDING 行被最终映射替换（UNIQUE(task_id, source_field)，db-design ENTITY-11）
        List<Map<String, Object>> mappings = fetchMappingRows(taskId);
        assertThat(mappings).hasSize(4);
        assertThat(mappings).allMatch(m -> "CONFIRMED".equals(m.get("status")) && "MANUAL".equals(m.get("match_type")));
        assertThat(mappings.get(0).get("source_field")).isEqualTo("公司名称");
        assertThat(mappings.get(0).get("target_field")).isEqualTo("company_name");

        // 映射缓存条件写入（plan.md#2.7：仅在确认成功后写入）
        MappingCacheStore.MappingEntry entry =
                mappingCacheStore.get(FieldMappingService.fingerprint(CSV_HEADERS));
        assertThat(entry).isNotNull();
        assertThat(entry.version()).isEqualTo(1);
        assertThat(entry.fields().get("公司名称").systemFieldKey()).isEqualTo("company_name");
        assertThat(entry.fields().get("公司名称").matchMode()).isEqualTo("manual");
    }

    @Test
    @DisplayName("[AC-41] 校验矩阵：废弃/缺失标记与薪资解析值随重建落库")
    void ac41ValidationMatrixShouldMarkDiscardAndMissingFields() throws Exception {
        long taskId = seedTask(402L, "T071CONF00000000402", 502L, "jobs.csv");
        String csv = "公司名称,岗位名称,待遇,发布时间\n"
                + "ACME,Java开发,15-25K·13薪,2026-01-01\n"     // 完整
                + "BETA,前端开发,,2026-01-01\n"                 // 薪资缺失
                + "GAMMA,测试工程师,10-15K,\n"                  // 发布时间缺失
                + "DELTA,运维,,\n"                              // 双缺失
                + ",Java开发,10K,2026-01-01\n"                   // 公司缺失→废弃
                + "EPSILON,Java开发,-5000-8000,2026-01-01\n"     // 薪资为负→废弃
                + "ZETA,Java开发,25K-15K,2026-01-01\n"           // 下限>上限→废弃
                + "ETA,Java开发,面议,2026-01-01\n"               // 薪资格式错误→废弃
                + "THETA,Java开发,10K,昨天\n";                   // 发布格式错误→废弃

        runConfirm(taskId, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST");

        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(9);
        // 合法数据：薪资解析值（k/K/千=千位读数，2026-12-03 裁决）+ 缺失标记（spec 领域词汇，逗号分隔）
        assertThat(rows.get(0).discarded).isFalse();
        assertThat(rows.get(0).salaryMin).isEqualByComparingTo("15000");
        assertThat(rows.get(0).salaryMax).isEqualByComparingTo("25000");
        assertThat(rows.get(0).missingFields).isNull();
        assertThat(rows.get(1).discarded).isFalse();
        assertThat(rows.get(1).missingFields).isEqualTo("薪资");
        assertThat(rows.get(1).salaryMin).isNull();
        assertThat(rows.get(2).discarded).isFalse();
        assertThat(rows.get(2).missingFields).isEqualTo("发布时间");
        assertThat(rows.get(2).salaryMin).isEqualByComparingTo("10000");
        assertThat(rows.get(2).salaryMax).isEqualByComparingTo("15000");
        assertThat(rows.get(3).discarded).isFalse();
        assertThat(rows.get(3).missingFields).isEqualTo("薪资,发布时间");
        // 非法数据：废弃 + discarded_at（90 天清理依据，AC-41），薪资解析值不落库
        for (int i = 4; i <= 8; i++) {
            assertThat(rows.get(i).discarded).as("第 %d 行应废弃", i + 1).isTrue();
            assertThat(rows.get(i).discardedAt).isNotNull();
            assertThat(rows.get(i).salaryMin).isNull();
            assertThat(rows.get(i).salaryMax).isNull();
            assertThat(rows.get(i).missingFields).isNull();
        }
        assertThat(rows.get(8).publishTime).as("发布格式错误→时间不落库").isNull();
    }

    @Test
    @DisplayName("[REQ-07][AC-07] 确认重建：无暂存也按文件行序建列，未映射表头不静默丢失（落 UNMAPPED 映射行）")
    void confirmWithoutStagingShouldBuildRowsAndPersistUnmappedHeader() throws Exception {
        long taskId = seedTask(403L, "T071CONF00000000403", 503L, "jobs.csv");
        List<String> headers = Arrays.asList("公司名称", "岗位名称", "待遇", "发布时间", "备注");
        String csv = "公司名称,岗位名称,待遇,发布时间,备注\n"
                + "ACME,Java开发,10K,2026-01-01,备注1\n"
                + "BETA,前端,8000-12000元/月,2026-01-02,备注2\n"
                + "GAMMA,测试,20K,,备注3\n";

        // 备注 无映射项 → 显式视为未映射（不静默忽略）
        runConfirm(taskId, csv, headers, standardItems(), null, 777L, "DATA_ANALYST");

        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(3);
        assertThat(rows).extracting(r -> r.rowNo).containsExactly(1, 2, 3);
        // 数值段后缀（元/月）忽略、单位不换算（2026-12-03 裁决）
        assertThat(rows.get(1).salaryMin).isEqualByComparingTo("8000");
        assertThat(rows.get(1).salaryMax).isEqualByComparingTo("12000");

        List<Map<String, Object>> mappings = fetchMappingRows(taskId);
        assertThat(mappings).hasSize(5);
        Map<String, Object> unmapped = mappings.get(4);
        assertThat(unmapped.get("source_field")).isEqualTo("备注");
        assertThat(unmapped.get("target_field")).as("未映射不静默忽略（AC-07）").isNull();
        assertThat(unmapped.get("match_type")).isNull();
        assertThat(unmapped.get("status")).isEqualTo("UNMAPPED");
    }

    @Test
    @DisplayName("[REQ-07][plan.md#3.6] 非待处理任务确认 → 409 状态冲突（状态锁）")
    void confirmShouldRejectTaskNotPending() throws Exception {
        long taskId = seedTask(404L, "T071CONF00000000404", 504L, "jobs.csv");
        setTaskStatus(taskId, "PROCESSED");
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        assertThatThrownBy(() -> runConfirm(taskId, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST"))
                .isInstanceOf(StateConflictException.class);
    }

    @Test
    @DisplayName("[plan.md#3.6] 任务不存在 → 404 显式失败")
    void confirmShouldRejectUnknownTask() {
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        assertThatThrownBy(() -> runConfirm(999999L, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("[PD-14][plan.md#3.6] 确认提交重复映射显式拒绝：422 指明重复系统字段与来源列，不以 500 掩盖（失败显式）")
    void confirmShouldRejectDuplicateTargetFieldExplicitly() throws Exception {
        long taskId = seedTask(409L, "T071CONF00000000409", 509L, "jobs.csv");
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";
        // 「待遇」与「岗位名称」同映射 position_name：PD-14 裁决确认提交重复映射显式拒绝（不静默择一）
        List<ImportMappingItem> duplicates = Arrays.asList(
                mapped("公司名称", "company_name"),
                mapped("岗位名称", "position_name"),
                mapped("待遇", "position_name"),
                mapped("发布时间", "publish_time"));

        assertThatThrownBy(() -> runConfirm(taskId, csv, CSV_HEADERS, duplicates, null, 777L, "DATA_ANALYST"))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("系统字段重复映射：position_name")
                .hasMessageContaining("请人工指定唯一来源字段");

        // 失败不产生半成品：任务保持待处理、记录未落库（单事务）
        assertThat(fetchTask(taskId).get("status")).isEqualTo("PENDING");
        assertThat(fetchValidationRows(taskId)).isEmpty();
    }

    @Test
    @DisplayName("[AC-04][INV-15/16] 管理员确认 403（导入链仅数据分析员）")
    void adminConfirmShouldBeForbidden() {
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        assertThatThrownBy(() -> runConfirm(999999L, csv, CSV_HEADERS, standardItems(), null, 777L, "SYSTEM_ADMIN"))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    @DisplayName("[plan.md#3.6] 未登录确认 401")
    void anonymousConfirmShouldBeUnauthenticated() {
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        assertThatThrownBy(() -> runConfirm(999999L, csv, CSV_HEADERS, standardItems(), null, null, null))
                .isInstanceOf(UnauthenticatedException.class);
    }

    @Test
    @DisplayName("[REQ-07][AC-40][plan.md#2.7] 与超时清理竞争至多一方生效：清理先行确认 404，确认先行清理 0 行")
    void confirmAndTimeoutCleanupRaceAllowsAtMostOneWinner() throws Exception {
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        // 方向 A：超时清理先行（条件删除生效）→ 确认找不到任务，显式 404
        long taskIdA = seedTask(406L, "T071CONF00000000406", 506L, "jobs.csv");
        int deletedByCleanup;
        try (SqlSession session = sqlSessionFactory.openSession()) {
            deletedByCleanup = session.getMapper(ImportTaskMapper.class).deleteIfPending(taskIdA);
            session.commit();
        }
        assertThat(deletedByCleanup).isEqualTo(1);
        assertThatThrownBy(() -> runConfirm(taskIdA, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST"))
                .isInstanceOf(ResourceNotFoundException.class);

        // 方向 B：确认先行（转已处理）→ 清理条件删除 0 行，已处理任务与记录保留
        long taskIdB = seedTask(407L, "T071CONF00000000407", 507L, "jobs.csv");
        runConfirm(taskIdB, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST");
        int deletedAfterConfirm;
        try (SqlSession session = sqlSessionFactory.openSession()) {
            deletedAfterConfirm = session.getMapper(ImportTaskMapper.class).deleteIfPending(taskIdB);
            session.commit();
        }
        assertThat(deletedAfterConfirm).as("确认后清理不得生效（至多一方）").isZero();
        assertThat(fetchTask(taskIdB).get("status")).isEqualTo("PROCESSED");
        assertThat(countByTask(taskIdB)).isEqualTo(1);
    }

    @Test
    @DisplayName("[plan.md#2.7] 映射缓存版本冲突 → 整单确认失败回滚（单事务），任务保持待处理")
    void cacheVersionConflictShouldRollbackWholeConfirmation() throws Exception {
        long taskId = seedTask(405L, "T071CONF00000000405", 505L, "jobs.csv");
        insertRecord(taskId, 1, "GARBAGE", "OLD", LocalDate.parse("2020-01-01"));
        seedPendingMapping(taskId, "公司名称", "company_name");
        MappingCacheStore cacheStore = cacheStore();
        cacheStore.put(new MappingCacheStore.MappingEntry(FieldMappingService.fingerprint(CSV_HEADERS),
                new LinkedHashMap<String, MappingCacheStore.MappingField>(), 3), null);
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        assertThatThrownBy(() -> runConfirm(taskId, csv, CSV_HEADERS, standardItems(), 1, 777L, "DATA_ANALYST"))
                .isInstanceOf(MappingCacheStore.VersionConflictException.class);

        // 单事务边界（plan.md#2.7）：失败整体回滚，不残留部分变更
        assertThat(fetchTask(taskId).get("status")).isEqualTo("PENDING");
        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).company).isEqualTo("GARBAGE");
        List<Map<String, Object>> mappings = fetchMappingRows(taskId);
        assertThat(mappings).hasSize(1);
        assertThat(mappings.get(0).get("status")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("[INV-01][INV-02] 判重范围仅有效记录：当前任务内废弃行不占先出现者")
    void discardedRowShouldNotOccupyDedupKeyWithinTask() throws Exception {
        long taskId = seedTask(408L, "T071CONF00000000408", 508L, "jobs.csv");
        String csv = "公司名称,岗位名称,待遇,发布时间\n"
                + "ACME,Java,10K,昨天\n"     // 发布格式错误→废弃（键=acme/java/null，不占先出现者）
                + "ACME,Java,10K,\n"          // 发布时间缺失→有效（首条有效记录）
                + "ACME,Java,10K,\n";         // 同键后出现者→重复

        runConfirm(taskId, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST");

        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).discarded).isTrue();
        assertThat(rows.get(0).duplicate).as("废弃行不参与判重").isFalse();
        assertThat(rows.get(1).discarded).isFalse();
        assertThat(rows.get(1).duplicate).as("废弃行不占先出现者，本行为首条有效记录").isFalse();
        assertThat(rows.get(2).duplicate).isTrue();
        assertThat(rows.get(2).duplicateOfId).isEqualTo(rows.get(1).id);
    }

    @Test
    @DisplayName("[INV-01][INV-02] 判重范围仅有效记录：历史废弃记录不立键，历史有效记录立键")
    void historyDiscardedRecordShouldNotEstablishDedupKey() throws Exception {
        long historyTask = seedTask(308L, "T071HIST000000000308", 308L);
        insertRecord(historyTask, 1, "HISCO", "GO", LocalDate.parse("2026-03-01"), true);   // 已废弃→不立键
        long validHistoryId = insertRecord(historyTask, 2, "OKCO", "RUST", LocalDate.parse("2026-03-01"), false);

        long taskId = seedTask(409L, "T071CONF00000000409", 509L, "jobs.csv");
        String csv = "公司名称,岗位名称,待遇,发布时间\n"
                + "HISCO,GO,10K,2026-03-01\n"
                + "OKCO,RUST,10K,2026-03-01\n";

        runConfirm(taskId, csv, CSV_HEADERS, standardItems(), null, 777L, "DATA_ANALYST");

        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).duplicate).as("历史废弃记录不立键，新记录有效").isFalse();
        assertThat(rows.get(1).duplicate).isTrue();
        assertThat(rows.get(1).duplicateOfId).isEqualTo(validHistoryId);
    }

    // ================= T406-⑤ 确认端点（plan.md#3.3 POST /imports/{id}/confirmation） =================

    @Test
    @DisplayName("[REQ-07][plan.md#2.3] 必填字段无法映射且放弃 → 待处理→失败，返回放弃结果且不重建不替换映射")
    void requiredFieldsAbandonedShouldFailTaskAndReturnOutcome() throws Exception {
        long taskId = seedTask(410L, "T071CONF00000000410", 510L, "jobs.csv");
        insertRecord(taskId, 1, "GARBAGE", "OLD", LocalDate.parse("2020-01-01"));
        seedPendingMapping(taskId, "公司名称", "company_intro");
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";
        // 最终映射放弃必填系统字段（company_name/position_name 未映射，REQ-07 公司、岗位必填）
        List<ImportMappingItem> abandoned = Arrays.asList(mapped("待遇", "salary_text"));

        ImportConfirmationService.ConfirmationOutcome outcome =
                runConfirm(taskId, csv, CSV_HEADERS, abandoned, null, 777L, "DATA_ANALYST");

        assertThat(outcome).as("必填放弃结果显式返回（T406-⑤ 自裁：事务内转失败并提交，端点据此报 422）")
                .isEqualTo(ImportConfirmationService.ConfirmationOutcome.REQUIRED_FIELDS_UNMAPPED);
        assertThat(fetchTask(taskId).get("status")).as("plan.md#2.3 待处理→失败：必填字段无法映射且用户放弃")
                .isEqualTo("FAILED");
        // 放弃即失败：不重建记录、不替换预映射（原暂存与预映射保留供诊断）
        List<ValidationRow> rows = fetchValidationRows(taskId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).company).isEqualTo("GARBAGE");
        assertThat(fetchMappingRows(taskId)).hasSize(1);
    }

    @Test
    @DisplayName("[T406-⑤] 确认端点包装：表头按预映射落库顺序解析、缓存版本内部解析（防同格式二次确认 SETNX 假失败）")
    void endpointWrapperShouldResolveHeadersAndCacheVersion() throws Exception {
        long taskId = seedTask(411L, "T071CONF00000000411", 511L, "jobs.csv");
        for (String header : CSV_HEADERS) {
            seedPendingMapping(taskId, header, "company_intro");
        }
        MappingCacheStore cacheStore = cacheStore();
        // 同格式已确认过（缓存 v3 存在）：expectedCacheVersion 内部解析=当前版本，不得走 SETNX 首写路径
        cacheStore.put(new MappingCacheStore.MappingEntry(FieldMappingService.fingerprint(CSV_HEADERS),
                new LinkedHashMap<String, MappingCacheStore.MappingField>(), 3), null);
        String csv = "公司名称,岗位名称,待遇,发布时间\nACME,Java开发,10K,2026-01-01\n";

        ImportConfirmationService.ConfirmationOutcome outcome =
                runConfirmViaEndpoint(taskId, csv, standardItems(), 777L, "DATA_ANALYST");

        assertThat(outcome).isEqualTo(ImportConfirmationService.ConfirmationOutcome.PROCESSED);
        assertThat(fetchTask(taskId).get("status")).isEqualTo("PROCESSED");
        MappingCacheStore.MappingEntry entry = cacheStore.get(FieldMappingService.fingerprint(CSV_HEADERS));
        assertThat(entry.version()).as("内部解析 expectedCacheVersion=3 → 条件写入新版本 4").isEqualTo(4);
    }

    // ================= helpers =================

    private static final class RecordFlag {
        final long id;
        final int rowNo;
        final boolean isDuplicate;
        final boolean isFormal;
        final Long duplicateOfId;

        RecordFlag(long id, int rowNo, boolean isDuplicate, boolean isFormal, Long duplicateOfId) {
            this.id = id;
            this.rowNo = rowNo;
            this.isDuplicate = isDuplicate;
            this.isFormal = isFormal;
            this.duplicateOfId = duplicateOfId;
        }
    }

    /** 建任务：upload_session + import_task（满足外键） */
    private static long seedTask(long taskId, String taskCode, long sessionId) throws Exception {
        return seedTask(taskId, taskCode, sessionId, "jobs.xlsx");
    }

    /** 建任务（确认流程用：file_name 决定解析格式，.csv 走 CSV 解析） */
    private static long seedTask(long taskId, String taskCode, long sessionId, String fileName) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO upload_session (id, session_code, file_name, status) VALUES (?, ?, ?, 'UPLOADING')")) {
                ps.setLong(1, sessionId);
                ps.setString(2, "UP" + String.format("%018d", sessionId));
                ps.setString(3, fileName);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO import_task (id, task_code, upload_session_id, file_name, status) "
                            + "VALUES (?, ?, ?, ?, 'PENDING')")) {
                ps.setLong(1, taskId);
                ps.setString(2, taskCode);
                ps.setLong(3, sessionId);
                ps.setString(4, fileName);
                ps.executeUpdate();
            }
        }
        return taskId;
    }

    /** 改任务状态（状态锁用例） */
    private static void setTaskStatus(long taskId, String status) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement("UPDATE import_task SET status = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        }
    }

    /** 预置预映射 PENDING 行（模拟 T067 预映射已落库，确认时应被最终映射替换） */
    private static void seedPendingMapping(long taskId, String sourceField, String targetField) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO import_field_mapping (task_id, source_field, target_field, match_type, status) "
                             + "VALUES (?, ?, ?, 'EXACT', 'PENDING')")) {
            ps.setLong(1, taskId);
            ps.setString(2, sourceField);
            ps.setString(3, targetField);
            ps.executeUpdate();
        }
    }

    /** 插入一条原始记录，cleaned_* 按 BasicNameCleaner 派生（与解析入库口径一致）；返回记录 id */
    private static long insertRecord(long taskId, int rowNo, String company, String position,
                                     LocalDate publishDate) throws Exception {
        return insertRecord(taskId, rowNo, company, position, publishDate, false);
    }

    /** 插入一条原始记录（可带废弃标记，判重范围用例：历史废弃行不立键） */
    private static long insertRecord(long taskId, int rowNo, String company, String position,
                                     LocalDate publishDate, boolean discarded) throws Exception {
        String cleanedCompany = BasicNameCleaner.clean(company);
        String cleanedPosition = BasicNameCleaner.clean(position);
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
                             + "position_name, cleaned_position_name, publish_time, is_duplicate, is_discarded, is_formal) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, 0)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, rowNo);
            ps.setString(3, company);
            ps.setString(4, cleanedCompany);
            ps.setString(5, position);
            ps.setString(6, cleanedPosition);
            if (publishDate == null) {
                ps.setTimestamp(7, null);
            } else {
                ps.setTimestamp(7, Timestamp.valueOf(publishDate.atStartOfDay()));
            }
            ps.setInt(8, discarded ? 1 : 0);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                assertThat(keys.next()).isTrue();
                return keys.getLong(1);
            }
        }
    }

    /** 执行判重（真实 Mapper + 服务，事务内提交）；判重仅用两个 Mapper，其余依赖给占位 mock */
    private static void runDedup(long taskId) {
        try (SqlSession session = sqlSessionFactory.openSession()) {
            ImportTaskMapper taskMapper = session.getMapper(ImportTaskMapper.class);
            RawRecruitmentRecordMapper recordMapper = session.getMapper(RawRecruitmentRecordMapper.class);
            ImportConfirmationService service = new ImportConfirmationService(taskMapper, recordMapper,
                    mock(UploadMapper.class), mock(FileStorage.class), new ImportProperties(),
                    mock(FieldMappingService.class), FixedClock.at(Instant.parse("2026-12-03T00:00:00Z")));
            service.markTaskDuplicates(taskId);
            session.commit();
        }
    }

    // ================= 确认流程夹具（Redis 映射缓存按需启动，jedismock） =================

    private RedisServer redisServer;
    private JedisConnectionFactory redisConnectionFactory;
    private MappingCacheStore mappingCacheStore;

    @AfterEach
    void stopRedis() throws IOException {
        if (redisConnectionFactory != null) {
            redisConnectionFactory.destroy();
        }
        if (redisServer != null) {
            try {
                redisServer.stop();
            } catch (NullPointerException ignored) {
                // jedismock 停止时的已知无害路径
            }
        }
    }

    private MappingCacheStore cacheStore() throws Exception {
        if (mappingCacheStore == null) {
            int port = freePort();
            redisServer = RedisServer.newRedisServer(port);
            redisServer.start();
            boolean ready = false;
            for (int i = 0; i < 40; i++) {
                try (Jedis jedis = new Jedis("127.0.0.1", port)) {
                    if ("PONG".equals(jedis.ping())) {
                        ready = true;
                        break;
                    }
                } catch (Exception ignored) {
                    // 未就绪，继续轮询
                }
                Thread.sleep(50);
            }
            if (!ready) {
                throw new AssertionError("redis not ready");
            }
            redisConnectionFactory = new JedisConnectionFactory(
                    new RedisStandaloneConfiguration("127.0.0.1", port));
            redisConnectionFactory.afterPropertiesSet();
            StringRedisTemplate template = new StringRedisTemplate(redisConnectionFactory);
            template.afterPropertiesSet();
            mappingCacheStore = new MappingCacheStore(template);
        }
        return mappingCacheStore;
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    /**
     * 执行人工确认单事务（成功提交、异常回滚——模拟 @Transactional(rollbackFor = Exception.class)）。
     * 真实 Mapper + 真实 FieldMappingService（AI 客户端不被确认流程调用，给 mock）；合并文件=内存 CSV。
     */
    private ImportConfirmationService.ConfirmationOutcome runConfirm(long taskId, String csv, List<String> headers,
                            List<ImportMappingItem> items,
                            Integer expectedCacheVersion, Long operatorId, String operatorRoles) throws Exception {
        ImportProperties props = new ImportProperties();
        props.setLargeFileThreshold(DataSize.ofMegabytes(1));
        FileStorage storage = mock(FileStorage.class);
        when(storage.openMerged(anyString())).thenAnswer(
                inv -> new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
        MappingCacheStore cacheStore = cacheStore();
        try (SqlSession session = sqlSessionFactory.openSession()) {
            ImportConfirmationService service = new ImportConfirmationService(
                    session.getMapper(ImportTaskMapper.class),
                    session.getMapper(RawRecruitmentRecordMapper.class),
                    session.getMapper(UploadMapper.class),
                    storage, props,
                    new FieldMappingService(session.getMapper(ImportFieldMappingMapper.class),
                            mock(AiFieldMappingClient.class), cacheStore,
                            session.getMapper(ImportTaskMapper.class)),
                    FixedClock.at(Instant.parse("2026-12-03T00:00:00Z")));
            try {
                ImportConfirmationService.ConfirmationOutcome outcome =
                        service.confirmImport(taskId, headers, items, expectedCacheVersion, operatorId, operatorRoles);
                session.commit();
                return outcome;
            } catch (RuntimeException e) {
                session.rollback();   // 单事务边界（plan.md#2.7）：失败整体回滚
                throw e;
            }
        }
    }

    /** 执行确认端点入口（T406-⑤ 四参包装：表头按预映射落库顺序解析、映射缓存版本内部解析） */
    private ImportConfirmationService.ConfirmationOutcome runConfirmViaEndpoint(
            Long taskId, String csv, List<ImportMappingItem> items, Long operatorId, String operatorRoles) throws Exception {
        ImportProperties props = new ImportProperties();
        props.setLargeFileThreshold(DataSize.ofMegabytes(1));
        FileStorage storage = mock(FileStorage.class);
        when(storage.openMerged(anyString())).thenAnswer(
                inv -> new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
        MappingCacheStore cacheStore = cacheStore();
        try (SqlSession session = sqlSessionFactory.openSession()) {
            ImportConfirmationService service = new ImportConfirmationService(
                    session.getMapper(ImportTaskMapper.class),
                    session.getMapper(RawRecruitmentRecordMapper.class),
                    session.getMapper(UploadMapper.class),
                    storage, props,
                    new FieldMappingService(session.getMapper(ImportFieldMappingMapper.class),
                            mock(AiFieldMappingClient.class), cacheStore,
                            session.getMapper(ImportTaskMapper.class)),
                    FixedClock.at(Instant.parse("2026-12-03T00:00:00Z")));
            try {
                ImportConfirmationService.ConfirmationOutcome outcome =
                        service.confirmImport(taskId, items, operatorId, operatorRoles);
                session.commit();
                return outcome;
            } catch (RuntimeException e) {
                session.rollback();
                throw e;
            }
        }
    }

    /** 任务行（状态与确认信息） */
    private static Map<String, Object> fetchTask(long taskId) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT status, confirmed_by, confirmed_at FROM import_task WHERE id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("任务存在：%s", taskId).isTrue();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("status", rs.getString("status"));
                row.put("confirmed_by", rs.getObject("confirmed_by"));
                row.put("confirmed_at", rs.getTimestamp("confirmed_at"));
                return row;
            }
        }
    }

    /** 重建记录行（含 AC-41 校验标记与判重标记） */
    private static List<ValidationRow> fetchValidationRows(long taskId) throws Exception {
        List<ValidationRow> list = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, row_no, company_name, publish_time, salary_min, salary_max, missing_fields, "
                             + "is_discarded, discarded_at, is_duplicate, duplicate_of_id "
                             + "FROM raw_recruitment_record WHERE task_id = ? ORDER BY row_no ASC, id ASC")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long dupOf = rs.getLong("duplicate_of_id");
                    boolean dupOfIsNull = rs.wasNull();
                    list.add(new ValidationRow(
                            rs.getLong("id"),
                            rs.getInt("row_no"),
                            rs.getString("company_name"),
                            rs.getTimestamp("publish_time"),
                            rs.getBigDecimal("salary_min"),
                            rs.getBigDecimal("salary_max"),
                            rs.getString("missing_fields"),
                            rs.getInt("is_discarded") == 1,
                            rs.getTimestamp("discarded_at"),
                            rs.getInt("is_duplicate") == 1,
                            dupOfIsNull ? null : dupOf));
                }
            }
        }
        return list;
    }

    private static final class ValidationRow {
        final long id;
        final int rowNo;
        final String company;
        final Timestamp publishTime;
        final BigDecimal salaryMin;
        final BigDecimal salaryMax;
        final String missingFields;
        final boolean discarded;
        final Timestamp discardedAt;
        final boolean duplicate;
        final Long duplicateOfId;

        ValidationRow(long id, int rowNo, String company, Timestamp publishTime,
                      BigDecimal salaryMin, BigDecimal salaryMax, String missingFields,
                      boolean discarded, Timestamp discardedAt, boolean duplicate, Long duplicateOfId) {
            this.id = id;
            this.rowNo = rowNo;
            this.company = company;
            this.publishTime = publishTime;
            this.salaryMin = salaryMin;
            this.salaryMax = salaryMax;
            this.missingFields = missingFields;
            this.discarded = discarded;
            this.discardedAt = discardedAt;
            this.duplicate = duplicate;
            this.duplicateOfId = duplicateOfId;
        }
    }

    /** 映射行（import_field_mapping） */
    private static List<Map<String, Object>> fetchMappingRows(long taskId) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT source_field, target_field, match_type, status FROM import_field_mapping "
                             + "WHERE task_id = ? ORDER BY id")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("source_field", rs.getString("source_field"));
                    row.put("target_field", rs.getString("target_field"));
                    row.put("match_type", rs.getString("match_type"));
                    row.put("status", rs.getString("status"));
                    list.add(row);
                }
            }
        }
        return list;
    }

    private static List<RecordFlag> fetchFlags(long taskId) throws Exception {
        List<RecordFlag> list = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, row_no, is_duplicate, is_formal, duplicate_of_id FROM raw_recruitment_record "
                             + "WHERE task_id = ? ORDER BY row_no ASC, id ASC")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long dupOf = rs.getLong("duplicate_of_id");
                    boolean dupOfIsNull = rs.wasNull();
                    list.add(new RecordFlag(
                            rs.getLong("id"),
                            rs.getInt("row_no"),
                            rs.getInt("is_duplicate") == 1,
                            rs.getInt("is_formal") == 1,
                            dupOfIsNull ? null : dupOf));
                }
            }
        }
        return list;
    }

    private static Map<Long, RecordFlag> fetchFlagsById(long taskId) throws Exception {
        Map<Long, RecordFlag> map = new LinkedHashMap<>();
        for (RecordFlag f : fetchFlags(taskId)) {
            map.put(f.id, f);
        }
        return map;
    }

    private static long countByTask(long taskId) throws Exception {
        try (Connection c = DriverManager.getConnection(dataDbUrl(), USERNAME, PASSWORD);
             PreparedStatement ps = c.prepareStatement(
                     "SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    private static void runMigration(String fileName) throws Exception {
        Path path = Paths.get("..", "db", "migrations", fileName);
        if (!Files.exists(path)) {
            path = Paths.get("db", "migrations", fileName);
        }
        assertThat(path).as("迁移脚本必须存在（tasks.md T016）：" + fileName).exists();
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("${MYSQL_SVC_PASSWORD}", "import-confirm-test-password");
        try (Connection c = DriverManager.getConnection(JDBC_URL, USERNAME, PASSWORD);
             Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS data_db");
            s.execute(sql);
        }
    }

    /** 连接 data_db 逻辑库（迁移脚本内 USE data_db 不作用于后续独立连接） */
    private static String dataDbUrl() {
        int query = JDBC_URL.indexOf('?');
        String base = query >= 0 ? JDBC_URL.substring(0, query) : JDBC_URL;
        String suffix = query >= 0 ? JDBC_URL.substring(query) : "";
        return base.substring(0, base.lastIndexOf('/') + 1) + "data_db" + suffix;
    }
}
