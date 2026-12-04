package com.jLu;

// Implements: [ARCH-ADR-03][ARCH-ADR-05] tasks.md T017 — plan.md#4.2 Redis 配置行逐项对齐：
// 键前缀按服务隔离（data:mapping: / dash: / lock:）、地址/密码经环境变量注入、
// 缓存 TTL 与锁超时可配置且默认值固定、启动期校验连通性失败显式报错；
// Redis 不可用时 readiness 显式失败（plan.md#4.3）。
// Redis 集成使用 RESP/TCP 兼容内存替身（plan.md#5.2，用户裁决 2026-11-30），CI 用 Testcontainers Redis。
import com.github.fppt.jedismock.RedisServer;
import com.jLu.config.RedisConfig;
import com.jLu.config.RedisTtlProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.redis.RedisHealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class RedisInfrastructureTest {

    private RedisServer redisServer;
    private int redisPort;

    @BeforeEach
    void startRedis() throws IOException {
        redisPort = freePort();
        redisServer = RedisServer.newRedisServer(redisPort);
        redisServer.start();
    }

    @AfterEach
    void stopRedis() throws IOException {
        if (redisServer != null) {
            redisServer.stop();
        }
    }

    @Test
    void keySpaces_shouldUseServiceIsolatedPrefixes_andReadWrite() {
        runner(redisPort).run(context -> {
            assertThat(RedisConfig.MAPPING_KEY_PREFIX)
                    .as("键前缀必须按服务隔离（plan.md#4.2 Redis）").isEqualTo("data:mapping:");
            assertThat(RedisConfig.DASHBOARD_KEY_PREFIX)
                    .as("键前缀必须按服务隔离（plan.md#4.2 Redis）").isEqualTo("dash:");
            assertThat(RedisConfig.LOCK_KEY_PREFIX)
                    .as("键前缀必须按服务隔离（plan.md#4.2 Redis）").isEqualTo("lock:");
            StringRedisTemplate template = context.getBean(StringRedisTemplate.class);
            for (String prefix : new String[]{
                    RedisConfig.MAPPING_KEY_PREFIX, RedisConfig.DASHBOARD_KEY_PREFIX, RedisConfig.LOCK_KEY_PREFIX}) {
                String key = prefix + "infra-check";
                template.opsForValue().set(key, "v1");
                assertThat(template.opsForValue().get(key))
                        .as("data-service 必须可读写自身键空间 %s（tasks.md T017 完成判据）", prefix)
                        .isEqualTo("v1");
                template.delete(key);
            }
        });
    }

    @Test
    void cacheTtlAndLockTimeout_shouldBeFixedByDefault_andConfigurable() {
        runner(redisPort).run(context -> {
            RedisTtlProperties ttl = context.getBean(RedisTtlProperties.class);
            assertThat(ttl.getCache())
                    .as("缓存 TTL 默认值必须固定（plan.md#4.2：缓存 TTL 可配置）")
                    .isEqualTo(Duration.ofMinutes(10));
            assertThat(ttl.getLockTimeout())
                    .as("锁超时默认值必须固定（plan.md#4.2：锁超时可配置）")
                    .isEqualTo(Duration.ofMinutes(10));
        });
        runner(redisPort)
                .withPropertyValues("redis.ttl.cache=PT1M", "redis.ttl.lock-timeout=PT2M")
                .run(context -> {
                    RedisTtlProperties ttl = context.getBean(RedisTtlProperties.class);
                    assertThat(ttl.getCache()).as("缓存 TTL 必须可经配置覆盖").isEqualTo(Duration.ofMinutes(1));
                    assertThat(ttl.getLockTimeout()).as("锁超时必须可经配置覆盖").isEqualTo(Duration.ofMinutes(2));
                });
    }

    @Test
    void startup_shouldFailExplicitly_whenRedisUnreachable() throws IOException {
        int deadPort = freePort();
        runner(deadPort).run(context -> {
            RedisConfig.RedisConnectivityValidator validator =
                    context.getBean(RedisConfig.RedisConnectivityValidator.class);
            Throwable thrown = catchThrowable(validator::validate);
            assertThat(thrown)
                    .as("启动期连通性校验失败必须显式报错（plan.md#4.2）")
                    .isInstanceOf(IllegalStateException.class);
            assertThat(thrown.getMessage())
                    .as("失败信息必须指向 Redis 连接，不静默降级")
                    .contains("Redis");
        });
    }

    @Test
    void readiness_shouldMarkDown_whenRedisUnavailable() {
        runner(redisPort).run(context -> {
            RedisHealthIndicator indicator =
                    new RedisHealthIndicator(context.getBean(RedisConnectionFactory.class));
            redisServer.stop();
            redisServer = null;
            Health health = indicator.health();
            assertThat(health.getStatus().getCode())
                    .as("Redis 不可用时 readiness/健康必须显式失败（plan.md#4.3），明细=%s", health.getDetails())
                    .isEqualTo("DOWN");
            assertThat(health.getDetails())
                    .as("失败必须显式携带诊断信息，不静默降级")
                    .containsKey("error");
        });
    }

    @Test
    void connection_shouldBeInjectedViaEnvironmentVariables_andReadinessGroupIncludeRedis() throws IOException {
        Map<String, Object> config;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("application.yml")) {
            assertThat(in).as("application.yml 必须存在").isNotNull();
            config = new Yaml().load(in);
        }
        assertThat(value(config, "spring", "redis", "host"))
                .as("Redis 地址必须经环境变量注入（plan.md#4.2）").isEqualTo("${REDIS_HOST:127.0.0.1}");
        assertThat(value(config, "spring", "redis", "port"))
                .as("Redis 端口必须经环境变量注入").isEqualTo("${REDIS_PORT:6379}");
        assertThat(value(config, "spring", "redis", "password"))
                .as("Redis 密码必须经环境变量注入").isEqualTo("${REDIS_PASSWORD:}");
        assertThat(value(config, "management", "endpoint", "health", "group", "readiness", "include"))
                .as("readiness 必须纳入 Redis 健康（plan.md#4.3）").isEqualTo("readinessState,redis");
    }

    private ApplicationContextRunner runner(int port) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(RedisAutoConfiguration.class))
                .withUserConfiguration(RedisConfig.class)
                .withPropertyValues(
                        "spring.redis.host=127.0.0.1",
                        "spring.redis.port=" + port);
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @SuppressWarnings("unchecked")
    private static Object value(Map<String, Object> config, String... path) {
        Object current = config;
        for (String segment : path) {
            if (!(current instanceof Map)) {
                return null;
            }
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }
}
