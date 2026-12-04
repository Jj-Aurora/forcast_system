package com.jLu.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.exception.*;
import com.jLu.mapper.SysRoleMapper;
import com.jLu.mapper.SysUserMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.BCryptPasswordHasher;
import com.jLu.service.support.TokenStore;
import com.jLu.service.support.TokenStore.Session;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AuthService — 登录/注册/登出编排服务
 * Implements: [REQ-01] [AC-01/02] — tasks.md T048/T049
 * 完成判据：登录主链路 查用户→验密码→签令牌→写审计；登出 → 注销令牌→写审计
 * ArchUnit: Controller → AuthService → SysUserMapper
 */
@Service
public class AuthService {

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final BCryptPasswordHasher passwordHasher;
    private final TokenStore tokenStore;
    private final AuditRecorder auditRecorder;
    private final ObjectMapper jsonMapper;

    @Value("${auth.token.ttl.hours:12}")
    private int tokenTtlHours;

    public AuthService(SysUserMapper userMapper,
                       SysRoleMapper roleMapper,
                       BCryptPasswordHasher passwordHasher,
                       TokenStore tokenStore,
                       AuditRecorder auditRecorder) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.passwordHasher = passwordHasher;
        this.tokenStore = tokenStore;
        this.auditRecorder = auditRecorder;
        this.jsonMapper = new ObjectMapper();
    }

    // ===== 登录 =====

    /**
     * 登录：查用户 → 验密码 → 验状态启用 → 签令牌 → 写审计
     * Implements: [AC-01/02] — 失败显式（密码错误/用户停用/用户不存在）
     */
    public Map<String, Object> login(String username, String plainPassword) {
        if (username == null || username.isEmpty()) {
            throw new BusinessValidationException("username 不可为空");
        }
        if (plainPassword == null || plainPassword.isEmpty()) {
            throw new BusinessValidationException("password 不可为空");
        }

        // Step 1: 查用户
        Map<String, Object> user = userMapper.findByUsername(username);
        if (user == null) {
            auditRecorder.record(loginFailedRecord(username, "USER_NOT_FOUND"));
            throw new UnauthenticatedException("用户名或密码错误");
        }

        Long userId = ((Number) user.get("id")).longValue();
        String storedHash = (String) user.get("password_hash");
        int status = ((Number) user.get("status")).intValue();

        // Step 2: 验密码
        if (!passwordHasher.verify(plainPassword, storedHash)) {
            auditRecorder.record(loginFailedRecord(username, "WRONG_PASSWORD"));
            throw new UnauthenticatedException("用户名或密码错误");
        }

        // Step 3: 验状态（1 启用，0 停用）
        if (status != 1) {
            auditRecorder.record(loginFailedRecord(username, "USER_DISABLED"));
            throw new ForbiddenOperationException("账号已停用");
        }

        // Step 4: 查角色
        List<String> roleCodes = roleMapper.findRoleCodesByUserId(userId);
        Set<String> roles = new HashSet<>(roleCodes);

        // Step 5: 签令牌
        Duration ttl = Duration.ofHours(tokenTtlHours);
        Session session = tokenStore.issue(String.valueOf(userId), roles, "GLOBAL", null, ttl);

        // Step 6: 写审计（登录成功）
        auditRecorder.record(AuditRecord.builder()
                .operationType("LOGIN")
                .targetType("USER")
                .targetId(String.valueOf(userId))
                .actor(username)
                .scope("GLOBAL")
                .detail(jsonOf(mapOf("username", username, "roles", roleCodes)))
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());

        // 返回 DTO（Entity 不外泄）
        Map<String, Object> result = new HashMap<>();
        result.put("token", session.token());
        result.put("userId", userId);
        result.put("username", username);
        result.put("roles", roleCodes);
        result.put("expiresAt", session.issuedAt().plus(ttl).toString());
        return result;
    }

    // ===== 注册 =====

    /**
     * 注册：查重 → 加密密码 → 插入 → 写审计
     * Implements: [REQ-01] — 仅密码哈希入库，不存明文
     */
    @Transactional(rollbackFor = Exception.class)
    public Long register(String username, String plainPassword) {
        if (username == null || username.isEmpty()) {
            throw new BusinessValidationException("username 不可为空");
        }
        if (plainPassword == null || plainPassword.isEmpty()) {
            throw new BusinessValidationException("password 不可为空");
        }

        // Step 1: 查重
        int count = userMapper.countByUsername(username);
        if (count > 0) {
            throw new StateConflictException("用户名已存在");
        }

        // Step 2: BCrypt 加密
        String hash = passwordHasher.hash(plainPassword);

        // Step 3: 插入
        AtomicLong holder = new AtomicLong();
        userMapper.insert(username, hash, holder);
        Long userId = holder.get();

        // Step 4: 写审计
        auditRecorder.record(AuditRecord.builder()
                .operationType("USER_REGISTER")
                .targetType("USER")
                .targetId(String.valueOf(userId))
                .actor(username)
                .scope("GLOBAL")
                .detail(jsonOf(mapOf("username", username)))
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());

        return userId;
    }

    // ===== 登出 =====

    /**
     * 登出：注销令牌 → 写审计
     */
    public void logout(String plainToken, Long userId) {
        if (plainToken == null || plainToken.isEmpty()) {
            throw new BusinessValidationException("token 不可为空");
        }

        tokenStore.logout(plainToken);

        auditRecorder.record(AuditRecord.builder()
                .operationType("LOGOUT")
                .targetType("USER")
                .targetId(String.valueOf(userId != null ? userId : 0L))
                .actor(userId != null ? "system" : "anonymous")
                .scope("GLOBAL")
                .detail(jsonOf(mapOf("token_prefix",
                        plainToken.length() > 8 ? plainToken.substring(0, 8) + "..." : "REDACTED")))
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());
    }

    // ===== helpers =====

    private AuditRecord loginFailedRecord(String username, String reason) {
        return AuditRecord.builder()
                .operationType("LOGIN_FAIL")
                .targetType("USER")
                .targetId("0")
                .actor(username)
                .scope("GLOBAL")
                .detail(jsonOf(mapOf("username", username, "reason", reason)))
                .timestamp(Instant.now())
                .result("FAILURE")
                .build();
    }

    /** Java 8 兼容版 Map.of */
    @SafeVarargs
    private final Map<String, Object> mapOf(Object... kvs) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kvs.length - 1; i += 2) {
            m.put(String.valueOf(kvs[i]), kvs[i + 1]);
        }
        return m;
    }

    /** ObjectMapper 序列化 detail → JSON 字符串 */
    private String jsonOf(Map<String, Object> m) {
        try {
            return jsonMapper.writeValueAsString(m);
        } catch (Exception e) {
            return "{\"error\":\"detail serialization failed\"}";
        }
    }
}
