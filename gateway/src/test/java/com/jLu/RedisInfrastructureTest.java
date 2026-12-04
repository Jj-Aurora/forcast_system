package com.jLu;

// Implements: [ARCH-ADR-03][ARCH-ADR-05] tasks.md T017 — plan.md#4.2 Redis 配置行逐项对齐：
// 网关直读令牌键空间 user:token:（ADR-03，仅存摘要）、地址/密码经环境变量注入、
// 启动期校验连通性失败显式报错；Redis 不可用时 readiness 显式失败（plan.md#4.3）。
// 令牌 TTL 归用户服务配置（plan.md#4.2）；网关读写走 Reactive 非阻塞客户端。
// Redis 集成使用 RESP/TCP 兼容内存替身（plan.md#5.2，用户裁决 2026-11-30），CI 用 Testcontainers Redis。
import com.github.fppt.jedismock.RedisServer;
import com.jLu.config.RedisConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.redis.RedisHealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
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
    void tokenKeySpace_shouldUseUserTokenPrefix_andReadWriteReactively() {
        runner(redisPort).run(context -> {
            assertThat(RedisConfig.TOKEN_KEY_PREFIX)
                    .as("网关直读键前缀必须为 user:token:（plan.md#ADR-03、plan.md#4.2 Redis）")
                    .isEqualTo("user:token:");
            ReactiveStringRedisTemplate template = context.getBean(ReactiveStringRedisTemplate.class);
            String key = RedisConfig.TOKEN_KEY_PREFIX + "infra-check";
            template.opsForValue().set(key, "v1").block();
            assertThat(template.opsForValue().get(key).block())
                    .as("网关必须可读写令牌键空间（tasks.md T017 完成判据）")
                    .isEqualTo("v1");
            template.delete(key).block();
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
                .withConfiguration(AutoConfigurations.of(
                        RedisAutoConfiguration.class, RedisReactiveAutoConfiguration.class))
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
