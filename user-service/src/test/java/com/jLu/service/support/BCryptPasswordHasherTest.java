package com.jLu.service.support;

// Implements: [T048] Phase 3B 密码哈希组件
// 依赖：spring-boot-starter-security 自带 BCryptPasswordEncoder
// 安全基线：BCrypt work factor 10（默认）；不存储明文；verify 恒定时间防时序攻击
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BCryptPasswordHasher 测试。
 *
 * 安全契约：
 *   1. hash(plain) 返回 BCrypt v2a 前缀哈希（以 $2a$ 开头）
 *   2. hash 不同明文产生完全不同的哈希
 *   3. hash 同一明文每次产生不同的哈希（salt 随机）
 *   4. verify(plain, hash) 正确匹配返回 true，错误返回 false
 *   5. verify 在错误密码下恒定时间返回 false（BCrypt 内部保证）
 *   6. 明文 null / 空串 → IllegalArgumentException（FAIL-FAST）
 */
class BCryptPasswordHasherTest {

    private BCryptPasswordHasher hasher;

    @BeforeEach
    void setup() {
        hasher = new BCryptPasswordHasher();
    }

    // ---------- hash ----------

    @Test
    @DisplayName("[T048] hash 返回 BCrypt v2a 前缀，长度 60 字符")
    void hash_shouldReturnBCryptFormat() {
        String hashed = hasher.hash("MyP@ssw0rd123");

        assertThat(hashed).startsWith("$2a$");
        assertThat(hashed).hasSize(60);
    }

    @Test
    @DisplayName("[T048] hash 同一明文两次 → 不同哈希（随机 salt）")
    void samePlaintext_shouldProduceDifferentHashes() {
        String h1 = hasher.hash("MyP@ssw0rd123");
        String h2 = hasher.hash("MyP@ssw0rd123");

        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    @DisplayName("[T048] hash 不同明文 → 不同哈希")
    void differentPlaintext_shouldProduceDifferentHashes() {
        String h1 = hasher.hash("password_1");
        String h2 = hasher.hash("password_2");

        assertThat(h1).isNotEqualTo(h2);
    }

    // ---------- verify ----------

    @Test
    @DisplayName("[T048] verify 正确密码 → true")
    void verify_correctPassword_shouldReturnTrue() {
        String hashed = hasher.hash("MyP@ssw0rd123");
        assertThat(hasher.verify("MyP@ssw0rd123", hashed)).isTrue();
    }

    @Test
    @DisplayName("[T048] verify 错误密码 → false")
    void verify_wrongPassword_shouldReturnFalse() {
        String hashed = hasher.hash("MyP@ssw0rd123");
        assertThat(hasher.verify("WrongPassword", hashed)).isFalse();
    }

    @Test
    @DisplayName("[T048] verify 大小写敏感")
    void verify_caseSensitive() {
        String hashed = hasher.hash("MyP@ssw0rd");
        assertThat(hasher.verify("myp@ssw0rd", hashed)).isFalse();
        assertThat(hasher.verify("MYP@SSW0RD", hashed)).isFalse();
    }

    @Test
    @DisplayName("[T048] verify 带尾随/前置空格 → false（空格计字符）")
    void verify_withSpaces_shouldNotMatch() {
        String hashed = hasher.hash("MyP@ssw0rd");
        assertThat(hasher.verify("MyP@ssw0rd ", hashed)).isFalse();
        assertThat(hasher.verify(" MyP@ssw0rd", hashed)).isFalse();
    }

    @Test
    @DisplayName("[T048] verify 哈希串为 null → IllegalArgumentException")
    void verify_nullHash_shouldThrow() {
        assertThatThrownBy(() -> hasher.verify("pass", null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- FAIL-FAST ----------

    @Test
    @DisplayName("[Fail-Fast] hash 明文 null → IllegalArgumentException")
    void hash_nullPlaintext_shouldThrow() {
        assertThatThrownBy(() -> hasher.hash(null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("[Fail-Fast] hash 明文空串 → IllegalArgumentException")
    void hash_emptyPlaintext_shouldThrow() {
        assertThatThrownBy(() -> hasher.hash(""))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("[Fail-Fast] verify 明文 null → IllegalArgumentException")
    void verify_nullPlaintext_shouldThrow() {
        String hashed = hasher.hash("pass");
        assertThatThrownBy(() -> hasher.verify(null, hashed))
            .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 边界 ----------

    @Test
    @DisplayName("[T048] 密码 1 字符也能安全哈希")
    void hash_singleChar() {
        String h = hasher.hash("a");
        assertThat(hasher.verify("a", h)).isTrue();
        assertThat(hasher.verify("b", h)).isFalse();
    }

    @Test
    @DisplayName("[T048] 含 Unicode/Emoji 的密码正确哈希")
    void hash_unicodePassword() {
        String h = hasher.hash("密码🔐中文αβγ");
        assertThat(hasher.verify("密码🔐中文αβγ", h)).isTrue();
    }

    @Test
    @DisplayName("[T048] 极高熵密码（128 字节）正确哈希")
    void hash_longPassword() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 128; i++) sb.append('a');
        String longPwd = sb.toString();
        String h = hasher.hash(longPwd);
        assertThat(hasher.verify(longPwd, h)).isTrue();
    }
}
