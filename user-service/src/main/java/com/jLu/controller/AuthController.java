package com.jLu.controller;

import com.jLu.exception.*;
import com.jLu.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * AuthController — 登录/注册/登出/当前身份 API
 * Implements: [REQ-01] [AC-01/02] — tasks.md T049
 * 端点（plan.md#3.3）：
 * - POST /api/v1/auth/login    → 200 + token/session
 * - POST /api/v1/auth/register → 201 + userId
 * - POST /api/v1/auth/logout   → 204
 * - GET  /api/v1/auth/me       → 200 + 用户/角色/授权功能（401）
 * ArchUnit: Controller → AuthService（不直碰 Mapper/Redis）
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    // ===== 登录 =====
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");

        try {
            Map<String, Object> result = authService.login(username, password);
            return ResponseEntity.ok(result);
        } catch (UnauthenticatedException e) {
            // 密码错误/用户不存在 → 401
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(error(401, e.getMessage()));
        } catch (ForbiddenOperationException e) {
            // 用户停用 → 403
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(error(403, e.getMessage()));
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(error(400, e.getMessage()));
        }
    }

    // ===== 注册 =====
    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");

        try {
            Long userId = authService.register(username, password);
            Map<String, Object> result = new HashMap<>();
            // T406-② ID String 序列化（plan.md#3.5 DTO id:string、plan.md#3.7 类型契约）
            result.put("userId", String.valueOf(userId));
            result.put("message", "注册成功");
            return ResponseEntity.status(HttpStatus.CREATED).body(result);
        } catch (StateConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(error(409, e.getMessage()));
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(error(400, e.getMessage()));
        }
    }

    // ===== 当前身份（plan.md#3.3 GET /auth/me：用户、角色、授权功能）=====

    /**
     * 会话恢复：有效令牌 → 用户资料/角色/授权功能；未登录显式 401（plan.md#3.3 /auth/me 异常状态码 401）。
     * Implements: [REQ-01] [AC-02] tasks.md T406-④
     */
    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(@RequestHeader(value = "Authorization", required = false)
                                                      String authHeader) {
        String token = (authHeader != null && authHeader.startsWith("Bearer ")) ? authHeader.substring(7) : null;
        try {
            return ResponseEntity.ok(authService.currentUser(token));
        } catch (UnauthenticatedException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error(401, e.getMessage()));
        }
    }

    // ===== 登出 =====
    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false)
                                            String authHeader,
                                        @RequestHeader(value = "X-User-Id", required = false)
                                            Long userId) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return ResponseEntity.badRequest().body(error(400, "缺少 Bearer 令牌"));
        }
        String token = authHeader.substring(7);

        try {
            authService.logout(token, userId);
            return ResponseEntity.noContent().build();
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(error(400, e.getMessage()));
        }
    }

    /** T406-⑧：错误体为 ApiError 契约体（plan.md#3.5/§3.6、contracts/api-error.sample.json），禁止 {"error":msg}。 */
    private static Map<String, Object> error(int status, String msg) {
        return ApiErrors.of(status, msg);
    }
}
