package com.jLu.controller;

// Implements: [REQ-05][REQ-07][AC-41] tasks.md T406-⑤ — plan.md#3.3 POST /imports/{id}/confirmation 契约测试
// 请求=映射项、version（版本沿用 T074/T098 先例不强校验）；响应=已处理状态 {"importStatus":"PROCESSED"}；
// 随后自动启动分析（plan.md#3.3"随后自动启动分析"，响应仍报已处理）。
// 状态码矩阵 plan.md#3.3：400/401/403/404/409/422（422=必填字段无法映射且放弃，plan.md#2.3 待处理→失败）。
// 角色门（2026-12-01 用户裁决）：导入链仅数据分析员，未登录 401、越权 403；错误体=ApiError 契约（T406-⑧）。
import com.jLu.dto.ImportConfirmationRequest;
import com.jLu.dto.ImportMappingItem;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AiTaggingOrchestrationService;
import com.jLu.service.ImportConfirmationService;
import com.jLu.service.support.MappingCacheStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.InOrder;

/**
 * 人工确认 API 契约测试（T406-⑤，plan.md#3.3 POST /imports/{id}/confirmation）。
 * 覆盖：happy、400/401/403/404/409/422 全矩阵 + 启动分析时序 + ApiError 契约体键集。
 */
class ImportConfirmationControllerTest {

    private ImportConfirmationController controller;
    private ImportConfirmationService mockService;
    private AiTaggingOrchestrationService mockOrchestration;

    @BeforeEach
    void setUp() {
        mockService = mock(ImportConfirmationService.class);
        mockOrchestration = mock(AiTaggingOrchestrationService.class);
        controller = new ImportConfirmationController(mockService, mockOrchestration);
    }

    private static ImportMappingItem mapped(String sourceHeader, String systemField) {
        ImportMappingItem item = new ImportMappingItem();
        item.setSourceHeader(sourceHeader);
        item.setSystemField(systemField);
        item.setMatchMethod(ImportMappingItem.MatchMethod.MANUAL);
        item.setStatus(ImportMappingItem.Status.CONFIRMED);
        return item;
    }

    private static ImportConfirmationRequest request(ImportMappingItem... items) {
        ImportConfirmationRequest body = new ImportConfirmationRequest();
        body.setMappings(Arrays.asList(items));
        body.setVersion(1);
        return body;
    }

    // ===== Happy Path（AC-41）：200 已处理状态，随后自动启动分析 =====

