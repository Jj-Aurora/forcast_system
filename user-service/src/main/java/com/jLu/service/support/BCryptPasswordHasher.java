package com.jLu.service.support;

// Implements: [T048] Phase 3B 密码哈希组件
// 安全基线：BCrypt work factor 10；不存储明文；verify 恒定时间防时序攻击
// 依赖：spring-boot-starter-security（BCryptPasswordEncoder 已包含）
// 纯业务组件：无 Spring 注解，可 @Bean 注入或直接 new

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * BCrypt 密码哈希器。
 * <p>
 * 核心契约：
 * <ul>
 *   <li>hash(plain) → 返回 BCrypt v2a 格式，长度固定 60，每次随机 salt</li>
 *   <li>verify(plain, hash) → 恒定时间比较，防时序攻击</li>
 *   <li>明文 null/空串 → IllegalArgumentException（FAIL-FAST）</li>
 * </ul>
 * <p>
 * 不硬编码密钥——BCrypt 本身是自适应哈希算法，work factor 控制计算强度。
 * 生产环境可通过构造参数覆盖 work factor（默认 10）。
 */
public final class BCryptPasswordHasher {

    private final BCryptPasswordEncoder encoder;

    /** 默认 work factor = 10（安全基线）。 */
    public BCryptPasswordHasher() {
        this(10);
    }

    /**
     * 自定义 work factor（生产环境建议 ≥ 10；值越大越安全但越慢）。
     */
    public BCryptPasswordHasher(int workFactor) {
        if (workFactor < 4 || workFactor > 31) {
            throw new IllegalArgumentException("workFactor must be between 4 and 31");
        }
        this.encoder = new BCryptPasswordEncoder(workFactor);
    }

    /**
     * 哈希明文密码。
     *
     * @param plain 明文密码；null 或空串 → IllegalArgumentException
     * @return BCrypt v2a 格式哈希（长度 60）
     */
    public String hash(String plain) {
        if (plain == null) throw new IllegalArgumentException("plaintext must not be null");
        if (plain.isEmpty()) throw new IllegalArgumentException("plaintext must not be empty");
        return encoder.encode(plain);
    }

    /**
     * 验证明文密码是否匹配哈希。
     *
     * @param plain 待验证明文；null → IllegalArgumentException
     * @param hash  BCrypt 哈希；null → IllegalArgumentException
     * @return 匹配 → true；不匹配 → false（恒定时间）
     */
    public boolean verify(String plain, String hash) {
        if (plain == null) throw new IllegalArgumentException("plaintext must not be null");
        if (hash == null) throw new IllegalArgumentException("hash must not be null");
        return encoder.matches(plain, hash);
    }
}
