package com.jLu.controller;

import com.jLu.service.ImportConfirmationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ImportConfirmationControllerTest — 人工确认 API 契约测试
 * Implements: [REQ-07] [AC-41] — tasks.md T074
 */
class ImportConfirmationControllerTest {

    private ImportConfirmationController controller;
    private ImportConfirmationService mockService;

    @BeforeEach
    void setUp() {
        mockService = mock(ImportConfirmationService.class);
        controller = new ImportConfirmationController(mockService);
    }

    // ===== confirmFormal 单条确认 =====

    // Implements: [AC-41] Happy Path — 200
    @Test
    void confirmFormal_validInput_returns200() {
        Map<String, Long> body = new HashMap<>();
        body.put("recordId", 1001L);

        ResponseEntity<Map<String, Object>> resp = controller.confirmFormal(1L, body, 42L);

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals(true, resp.getBody().get("success"));
        verify(mockService).confirmAsFormal(1L, 1001L, 42L);
    }

    // Implements: [Fail-Fast] recordId null → 400
    @Test
    void confirmFormal_recordIdNull_returns400() {
        Map<String, Long> body = new HashMap<>();
        // recordId missing

        ResponseEntity<Map<String, Object>> resp = controller.confirmFormal(1L, body, 42L);

        assertEquals(400, resp.getStatusCodeValue());
        verify(mockService, never()).confirmAsFormal(any(), any(), any());
    }

    // Implements: [Fail-Fast] operatorId null → 400
    @Test
    void confirmFormal_operatorIdNull_returns400() {
        Map<String, Long> body = new HashMap<>();
        body.put("recordId", 1001L);

        ResponseEntity<Map<String, Object>> resp = controller.confirmFormal(1L, body, null);

        assertEquals(400, resp.getStatusCodeValue());
        verify(mockService, never()).confirmAsFormal(any(), any(), any());
    }

    // Implements: [Fail-Fast] Service ISE 向上传播（事务内 DB 异常）
    @Test
    void confirmFormal_serviceISE_propagates() {
        Map<String, Long> body = new HashMap<>();
        body.put("recordId", 1001L);
        doThrow(new IllegalStateException("记录不存在")).when(mockService).confirmAsFormal(1L, 1001L, 42L);

        assertThrows(IllegalStateException.class,
                () -> controller.confirmFormal(1L, body, 42L));
    }

    // ===== markDuplicates 批量重复 =====

    // Implements: [AC-41] Happy Path — 200 + updated 数
    @Test
    void markDuplicates_validInput_returns200WithCount() {
        List<Long> ids = Arrays.asList(1L, 2L, 3L);
        Map<String, Object> body = new HashMap<>();
        body.put("ids", ids);
        when(mockService.markBatchDuplicate(1L, ids)).thenReturn(3);

        ResponseEntity<Map<String, Object>> resp = controller.markDuplicates(1L, body, 42L);

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals(3, resp.getBody().get("updated"));
        verify(mockService).markBatchDuplicate(1L, ids);
    }

    // Implements: [Fail-Fast] ids null → 400
    @Test
    void markDuplicates_idsNull_returns400() {
        Map<String, Object> body = new HashMap<>();

        ResponseEntity<Map<String, Object>> resp = controller.markDuplicates(1L, body, 42L);

        assertEquals(400, resp.getStatusCodeValue());
    }

    // Implements: [Fail-Fast] ids empty → 400
    @Test
    void markDuplicates_idsEmpty_returns400() {
        Map<String, Object> body = new HashMap<>();
        body.put("ids", Collections.emptyList());

        ResponseEntity<Map<String, Object>> resp = controller.markDuplicates(1L, body, 42L);

        assertEquals(400, resp.getStatusCodeValue());
    }

    // ===== markDiscarded 批量废弃 =====

    // Implements: [AC-41] Happy Path — 200 + updated 数
    @Test
    void markDiscarded_validInput_returns200WithCount() {
        List<Long> ids = Arrays.asList(10L, 20L);
        Map<String, Object> body = new HashMap<>();
        body.put("ids", ids);
        when(mockService.markBatchDiscarded(1L, ids)).thenReturn(2);

        ResponseEntity<Map<String, Object>> resp = controller.markDiscarded(1L, body, 42L);

        assertEquals(200, resp.getStatusCodeValue());
        assertEquals(2, resp.getBody().get("updated"));
    }

    // Implements: [Fail-Fast] operatorId null → 400
    @Test
    void markDiscarded_operatorIdNull_returns400() {
        List<Long> ids = Arrays.asList(10L);
        Map<String, Object> body = new HashMap<>();
        body.put("ids", ids);

        ResponseEntity<Map<String, Object>> resp = controller.markDiscarded(1L, body, null);

        assertEquals(400, resp.getStatusCodeValue());
    }

    // ===== 三端点 × operatorId null 统一验证 =====

    @Test
    void allThreeEndpoints_operatorIdNull_returns400() {
        Map<String, Long> formalBody = new HashMap<>();
        formalBody.put("recordId", 1L);
        assertEquals(400, controller.confirmFormal(1L, formalBody, null).getStatusCodeValue());

        Map<String, Object> dupBody = new HashMap<>();
        dupBody.put("ids", Arrays.asList(1L));
        assertEquals(400, controller.markDuplicates(1L, dupBody, null).getStatusCodeValue());

        Map<String, Object> discBody = new HashMap<>();
        discBody.put("ids", Arrays.asList(1L));
        assertEquals(400, controller.markDiscarded(1L, discBody, null).getStatusCodeValue());
    }
}
