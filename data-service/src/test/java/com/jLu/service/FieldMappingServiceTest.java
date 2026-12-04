package com.jLu.service;

// Implements: [REQ-05][AC-07][AC-44] tasks.md T067 — 字段映射服务测试（Mock AI 客户端 + Redis）
// plan.md#2.7：同格式优先查 Redis 字段映射缓存（键前缀 data:mapping:）；缓存未命中才调 AI 预映射（同步）；
// 缓存条件写入更新（确认成功后）防并发覆盖；缓存丢失/失效回退 AI 预映射路径不变
// plan.md#3.4：AI 响应词表按翻译表落库，两套词表不混用（T068）
import com.github.fppt.jedismock.RedisServer;
import com.jLu.client.AiFieldMappingClient;
import com.jLu.dto.AiFieldMappingItem;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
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
        verify(aiClient, never()).preMapFieldMappings(anyList());
        // 命中结果与 AI 一致：系统字段映射相同，匹配方式=缓存匹配（AC-07 五种之一）
        assertThat(result.getItems()).hasSize(3);
        assertThat(result.getItems().get(0).getSystemField()).isEqualTo("company_name");
        assertThat(result.getItems().get(0).getMatchMethod()).isEqualTo(ImportMappingItem.MatchMethod.CACHE);
        assertThat(result.getItems().get(1).getSystemField()).isEqualTo("position_name");
        assertThat(result.getItems().get(2).getStatus()).isEqualTo(ImportMappingItem.Status.UNMAPPED);
        verify(mappingMapper).insertRow(eq(11L), eq("公司名称"), eq("company_name"),
                eq("CACHE"), isNull(), eq("PENDING"));
    }

    // ================= 缓存未命中 → AI 预映射 + 翻译表（plan.md#3.4） =================

    @Test
    @DisplayName("[AC-07][plan.md#3.4] 缓存未命中调 AI 预映射，按翻译表落库且两套词表不混用")
    void preMap_cacheMiss_shouldCallAiAndTranslatePerPlan34() {
        when(aiClient.preMapFieldMappings(HEADERS)).thenReturn(Arrays.asList(
                aiItem("公司名称", "company_name", "完全匹配", "100%", "已映射"),
                aiItem("职位名称", "position_name", "AI 语义匹配", "95%", "已映射"),
                aiItem("神秘列", "无", "待确认", "-", "待映射")));

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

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
        verify(mappingMapper).insertRow(eq(11L), eq("公司名称"), eq("company_name"),
                eq("EXACT"), isNull(), eq("PENDING"));
        verify(mappingMapper).insertRow(eq(11L), eq("职位名称"), eq("position_name"),
                eq("AI_SEMANTIC"), eq(new BigDecimal("95.00")), eq("PENDING"));
        verify(mappingMapper).insertRow(eq(11L), eq("神秘列"), isNull(),
                isNull(), isNull(), eq("UNMAPPED"));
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

        verify(mappingMapper).insertRow(eq(11L), eq("经验"), eq("experience"),
                eq("DICT"), isNull(), eq("CONFIRMED"));
    }

    // ================= 失败显式（AC-44 / AC-07） =================

    @Test
    @DisplayName("[AC-44] AI 预映射失败保存诊断、任务保持待处理、允许人工全量映射，表头不静默丢失")
    void preMap_aiFailure_shouldExposeDiagnosticAndAllowManualMapping() {
        when(aiClient.preMapFieldMappings(anyList()))
                .thenThrow(new JedisConnectionException("模拟 AI 服务不可用"));

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

        assertThat(result.getDiagnostic()).contains("AI 预映射失败");
        assertThat(result.getItems()).hasSize(3);
        assertThat(result.getItems()).allMatch(i -> i.getStatus() == ImportMappingItem.Status.UNMAPPED);
        verify(importTaskMapper).updateDiagnostic(eq(11L), anyString());
        verify(mappingMapper).insertRow(eq(11L), eq("神秘列"), isNull(), isNull(), isNull(), eq("UNMAPPED"));
    }

    @Test
    @DisplayName("[plan.md#3.4] AI 响应结构校验失败（词表外取值）显式报错，不落映射")
    void preMap_malformedAiResponse_shouldFailExplicitly() {
        when(aiClient.preMapFieldMappings(HEADERS)).thenReturn(Arrays.asList(
                aiItem("公司名称", "company_name", "魔法匹配", "100%", "已映射"),
                aiItem("职位名称", "position_name", "完全匹配", "100%", "已映射"),
                aiItem("神秘列", "无", "待确认", "-", "待映射")));

        FieldMappingService.PreMapResult result = service.preMap(11L, HEADERS);

        assertThat(result.getDiagnostic()).contains("结构校验");
        assertThat(result.getItems()).allMatch(i -> i.getStatus() == ImportMappingItem.Status.UNMAPPED);
        verify(importTaskMapper).updateDiagnostic(eq(11L), anyString());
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
