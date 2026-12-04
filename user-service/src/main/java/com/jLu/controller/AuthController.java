package com.jLu.controller;

import com.jLu.exception.*;
import com.jLu.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * AuthController — 登录/注册/登出 API
 * Implements: [REQ-01] [AC-01/02] — tasks.md T049
 * 端点：
 * - POST /api/v1/auth/login    → 200 + token/session
 * - POST /api/v1/auth/register → 201 + userId
 * - POST /api/v1/auth/logout   → 204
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
                    .body(singleErr(e.getMessage()));
        } catch (ForbiddenOperationException e) {
            // 用户停用 → 403
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(singleErr(e.getMessage()));
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(singleErr(e.getMessage()));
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
            result.put("userId", userId);
            result.put("message", "注册成功");
            return ResponseEntity.status(HttpStatus.CREATED).body(result);
        } catch (StateConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(singleErr(e.getMessage()));
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().body(singleErr(e.getMessage()));
        }
    }

    // ===== 登出 =====
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false)
                                            String authHeader,
                                        @RequestHeader(value = "X-User-Id", required = false)
                                            Long userId) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return ResponseEntity.badRequest().build();
        }
        String token = authHeader.substring(7);

        try {
            authService.logout(token, userId);
            return ResponseEntity.noContent().build();
        } catch (BusinessValidationException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    private Map<String, Object> singleErr(String msg) {
        Map<String, Object> m = new HashMap<>();
        m.put("error", msg);
        return m;
    }
}
