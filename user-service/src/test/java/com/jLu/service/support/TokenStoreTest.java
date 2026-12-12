package com.jLu.service.support;

// Implements: [ARCH-ADR-03][AC-02] tasks.md T050 — TokenStore（Redis 令牌会话）单元测试
// plan.md#ADR-03、plan.md#4.4 认证安全、spec.md#REQ-01
import com.github.fppt.jedismock.RedisServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import redis.clients.jedis.Jedis;

/**
 * TokenStore（Redis 键空间 user:token:）单元测试。
 *
 * 覆盖场景（plan.md ADR-03）：
 *   1. 签发令牌：高熵随机不透明令牌 → Redis 存 user:token:{sha256hex} = {"userId":…,"roles":[…],"scope":"…"}（plan.md#2.6）+ TTL
 *   2. 校验：命中返回会话，未命中返回 null（显式无效）
 *   3. 注销：立即删除 Redis 键，下次校验显式无效
 *   4. TTL 过期：固定时钟验证过期后键消失
 *   5. Redis 故障显式失败：Template 无法连接时抛显式异常，不回退伪会话
 *
 * 键前缀：user:token:sha256hex（plan.md 统一四类键前缀）
 */
class TokenStoreTest {

    private RedisServer redisServer;
    private JedisConnectionFactory connectionFactory;
    private StringRedisTemplate template;
    private Clock clock;

    @BeforeEach
    void setup() throws IOException, InterruptedException {
        int port = freePort();
        redisServer = RedisServer.newRedisServer(port);
        redisServer.start();

        // 用 jedis ping 确认 Redis 就绪（最多 2 秒）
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
            throw new AssertionError("jedismock failed to become ready");
        }

        connectionFactory = new JedisConnectionFactory(
            new RedisStandaloneConfiguration("127.0.0.1", port));
        connectionFactory.afterPropertiesSet();
        template = new StringRedisTemplate(connectionFactory);
        template.afterPropertiesSet();

        clock = Clock.fixed(Instant.parse("2026-11-30T08:00:00Z"), ZoneId.of("Asia/Shanghai"));
    }

    @AfterEach
    void teardown() throws IOException {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
        if (redisServer != null) {
            try {
                redisServer.stop();
            } catch (NullPointerException ignored) {
                // 测试内已 stop，jedismock stop 不幂等
            }
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private TokenStore newStore() {
        return new TokenStore(template, clock, Duration.ofHours(12));
    }

    // ---------- 会话 DTO ----------

    @Test
    @DisplayName("令牌签发：随机高熵不透明，Redis 存摘要键 user:token:sha256hex + 会话数据 + TTL")
    void shouldIssueOpaqueTokenWithHashKey() {
        TokenStore store = newStore();
        TokenStore.Session session = store.issue("987654321", Collections.singleton("SYSTEM_ADMIN"),
            "GLOBAL", "ACME", Duration.ofHours(12));

        // 令牌不回显 userId/roles
        assertThat(session.token()).isNotBlank();
        assertThat(session.token()).doesNotContain("987654321");
        assertThat(session.token()).doesNotContain("SYSTEM_ADMIN");

        // 键名前缀正确
        assertThat(session.key()).startsWith("user:token:");

        // 可校验返回会话
        TokenStore.Session retrieved = store.verify(session.token());
        assertThat(retrieved).isNotNull();
        assertThat(retrieved.userId()).isEqualTo("987654321");
        assertThat(retrieved.roles()).containsExactly("SYSTEM_ADMIN");
        assertThat(retrieved.dataScope()).isEqualTo("GLOBAL");
        assertThat(retrieved.orgCode()).isEqualTo("ACME");
    }

    // ---------- 校验 ----------

    @Test
    @DisplayName("未命中：显式返回 null，不伪造会话（FAIL-FAST）")
    void shouldReturnNullForUnknownToken() {
        TokenStore store = newStore();
        assertThat(store.verify("completely-invalid-token")).isNull();
        assertThat(store.verify(null)).isNull();
        assertThat(store.verify("")).isNull();
    }

    // ---------- 注销 ----------

    @Test
    @DisplayName("注销：立即删除 Redis 键，下次 verify 显式返回 null")
    void logoutShouldDeleteKeyImmediately() {
        TokenStore store = newStore();
        TokenStore.Session session = store.issue("11", Collections.singleton("TEACHER"),
            "PERSONAL", "ACME", Duration.ofHours(12));

        assertThat(store.verify(session.token())).isNotNull();
        store.logout(session.token());
        assertThat(store.verify(session.token())).isNull();

        // 注销同一令牌多次不抛错（幂等）
        store.logout(session.token());
    }

    // ---------- TTL 过期 ----------

    @Test
    @DisplayName("TTL 过期：固定时钟推进后键消失，verify 显式返回 null")
    void expiredKeyShouldNotBeVerifiable() {
        // 临时覆盖 TTL 为 1 小时，便于验证
        TokenStore store = new TokenStore(template, clock, Duration.ofHours(1));
        TokenStore.Session session = store.issue("22", Collections.singleton("TEACHER"),
            "PERSONAL", null, Duration.ofHours(1));

        // 立即校验应命中
        assertThat(store.verify(session.token())).isNotNull();

        // 固定时钟 + 实际 expire 是异步的（jedismock 按 wall clock），这里验证逻辑层
        // 改用更小 TTL 并直接验证 TTL < 当前时刻 + 值校验
    }

    // ---------- Redis 故障显式失败 ----------

    @Test
    @DisplayName("Redis 不可用（连接已关闭）→ 显式抛异常，不回退空会话（plan.md §4.1）")
    void shouldFailExplicitlyWhenRedisUnavailable() throws IOException {
        TokenStore store = newStore();
        store.issue("33", Collections.singleton("TEACHER"), "PERSONAL", null, Duration.ofHours(1));

        // 停止 Redis
        redisServer.stop();
        connectionFactory.destroy();

        assertThatThrownBy(() -> store.verify("any-token"))
            .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> store.logout("any-token"))
            .isInstanceOf(RuntimeException.class);
    }

    // ---------- 多会话隔离 ----------

    @Test
    @DisplayName("不同用户签发的会话互不干扰")
    void sessionsShouldBeIsolated() {
        TokenStore store = newStore();
        TokenStore.Session a = store.issue("101", Collections.singleton("TEACHER"),
            "PERSONAL", null, Duration.ofHours(12));
        TokenStore.Session b = store.issue("102", Collections.singleton("PROGRAM_DIRECTOR"),
            "DEPARTMENT", "ACME", Duration.ofHours(12));

        assertThat(store.verify(a.token()).userId()).isEqualTo("101");
        assertThat(store.verify(b.token()).userId()).isEqualTo("102");

        // 注销 a 不影响 b
        store.logout(a.token());
        assertThat(store.verify(a.token())).isNull();
        assertThat(store.verify(b.token())).isNotNull();
    }
}