    // Implements: [REQ-07][AC-41] 确认成功 → 200 {"importStatus":"PROCESSED"}，确认后启动分析
    @Test
    void confirm_validRequest_returns200WithProcessedStatus() {
        ImportConfirmationRequest body = request(
                mapped("公司名称", "company_name"), mapped("岗位名称", "position_name"));
        when(mockService.confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST"))
                .thenReturn(ImportConfirmationService.ConfirmationOutcome.PROCESSED);

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(200, resp.getStatusCodeValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) resp.getBody();
        assertEquals("PROCESSED", result.get("importStatus"));
        InOrder order = inOrder(mockService, mockOrchestration);
        order.verify(mockService).confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST");
        order.verify(mockOrchestration).startAnalysis(1L);   // plan.md#3.3 随后自动启动分析
    }

    // ===== 422（plan.md#2.3 待处理→失败：必填字段无法映射且放弃）=====

    // Implements: [REQ-07] 必填放弃 → 422，不启动分析
    @Test
    void confirm_requiredFieldsAbandoned_returns422AndSkipsAnalysis() {
        ImportConfirmationRequest body = request(mapped("待遇", "salary_text"));
        when(mockService.confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST"))
                .thenReturn(ImportConfirmationService.ConfirmationOutcome.REQUIRED_FIELDS_UNMAPPED);

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(422, resp.getStatusCodeValue());
        assertApiErrorContract(resp, 422, "UNPROCESSABLE");
        verify(mockOrchestration, never()).startAnalysis(anyLong());
    }

    // ===== 400（plan.md#3.3 请求校验）=====

    // Implements: [Fail-Fast] mappings null → 400，服务不被调用
    @Test
    void confirm_mappingsNull_returns400WithoutServiceCall() {
        ImportConfirmationRequest body = new ImportConfirmationRequest();
        body.setVersion(1);

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(400, resp.getStatusCodeValue());
        verify(mockService, never()).confirmImport(any(), any(), any(), any());
    }

    // Implements: [Fail-Fast] 映射项重复来源/表外来源/与文件表头不一致 → 400
    @Test
    void confirm_invalidMappingItems_returns400() {
        ImportConfirmationRequest body = request(mapped("公司名称", "company_name"));
        when(mockService.confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST"))
                .thenThrow(new IllegalArgumentException("映射项重复来源字段：公司名称"));

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(400, resp.getStatusCodeValue());
        assertApiErrorContract(resp, 400, "INVALID_ARGUMENT");
        verify(mockOrchestration, never()).startAnalysis(anyLong());
    }

    // ===== 401 / 403（角色门，2026-12-01 用户裁决）=====

    // Implements: [Fail-Fast] 未登录 → 401，服务不被调用
    @Test
    void confirm_missingUserId_returns401WithoutServiceCall() {
        ImportConfirmationRequest body = request(mapped("公司名称", "company_name"));

        ResponseEntity<?> resp = controller.confirmImport(1L, body, null, "DATA_ANALYST");

        assertEquals(401, resp.getStatusCodeValue());
        verify(mockService, never()).confirmImport(any(), any(), any(), any());
    }

    // Implements: [INV-15/16] 非数据分析员 → 403，服务不被调用
    @Test
    void confirm_nonAnalystRole_returns403WithoutServiceCall() {
        ImportConfirmationRequest body = request(mapped("公司名称", "company_name"));

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "SYSTEM_ADMIN");

        assertEquals(403, resp.getStatusCodeValue());
        verify(mockService, never()).confirmImport(any(), any(), any(), any());
    }

    // ===== 404 / 409（plan.md#3.3 状态码矩阵）=====

    // Implements: [Fail-Fast] 任务不存在 → 404
    @Test
    void confirm_taskNotFound_returns404() {
        ImportConfirmationRequest body = request(mapped("公司名称", "company_name"));
        when(mockService.confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST"))
                .thenThrow(new ResourceNotFoundException("导入任务不存在：1"));

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(404, resp.getStatusCodeValue());
        assertApiErrorContract(resp, 404, "NOT_FOUND");
    }

    // Implements: [REQ-07] 非待处理任务确认 → 409 状态冲突
    @Test
    void confirm_taskNotPending_returns409() {
        ImportConfirmationRequest body = request(mapped("公司名称", "company_name"));
        when(mockService.confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST"))
                .thenThrow(new StateConflictException("仅待处理任务可执行人工确认（当前状态：PROCESSED）"));

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(409, resp.getStatusCodeValue());
        assertApiErrorContract(resp, 409, "CONFLICT");
    }

    // Implements: [REQ-05] 映射缓存版本冲突 → 409（plan.md#2.7 条件写入防并发覆盖）
    @Test
    void confirm_cacheVersionConflict_returns409() {
        ImportConfirmationRequest body = request(mapped("公司名称", "company_name"));
        when(mockService.confirmImport(1L, body.getMappings(), 42L, "DATA_ANALYST"))
                .thenThrow(new MappingCacheStore.VersionConflictException("Mapping cache version mismatch"));

        ResponseEntity<?> resp = controller.confirmImport(1L, body, 42L, "DATA_ANALYST");

        assertEquals(409, resp.getStatusCodeValue());
        assertApiErrorContract(resp, 409, "CONFLICT");
        verify(mockOrchestration, never()).startAnalysis(anyLong());
    }

    // ===== ApiError 契约体（T406-⑧：code/message/requestId/service）=====

    private static void assertApiErrorContract(ResponseEntity<?> resp, int status, String code) {
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertEquals(status, resp.getStatusCodeValue());
        assertEquals(code, body.get("code"));
        assertFalse(body.get("message") == null || body.get("message").toString().isEmpty(), "message 不可为空");
        assertFalse(body.get("requestId") == null || body.get("requestId").toString().isEmpty(), "requestId 不可为空");
        assertEquals("data-service", body.get("service"));
        assertTrue(body.size() == 4, "ApiError 契约体仅含 code/message/requestId/service（details 空省略）");
    }
}
