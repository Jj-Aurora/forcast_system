package com.jLu.service;

// Implements: [REQ-05][AC-07][AC-44] tasks.md T067 — 字段映射服务测试（Mock AI 客户端 + Redis）
// plan.md#2.7：同格式优先查 Redis 字段映射缓存（键前缀 data:mapping:）；缓存未命中才调 AI 预映射（同步）；
// 缓存条件写入更新（确认成功后）防并发覆盖；缓存丢失/失效回退 AI 预映射路径不变
// plan.md#3.4：AI 响应词表按翻译表落库，两套词表不混用（T068）
import com.github.fppt.jedismock.RedisServer;
import com.jLu.client.AiFieldMappingClient;
import com.jLu.dto.AiFieldMappingItem;
import com.jLu.dto.FieldMappingRequest;
import com.jLu.dto.ImportMappingItem;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.service.support.MappingCacheStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.exceptions.JedisConnectionException;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.mockito.ArgumentCaptor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FieldMappingServiceTest {

    private RedisServer redisServer;
    private JedisConnectionFactory connectionFactory;
    private StringRedisTemplate template;
    private MappingCacheStore cacheStore;

    private ImportFieldMappingMapper mappingMapper;
    private AiFieldMappingClient aiClient;
    private ImportTaskMapper importTaskMapper;
    private FieldMappingService service;

    private static final List<String> HEADERS = Arrays.asList("公司名称", "职位名称", "神秘列");

    @BeforeEach
    void setUp() throws Exception {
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
            }
            Thread.sleep(50);
        }
        if (!ready) {
            throw new AssertionError("redis not ready");
        }
        connectionFactory = new JedisConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", port));
        connectionFactory.afterPropertiesSet();
        template = new StringRedisTemplate(connectionFactory);
        template.afterPropertiesSet();
        cacheStore = new MappingCacheStore(template);

        mappingMapper = mock(ImportFieldMappingMapper.class);
        aiClient = mock(AiFieldMappingClient.class);
        importTaskMapper = mock(ImportTaskMapper.class);
        service = new FieldMappingService(mappingMapper, aiClient, cacheStore, importTaskMapper);
    }

    @AfterEach
    void teardown() throws Exception {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
        if (redisServer != null) {
            try {
                redisServer.stop();
            } catch (NullPointerException ignored) {
            }
        }
    }

    private static int freePort() throws Exception {
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    // ================= 缓存优先（AC-07） =================

    @Test
    @DisplayName("[AC-07] 同格式优先命中 Redis 映射缓存，不调 AI，命中结果与 AI 一致")
    void preMap_cacheHit_shouldServeFromCacheWithoutAi() {
        Map<String, MappingCacheStore.MappingField> fields = new HashMap<>();
        fields.put("公司名称", MappingCacheStore.MappingField.complete("company_name"));
        fields.put("职位名称", MappingCacheStore.MappingField.aiSemantic("position_name", "95%"));
        fields.put("神秘列", MappingCacheStore.MappingField.unresolved());
        cacheStore.put(new MappingCacheStore.MappingEntry(
                FieldMappingService.fingerprint(HEADERS), fields, 1), null);

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

        assertThat(result.isCacheHit()).isTrue();
        assertThat(result.getDiagnostic()).isNull();
        verify(aiClient, never()).preMapFieldMappings(any(FieldMappingRequest.class));
        // 命中结果与 AI 一致：系统字段映射相同，匹配方式=缓存匹配（AC-07 五种之一）
        assertThat(result.getItems()).hasSize(3);
        assertThat(result.getItems().get(0).getSystemField()).isEqualTo("company_name");
        assertThat(result.getItems().get(0).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.CACHE);
        assertThat(result.getItems().get(1).getSystemField()).isEqualTo("position_name");
        assertThat(result.getItems().get(2).getStatus()).isEqualTo(ImportMappingItem.Status.UNMAPPED);
        List<Map<String, Object>> persisted = capturedPersistedRows();
        assertThat(persisted).hasSize(3);
        assertRow(persisted.get(0), "公司名称", "company_name", "CACHE", null, "PENDING", null);
    }

    // ================= 缓存未命中 → AI 预映射 + 翻译表（plan.md#3.4） =================

    @Test
    @DisplayName("[AC-07][plan.md#3.4] 缓存未命中调 AI 预映射，按翻译表落库且两套词表不混用")
    void preMap_cacheMiss_shouldCallAiAndTranslatePerPlan34() {
        when(aiClient.preMapFieldMappings(any(FieldMappingRequest.class))).thenReturn(Arrays.asList(
                aiItem("公司名称", "company_name", "完全匹配", "100%", "已映射"),
                aiItem("职位名称", "position_name", "AI 语义匹配", "95%", "已映射"),
                aiItem("神秘列", "无", "待确认", "-", "待映射")));

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

        // 请求契约（plan.md#3.4）：{databaseFields, headers}，databaseFields key=标准编码、value=中文名称（取值域=来源字段映射规范）
        ArgumentCaptor<FieldMappingRequest> requestCaptor = ArgumentCaptor.forClass(FieldMappingRequest.class);
        verify(aiClient).preMapFieldMappings(requestCaptor.capture());
        FieldMappingRequest request = requestCaptor.getValue();
        assertThat(request.getHeaders()).isEqualTo(HEADERS);
        assertThat(request.getDatabaseFields())
                .containsEntry("company_name", "公司名称")
                .containsEntry("position_name", "岗位")
                .containsEntry("publish_time", "发布日期")
                .containsEntry("salary_text", "待遇")
                .containsEntry("education", "学历要求")
                .containsEntry("experience", "工作年限");

        assertThat(result.isCacheHit()).isFalse();
        assertThat(result.getDiagnostic()).isNull();
        assertThat(result.getItems()).hasSize(3);
        // 翻译表：完全匹配→EXACT+待确认；AI 语义匹配→AI_SEMANTIC+confidence=level；待确认→无匹配+未映射
        assertThat(result.getItems().get(0).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.EXACT);
        assertThat(result.getItems().get(0).getStatus()).isEqualTo(ImportMappingItem.Status.PENDING_CONFIRMATION);
        assertThat(result.getItems().get(1).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.AI_SEMANTIC);
        assertThat(result.getItems().get(1).getStatus()).isEqualTo(ImportMappingItem.Status.PENDING_CONFIRMATION);
        assertThat(result.getItems().get(2).getMatchMethod()).isNull();
        assertThat(result.getItems().get(2).getStatus()).isEqualTo(ImportMappingItem.Status.UNMAPPED);
        // 库内词表（db-design ENUM）：PENDING/UNMAPPED、EXACT/AI_SEMANTIC/NULL
        List<Map<String, Object>> persisted = capturedPersistedRows();
        assertThat(persisted).hasSize(3);
        assertRow(persisted.get(0), "公司名称", "company_name", "EXACT", null, "PENDING", null);
        assertRow(persisted.get(1), "职位名称", "position_name", "AI_SEMANTIC", new BigDecimal("95.00"), "PENDING", null);
        assertRow(persisted.get(2), "神秘列", null, null, null, "UNMAPPED", null);
    }

    @Test
    @DisplayName("[plan.md#3.4] 确认结果落库：DICTIONARY→DICT、PENDING_CONFIRMATION→PENDING（两套词表不混用）")
    void confirmedMappings_shouldPersistWithDbVocabulary() {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader("经验");
        item.setSystemField("experience");
        item.setMatchMethod(ImportMappingItem.MatchMethod.DICTIONARY);
        item.setStatus(ImportMappingItem.Status.CONFIRMED);

        service.saveConfirmedMappings(11L, Collections.singletonList("经验"),
                Collections.singletonList(item), null);

        List<Map<String, Object>> persisted = capturedPersistedRows();
        assertThat(persisted).hasSize(1);
        assertRow(persisted.get(0), "经验", "experience", "DICT", null, "CONFIRMED", null);
    }

    // ================= 落库原子性（REQ-05：部分行中间态不得对读者可见） =================

    @Test
    @DisplayName("[REQ-05] 预映射行原子落库：单条批量语句一次写入全部行，禁止逐条落库产生部分行中间态（2026-12-12 表头丢失竞态）")
    void preMap_shouldPersistAllRowsInSingleAtomicBatch() {
        when(aiClient.preMapFieldMappings(any(FieldMappingRequest.class))).thenReturn(Arrays.asList(
                aiItem("公司名称", "company_name", "完全匹配", "100%", "已映射"),
                aiItem("职位名称", "position_name", "AI 语义匹配", "95%", "已映射"),
                aiItem("神秘列", "无", "待确认", "-", "待映射")));

        service.preMap(11L, HEADERS);

        // 契约：一次 insertRows 写入全部 3 行（单条 SQL 原子可见，读者只能看到 0 行或全量行）
        ArgumentCaptor<List<Map<String, Object>>> captor = captorForRows();
        verify(mappingMapper).insertRows(eq(11L), captor.capture());
        assertThat(captor.getValue()).hasSize(3);
        // 禁止逐条自动提交：部分行中间态曾被前端轮询当作“落库完成”提前停轮（表头丢失）
        verify(mappingMapper, never()).insertRow(any(), any(), any(), any(), any(), any(), any());
    }

    // ================= 失败显式（AC-44 / AC-07） =================

    @Test
    @DisplayName("[AC-44] AI 预映射失败保存诊断、任务保持待处理、允许人工全量映射，表头不静默丢失")
    void preMap_aiFailure_shouldExposeDiagnosticAndAllowManualMapping() {
        when(aiClient.preMapFieldMappings(any(FieldMappingRequest.class)))
                .thenThrow(new JedisConnectionException("模拟 AI 服务不可用"));

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

        assertThat(result.getDiagnostic()).contains("AI 预映射失败");
        assertThat(result.getItems()).hasSize(3);
        assertThat(result.getItems()).allMatch(i -> i.getStatus() == ImportMappingItem.Status.UNMAPPED);
        verify(importTaskMapper).updateDiagnostic(eq(11L), anyString());
        List<Map<String, Object>> persisted = capturedPersistedRows();
        assertThat(persisted).hasSize(3);
        assertRow(persisted.get(2), "神秘列", null, null, null, "UNMAPPED", null);
    }

    @Test
    @DisplayName("[plan.md#3.4] AI 响应结构校验失败（词表外取值）显式报错，不落映射")
    void preMap_malformedAiResponse_shouldFailExplicitly() {
        when(aiClient.preMapFieldMappings(any(FieldMappingRequest.class))).thenReturn(Arrays.asList(
                aiItem("公司名称", "company_name", "魔法匹配", "100%", "已映射"),
                aiItem("职位名称", "position_name", "完全匹配", "100%", "已映射"),
                aiItem("神秘列", "无", "待确认", "-", "待映射")));

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

        assertThat(result.getDiagnostic()).contains("结构校验");
        assertThat(result.getItems()).allMatch(i -> i.getStatus() == ImportMappingItem.Status.UNMAPPED);
        verify(importTaskMapper).updateDiagnostic(eq(11L), anyString());
    }

    // ================= 重复映射仅冲突行转人工（用户裁决 2026-12-10） =================

    @Test
    @DisplayName("[AC-05][AC-07][用户裁决 2026-12-10] AI 预映射多列映射到同一系统字段时仅冲突行转人工（UNMAPPED+行级诊断），其余行保留自动匹配，任务不判死")
    void preMap_duplicateTargets_shouldDemoteOnlyConflictingRowsToManual() {
        when(aiClient.preMapFieldMappings(any(FieldMappingRequest.class))).thenReturn(Arrays.asList(
                aiItem("薪资", "salary_text", "完全匹配", "100%", "已映射"),
                aiItem("待遇", "salary_text", "AI 语义匹配", "95%", "已映射"),
                aiItem("公司名称", "company_name", "完全匹配", "100%", "已映射")));

        FieldMappingService.PreMapResult result = service.preMap(11L, Arrays.asList("薪资", "待遇", "公司名称"));

        // 任务不判死：无任务级失败诊断，正常进入映射步（AC-05 转待处理；AC-44 仅全量失败触发）
        assertThat(result.getDiagnostic()).isNull();
        verify(importTaskMapper, never()).updateDiagnostic(any(), anyString());
        // 仅冲突行转人工：撞车各行全部 UNMAPPED+行级诊断（非仅保留一行），不静默忽略（AC-07）
        assertThat(result.getItems().get(0).getStatus()).isEqualTo(ImportMappingItem.Status.UNMAPPED);
        assertThat(result.getItems().get(0).getSystemField()).isNull();
        assertThat(result.getItems().get(0).getMatchMethod()).isNull();
        assertThat(result.getItems().get(0).getDiagnostic()).contains("重复映射").contains("salary_text");
        assertThat(result.getItems().get(1).getStatus()).isEqualTo(ImportMappingItem.Status.UNMAPPED);
        assertThat(result.getItems().get(1).getSystemField()).isNull();
        assertThat(result.getItems().get(1).getDiagnostic()).contains("重复映射").contains("salary_text");
        // 其余行 AI 自动匹配全部保留（PD-13 AI 先映射）
        assertThat(result.getItems().get(2).getSystemField()).isEqualTo("company_name");
        assertThat(result.getItems().get(2).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.EXACT);
        assertThat(result.getItems().get(2).getStatus()).isEqualTo(ImportMappingItem.Status.PENDING_CONFIRMATION);
        assertThat(result.getItems().get(2).getDiagnostic()).isNull();
        // 落库带行级诊断（import_field_mapping.diagnostic 显式暴露重复映射）
        List<Map<String, Object>> persisted = capturedPersistedRows();
        assertThat(persisted).hasSize(3);
        assertThat(persisted.get(0).get("sourceField")).isEqualTo("薪资");
        assertThat(persisted.get(0).get("status")).isEqualTo("UNMAPPED");
        assertThat((String) persisted.get(0).get("diagnostic")).contains("重复映射");
        assertThat(persisted.get(1).get("sourceField")).isEqualTo("待遇");
        assertThat(persisted.get(1).get("status")).isEqualTo("UNMAPPED");
        assertThat((String) persisted.get(1).get("diagnostic")).contains("重复映射");
        assertRow(persisted.get(2), "公司名称", "company_name", "EXACT", null, "PENDING", null);
    }

    // ================= 缓存条件写入（plan.md#2.7 防并发覆盖） =================

    @Test
    @DisplayName("[plan.md#2.7] 确认成功后缓存条件写入；版本不符防并发覆盖显式冲突")
    void updateCacheAfterConfirmation_shouldBeConditional() {
        ImportMappingItem manual = new ImportMappingItem();
        manual.setSourceHeader("公司名称");
        manual.setSystemField("company_name");
        manual.setMatchMethod(ImportMappingItem.MatchMethod.MANUAL);
        manual.setStatus(ImportMappingItem.Status.CONFIRMED);

        service.saveConfirmedMappings(11L, Collections.singletonList("公司名称"),
                Collections.singletonList(manual), null);

        MappingCacheStore.MappingEntry entry = cacheStore.get(FieldMappingService.fingerprint(
                Collections.singletonList("公司名称")));
        assertThat(entry).isNotNull();
        assertThat(entry.fields().get("公司名称").systemFieldKey()).isEqualTo("company_name");
        assertThat(entry.fields().get("公司名称").matchMode()).isEqualTo("manual");

        assertThatThrownBy(() -> service.saveConfirmedMappings(11L,
                Collections.singletonList("公司名称"), Collections.singletonList(manual), 5))
                .isInstanceOf(MappingCacheStore.VersionConflictException.class);
    }

    // ================= 词表完整性（AC-07） =================

    @Test
    @DisplayName("[AC-07] 匹配方式仅五种、处理状态三态，枚举不得出现其他取值")
    void enums_shouldMatchSpecVocabularyOnly() {
        assertThat(ImportMappingItem.MatchMethod.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrder("CACHE", "EXACT", "DICTIONARY", "AI_SEMANTIC", "MANUAL");
        assertThat(ImportMappingItem.Status.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrder("PENDING_CONFIRMATION", "CONFIRMED", "UNMAPPED");
        // AI 响应词表（plan.md#3.4）翻译表：完全匹配/AI 语义匹配/待确认、已映射/待映射
        assertThat(FieldMappingService.toMatchMethod("完全匹配")).isEqualTo(ImportMappingItem.MatchMethod.EXACT);
        assertThat(FieldMappingService.toMatchMethod("AI 语义匹配")).isEqualTo(ImportMappingItem.MatchMethod.AI_SEMANTIC);
        assertThat(FieldMappingService.toMatchMethod("待确认")).isNull();
        assertThat(FieldMappingService.toDbMatchType(ImportMappingItem.MatchMethod.DICTIONARY)).isEqualTo("DICT");
        assertThat(FieldMappingService.toDbStatus(ImportMappingItem.Status.PENDING_CONFIRMATION)).isEqualTo("PENDING");
    }

    // ================= helpers =================

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<Map<String, Object>>> captorForRows() {
        return ArgumentCaptor.forClass(List.class);
    }

    /** 捕获批量落库的全部映射行（契约：单条 insertRows 调用） */
    private List<Map<String, Object>> capturedPersistedRows() {
        ArgumentCaptor<List<Map<String, Object>>> captor = captorForRows();
        verify(mappingMapper).insertRows(eq(11L), captor.capture());
        return captor.getValue();
    }

    /** 逐字段断言一条落库映射行（库内词表：match_type/status 取 db-design ENUM） */
    private static void assertRow(Map<String, Object> row, String sourceField, String targetField,
                                  String matchType, BigDecimal confidence, String status, String diagnostic) {
        assertThat(row.get("sourceField")).isEqualTo(sourceField);
        assertThat(row.get("targetField")).isEqualTo(targetField);
        assertThat(row.get("matchType")).isEqualTo(matchType);
        assertThat(row.get("confidence")).isEqualTo(confidence);
        assertThat(row.get("status")).isEqualTo(status);
        assertThat(row.get("diagnostic")).isEqualTo(diagnostic);
    }

    private static AiFieldMappingItem aiItem(String mappingField, String databseFieldKey,
                                             String matchType, String level, String status) {
        AiFieldMappingItem item = new AiFieldMappingItem();
        item.setMappingField(mappingField);
        item.setDatabseFieldKey(databseFieldKey);
        item.setDatabseFieldValue(mappingField);
        item.setMatchType(matchType);
        item.setLevel(level);
        item.setStatus(status);
        return item;
    }
}
