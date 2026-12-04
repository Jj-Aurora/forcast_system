package com.jLu.service.support;

// Implements: [REQ-09][REQ-10][REQ-11][REQ-12][REQ-13][REQ-14][REQ-15][ARCH-ADR-05] tasks.md T147 —
// 看板/查询结果 Redis 缓存（spec.md#术语表"查询结果缓存"、spec.md#非功能需求-缓存）。
// plan.md#4.2：键前缀 dash:（与 data:mapping:/lock: 按服务隔离）、缓存 TTL 可配置且默认值固定；
// plan.md#4.4 查询性能；plan.md#3.4：失效经 POST /internal/cache/invalidate（课程内容/建议生效）。
// 缓存只提速不改口径（spec.md#非功能需求-缓存）：命中结果=回源结果原样序列化，Redis 不作为业务事实存储；
// 缓存丢失或 Redis 不可用 → 回源重算并显式记录（含键上下文），绝不返回陈旧数据、绝不因缓存故障使接口失败
// （plan.md#1.5）。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 看板/查询结果 Redis 缓存（键前缀 dash:，按查询参数维度缓存，plan.md#4.2）。
 * <p>
 * 用法：服务在结果出口处包裹 {@link #getOrCompute}，键=端点标识+序列化查询参数；
 * 命中直接返回缓存结果（与回源逐字段一致），未命中/缓存故障回源重算并显式记录。
 * <p>
 * 失效：{@link #invalidateAll()} 全量失效 dash: 键族（按查询参数维度的键族整体失效），
 * 由四类业务触发点与内部端点 POST /internal/cache/invalidate 调用（spec.md#术语表-查询结果缓存）。
 */
public final class QueryResultCache {

    /** 看板/查询结果缓存键前缀（plan.md#4.2：dash:）。 */
    public static final String KEY_PREFIX = "dash:";

    private static final Logger log = LoggerFactory.getLogger(QueryResultCache.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final StringRedisTemplate template;
    private final Duration ttl;

    public QueryResultCache(StringRedisTemplate template, Duration ttl) {
        if (template == null) {
            throw new IllegalArgumentException("template 不可为 null");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl 必须为正时长（plan.md#4.2 缓存 TTL 可配置）：" + ttl);
        }
        this.template = template;
        this.ttl = ttl;
    }

    /**
     * 命中返回缓存结果；未命中/缓存故障回源重算并显式记录（spec.md#非功能需求-缓存）。
     *
     * @param endpoint     端点标识（如 dashboard/metrics、software-trend、analysis）
     * @param queryParams  查询参数（Jackson 序列化进键，按查询参数维度隔离）
     * @param resultType   结果反序列化类型（泛型 DTO 用 TypeReference 保留类型变量）
     * @param loader       回源计算（缓存不可用时的唯一事实来源）
     */
    public <T> T getOrCompute(String endpoint, Object queryParams, TypeReference<T> resultType, Supplier<T> loader) {
        String key = buildKey(endpoint, queryParams);
        try {
            String raw = template.opsForValue().get(key);
            if (raw != null) {
                return MAPPER.readValue(raw, resultType);
            }
        } catch (JsonProcessingException e) {
            // 缓存值损坏：绝不返回陈旧/损坏数据，回源重算（显式记录，含键上下文）
            log.warn("查询结果缓存反序列化失败，回源重算（不返回陈旧数据）：key={}，原因：{}", key, e.getMessage(), e);
        } catch (RuntimeException e) {
            log.warn("查询结果缓存读取失败（Redis 不可用），回源重算：key={}，原因：{}", key, e.getMessage(), e);
        }
        T computed = loader.get();
        try {
            template.opsForValue().set(key, MAPPER.writeValueAsString(computed), ttl);
        } catch (JsonProcessingException e) {
            log.warn("查询结果缓存序列化失败，本次结果不入缓存（结果照常返回）：key={}，原因：{}", key, e.getMessage(), e);
        } catch (RuntimeException e) {
            log.warn("查询结果缓存写入失败（Redis 不可用），结果照常返回：key={}，原因：{}", key, e.getMessage(), e);
        }
        return computed;
    }

    /**
     * 全量失效看板/查询结果缓存键族 dash:*（plan.md#3.4：按查询参数维度的键族整体失效）。
     * 由失效时机（spec.md#术语表-查询结果缓存）与内部端点 POST /internal/cache/invalidate 调用；
     * 失败向上抛出，由调用方显式处理（业务触发点记日志不阻断，内部端点显式 503）。
     */
    public void invalidateAll() {
        Set<String> keys = template.keys(KEY_PREFIX + "*");
        if (keys != null && !keys.isEmpty()) {
            template.delete(keys);
        }
    }

    /** 键 = dash:{端点标识}:{查询参数 JSON}（plan.md#4.2 键前缀 dash:，按查询参数维度）。 */
    private static String buildKey(String endpoint, Object queryParams) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            throw new IllegalArgumentException("endpoint 不可为空");
        }
        try {
            return KEY_PREFIX + endpoint + ":" + MAPPER.writeValueAsString(queryParams);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("查询参数序列化失败，无法构建缓存键：" + endpoint, e);
        }
    }
}
