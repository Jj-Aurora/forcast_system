package com.jLu.config;

// Implements: [ARCH-ADR-03][ARCH-ADR-05] tasks.md T017 — plan.md#4.2：缓存 TTL 与锁超时可配置且默认值固定
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** 缓存 TTL 与导入执行权锁超时配置：默认值固定，可经 redis.ttl.* 覆盖（plan.md#4.2）。 */
@ConfigurationProperties(prefix = "redis.ttl")
public class RedisTtlProperties {

    /** 看板/查询结果与字段映射缓存 TTL 默认值（技术参数，待评审）。 */
    public static final Duration DEFAULT_CACHE_TTL = Duration.ofMinutes(10);

    /** 导入执行权分布式锁超时默认值（技术参数，待评审）。 */
    public static final Duration DEFAULT_LOCK_TIMEOUT = Duration.ofMinutes(10);

    private Duration cache = DEFAULT_CACHE_TTL;
    private Duration lockTimeout = DEFAULT_LOCK_TIMEOUT;

    public Duration getCache() {
        return cache;
    }

    public void setCache(Duration cache) {
        this.cache = cache;
    }

    public Duration getLockTimeout() {
        return lockTimeout;
    }

    public void setLockTimeout(Duration lockTimeout) {
        this.lockTimeout = lockTimeout;
    }
}
