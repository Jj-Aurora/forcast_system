package com.jLu.controller;

// Implements: [REQ-29][REQ-30][AC-38][AC-39] tasks.md T058 — 审计汇总查询/导出 API 契约测试
// plan.md#3.3 /audit/logs：400、401、403、503；/audit/logs/export：400、403、500、503
// spec.md#REQ-29（审计员只读、日志不可用显式提示）、spec.md#AC-38（审计员写操作被拒仍可查看授权数据）
import com.jLu.entity.RoleCode;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.service.AuditService;
import com.jLu.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuditControllerTest {

    private AuditService auditService;
    private AuditController controller;

    @BeforeEach
    void setUp() {
        auditService = mock(AuditService.class);
        controller = new AuditController(auditService);
    }

    private static Map<String, Object> pageView() {
        Map<String, Object> page = new HashMap<String, Object>();
        page.put("items", Collections.singletonList(Collections.singletonMap("action", "LOGIN")));
        page.put("total", 1L);
        page.put("page", 1);
        page.put("size", 20);
        return page;
    }

    @Test
    @DisplayName("REQ-29：审计员查询返回合并审计记录页（200）")
    void queryHappyPathForAuditor() {
        when(auditService.queryLogs(any(AuditService.Query.class))).thenReturn(pageView());
        ResponseEntity<Map<String, Object>> response =
            controller.queryLogs(null, null, null, null, null, 1, 20, 7L, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(response.getBody().get("total")).isEqualTo(1L);
    }

    @Test
    @DisplayName("REQ-29：缺失登录身份显式 401（T406-⑧ 错误体为 ApiError 契约体）")
    void queryRequiresIdentity() {
        ResponseEntity<Map<String, Object>> response =
            controller.queryLogs(null, null, null, null, null, 1, 20, null, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(401);
        AuthControllerTest.assertApiErrorBody(response.getBody(), "UNAUTHENTICATED");
    }

    @Test
    @DisplayName("REQ-29 审计员只读：非审计员角色查询审计日志 403（授权范围过滤角色门）")
    void queryRejectsNonAuditorRoles() {
        assertThat(controller.queryLogs(null, null, null, null, null, 1, 20, 7L, RoleCode.TEACHER.getCode())
            .getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.queryLogs(null, null, null, null, null, 1, 20, 7L, RoleCode.SYSTEM_ADMIN.getCode())
            .getStatusCodeValue()).isEqualTo(403);
    }

    @Test
    @DisplayName("REQ-29：查询参数非法显式 400（T406-⑧ 错误体为 ApiError 契约体）")
    void queryRejectsInvalidParameters() {
        when(auditService.queryLogs(any(AuditService.Query.class)))
            .thenThrow(new BusinessValidationException("page 必须 ≥ 1"));
        ResponseEntity<Map<String, Object>> response =
            controller.queryLogs(null, null, null, null, null, 0, 20, 7L, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(400);
        AuthControllerTest.assertApiErrorBody(response.getBody(), "INVALID_ARGUMENT");
        assertThat(String.valueOf(response.getBody().get("message"))).contains("page");
    }

    @Test
    @DisplayName("REQ-29：审计分片不可用显式 503，不得返回空审计冒充完整（plan.md#2.6）")
    void queryShardFailureReturns503NotEmptySuccess() {
        when(auditService.queryLogs(any(AuditService.Query.class)))
            .thenThrow(new RemoteServiceUnavailableException("data-service", "审计分片不可用"));
        ResponseEntity<Map<String, Object>> response =
            controller.queryLogs(null, null, null, null, null, 1, 20, 7L, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(503);
        assertThat(response.getBody()).doesNotContainKey("items");
        AuthControllerTest.assertApiErrorBody(response.getBody(), "SERVICE_UNAVAILABLE"); // T406-⑧
        assertThat(String.valueOf(response.getBody().get("message"))).contains("审计分片");
    }

    @Test
    @DisplayName("AC-39/REQ-30：导出返回 xlsx 文件流（200，含下载头）")
    void exportHappyPathReturnsXlsx() {
        byte[] bytes = new byte[] {1, 2, 3};
        when(auditService.exportLogs(any(AuditService.Query.class))).thenReturn(bytes);
        ResponseEntity<?> response =
            controller.exportLogs("张三", null, null, null, null, 7L, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(bytes);
        assertThat(response.getHeaders().getFirst("Content-Disposition")).contains("xlsx");
    }

    @Test
    @DisplayName("REQ-30/AC-39：导出失败显式 500，不生成标记成功的文件")
    void exportFailureReturns500WithoutSuccessFile() {
        when(auditService.exportLogs(any(AuditService.Query.class)))
            .thenThrow(new IllegalStateException("审计导出失败"));
        ResponseEntity<?> response =
            controller.exportLogs(null, null, null, null, null, 7L, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(500);
        assertThat(String.valueOf(response.getBody())).contains("导出失败");
    }

    @Test
    @DisplayName("REQ-30：导出遇分片不可用显式 503")
    void exportShardFailureReturns503() {
        when(auditService.exportLogs(any(AuditService.Query.class)))
            .thenThrow(new RemoteServiceUnavailableException("course-service", "审计分片不可用"));
        ResponseEntity<?> response =
            controller.exportLogs(null, null, null, null, null, 7L, RoleCode.AUDITOR.getCode());
        assertThat(response.getStatusCodeValue()).isEqualTo(503);
    }

    @Test
    @DisplayName("AC-38：审计员写操作 403（业务写被拒），仍允许查看授权审计数据（200）")
    void auditorWriteIsRejectedWhileAuditReadAllowed() {
        // AC-38：审计员尝试修改任何业务数据 → 拒绝修改（用户裁决 2026-12-01 跨控制器断言）
        SystemConfigService configService = mock(SystemConfigService.class);
        AdminConfigController adminConfig = new AdminConfigController(configService);
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("value", "北京");
        body.put("version", 1L);
        ResponseEntity<Map<String, Object>> write = adminConfig.updateConfig(
            "school-city", body, RoleCode.AUDITOR.getCode(), 7L);
        assertThat(write.getStatusCodeValue()).isEqualTo(403);

        // 但仍允许查看授权数据
        when(auditService.queryLogs(any(AuditService.Query.class))).thenReturn(pageView());
        ResponseEntity<Map<String, Object>> read =
            controller.queryLogs(null, null, null, null, null, 1, 20, 7L, RoleCode.AUDITOR.getCode());
        assertThat(read.getStatusCodeValue()).isEqualTo(200);
    }
}
