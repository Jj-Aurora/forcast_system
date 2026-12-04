package com.jLu.service;

import com.jLu.exception.*;
import com.jLu.mapper.SysRoleMapper;
import com.jLu.mapper.SysUserMapper;
import com.jLu.service.support.*;
import com.jLu.service.support.TokenStore.Session;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * AuthServiceTest — 登录/注册/登出编排服务单元测试
 * Implements: [REQ-01] [AC-01/02] — tasks.md T048
 * 方案：mockito-inline 支持 mock final class（TokenStore / BCryptPasswordHasher / AuditRecorder）
 */
class AuthServiceTest {

    private AuthService authService;
    private SysUserMapper mockUserMapper;
    private SysRoleMapper mockRoleMapper;
    private BCryptPasswordHasher mockHasher;
    private TokenStore mockTokenStore;
    private AuditRecorder mockAuditRecorder;

    @BeforeEach
    void setUp() {
        mockUserMapper = mock(SysUserMapper.class);
        mockRoleMapper = mock(SysRoleMapper.class);
        mockHasher = mock(BCryptPasswordHasher.class);
        mockTokenStore = mock(TokenStore.class);
        mockAuditRecorder = mock(AuditRecorder.class);

        authService = new AuthService(
                mockUserMapper, mockRoleMapper, mockHasher,
                mockTokenStore, mockAuditRecorder);
    }

    // ===== 登录 Happy Path =====

    // Implements: [AC-01] 登录六步编排 查→验密→验状态→查角色→签令牌→写审计
    @Test
    void login_validUser_returnsTokenAndSession() {
        Map<String, Object> userRow = userRow(42L, "alice", "$2a$10$stored-hash", 1);

        when(mockUserMapper.findByUsername("alice")).thenReturn(userRow);
        when(mockHasher.verify("secret", "$2a$10$stored-hash")).thenReturn(true);
        when(mockRoleMapper.findRoleCodesByUserId(42L)).thenReturn(Arrays.asList("ADMIN", "USER"));
        when(mockTokenStore.issue(eq("42"), anySet(), eq("GLOBAL"), isNull(), any(Duration.class)))
                .thenReturn(buildSession("opaque-token-xyz", "42",
                        new LinkedHashSet<>(Arrays.asList("ADMIN", "USER"))));

        Map<String, Object> result = authService.login("alice", "secret");

        assertEquals("opaque-token-xyz", result.get("token"));
        assertEquals(42L, result.get("userId"));

        // 编排验证
        verify(mockUserMapper).findByUsername("alice");
        verify(mockHasher).verify("secret", "$2a$10$stored-hash");
        verify(mockRoleMapper).findRoleCodesByUserId(42L);
        verify(mockTokenStore).issue(eq("42"), anySet(), eq("GLOBAL"), isNull(), any(Duration.class));
        verify(mockAuditRecorder).record(any(AuditRecord.class));
    }

    // ===== 登录 Unhappy Path =====

    @Test
    void login_userNotFound_throwsUnauthenticated() {
        when(mockUserMapper.findByUsername("ghost")).thenReturn(null);

        assertThrows(UnauthenticatedException.class,
                () -> authService.login("ghost", "anything"));

        verify(mockAuditRecorder).record(argThat(r ->
                "LOGIN_FAIL".equals(r.operationType()) &&
                "USER_NOT_FOUND".equals(extractReason(r))
        ));
    }

    @Test
    void login_wrongPassword_throwsUnauthenticated() {
        Map<String, Object> userRow = userRow(42L, "alice", "$2a$10$stored-hash", 1);
        when(mockUserMapper.findByUsername("alice")).thenReturn(userRow);
        when(mockHasher.verify("wrong!", "$2a$10$stored-hash")).thenReturn(false);

        assertThrows(UnauthenticatedException.class,
                () -> authService.login("alice", "wrong!"));

        verify(mockTokenStore, never()).issue(anyString(), anySet(), anyString(), any(), any());
    }

    @Test
    void login_userDisabled_throwsForbidden() {
        Map<String, Object> userRow = userRow(42L, "bob", "$2a$10$stored-hash", 0);
        when(mockUserMapper.findByUsername("bob")).thenReturn(userRow);
        when(mockHasher.verify("secret", "$2a$10$stored-hash")).thenReturn(true);

        assertThrows(ForbiddenOperationException.class,
                () -> authService.login("bob", "secret"));
    }

    @Test
    void login_usernameNull_throwsValidation() {
        assertThrows(BusinessValidationException.class,
                () -> authService.login(null, "secret"));
    }

    @Test
    void login_passwordNull_throwsValidation() {
        assertThrows(BusinessValidationException.class,
                () -> authService.login("alice", null));
    }

    // ===== 注册 =====

    @Test
    void register_validUser_returnsUserId() {
        when(mockUserMapper.countByUsername("newuser")).thenReturn(0);
        when(mockHasher.hash("P@ssw0rd")).thenReturn("$2a$10$newhash");

        AtomicLong holder = new AtomicLong();
        doAnswer(inv -> {
            // 设置 AuthService 里创建的那个 AtomicLong（不是测试 holder）
            ((AtomicLong) inv.getArguments()[2]).set(99L);
            return null;
        }).when(mockUserMapper).insert(eq("newuser"), eq("$2a$10$newhash"), any());

        Long userId = authService.register("newuser", "P@ssw0rd");

        assertEquals(99L, userId);
        verify(mockHasher).hash("P@ssw0rd");
        verify(mockAuditRecorder).record(argThat(r ->
                "USER_REGISTER".equals(r.operationType()) && "99".equals(r.targetId())
        ));
    }

    @Test
    void register_duplicateUsername_throwsConflict() {
        when(mockUserMapper.countByUsername("alice")).thenReturn(1);

        assertThrows(StateConflictException.class,
                () -> authService.register("alice", "whatever"));
        verify(mockHasher, never()).hash(any());
    }

    // ===== 登出 =====

    @Test
    void logout_validToken_recordsAudit() {
        authService.logout("opaque-token-xyz", 42L);

        verify(mockTokenStore).logout("opaque-token-xyz");
        verify(mockAuditRecorder).record(argThat(r ->
                "LOGOUT".equals(r.operationType()) && "42".equals(r.targetId())
        ));
    }

    @Test
    void logout_tokenNull_throwsValidation() {
        assertThrows(BusinessValidationException.class,
                () -> authService.logout(null, 42L));
    }

    // ===== helpers =====

    private Map<String, Object> userRow(Long id, String username, String hash, int status) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("username", username);
        row.put("password_hash", hash);
        row.put("status", status);
        return row;
    }

    /** 反射构造 TokenStore.Session（包访问 + final class） */
    private Session buildSession(String token, String userId, Set<String> roles) {
        try {
            Constructor<Session> ctor = Session.class.getDeclaredConstructor(
                    String.class, String.class, String.class, Set.class,
                    String.class, String.class, Instant.class);
            ctor.setAccessible(true);
            return ctor.newInstance(token, "test:key:" + token, userId, roles,
                    "GLOBAL", null, Instant.now());
        } catch (Exception e) {
            throw new RuntimeException("反射构造 Session 失败", e);
        }
    }

    private String extractReason(AuditRecord r) {
        try {
            Map<String, Object> map = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(r.detail(), Map.class);
            return (String) map.get("reason");
        } catch (Exception e) {
            return null;
        }
    }
}
