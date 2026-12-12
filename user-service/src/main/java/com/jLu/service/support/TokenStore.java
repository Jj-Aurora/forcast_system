package com.jLu.service.support;

// Implements: [ARCH-ADR-03][AC-02] tasks.md T051 — TokenStore（Redis 键空间 user:token:）
// plan.md#ADR-03、plan.md#4.4 认证安全
// 键前缀统一 user:token:sha256hex（plan.md 四类键前缀规范）
// 不建 sys_access_token 表（用户裁决 2026-11-26）
// 不提供 /internal/auth/introspect 端点（网关直读 Redis，ADR-03）

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Redis 令牌会话存储。
 * <p>
 * 协议（ADR-03）：
 * <pre>
 *   键   = user:token:{SHA256(plainToken)}   （只存摘要，防令牌泄露）
 *   值   = JSON: {userId, roles, dataScope, orgCode, issuedAt}
 *   TTL  = configurable（默认 12 小时）
 * </pre>
 * <p>
 * 不透明令牌 = SecureRandom(32 bytes) → 64 hex chars（高熵，不可预测）。
 * <p>
 * Redis 故障显式抛出底层异常，不回退伪会话（plan.md §4.1）。
 */
public final class TokenStore {

    /** 键前缀：用户令牌（plan.md 四类键前缀规范）。 */
    static final String KEY_PREFIX = "user:token:";

    private final StringRedisTemplate template;
    private final Clock clock;
    private final Duration defaultTtl;
    private final ObjectMapper objectMapper;
    private final SecureRandom secureRandom;

    public TokenStore(StringRedisTemplate template, Clock clock, Duration defaultTtl) {
        this.template = template;
        this.clock = clock;
        this.defaultTtl = defaultTtl;
        this.objectMapper = new ObjectMapper();
        this.secureRandom = new SecureRandom();
    }

    // ---------- 会话 DTO ----------

    /** 成功签发或校验返回的会话信息（不可变）。 */
    public static final class Session {
        private final String token;
        private final String key;
        private final String userId;
        private final Set<String> roles;
        private final String dataScope;
        private final String orgCode;
        private final Instant issuedAt;

        Session(String token, String key, String userId, Set<String> roles,
                String dataScope, String orgCode, Instant issuedAt) {
            this.token = token;
            this.key = key;
            this.userId = userId;
            this.roles = Collections.unmodifiableSet(new LinkedHashSet<>(roles));
            this.dataScope = dataScope;
            this.orgCode = orgCode;
            this.issuedAt = issuedAt;
        }

        /** 明文令牌（只返回给签发调用者；verify 返回的也含原始明文，由调用方管理暴露面）。 */
        public String token()       { return token; }
        /** Redis 键名（调试用）。 */
        public String key()         { return key; }
        public String userId()      { return userId; }
        public Set<String> roles()  { return roles; }
        public String dataScope()   { return dataScope; }
        public String orgCode()     { return orgCode; }
        public Instant issuedAt()   { return issuedAt; }
    }

    // ---------- 核心 API ----------

    /**
     * 签发新会话。高熵随机令牌，Redis 存摘要键 + 会话 JSON + TTL。
     *
     * @param userId     用户 ID
     * @param roles      角色集合
     * @param dataScope  数据范围（GLOBAL/DEPARTMENT/PERSONAL/CUSTOM）
     * @param orgCode    组织编码（可为 null）
     * @param ttl        TTL；null 则用默认值
     */
    public Session issue(String userId, Set<String> roles, String dataScope,
                          String orgCode, Duration ttl) {
        String plainToken = newOpaqueToken();
        String key = KEY_PREFIX + sha256Hex(plainToken);
        Duration effectiveTtl = (ttl != null) ? ttl : defaultTtl;

        Instant issuedAt = Instant.now(clock);
        Map<String, Object> payload = new java.util.HashMap<>();
        // plan.md#2.6 身份上下文契约：值 JSON {"userId":…,"roles":[…],"scope":"…"}（userId 为数字；网关 Identity.parse 同口径）
        payload.put("userId", Long.valueOf(userId));
        payload.put("roles", new LinkedHashSet<>(roles));
        payload.put("scope", dataScope);
        payload.put("orgCode", orgCode);   // 允许 null
        payload.put("issuedAt", issuedAt.toString());
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize token session", e);
        }

        // Redis 写入；故障显式抛（plan.md §4.1 不静默降级）
        template.opsForValue().set(key, json, effectiveTtl);

        return new Session(plainToken, key, userId, roles, dataScope, orgCode, issuedAt);
    }

    /**
     * 校验令牌：SHA-256 明文 → GET → 返回会话；未命中返回 null。
     */
    public Session verify(String plainToken) {
        if (plainToken == null || plainToken.isEmpty()) {
            return null;
        }
        String key = KEY_PREFIX + sha256Hex(plainToken);
        String json;
        try {
            json = template.opsForValue().get(key);
        } catch (Exception e) {
            // Redis 故障显式抛（不回退伪会话）
            throw new RuntimeException("Redis unavailable while verifying token", e);
        }
        if (json == null) {
            return null;
        }
        return parseSession(plainToken, key, json);
    }

    /**
     * 注销：立即删除 Redis 键；同令牌多次调用幂等。
     */
    public void logout(String plainToken) {
        if (plainToken == null || plainToken.isEmpty()) {
            return;   // 空值安全返回
        }
        String key = KEY_PREFIX + sha256Hex(plainToken);
        try {
            template.delete(key);
        } catch (Exception e) {
            throw new RuntimeException("Redis unavailable while deleting token", e);
        }
    }

    // ---------- 工具 ----------

    /** 高熵随机不透明令牌：SecureRandom 32 字节 → 64 hex chars。 */
    private String newOpaqueToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private Session parseSession(String plainToken, String key, String json) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = objectMapper.readValue(json, Map.class);

            @SuppressWarnings("unchecked")
            java.util.List<String> rolesList = (java.util.List<String>) map.get("roles");
            Set<String> roles = new LinkedHashSet<>(rolesList);

            String orgCode = (String) map.get("orgCode");
            if (orgCode != null && orgCode.isEmpty()) {
                orgCode = null;
            }

            return new Session(
                plainToken,
                key,
                String.valueOf(map.get("userId")),   // plan.md#2.6：payload userId 为数字，会话 API 保持 String（DTO 口径）
                roles,
                (String) map.get("scope"),           // plan.md#2.6：字段名为 scope
                orgCode,
                Instant.parse((String) map.get("issuedAt"))
            );
        } catch (Exception e) {
            // 数据损坏：显式抛
            throw new IllegalStateException("Malformed token session data", e);
        }
    }
}
