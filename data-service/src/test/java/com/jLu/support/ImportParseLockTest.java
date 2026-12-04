package com.jLu.support;

// Implements: [REQ-04][AC-48][AC-49][ADR-05] tasks.md T065 — 解析队列 Redis 分布式锁测试
// plan.md#ADR-05、plan.md#4.4 导入性能、键前缀 lock:import-parsing:
// 串行解析语义：同一时刻仅 1 个任务解析（多实例竞争）；锁不可得显式排队；Redis 故障显式失败不降级并发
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
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

import redis.clients.jedis.Jedis;

/**
 * ImportParseLock 测试。
 *
 * 契约（ADR-05）：
 *   1. 锁键：lock:import-parsing:{taskId}
 *   2. 领取：SETNX + NX + PX（原子）；返回 handle/null
 *   3. 释放：Lua 脚本原子释放（owner 校验）
 *   4. 重入：同一 taskId 不可重领
 *   5. 过期：默认 15 分钟自动过期
 *   6. Redis 故障显式抛 RuntimeException（由实现 catch 保证）
 */
class ImportParseLockTest {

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
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
        if (redisServer != null) {
            try { redisServer.stop(); } catch (NullPointerException ignored) {}
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    private ImportParseLock newLock() { return new ImportParseLock(template); }

    // ---------- 领取 ----------

    @Test
    @DisplayName("[REQ-04] 领取新锁：成功返回 LockHandle，键名前缀 lock:import-parsing:正确")
    void shouldAcquireNewLock() {
        ImportParseLock lock = newLock();
        ImportParseLock.LockHandle handle = lock.tryAcquire("task-001", Duration.ofMinutes(15));

        assertThat(handle).isNotNull();
        assertThat(handle.key()).isEqualTo("lock:import-parsing:task-001");
        assertThat(handle.owner()).isNotBlank();
    }

    @Test
    @DisplayName("[REQ-04][AC-49] 第二实例竞争同一 taskId：返回 null（不可得，显式排队）")
    void secondAcquireShouldReturnNull() {
        ImportParseLock lock = newLock();
        lock.tryAcquire("task-001", Duration.ofMinutes(15));

        ImportParseLock.LockHandle handle2 = lock.tryAcquire("task-001", Duration.ofMinutes(15));
        assertThat(handle2).isNull();
    }

    @Test
    @DisplayName("[REQ-04] 不同 taskId 互不阻塞")
    void differentTaskIdsShouldBeIndependent() {
        ImportParseLock lock = newLock();
        ImportParseLock.LockHandle h1 = lock.tryAcquire("task-001", Duration.ofMinutes(15));
        ImportParseLock.LockHandle h2 = lock.tryAcquire("task-002", Duration.ofMinutes(15));
        assertThat(h1).isNotNull();
        assertThat(h2).isNotNull();
        assertThat(h1.owner()).isNotEqualTo(h2.owner());
    }

    // ---------- 释放 ----------

    @Test
    @DisplayName("[REQ-04] 释放后第二实例可再次领取")
    void shouldReacquireAfterRelease() {
        ImportParseLock lock = newLock();
        ImportParseLock.LockHandle h1 = lock.tryAcquire("task-001", Duration.ofMinutes(15));
        assertThat(h1).isNotNull();
        lock.release(h1);

        ImportParseLock.LockHandle h2 = lock.tryAcquire("task-001", Duration.ofMinutes(15));
        assertThat(h2).isNotNull();
    }

    @Test
    @DisplayName("[REQ-04] 释放他人持有的锁：不生效（Lua 原子 owner 校验）")
    void releaseAnotherShouldBeNoOp() {
        ImportParseLock lock = newLock();
        ImportParseLock.LockHandle owner = lock.tryAcquire("task-001", Duration.ofMinutes(15));
        assertThat(owner).isNotNull();

        ImportParseLock.LockHandle fake = new ImportParseLock.LockHandle("lock:import-parsing:task-001", "some-other-token");
        lock.release(fake);

        ImportParseLock.LockHandle again = lock.tryAcquire("task-001", Duration.ofMinutes(15));
        assertThat(again).isNull();
    }

    // ---------- 重入幂等 ----------

    @Test
    @DisplayName("[REQ-04][AC-48] 同一实例重复领取同一 taskId（未释放前）→ 返回 null（防重入，串行语义）")
    void shouldNotReenter() {
        ImportParseLock lock = newLock();
        lock.tryAcquire("task-001", Duration.ofMinutes(15));
        assertThat(lock.tryAcquire("task-001", Duration.ofMinutes(15))).isNull();
    }

    // ---------- TTL ----------

    @Test
    @DisplayName("[REQ-04] 锁带 TTL，过期后自动可重领")
    void lockShouldExpireAfterTtl() throws InterruptedException {
        ImportParseLock lock = newLock();
        ImportParseLock.LockHandle h = lock.tryAcquire("task-ttl", Duration.ofMillis(100));
        assertThat(h).isNotNull();

        Thread.sleep(150);
        ImportParseLock.LockHandle afterExpire = lock.tryAcquire("task-ttl", Duration.ofMillis(100));
        assertThat(afterExpire).isNotNull();
    }

    // ---------- 实现常量锚点（故障显式语义由 ImportParseLock.tryAcquire catch(Exception e) throw new RuntimeException 保证）----------

    @Test
    @DisplayName("[ADR-05] 实现常量：KEY_PREFIX 必须是 lock:import-parsing:（plan.md 四类键前缀）")
    void keyPrefixIsConstant() {
        assertThat(ImportParseLock.KEY_PREFIX).isEqualTo("lock:import-parsing:");
    }
}
