package com.jLu.service.support;

// Implements: [REQ-05][AC-07][AC-44] tasks.md T067-T068 — 字段映射 Redis 缓存测试
// plan.md#2.7 人工确认与校验判重、spec.md#非功能需求-缓存
// 键前缀：data:mapping:{fingerprint}
// 缓存命中→直接用；未命中→AI 预映射路径不变（T071-T072）；
// 条件写入（仅在映射结构无破坏性变化时更新）防并发覆盖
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
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import redis.clients.jedis.Jedis;

/**
 * MappingCacheStore 测试。
 *
 * 契约：
 *   1. 键：data:mapping:{fingerprint}，fingerprint = SHA-256(trimmed+lowered headers list)
 *   2. 读：get(fingerprint) 返回 cached mapping or null（未命中）
 *   3. 写：put(fingerprint, mapping, expectedVersion) 条件更新——
 *      版本不冲突→写入；版本冲突→抛 ConflictException（防并发覆盖）
 *   4. 不可空：fingerprint null → IllegalArgumentException
 *   5. TTL：默认 10 分钟
 */
class MappingCacheStoreTest {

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

    private MappingCacheStore newStore() {
        return new MappingCacheStore(template, Duration.ofMinutes(10));
    }

    // ---------- 未命中 ----------

    @Test
    @DisplayName("[REQ-05] 指纹未命中 → 返回 null（让上层走 AI 预映射）")
    void shouldReturnNull_whenCacheMiss() {
        MappingCacheStore store = newStore();
        MappingCacheStore.MappingEntry entry = store.get("fingerprint-abc");
        assertThat(entry).isNull();
    }

    // ---------- 写入 + 读 ----------

    @Test
    @DisplayName("[REQ-05] 写入 + 读出：键前缀 data:mapping:，数据完整保留")
    void shouldWriteAndRead() {
        MappingCacheStore store = newStore();
        Map<String, MappingCacheStore.MappingField> fields = new LinkedHashMap<>();
        fields.put("姓名", MappingCacheStore.MappingField.complete("name"));
        fields.put("学校", MappingCacheStore.MappingField.complete("school"));

        MappingCacheStore.MappingEntry toWrite = new MappingCacheStore.MappingEntry(
            "fingerprint-abc", fields, 1);
        store.put(toWrite, null);   // 首次写 expectedVersion=null

        MappingCacheStore.MappingEntry read = store.get("fingerprint-abc");
        assertThat(read).isNotNull();
        assertThat(read.fields()).hasSize(2);
        assertThat(read.fields().get("姓名").systemFieldKey()).isEqualTo("name");
        assertThat(read.version()).isEqualTo(1);
    }

    @Test
    @DisplayName("[REQ-05] 不同指纹独立（互不污染）")
    void differentFingerprintsAreIsolated() {
        MappingCacheStore store = newStore();
        Map<String, MappingCacheStore.MappingField> fields1 = new LinkedHashMap<>();
        fields1.put("A", MappingCacheStore.MappingField.complete("a"));
        store.put(new MappingCacheStore.MappingEntry("fp-1", fields1, 1), null);

        Map<String, MappingCacheStore.MappingField> fields2 = new LinkedHashMap<>();
        fields2.put("B", MappingCacheStore.MappingField.complete("b"));
        store.put(new MappingCacheStore.MappingEntry("fp-2", fields2, 1), null);

        assertThat(store.get("fp-1").fields()).containsOnlyKeys("A");
        assertThat(store.get("fp-2").fields()).containsOnlyKeys("B");
    }

    // ---------- 条件写入：版本冲突防并发覆盖 ----------

    @Test
    @DisplayName("[AC-44] 条件写入：版本匹配→成功更新；版本冲突→抛 ConflictException")
    void conditionalPut_shouldUseVersionToPreventOverwrite() {
        MappingCacheStore store = newStore();

        // 用户 A 版本 1
        Map<String, MappingCacheStore.MappingField> v1 = new LinkedHashMap<>();
        v1.put("姓名", MappingCacheStore.MappingField.dictionary("name_from_dict"));
        store.put(new MappingCacheStore.MappingEntry("fp-x", v1, 1), null);

        // 用户 B 用 expectedVersion=null（以为没人写过）→ 应冲突
        Map<String, MappingCacheStore.MappingField> v2 = new LinkedHashMap<>();
        v2.put("姓名", MappingCacheStore.MappingField.aiSemantic("name_from_ai", "0.95"));

        assertThatThrownBy(() ->
            store.put(new MappingCacheStore.MappingEntry("fp-x", v2, 2), null))
            .isInstanceOf(MappingCacheStore.VersionConflictException.class);

        // 用户 A 用 expectedVersion=1（匹配自己看到的版本）→ 成功
        store.put(new MappingCacheStore.MappingEntry("fp-x", v2, 2), 1);

        MappingCacheStore.MappingEntry after = store.get("fp-x");
        assertThat(after.version()).isEqualTo(2);
        assertThat(after.fields().get("姓名").matchMode()).isEqualTo("ai_semantic");
    }

    @Test
    @DisplayName("[REQ-05] 同一实例条件写入（expectedVersion 正确）→ 幂等成功")
    void conditionalPut_withMatchingVersion_ok() {
        MappingCacheStore store = newStore();

        Map<String, MappingCacheStore.MappingField> f1 = new LinkedHashMap<>();
        f1.put("X", MappingCacheStore.MappingField.complete("x"));
        store.put(new MappingCacheStore.MappingEntry("fp-y", f1, 1), null);

        // expectedVersion=1 匹配当前版本
        Map<String, MappingCacheStore.MappingField> f2 = new LinkedHashMap<>();
        f2.put("X", MappingCacheStore.MappingField.complete("x2"));
        store.put(new MappingCacheStore.MappingEntry("fp-y", f2, 2), 1);

        assertThat(store.get("fp-y").version()).isEqualTo(2);
    }

    // ---------- 非法参数 FAIL-FAST ----------

    @Test
    @DisplayName("[Fail-Fast] fingerprint null → IllegalArgumentException")
    void nullFingerprint_shouldThrow() {
        MappingCacheStore store = newStore();
        assertThatThrownBy(() -> store.get(null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 实现常量锚点 ----------

    @Test
    @DisplayName("[plan.md 四类键前缀] MappingCacheStore 键前缀 = data:mapping:")
    void keyPrefixIsConstant() {
        assertThat(MappingCacheStore.KEY_PREFIX).isEqualTo("data:mapping:");
    }
}
