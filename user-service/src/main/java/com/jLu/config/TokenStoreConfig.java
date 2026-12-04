package com.jLu.config;

// Implements: [ARCH-ADR-03] tasks.md T049 — TokenStore 生产装配
// 独立配置类（不放入 RedisConfig）：RedisInfrastructureTest 裁剪上下文只装 Redis 基建，
// TokenStore 依赖 Clock，属于鉴权链路装配而非 Redis 基建本身。
import com.jLu.service.support.TokenStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;

/** TokenStore 令牌会话存储装配（键空间 user:token:，TTL 可配置，plan.md#4.2/4.4）。 */
@Configuration
public class TokenStoreConfig {

    @Bean
    public TokenStore tokenStore(StringRedisTemplate template, Clock clock, RedisTtlProperties ttl) {
        return new TokenStore(template, clock, ttl.getToken());
    }
}
