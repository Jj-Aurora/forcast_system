package com.jLu.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.entity.PermissionCode;
import com.jLu.entity.RoleCode;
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
        // T406-② ID String 序列化（plan.md#3.5 DTO id:string、plan.md#3.7 类型契约）
        result.put("userId", String.valueOf(userId));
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
        Map<String, Object> insertParams = new HashMap<>();
        insertParams.put("username", username);
        insertParams.put("passwordHash", hash);
        userMapper.insert(insertParams);
        Object generatedId = insertParams.get("id");
        if (!(generatedId instanceof Number)) {
            throw new IllegalStateException("sys_user insert 未回填自增 id：" + username);
        }
        Long userId = ((Number) generatedId).longValue();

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

    // ===== 当前身份（plan.md#3.3 GET /auth/me：用户、角色、授权功能）=====

    /**
     * 会话恢复取当前身份：有效令牌 → 用户资料/角色/授权功能；
     * 令牌缺失或失效、用户已不存在均显式 401（UnauthenticatedException），不静默返回空身份。
     * Implements: [REQ-01] [AC-02] tasks.md T406-④
     */
    public Map<String, Object> currentUser(String plainToken) {
        Session session = (plainToken == null || plainToken.trim().isEmpty()) ? null : tokenStore.verify(plainToken);
        if (session == null) {
            throw new UnauthenticatedException("未登录或令牌已失效");
        }
        Map<String, Object> user = userMapper.findById(Long.parseLong(session.userId()));
        if (user == null) {
            throw new UnauthenticatedException("用户不存在或已注销：" + session.userId());
        }
        Map<String, Object> result = new HashMap<>();
        result.put("userId", String.valueOf(session.userId()));
        result.put("username", String.valueOf(user.get("username")));
        result.put("roles", new ArrayList<>(session.roles()));
        result.put("functions", permissionCodesOf(session.roles()));
        return result;
    }

    /** 授权功能 = 角色固定权限矩阵并集（RoleCode，plan.md#3.3 授权功能）。 */
    private static List<String> permissionCodesOf(Collection<String> roles) {
        Set<String> codes = new LinkedHashSet<>();
        for (String role : roles) {
            RoleCode roleCode = null;
            for (RoleCode candidate : RoleCode.values()) {
                if (candidate.getCode().equals(role)) {
                    roleCode = candidate;
                    break;
                }
            }
            if (roleCode == null) {
                // 失败显式：固定权限矩阵不可动态扩展，未知角色是数据完整性问题
                throw new IllegalStateException("未知角色编码（固定权限矩阵不可动态扩展）：" + role);
            }
            for (PermissionCode permission : roleCode.getPermissions()) {
                codes.add(permission.getCode());
            }
        }
        return new ArrayList<>(codes);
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
