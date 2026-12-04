package com.jLu.service;

// Implements: [REQ-09][REQ-10][REQ-11][REQ-12][REQ-13][REQ-14][REQ-15][ARCH-ADR-05] tasks.md T147 —
// 看板/查询结果 Redis 缓存测试（红→绿 TDD）
// spec.md#非功能需求-缓存：缓存不得改变业务口径，失效回源结果必须与无缓存时一致；缓存丢失不影响业务数据。
// spec.md#术语表"查询结果缓存"：正式导入完成、标准技能标签新增或合并、目标企业清单保存、课程内容或建议生效
//   等任何引起查询结果变化的数据变更后立即失效重建；用户所见结果与无缓存时一致。
// plan.md#4.2：键前缀 dash:、缓存 TTL 可配置且默认值固定；plan.md#4.4 查询性能；
// plan.md#1.5：Redis 不可用时查询缓存回源数据库，不静默降级、不返回陈旧数据、不使接口失败。
// Redis 集成使用 RESP/TCP 兼容内存替身（plan.md#5.2，用户裁决 2026-11-30），CI 用 Testcontainers Redis。
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.fppt.jedismock.RedisServer;
import com.jLu.client.AiCapabilityClient;
import com.jLu.client.CourseTagMergeClient;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisQueryView;
import com.jLu.dto.SkillTagSaveRequest;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeStepResult;
import com.jLu.dto.TargetEnterpriseSaveRequest;
import com.jLu.config.RedisTtlProperties;
import com.jLu.mapper.AiTaggingTaskMapper;
import com.jLu.mapper.DataAuditRecordMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.mapper.RawRecruitmentRecordMapper;
import com.jLu.mapper.SkillTagAdminMapper;
import com.jLu.mapper.TagMergeOrderMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.support.QueryResultCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import redis.clients.jedis.Jedis;

/**
 * QueryResultCache 测试（T147）。
 *
 * 契约（spec.md#非功能需求-缓存、plan.md#4.2/4.4）：
 *   1. 命中一致性：同参数二调返回与回源逐字段一致（含 DTO String 序列化），缓存不改变任何统计口径；
 *   2. 按查询参数维度缓存：不同参数不同键（键前缀 dash:），互不串扰；
 *   3. 失效时机仅四类：正式导入完成 / 标准技能标签新增或合并 / 目标企业清单保存 / 课程内容或建议生效
 *      （④经 InternalCacheControllerTest + course-service 测试断言），失效后回源重算；
 *   4. Redis 故障或缓存丢失 → 回源重算并显式记录日志，不返回陈旧数据、不使接口失败；
 *   5. TTL 可配置：默认值固定（10 分钟），覆盖后生效。
 */
class QueryResultCacheTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final TypeReference<AnalysisQueryView> VIEW_TYPE = new TypeReference<AnalysisQueryView>() {};

    private RedisServer redisServer;
    private JedisConnectionFactory connectionFactory;
    private StringRedisTemplate template;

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
    }

    @AfterEach
    void teardown() throws IOException {
        if (connectionFactory != null) connectionFactory.destroy();
        if (redisServer != null) {
            try { redisServer.stop(); } catch (NullPointerException ignored) {}
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    private QueryResultCache newCache() {
        return new QueryResultCache(template, new RedisTtlProperties().getCache());
    }

    private static AnalysisQueryView view(String dimension, String key, long count) {
        AnalysisQueryView view = new AnalysisQueryView();
        view.setDimension(dimension);
        AnalysisQueryView.Item item = new AnalysisQueryView.Item();
        item.setKey(key);
        item.setCount(count);
        view.getItems().add(item);
        view.setTotalCount(count);
        return view;
    }

    private static AnalysisFilter filterOf(String city) {
        AnalysisFilter filter = new AnalysisFilter();
        List<String> cities = new ArrayList<String>();
        cities.add(city);
        filter.setCities(cities);
        return filter;
    }

    /** 捕获 QueryResultCache 的显式日志（失败显式：缓存故障必须记录上下文）。 */
    private static ListAppender<ILoggingEvent> captureCacheLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(QueryResultCache.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private static void detach(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(QueryResultCache.class)).detachAppender(appender);
    }

    private static boolean warnedWith(ListAppender<ILoggingEvent> appender, String fragment) {
        for (ILoggingEvent event : appender.list) {
            if (event.getLevel().toInt() >= ch.qos.logback.classic.Level.WARN_INT
                    && event.getFormattedMessage().contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    // ================= 命中一致性（spec.md#非功能需求-缓存） =================

    @Test
    @DisplayName("[REQ-09~15][ARCH-ADR-05] 同参数二调命中缓存：返回与回源逐字段一致（含 DTO String 序列化），缓存不改变口径")
    void cacheHit_shouldReturnResultIdenticalToSource() throws Exception {
        QueryResultCache cache = newCache();
        AnalysisFilter filter = filterOf("南京");
        AtomicInteger computes = new AtomicInteger();

        AnalysisQueryView fromSource = cache.getOrCompute("analysis", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 12);
        });
        AnalysisQueryView fromCache = cache.getOrCompute("analysis", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 999);
        });

        assertThat(computes.get()).as("第二次同参数查询必须命中缓存，不重复回源").isEqualTo(1);
        assertThat(fromCache.getDimension()).isEqualTo(fromSource.getDimension());
        assertThat(fromCache.getTotalCount()).isEqualTo(fromSource.getTotalCount());
        assertThat(fromCache.getItems()).hasSameSizeAs(fromSource.getItems());
        assertThat(fromCache.getItems().get(0).getKey()).isEqualTo(fromSource.getItems().get(0).getKey());
        assertThat(fromCache.getItems().get(0).getCount()).isEqualTo(fromSource.getItems().get(0).getCount());
        assertThat(OBJECT_MAPPER.writeValueAsString(fromCache))
                .as("命中结果与回源结果必须逐字段一致（含 DTO String 序列化，spec.md#非功能需求-缓存）")
                .isEqualTo(OBJECT_MAPPER.writeValueAsString(fromSource));
        assertThat(template.keys("dash:*"))
                .as("同参数仅一个键（键=端点标识+序列化查询参数，plan.md#4.2 键前缀 dash:）")
                .hasSize(1);
    }

    // ================= 按查询参数维度隔离 =================

    @Test
    @DisplayName("[REQ-09~15] 不同查询参数不同键：互不串扰，各自命中各自结果")
    void differentQueryParams_shouldUseDifferentKeysAndNotCrossContaminate() {
        QueryResultCache cache = newCache();
        AtomicInteger computes = new AtomicInteger();

        AnalysisQueryView nanjing = cache.getOrCompute("analysis", filterOf("南京"), VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 12);
        });
        AnalysisQueryView suzhou = cache.getOrCompute("analysis", filterOf("苏州"), VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "苏州", 5);
        });

        assertThat(computes.get()).isEqualTo(2);
        assertThat(nanjing.getItems().get(0).getKey()).isEqualTo("南京");
        assertThat(suzhou.getItems().get(0).getKey()).isEqualTo("苏州");
        Set<String> keys = template.keys("dash:*");
        assertThat(keys).as("按查询参数维度缓存：不同参数不同键").hasSize(2);
        for (String key : keys) {
            assertThat(key).startsWith("dash:");
        }
        // 各自二次命中各自缓存，不串扰
        assertThat(cache.getOrCompute("analysis", filterOf("苏州"), VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "苏州", 999);
        }).getItems().get(0).getKey()).isEqualTo("苏州");
        assertThat(computes.get()).isEqualTo(2);
    }

    // ================= TTL 可配置（plan.md#4.2） =================

    @Test
    @DisplayName("[ARCH-ADR-05] 缓存 TTL 默认值固定 10 分钟，配置覆盖后写入生效（plan.md#4.2 缓存 TTL 可配置）")
    void ttl_shouldDefaultToFixedValue_andBeOverridable() {
        RedisTtlProperties ttlProperties = new RedisTtlProperties();
        assertThat(ttlProperties.getCache())
                .as("缓存 TTL 默认值必须固定（plan.md#4.2）")
                .isEqualTo(Duration.ofMinutes(10));

        QueryResultCache defaultCache = new QueryResultCache(template, ttlProperties.getCache());
        defaultCache.getOrCompute("analysis", filterOf("南京"), VIEW_TYPE, () -> view("city", "南京", 1));
        Long defaultSeconds = template.getExpire("dash:analysis:" + paramsJson(filterOf("南京")), TimeUnit.SECONDS);
        assertThat(defaultSeconds).as("默认 TTL 生效").isBetween(540L, 600L);

        // 覆盖生效：redis.ttl.cache=PT2M（RedisTtlProperties 同一配置入口）
        ttlProperties.setCache(Duration.ofMinutes(2));
        template.delete(template.keys("dash:*"));
        QueryResultCache overridden = new QueryResultCache(template, ttlProperties.getCache());
        overridden.getOrCompute("analysis", filterOf("苏州"), VIEW_TYPE, () -> view("city", "苏州", 2));
        Long overriddenSeconds = template.getExpire("dash:analysis:" + paramsJson(filterOf("苏州")), TimeUnit.SECONDS);
        assertThat(overriddenSeconds).as("TTL 覆盖后生效").isBetween(60L, 120L);
    }

    private static String paramsJson(Object params) {
        try {
            return OBJECT_MAPPER.writeValueAsString(params);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // ================= Redis 故障/缓存丢失 → 回源 + 显式记录（表驱动，plan.md#1.5） =================

    enum FailureScenario {
        /** 缓存丢失（键不存在）。 */
        CACHE_MISS,
        /** Redis 读取故障。 */
        READ_ERROR,
        /** 缓存值损坏（无法反序列化）。 */
        CORRUPT_VALUE,
        /** Redis 写入故障。 */
        WRITE_ERROR
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(FailureScenario.class)
    @DisplayName("[REQ-09~15] Redis 故障/缓存丢失 → 回源重算并显式记录，不返回陈旧数据、不使接口失败")
    void redisFailureOrCacheLoss_shouldRecomputeExplicitly(FailureScenario scenario) {
        ListAppender<ILoggingEvent> logs = captureCacheLogs();
        try {
            QueryResultCache cache;
            AnalysisFilter filter = filterOf("南京");
            if (scenario == FailureScenario.READ_ERROR || scenario == FailureScenario.WRITE_ERROR) {
                @SuppressWarnings("unchecked")
                ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
                StringRedisTemplate broken = Mockito.mock(StringRedisTemplate.class);
                Mockito.when(broken.opsForValue()).thenReturn(ops);
                if (scenario == FailureScenario.READ_ERROR) {
                    Mockito.when(ops.get(Mockito.anyString()))
                            .thenThrow(new RuntimeException("Redis 连接失败（模拟）"));
                } else {
                    Mockito.when(ops.get(Mockito.anyString())).thenReturn(null);
                    Mockito.doThrow(new RuntimeException("Redis 写入失败（模拟）"))
                            .when(ops).set(Mockito.anyString(), Mockito.anyString(), Mockito.any(Duration.class));
                }
                cache = new QueryResultCache(broken, Duration.ofMinutes(10));
            } else {
                cache = newCache();
            }
            if (scenario == FailureScenario.CORRUPT_VALUE) {
                // 先写入旧值，再损坏缓存值：损坏/陈旧内容绝不返回，必须回源
                cache.getOrCompute("analysis", filter, VIEW_TYPE, () -> view("city", "旧值", 1));
                Set<String> keys = template.keys("dash:*");
                assertThat(keys).hasSize(1);
                template.opsForValue().set(keys.iterator().next(), "{corrupt-not-json");
            }

            AtomicInteger computes = new AtomicInteger();
            AnalysisQueryView result = cache.getOrCompute("analysis", filter, VIEW_TYPE, () -> {
                computes.incrementAndGet();
                return view("city", "南京", 12);
            });

            assertThat(result.getItems().get(0).getKey())
                    .as("必须回源返回最新计算结果，绝不返回陈旧数据（plan.md#1.5）")
                    .isEqualTo("南京");
            assertThat(result.getItems().get(0).getCount()).isEqualTo(12);
            assertThat(computes.get()).as("缓存不可用必须回源重算").isEqualTo(1);
            if (scenario != FailureScenario.CACHE_MISS) {
                assertThat(warnedWith(logs, "查询结果缓存"))
                        .as("缓存故障必须显式记录日志并保留上下文（失败显式原则）")
                        .isTrue();
            }
        } finally {
            detach(logs);
        }
    }

    // ================= 失效时机①：正式导入完成（spec.md#术语表"查询结果缓存"） =================

    @Test
    @DisplayName("[AC-09][REQ-09~15] 正式导入完成（AutoPublishService 自动发布成功）→ 立即失效，下次查询回源重算")
    void invalidateAfterFormalImportCompletion_shouldRecompute() {
        QueryResultCache cache = newCache();
        ImportTaskMapper importTaskMapper = Mockito.mock(ImportTaskMapper.class);
        AiTaggingTaskMapper taggingTaskMapper = Mockito.mock(AiTaggingTaskMapper.class);
        RawRecruitmentRecordMapper recordMapper = Mockito.mock(RawRecruitmentRecordMapper.class);
        Map<String, Object> task = new HashMap<String, Object>();
        task.put("status", "ANALYZING");
        Mockito.when(importTaskMapper.selectForUpdate(1L)).thenReturn(task);
        Map<String, Object> subTask = new HashMap<String, Object>();
        subTask.put("status", "SUCCESS");
        subTask.put("tag_type", "SKILL");
        Mockito.when(taggingTaskMapper.findByTaskId(1L)).thenReturn(Collections.singletonList(subTask));
        Mockito.when(importTaskMapper.transitionAnalyzingToCompleted(
                Mockito.eq(1L), Mockito.any(LocalDateTime.class))).thenReturn(1);
        AutoPublishService service = new AutoPublishService(importTaskMapper, taggingTaskMapper, recordMapper,
                fixedClock(), cache);

        AtomicInteger computes = new AtomicInteger();
        AnalysisFilter filter = filterOf("南京");
        cache.getOrCompute("dashboard/metrics", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "旧值", 1);
        });
        assertThat(computes.get()).isEqualTo(1);

        Map<String, Object> published = service.tryPublish(1L);
        assertThat(published.get("published")).isEqualTo(true);

        AnalysisQueryView after = cache.getOrCompute("dashboard/metrics", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 12);
        });
        assertThat(computes.get())
                .as("正式导入完成后必须失效查询结果缓存并回源重算（spec.md#术语表-查询结果缓存）")
                .isEqualTo(2);
        assertThat(after.getItems().get(0).getKey()).isEqualTo("南京");
    }

    // ================= 失效时机②：标准技能标签新增/合并 =================

    @Test
    @DisplayName("[AC-25][REQ-09~15] 标准技能标签新增（SkillTagAdminService.createTag）→ 立即失效，下次查询回源重算")
    void invalidateAfterStandardSkillTagCreation_shouldRecompute() {
        QueryResultCache cache = newCache();
        SkillTagAdminMapper skillTagAdminMapper = Mockito.mock(SkillTagAdminMapper.class);
        DataAuditRecordMapper dataAuditRecordMapper = Mockito.mock(DataAuditRecordMapper.class);
        Mockito.when(skillTagAdminMapper.findIdByName("Rust")).thenReturn(null, 7L);
        Mockito.when(skillTagAdminMapper.findCategoryId("AI 工程")).thenReturn(3L);
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("id", 7L);
        row.put("tag_name", "Rust");
        row.put("category_name", "AI 工程");
        row.put("status", "ACTIVE");
        Mockito.when(skillTagAdminMapper.findById(7L)).thenReturn(row);
        SkillTagAdminService service = new SkillTagAdminService(
                skillTagAdminMapper, dataAuditRecordMapper, fixedClock(), cache);
        SkillTagSaveRequest request = new SkillTagSaveRequest();
        request.setTagName("Rust");
        request.setCategoryName("AI 工程");

        AtomicInteger computes = new AtomicInteger();
        AnalysisFilter filter = filterOf("南京");
        cache.getOrCompute("skill-hotness", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "旧值", 1);
        });

        service.createTag(request, 66L);

        AnalysisQueryView after = cache.getOrCompute("skill-hotness", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 12);
        });
        assertThat(computes.get())
                .as("标准技能标签新增后必须失效查询结果缓存并回源重算（失效时机②）")
                .isEqualTo(2);
        assertThat(after.getItems().get(0).getKey()).isEqualTo("南京");
    }

    @Test
    @DisplayName("[AC-46][REQ-09~15] 标准技能标签合并最终提交（TagMergeService）→ 立即失效，下次查询回源重算")
    void invalidateAfterTagMergeFinalCommit_shouldRecompute() {
        QueryResultCache cache = newCache();
        TagMergeOrderMapper tagMergeOrderMapper = Mockito.mock(TagMergeOrderMapper.class);
        SkillTagAdminMapper skillTagAdminMapper = Mockito.mock(SkillTagAdminMapper.class);
        SkillTagAdminService skillTagAdminService = Mockito.mock(SkillTagAdminService.class);
        CourseTagMergeClient courseTagMergeClient = Mockito.mock(CourseTagMergeClient.class);
        Mockito.when(skillTagAdminMapper.findById(Mockito.anyLong())).thenReturn(new HashMap<String, Object>());
        Map<String, Object> order = new HashMap<String, Object>();
        order.put("status", "PENDING");
        order.put("course_step", "PENDING");
        Map<String, Object> finalOrder = new HashMap<String, Object>();
        finalOrder.put("merge_code", "M01");
        finalOrder.put("source_tag_ids", "1");
        finalOrder.put("target_tag_id", 2L);
        finalOrder.put("status", "SUCCEEDED");
        finalOrder.put("course_step", "SUCCEEDED");
        finalOrder.put("local_step", "SUCCEEDED");
        finalOrder.put("version", 1);
        Mockito.when(tagMergeOrderMapper.findByMergeCode(Mockito.anyString()))
                .thenReturn(null, order, finalOrder);
        Mockito.when(courseTagMergeClient.migrateTagRelations(Mockito.anyString(), Mockito.any(TagMergeRequest.class)))
                .thenAnswer(invocation -> {
                    TagMergeStepResult step = new TagMergeStepResult();
                    step.setMergeId(invocation.getArgument(0));
                    return step;
                });
        TagMergeService service = new TagMergeService(tagMergeOrderMapper, skillTagAdminMapper,
                skillTagAdminService, courseTagMergeClient, cache);
        TagMergeRequest request = new TagMergeRequest();
        request.setSourceTagIds(Collections.singletonList("1"));
        request.setTargetTagId("2");

        AtomicInteger computes = new AtomicInteger();
        AnalysisFilter filter = filterOf("南京");
        cache.getOrCompute("skill-hotness", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "旧值", 1);
        });

        service.createMerge(request, 66L);

        AnalysisQueryView after = cache.getOrCompute("skill-hotness", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 12);
        });
        assertThat(computes.get())
                .as("标签合并最终提交后必须失效查询结果缓存并回源重算（失效时机②）")
                .isEqualTo(2);
        assertThat(after.getItems().get(0).getKey()).isEqualTo("南京");
    }

    // ================= 失效时机③：目标企业清单保存 =================

    @Test
    @DisplayName("[AC-15][REQ-09~15] 目标企业清单保存（TargetEnterpriseService）→ 立即失效，下次查询回源重算")
    void invalidateAfterTargetEnterpriseSave_shouldRecompute() {
        QueryResultCache cache = newCache();
        TargetEnterpriseMapper targetEnterpriseMapper = Mockito.mock(TargetEnterpriseMapper.class);
        DataAuditRecordMapper dataAuditRecordMapper = Mockito.mock(DataAuditRecordMapper.class);
        AiCapabilityClient aiCapabilityClient = Mockito.mock(AiCapabilityClient.class);
        Mockito.when(targetEnterpriseMapper.findIdByName(Mockito.anyString())).thenReturn(null, 9L);
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("id", 9L);
        row.put("enterprise_name", "云启科技");
        row.put("source", "MANUAL");
        row.put("version", 1);
        Mockito.when(targetEnterpriseMapper.findById(9L)).thenReturn(row);
        TargetEnterpriseService service = new TargetEnterpriseService(targetEnterpriseMapper,
                dataAuditRecordMapper, aiCapabilityClient, fixedClock(), cache);
        TargetEnterpriseSaveRequest request = new TargetEnterpriseSaveRequest();
        request.setEnterpriseName("云启科技");

        AtomicInteger computes = new AtomicInteger();
        AnalysisFilter filter = filterOf("南京");
        cache.getOrCompute("regions", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "旧值", 1);
        });

        service.createTarget(request, 66L);

        AnalysisQueryView after = cache.getOrCompute("regions", filter, VIEW_TYPE, () -> {
            computes.incrementAndGet();
            return view("city", "南京", 12);
        });
        assertThat(computes.get())
                .as("目标企业清单保存后必须失效查询结果缓存并回源重算（失效时机③）")
                .isEqualTo(2);
        assertThat(after.getItems().get(0).getKey()).isEqualTo("南京");
    }

    // ================= 全量失效：dash: 前缀键族整体失效，其他键前缀不受影响 =================

    @Test
    @DisplayName("[REQ-09~15] invalidateAll 全量失效 dash: 键族（按查询参数维度的键族整体失效），不影响其他服务键前缀")
    void invalidateAll_shouldWipeDashKeyFamilyOnly() {
        QueryResultCache cache = newCache();
        cache.getOrCompute("analysis", filterOf("南京"), VIEW_TYPE, () -> view("city", "南京", 1));
        cache.getOrCompute("analysis", filterOf("苏州"), VIEW_TYPE, () -> view("city", "苏州", 2));
        template.opsForValue().set("data:mapping:fp", "keep");
        template.opsForValue().set("lock:import", "keep");

        cache.invalidateAll();

        assertThat(template.keys("dash:*")).as("dash: 键族必须整体失效").isEmpty();
        assertThat(template.opsForValue().get("data:mapping:fp"))
                .as("其他服务键前缀不受影响（plan.md#4.2 键前缀按服务隔离）").isEqualTo("keep");
        assertThat(template.opsForValue().get("lock:import")).isEqualTo("keep");
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-04T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }
}
