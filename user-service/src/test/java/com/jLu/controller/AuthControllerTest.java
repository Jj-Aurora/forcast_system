package com.jLu.controller;

import com.jLu.exception.*;
import com.jLu.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * AuthControllerTest — 登录/注册/登出 API 契约测试
 * Implements: [REQ-01] [AC-01/02] — tasks.md T049
 */
class AuthControllerTest {

    private AuthController controller;
    private AuthService mockService;

    @BeforeEach
    void setUp() {
        mockService = mock(AuthService.class);
        controller = new AuthController(mockService);
    }

    // ===== login =====

    // Implements: [AC-01] Happy Path — 200 + token
    @Test
    void login_valid_returns200WithToken() {
        Map<String, String> body = map("username", "alice", "password", "secret");
        Map<String, Object> session = new HashMap<>();
        session.put("token", "opaque-token-xyz");
        session.put("userId", 42L);
        session.put("username", "alice");
        session.put("roles", Arrays.asList("ADMIN"));
        when(mockService.login("alice", "secret")).thenReturn(session);

        ResponseEntity<Map<String, Object>> resp = controller.login(body);

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals("opaque-token-xyz", resp.getBody().get("token"));
        verify(mockService).login("alice", "secret");
    }

    // Implements: [Fail-Fast] 密码错误 → 401
    @Test
    void login_wrongPassword_returns401() {
        Map<String, String> body = map("username", "alice", "password", "wrong");
        when(mockService.login("alice", "wrong")).thenThrow(new UnauthenticatedException("用户名或密码错误"));

        ResponseEntity<Map<String, Object>> resp = controller.login(body);

        assertEquals(401, resp.getStatusCodeValue());
    }

    // Implements: [Fail-Fast] 用户停用 → 403
    @Test
    void login_userDisabled_returns403() {
        Map<String, String> body = map("username", "bob", "password", "secret");
        when(mockService.login("bob", "secret")).thenThrow(new ForbiddenOperationException("账号已停用"));

        ResponseEntity<Map<String, Object>> resp = controller.login(body);

        assertEquals(403, resp.getStatusCodeValue());
    }

    // Implements: [Fail-Fast] username null → 400
    @Test
    void login_usernameNull_returns400() {
        Map<String, String> body = map("password", "secret");
        when(mockService.login(null, "secret")).thenThrow(new BusinessValidationException("username 不可为空"));

        ResponseEntity<Map<String, Object>> resp = controller.login(body);

        assertEquals(400, resp.getStatusCodeValue());
    }

    // ===== register =====

    // Implements: [AC-01] Happy Path — 201 + userId
    @Test
    void register_valid_returns201WithUserId() {
        Map<String, String> body = map("username", "newuser", "password", "P@ssw0rd");
        when(mockService.register("newuser", "P@ssw0rd")).thenReturn(99L);

        ResponseEntity<Map<String, Object>> resp = controller.register(body);

        assertEquals(201, resp.getStatusCodeValue());
        assertEquals(99L, resp.getBody().get("userId"));
    }

    // Implements: [Fail-Fast] 用户名已存在 → 409
    @Test
    void register_duplicateUsername_returns409() {
        Map<String, String> body = map("username", "alice", "password", "whatever");
        when(mockService.register("alice", "whatever")).thenThrow(new StateConflictException("用户名已存在"));

        ResponseEntity<Map<String, Object>> resp = controller.register(body);

        assertEquals(409, resp.getStatusCodeValue());
    }

    // ===== logout =====

    // Implements: [REQ-01] Happy Path — 204
    @Test
    void logout_validBearerToken_returns204() {
        ResponseEntity<Void> resp = controller.logout("Bearer opaque-token-xyz", 42L);

        assertEquals(204, resp.getStatusCodeValue());
        verify(mockService).logout("opaque-token-xyz", 42L);
    }

    // Implements: [Fail-Fast] 无 Authorization header → 400
    @Test
    void logout_noAuthHeader_returns400() {
        ResponseEntity<Void> resp = controller.logout(null, 42L);

        assertEquals(400, resp.getStatusCodeValue());
    }

    // Implements: [Fail-Fast] Authorization 非 Bearer 格式 → 400
    @Test
    void logout_badAuthFormat_returns400() {
        ResponseEntity<Void> resp = controller.logout("Basic dXNlcjpwYXNz", 42L);

        assertEquals(400, resp.getStatusCodeValue());
    }

    // ===== Service 异常向上传播 =====

    @Test
    void login_serviceRuntimeException_propagates() {
        Map<String, String> body = map("username", "alice", "password", "secret");
        when(mockService.login("alice", "secret")).thenThrow(new RuntimeException("DB 不可用"));

        assertThrows(RuntimeException.class, () -> controller.login(body));
    }

    // ===== helpers =====
    private Map<String, String> map(String... kvs) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kvs.length - 1; i += 2) m.put(kvs[i], kvs[i + 1]);
        return m;
    }
}
