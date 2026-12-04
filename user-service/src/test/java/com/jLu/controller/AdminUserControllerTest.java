package com.jLu.controller;

import com.jLu.exception.BusinessValidationException;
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
}
