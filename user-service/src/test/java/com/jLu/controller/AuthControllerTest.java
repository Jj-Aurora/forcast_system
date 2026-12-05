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
        session.put("roles", Arrays.asList("SYSTEM_ADMIN"));
        when(mockService.login("alice", "secret")).thenReturn(session);

        ResponseEntity<Map<String, Object>> resp = controller.login(body);

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals("opaque-token-xyz", resp.getBody().get("token"));
        verify(mockService).login("alice", "secret");
    }

    // Implements: [Fail-Fast] 密码错误 → 401
    // Implements: [REQ-01] [AC-02] T406-⑧ — 错误体为 ApiError 契约体（contracts/api-error.sample.json），非 {"error":msg}
    @Test
    void login_wrongPassword_returns401() {
        Map<String, String> body = map("username", "alice", "password", "wrong");
        when(mockService.login("alice", "wrong")).thenThrow(new UnauthenticatedException("用户名或密码错误"));

        ResponseEntity<Map<String, Object>> resp = controller.login(body);

        assertEquals(401, resp.getStatusCodeValue());
        assertApiErrorBody(resp.getBody(), "UNAUTHENTICATED");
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
    // Implements: [REQ-01] [AC-02] T406-② — ID String 序列化（plan.md#3.5 DTO id:string、plan.md#3.7 类型契约）
    @Test
    void register_valid_returns201WithUserId() {
        Map<String, String> body = map("username", "newuser", "password", "P@ssw0rd");
        when(mockService.register("newuser", "P@ssw0rd")).thenReturn(99L);

        ResponseEntity<Map<String, Object>> resp = controller.register(body);

        assertEquals(201, resp.getStatusCodeValue());
        assertEquals("99", resp.getBody().get("userId"));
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
        ResponseEntity<?> resp = controller.logout("Bearer opaque-token-xyz", 42L);

        assertEquals(204, resp.getStatusCodeValue());
        verify(mockService).logout("opaque-token-xyz", 42L);
    }

    // Implements: [Fail-Fast] 无 Authorization header → 400（T406-⑧ 错误体为 ApiError 契约体）
    @Test
    void logout_noAuthHeader_returns400() {
        ResponseEntity<?> resp = controller.logout(null, 42L);

        assertEquals(400, resp.getStatusCodeValue());
        assertApiErrorBody((Map<String, Object>) resp.getBody(), "INVALID_ARGUMENT");
    }

    // Implements: [Fail-Fast] Authorization 非 Bearer 格式 → 400（T406-⑧ 错误体为 ApiError 契约体）
    @Test
    void logout_badAuthFormat_returns400() {
        ResponseEntity<?> resp = controller.logout("Basic dXNlcjpwYXNz", 42L);

        assertEquals(400, resp.getStatusCodeValue());
        assertApiErrorBody((Map<String, Object>) resp.getBody(), "INVALID_ARGUMENT");
    }

    // ===== /auth/me（T406-④，plan.md#3.3 GET /auth/me：用户、角色、授权功能；401）=====

    // Implements: [REQ-01] [AC-02] T406-④ — 有效令牌返回当前身份（类型与登录响应一致，ID String 序列化）
    @Test
    void me_validToken_returnsCurrentUserView() {
        Map<String, Object> profile = new HashMap<>();
        profile.put("userId", "42");
        profile.put("username", "alice");
        profile.put("roles", Arrays.asList("SYSTEM_ADMIN"));
        profile.put("functions", Arrays.asList("DATA_ANALYSIS_VIEW"));
        when(mockService.currentUser("opaque-token-xyz")).thenReturn(profile);

        ResponseEntity<Map<String, Object>> resp = controller.me("Bearer opaque-token-xyz");

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals("42", resp.getBody().get("userId"));
        assertEquals("alice", resp.getBody().get("username"));
        assertEquals(Arrays.asList("SYSTEM_ADMIN"), resp.getBody().get("roles"));
        assertEquals(Arrays.asList("DATA_ANALYSIS_VIEW"), resp.getBody().get("functions"));
    }

    // Implements: [REQ-01] [AC-02] T406-④ — 未登录显式 401（plan.md#3.3 /auth/me 异常状态码 401）
    @Test
    void me_missingToken_returns401() {
        when(mockService.currentUser(null)).thenThrow(new UnauthenticatedException("未登录或令牌已失效"));

        ResponseEntity<Map<String, Object>> resp = controller.me(null);

        assertEquals(401, resp.getStatusCodeValue());
        assertApiErrorBody(resp.getBody(), "UNAUTHENTICATED");
    }

    // Implements: [REQ-01] [AC-02] T406-④ — 令牌失效显式 401
    @Test
    void me_invalidToken_returns401() {
        when(mockService.currentUser("expired-token")).thenThrow(new UnauthenticatedException("未登录或令牌已失效"));

        ResponseEntity<Map<String, Object>> resp = controller.me("Bearer expired-token");

        assertEquals(401, resp.getStatusCodeValue());
        assertApiErrorBody(resp.getBody(), "UNAUTHENTICATED");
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

    /** T406-⑧：错误体必须为 ApiError 契约体（contracts/api-error.sample.json：code/message/requestId/service/details）。 */
    static void assertApiErrorBody(Map<String, Object> body, String expectedCode) {
        assertNotNull(body);
        assertEquals(expectedCode, body.get("code"));
        assertTrue(String.valueOf(body.get("message")).length() > 0, "message 必须显式给出");
        assertTrue(String.valueOf(body.get("requestId")).length() > 0, "requestId 必须可追踪");
        assertEquals("user-service", body.get("service"));
        assertFalse(body.containsKey("error"), "禁止非契约键 {\"error\":msg}");
    }
}
