package com.jLu.config;

// Implements: [ARCH-ADR-03][ARCH-ADR-05] tasks.md T017 — plan.md#4.2 Redis 配置行：
// 键前缀按服务隔离（data:mapping: / dash: / lock:）、启动期校验连通性失败显式报错，不静默降级
import com.jLu.service.support.QueryResultCache;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.protocol.ProtocolVersion;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;

/** Redis 连接与键空间基建：键前缀按服务隔离，启动期连通性校验失败显式报错（plan.md#4.2）。 */
@Configuration
@EnableConfigurationProperties(RedisTtlProperties.class)
public class RedisConfig {

    /** 字段映射缓存键前缀（plan.md#4.2：data:mapping:，丢失回退 AI 预映射）。 */
    public static final String MAPPING_KEY_PREFIX = "data:mapping:";

    /** 看板/查询结果缓存键前缀（plan.md#4.2：dash:）。 */
    public static final String DASHBOARD_KEY_PREFIX = "dash:";

    /** 导入执行权分布式锁键前缀（plan.md#4.2：lock:）。 */
    public static final String LOCK_KEY_PREFIX = "lock:";

    /**
     * 显式固定 Lettuce RESP2 协议：不发起 HELLO/RESP3 协商，兼容 Redis 6.x 单实例
     * （plan.md#1.1 Redis 假设）与 RESP 测试替身。
     */
    @Bean
    public LettuceClientConfigurationBuilderCustomizer resp2ProtocolCustomizer() {
        return builder -> builder.clientOptions(
                ClientOptions.builder().protocolVersion(ProtocolVersion.RESP2).build());
    }

    @Bean
    public RedisConnectivityValidator redisConnectivityValidator(RedisConnectionFactory connectionFactory) {
        return new RedisConnectivityValidator(connectionFactory);
    }

    /** 看板/查询结果缓存（键前缀 dash:，TTL 取 redis.ttl.cache，plan.md#4.2，tasks.md T147）。 */
    @Bean
    public QueryResultCache queryResultCache(StringRedisTemplate template, RedisTtlProperties ttlProperties) {
        return new QueryResultCache(template, ttlProperties.getCache());
    }

    /** 启动期连通性校验：Redis 不可用时启动显式失败（plan.md#4.2）。 */
    public static final class RedisConnectivityValidator implements ApplicationRunner {

        private final RedisConnectionFactory connectionFactory;

        public RedisConnectivityValidator(RedisConnectionFactory connectionFactory) {
            this.connectionFactory = connectionFactory;
        }

        @Override
        public void run(ApplicationArguments args) {
            validate();
        }

        /** 执行连通性校验，失败抛出显式错误（失败显式原则）。 */
        public void validate() {
            try {
                RedisConnection connection = connectionFactory.getConnection();
                try {
                    connection.ping();
                } finally {
                    connection.close();
                }
            } catch (RuntimeException e) {
                throw new IllegalStateException("Redis 连接不可用：启动期连通性校验失败（plan.md#4.2 Redis）", e);
            }
        }
    }
}
