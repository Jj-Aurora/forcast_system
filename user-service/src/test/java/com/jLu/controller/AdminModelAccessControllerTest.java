package com.jLu.controller;

// T514 [REQ-32] [AC-53] 模型接入登记 API 角色门与参数校验（plan.md#3.3 /admin/models）：
// 未登录 401、非系统管理员 403、参数非法 400；API Key 不入库不回传。
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.AdminModelAccessService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminModelAccessControllerTest {

    private static AdminModelAccessController controller(AdminModelAccessService service) {
        return new AdminModelAccessController(service);
    }

    @Test
    void create_noOperator_returns401() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        ResponseEntity<Map<String, Object>> resp = controller(service).createModel(
                new HashMap<String, Object>(), null, null);

        assertEquals(401, resp.getStatusCode().value());
        verify(service, never()).createModel(any(), any(), any(), any(), any(), any());
    }

    @Test
    void create_wrongRole_returns403() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        ResponseEntity<Map<String, Object>> resp = controller(service).createModel(
                new HashMap<String, Object>(), 7L, "TEACHER");

        assertEquals(403, resp.getStatusCode().value());
        verify(service, never()).createModel(any(), any(), any(), any(), any(), any());
    }

    @Test
    void create_blankName_returns400() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        Map<String, Object> body = new HashMap<>();
        body.put("modelName", "  ");
        body.put("provider", "小米 MiMo");

        ResponseEntity<Map<String, Object>> resp = controller(service).createModel(body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCode().value());
        verify(service, never()).createModel(any(), any(), any(), any(), any(), any());
    }

    @Test
    void create_duplicateName_returns409() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        when(service.createModel(anyString(), anyString(), any(), any(), any(), anyLong()))
                .thenThrow(new StateConflictException("模型名称已存在：mimo-v2.6-pro"));
        Map<String, Object> body = new HashMap<>();
        body.put("modelName", "mimo-v2.6-pro");
        body.put("provider", "小米 MiMo");

        ResponseEntity<Map<String, Object>> resp = controller(service).createModel(body, 7L, "SYSTEM_ADMIN");

        assertEquals(409, resp.getStatusCode().value());
    }

    @Test
    void create_success_returns200_noApiKeyInBody() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        Map<String, Object> view = new HashMap<>();
        view.put("id", "9");
        view.put("model_name", "qwen-plus");
        when(service.createModel(anyString(), anyString(), anyString(), any(), any(), anyLong())).thenReturn(view);
        Map<String, Object> body = new HashMap<>();
        body.put("modelName", "qwen-plus");
        body.put("provider", "阿里云百炼");
        body.put("accessMode", "API");
        body.put("baseUrl", "https://dashscope.aliyuncs.com/compatible-mode/v1");
        body.put("remark", "计费按 token");
        body.put("apiKey", "sk-should-never-persist");

        ResponseEntity<Map<String, Object>> resp = controller(service).createModel(body, 7L, "SYSTEM_ADMIN");

        assertEquals(200, resp.getStatusCode().value());
        assertNotNull(resp.getBody());
        assertFalse(String.valueOf(resp.getBody()).contains("sk-should-never-persist"),
                "AC-53：API Key 不入库不回传");
    }

    @Test
    void updateStatus_missingVersion_returns400() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        Map<String, Object> body = new HashMap<>();
        body.put("status", 0);

        ResponseEntity<Map<String, Object>> resp = controller(service).updateStatus(9L, body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCode().value());
        verify(service, never()).updateStatus(anyLong(), org.mockito.ArgumentMatchers.anyInt(), anyLong(), anyLong());
    }

    @Test
    void list_wrongRole_returns403() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        ResponseEntity<Map<String, Object>> resp = controller(service).listModels(7L, "AUDITOR");

        assertEquals(403, resp.getStatusCode().value());
        verify(service, never()).listModels();
    }

    @Test
    void list_admin_returns200() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        when(service.listModels()).thenReturn(new java.util.ArrayList<Map<String, Object>>());
        ResponseEntity<Map<String, Object>> resp = controller(service).listModels(7L, "SYSTEM_ADMIN,SUPER_ADMIN");

        assertEquals(200, resp.getStatusCode().value());
    }

    @Test
    void create_validationException_returns400() {
        AdminModelAccessService service = mock(AdminModelAccessService.class);
        when(service.createModel(anyString(), anyString(), any(), any(), any(), anyLong()))
                .thenThrow(new BusinessValidationException("modelName 不可为空"));
        Map<String, Object> body = new HashMap<>();
        body.put("modelName", "x");
        body.put("provider", "y");

        ResponseEntity<Map<String, Object>> resp = controller(service).createModel(body, 7L, "SYSTEM_ADMIN");

        assertEquals(400, resp.getStatusCode().value());
    }
}
