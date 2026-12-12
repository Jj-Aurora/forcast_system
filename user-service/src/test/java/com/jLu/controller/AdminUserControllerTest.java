package com.jLu.controller;

import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AdminUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

/**
 * AdminUserControllerTest — 用户管理 API 契约测试
 * Implements: [REQ-03] — tasks.md T052
 */
class AdminUserControllerTest {

    private AdminUserController controller;
    private AdminUserService mockService;

    @BeforeEach
    void setUp() {
        mockService = mock(AdminUserService.class);
        controller = new AdminUserController(mockService);
    }

    // ===== listUsers =====

    @Test
    void listUsers_defaultParams_returns200() {
        Map<String, Object> mock = new HashMap<>();
        mock.put("items", Collections.emptyList());
        mock.put("total", 0);
        when(mockService.listUsers(isNull(), eq(1), eq(20))).thenReturn(mock);

        ResponseEntity<Map<String, Object>> resp = controller.listUsers(null, 1, 20);
        assertEquals(200, resp.getStatusCodeValue());
    }

    @Test
    void listUsers_pageZero_returns400() {
        assertEquals(400, controller.listUsers(null, 0, 20).getStatusCodeValue());
    }

    @Test
    void listUsers_sizeOver200_returns400() {
        assertEquals(400, controller.listUsers(null, 1, 201).getStatusCodeValue());
    }

    @Test
    void listUsers_withStatusFilter_invokesService() {
        Map<String, Object> mock = new HashMap<>();
        mock.put("items", Collections.emptyList());
        when(mockService.listUsers(1, 2, 10)).thenReturn(mock);

        controller.listUsers(1, 2, 10);
        verify(mockService).listUsers(1, 2, 10);
    }

    // ===== updateStatus =====

    @Test
    void updateStatus_valid_returns200() {
        Map<String, Integer> body = new HashMap<>();
        body.put("status", 0);

        ResponseEntity<Map<String, Object>> resp = controller.updateStatus(42L, body, 1L);
        assertEquals(200, resp.getStatusCodeValue());
        verify(mockService).updateStatus(42L, 0, 1L);
    }

    @Test
    void updateStatus_missingStatus_returns400() {
        ResponseEntity<Map<String, Object>> resp = controller.updateStatus(42L, new HashMap<>(), 1L);
        assertEquals(400, resp.getStatusCodeValue());
    }

    @Test
    void updateStatus_invalidStatus_viaService_returns400() {
        Map<String, Integer> body = new HashMap<>();
        body.put("status", 5);
        doThrow(new BusinessValidationException("status 必须是 0 或 1"))
                .when(mockService).updateStatus(42L, 5, 1L);

        ResponseEntity<Map<String, Object>> resp = controller.updateStatus(42L, body, 1L);
        assertEquals(400, resp.getStatusCodeValue());
    }

    // ===== Service 异常向上传播 =====
    @Test
    void listUsers_serviceRuntime_propagates() {
        when(mockService.listUsers(isNull(), eq(1), eq(20)))
                .thenThrow(new RuntimeException("DB 不可用"));
        assertThrows(RuntimeException.class,
                () -> controller.listUsers(null, 1, 20));
    }

    // ===== T406-⑦ POST /admin/users（plan.md#3.3：新建用户，400/401/403/409） =====

