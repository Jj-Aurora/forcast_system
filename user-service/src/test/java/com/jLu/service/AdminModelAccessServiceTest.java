package com.jLu.service;

// T514 [REQ-32] [AC-53] 模型接入登记（用户裁决 2026-12-12：元数据 CRUD+密钥托管环境变量、
// 「本月调用」=套餐周期已用积分、砍掉出租策略）。spec.md#AC-53：
// 台账展示（名称/服务商/本月调用/状态）、新增/编辑/启停用、API Key 不入库不回传、名称重复显式报错、
// 停用软状态、版本防覆盖、非系统管理员拒绝。
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysModelAccessMapper;
import com.jLu.service.support.AuditRecorder;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminModelAccessServiceTest {

    private static AdminModelAccessService service(SysModelAccessMapper mapper, AuditRecorder audit) {
        return new AdminModelAccessService(mapper, audit);
    }

    // ===== AC-53 台账展示：id String 序列化、无 API Key 字段 =====

    @Test
    void listModels_serializesIdAsString_noApiKeyField() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        Map<String, Object> row = new HashMap<>();
        row.put("id", 1L);
        row.put("model_name", "mimo-v2.6-pro");
        row.put("provider", "小米 MiMo");
        row.put("access_mode", "API");
        row.put("base_url", "https://token-plan-cn.xiaomimimo.com/v1/chat/completions");
        row.put("status", 1);
        row.put("remark", "当前实际接入模型");
        row.put("version", 1);
        when(mapper.findAll()).thenReturn(Arrays.asList(row));

        List<Map<String, Object>> items = service(mapper, mock(AuditRecorder.class)).listModels();

        assertEquals(1, items.size());
        assertEquals("1", items.get(0).get("id"));
        assertEquals("mimo-v2.6-pro", items.get(0).get("model_name"));
        assertFalse(items.get(0).containsKey("api_key"), "AC-53：API Key 任何接口不得回传");
        assertFalse(items.get(0).containsKey("apiKey"), "AC-53：API Key 任何接口不得回传");
    }

    // ===== AC-53 新增登记 =====

    @Test
    void create_success_returnsView_withoutApiKey() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        AuditRecorder audit = mock(AuditRecorder.class);
        when(mapper.countByModelName("qwen-plus")).thenReturn(0);
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> p = (Map<String, Object>) inv.getArguments()[0];
            p.put("id", 9L);
            return 1;
        }).when(mapper).insert(any());
        Map<String, Object> row = new HashMap<>();
        row.put("id", 9L);
        row.put("model_name", "qwen-plus");
        row.put("provider", "阿里云百炼");
        row.put("access_mode", "API");
        row.put("base_url", "https://dashscope.aliyuncs.com/compatible-mode/v1");
        row.put("status", 1);
        row.put("remark", "计费按 token");
        row.put("version", 1);
        when(mapper.findById(9L)).thenReturn(row);

        Map<String, Object> view = service(mapper, audit).createModel(
                "qwen-plus", "阿里云百炼", "API", "https://dashscope.aliyuncs.com/compatible-mode/v1", "计费按 token", 7L);

        assertEquals("9", view.get("id"));
        assertEquals("qwen-plus", view.get("model_name"));
        assertFalse(view.containsKey("api_key"));
        assertFalse(view.containsKey("apiKey"));
        verify(audit).record(any());
    }

    @Test
    void create_duplicateName_throwsConflict() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        when(mapper.countByModelName("mimo-v2.6-pro")).thenReturn(1);

        assertThrows(StateConflictException.class, () -> service(mapper, mock(AuditRecorder.class))
                .createModel("mimo-v2.6-pro", "小米 MiMo", "API", null, null, 7L));
        verify(mapper, never()).insert(any());
    }

    @Test
    void create_blankNameOrProvider_throwsValidation() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        AdminModelAccessService svc = service(mapper, mock(AuditRecorder.class));

        assertThrows(BusinessValidationException.class, () -> svc.createModel(" ", "小米 MiMo", "API", null, null, 7L));
        assertThrows(BusinessValidationException.class, () -> svc.createModel("m", " ", "API", null, null, 7L));
        verify(mapper, never()).insert(any());
    }

    // ===== AC-53 编辑：版本防并发覆盖 =====

    @Test
    void update_success_bumpsVersion() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        Map<String, Object> before = new HashMap<>();
        before.put("id", 9L);
        before.put("model_name", "qwen-plus");
        before.put("version", 3);
        Map<String, Object> after = new HashMap<>();
        after.put("id", 9L);
        after.put("model_name", "qwen-plus-max");
        after.put("version", 4);
        when(mapper.findById(9L)).thenReturn(before, after);
        when(mapper.countByModelNameExcludeId("qwen-plus-max", 9L)).thenReturn(0);
        when(mapper.updateVersioned(9L, "qwen-plus-max", "阿里云百炼", "API",
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "备注", 3L)).thenReturn(1);

        Map<String, Object> view = service(mapper, mock(AuditRecorder.class)).updateModel(
                9L, "qwen-plus-max", "阿里云百炼", "API",
                "https://dashscope.aliyuncs.com/compatible-mode/v1", "备注", 3L, 7L);

        assertEquals(4, view.get("version"));
    }

    @Test
    void update_staleVersion_throwsConflict() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        Map<String, Object> row = new HashMap<>();
        row.put("id", 9L);
        row.put("model_name", "qwen-plus");
        row.put("version", 3);
        when(mapper.findById(9L)).thenReturn(row);
        when(mapper.updateVersioned(eq(9L), anyString(), anyString(), anyString(), any(), any(), eq(1L))).thenReturn(0);

        assertThrows(StateConflictException.class, () -> service(mapper, mock(AuditRecorder.class)).updateModel(
                9L, "qwen-plus", "阿里云百炼", "API", null, null, 1L, 7L));
    }

    @Test
    void update_notFound_throwsNotFound() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        when(mapper.findById(404L)).thenReturn(null);

        assertThrows(ResourceNotFoundException.class, () -> service(mapper, mock(AuditRecorder.class)).updateModel(
                404L, "x", "y", "API", null, null, 1L, 7L));
    }

    @Test
    void update_missingVersion_throwsValidation() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        AdminModelAccessService svc = service(mapper, mock(AuditRecorder.class));

        assertThrows(BusinessValidationException.class,
                () -> svc.updateModel(9L, "x", "y", "API", null, null, null, 7L));
    }

    // ===== AC-53 启停用：软状态、版本防覆盖 =====

    @Test
    void updateStatus_success_softToggle() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        Map<String, Object> row = new HashMap<>();
        row.put("id", 9L);
        row.put("model_name", "qwen-plus");
        row.put("version", 2);
        when(mapper.findById(9L)).thenReturn(row);
        when(mapper.updateStatusVersioned(9L, 0, 2L)).thenReturn(1);

        Map<String, Object> view = service(mapper, mock(AuditRecorder.class)).updateStatus(9L, 0, 2L, 7L);

        assertEquals("9", view.get("id"));
        verify(mapper).updateStatusVersioned(9L, 0, 2L);
    }

    @Test
    void updateStatus_invalidStatus_throwsValidation() {
        SysModelAccessMapper mapper = mock(SysModelAccessMapper.class);
        AdminModelAccessService svc = service(mapper, mock(AuditRecorder.class));

        assertThrows(BusinessValidationException.class, () -> svc.updateStatus(9L, 2, 1L, 7L));
        verify(mapper, never()).updateStatusVersioned(anyLong(), anyInt(), anyLong());
    }
}
