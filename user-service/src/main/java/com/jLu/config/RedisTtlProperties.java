package com.jLu.config;

// Implements: [ARCH-ADR-03][ARCH-ADR-05] tasks.md T017 — plan.md#4.2：令牌 TTL 可配置且默认值固定
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** 令牌会话 TTL 配置：默认值固定，可经 redis.ttl.token 覆盖（plan.md#4.2）。 */
@ConfigurationProperties(prefix = "redis.ttl")
public class RedisTtlProperties {

    /** 令牌会话 TTL 默认值（技术参数，待评审）。 */
    public static final Duration DEFAULT_TOKEN_TTL = Duration.ofHours(8);

    private Duration token = DEFAULT_TOKEN_TTL;

    public Duration getToken() {
        return token;
    }

    public void setToken(Duration token) {
        this.token = token;
    }
}