    // Implements: [REQ-03][AC-04] 新建用户（用户资料、固定角色分配）→ 用户详情
    @Test
    void createUser_valid_returns200WithUserDetail() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER", "DATA_ANALYST"));
        Map<String, Object> detail = new HashMap<>();
        detail.put("id", "42");
        detail.put("username", "alice");
        detail.put("roles", Arrays.asList("TEACHER", "DATA_ANALYST"));
        detail.put("version", 1);
        when(mockService.createUser(eq("alice"), eq(Arrays.asList("TEACHER", "DATA_ANALYST")), eq(7L)))
                .thenReturn(detail);

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "SYSTEM_ADMIN");

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals("42", resp.getBody().get("id"));
        assertEquals(Arrays.asList("TEACHER", "DATA_ANALYST"), resp.getBody().get("roles"));
        assertEquals(1, resp.getBody().get("version"));
    }

    // Implements: [Fail-Fast] 未登录 → 401，服务不被调用
    @Test
    void createUser_missingOperator_returns401WithoutServiceCall() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, null, "SYSTEM_ADMIN");

        assertEquals(401, resp.getStatusCodeValue());
        verify(mockService, never()).createUser(any(), any(), any());
    }

    // Implements: [INV-16] 非系统管理员 → 403（管理员边界，plan.md#3.3 矩阵）
    @Test
    void createUser_nonAdminRole_returns403WithoutServiceCall() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "TEACHER");

        assertEquals(403, resp.getStatusCodeValue());
        verify(mockService, never()).createUser(any(), any(), any());
    }

    // Implements: [spec.md#用户与角色 2026-12-08 裁决] 超级管理员不受角色功能划分限制：SUPER_ADMIN 放行用户管理
    @Test
    void createUser_superAdmin_returns200_andUnauthenticatedStill401() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));
        Map<String, Object> detail = new HashMap<>();
        detail.put("id", "42");
        when(mockService.createUser(eq("alice"), eq(Arrays.asList("TEACHER")), eq(7L))).thenReturn(detail);

        ResponseEntity<Map<String, Object>> unauthenticated = controller.createUser(body, null, "SUPER_ADMIN");
        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "SUPER_ADMIN");

        assertEquals(401, unauthenticated.getStatusCodeValue());
        assertEquals(200, resp.getStatusCodeValue());
        verify(mockService).createUser("alice", Arrays.asList("TEACHER"), 7L);
    }

    // Implements: [REQ-03] 角色分配仅限六类固定角色：词表外 → 400
    @Test
    void createUser_roleOutOfVocabulary_viaService_returns400() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TALENT_ADMIN"));
        when(mockService.createUser(eq("alice"), eq(Arrays.asList("TALENT_ADMIN")), eq(7L)))
                .thenThrow(new BusinessValidationException("角色仅限六类固定角色：TALENT_ADMIN"));

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCodeValue());
    }

    // Implements: [Fail-Fast] roles 非字符串数组 → 400，服务不被调用
    @Test
    void createUser_rolesMalformed_returns400WithoutServiceCall() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER", 5));

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCodeValue());
        verify(mockService, never()).createUser(any(), any(), any());
    }

    // Implements: [REQ-03] 用户名已存在 → 409 显式冲突（plan.md#3.3 矩阵）
    @Test
    void createUser_duplicateUsername_returns409() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));
        when(mockService.createUser(eq("alice"), eq(Arrays.asList("TEACHER")), eq(7L)))
                .thenThrow(new StateConflictException("用户名已存在：alice"));

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "SYSTEM_ADMIN");

        assertEquals(409, resp.getStatusCodeValue());
    }

    // Implements: [T406-⑧] 错误体为 ApiError 契约体（code/message/requestId/service）
    @Test
    void createUser_errorBody_matchesApiErrorContract() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TALENT_ADMIN"));
        when(mockService.createUser(any(), any(), any()))
                .thenThrow(new BusinessValidationException("角色仅限六类固定角色：TALENT_ADMIN"));

        ResponseEntity<Map<String, Object>> resp = controller.createUser(body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCodeValue());
        Map<String, Object> err = resp.getBody();
        assertEquals("INVALID_ARGUMENT", err.get("code"));
        assertTrue(err.get("message").toString().contains("六类固定角色"));
        assertTrue(err.get("requestId") != null && !err.get("requestId").toString().isEmpty());
        assertEquals("user-service", err.get("service"));
    }

    // ===== T406-⑦ PUT /admin/users/{id}（plan.md#3.3：用户资料、角色、版本→用户详情，400/403/404/409） =====

    // Implements: [REQ-03] 修改用户及固定角色分配（版本防覆盖）
    @Test
    void updateUser_valid_returns200WithUserDetail() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("DATA_ANALYST", "TEACHER"));
        body.put("version", 3);
        Map<String, Object> detail = new HashMap<>();
        detail.put("id", "42");
        detail.put("username", "alice");
        detail.put("roles", Arrays.asList("DATA_ANALYST", "TEACHER"));
        detail.put("version", 4);
        when(mockService.updateUser(eq(42L), eq("alice"), eq(Arrays.asList("DATA_ANALYST", "TEACHER")),
                eq(3L), eq(7L))).thenReturn(detail);

        ResponseEntity<Map<String, Object>> resp = controller.updateUser(42L, body, 7L, "SYSTEM_ADMIN");

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals(4, resp.getBody().get("version"));
    }

    // Implements: [Fail-Fast] version 缺失 → 400（plan.md#3.3 请求=用户资料、角色、版本）
    @Test
    void updateUser_missingVersion_returns400WithoutServiceCall() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));

        ResponseEntity<Map<String, Object>> resp = controller.updateUser(42L, body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCodeValue());
        verify(mockService, never()).updateUser(any(), any(), any(), any(), any());
    }

    // Implements: [Fail-Fast] 用户不存在 → 404（plan.md#3.3 矩阵）
    @Test
    void updateUser_userNotFound_returns404() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));
        body.put("version", 1);
        when(mockService.updateUser(eq(42L), eq("alice"), eq(Arrays.asList("TEACHER")), eq(1L), eq(7L)))
                .thenThrow(new com.jLu.exception.ResourceNotFoundException("用户不存在：42"));

        ResponseEntity<Map<String, Object>> resp = controller.updateUser(42L, body, 7L, "SYSTEM_ADMIN");

        assertEquals(404, resp.getStatusCodeValue());
    }

    // Implements: [REQ-03] 版本不匹配 → 409 显式提示不覆盖（plan.md#3.3 矩阵）
    @Test
    void updateUser_staleVersion_returns409() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));
        body.put("version", 1);
        when(mockService.updateUser(eq(42L), eq("alice"), eq(Arrays.asList("TEACHER")), eq(1L), eq(7L)))
                .thenThrow(new StateConflictException("用户并发更新冲突（版本不匹配）：42"));

        ResponseEntity<Map<String, Object>> resp = controller.updateUser(42L, body, 7L, "SYSTEM_ADMIN");

        assertEquals(409, resp.getStatusCodeValue());
    }

    // Implements: [INV-16] 非系统管理员 → 403，服务不被调用
    @Test
    void updateUser_nonAdminRole_returns403WithoutServiceCall() {
        Map<String, Object> body = new HashMap<>();
        body.put("username", "alice");
        body.put("roles", Arrays.asList("TEACHER"));
        body.put("version", 1);

        ResponseEntity<Map<String, Object>> resp = controller.updateUser(42L, body, 7L, "AUDITOR");

        assertEquals(403, resp.getStatusCodeValue());
        verify(mockService, never()).updateUser(any(), any(), any(), any(), any());
    }
}
