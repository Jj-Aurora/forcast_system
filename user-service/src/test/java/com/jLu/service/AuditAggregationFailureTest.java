package com.jLu.service;

// Implements: [REQ-29] [AC-39] tasks.md T407 — 审计汇总跨服务失败测试
// spec.md#AC-39（导出 xlsx 与查询范围一致，含查询字段/筛选条件/导出时间；失败时不得报告成功）、
// spec.md#REQ-29（日志不可用必须显式提示，不得展示伪造空审计结果）
// plan.md#5.3（任一审计分片失败 | 查询/导出 | 显式失败，不返回空成功）
// plan.md#2.6（任一分片失败则显式失败，不以空分片冒充完整审计；失败诊断含服务标识与请求 ID）
import com.jLu.client.AuditShardClient;
import com.jLu.controller.AuditController;
import com.jLu.entity.RoleCode;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.mapper.SysAuditRecordMapper;
import com.jLu.service.support.AuditExporter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审计汇总跨服务失败测试：任一审计分片（data/course 服务）失败 → 查询/导出显式失败
 * （503/错误显式，不得返回伪造空审计）；导出与查询范围一致（AC-39）。
 */
class AuditAggregationFailureTest {

    /** plan.md#4.3：错误响应/失败诊断携带同一请求 ID（ApiErrors 优先取 MDC）。 */
    private static final String REQUEST_ID = "req-t407-001";

    private SysAuditRecordMapper localMapper;
    private AuditShardClient dataShard;
    private AuditShardClient courseShard;
    private AuditService service;
    private AuditController controller;

    @BeforeEach
    void setUp() {
        localMapper = mock(SysAuditRecordMapper.class);
        dataShard = mock(AuditShardClient.class);
        courseShard = mock(AuditShardClient.class);
        service = new AuditService(localMapper, dataShard, courseShard, new AuditExporter());
        controller = new AuditController(service);
        MDC.put("requestId", REQUEST_ID);
    }

    @AfterEach
    void clearMdc() {
        MDC.remove("requestId");
    }

    // ================= plan.md#5.3：任一审计分片失败 → 查询/导出显式失败，不返回空成功 =================

    @Test
    @DisplayName("[AC-39][REQ-29] plan.md#5.3：data 分片超时 → 查询显式 503（失败诊断含服务标识与请求 ID），不得返回伪造空审计")
    void AC39_dataShardTimeout_queryMustFailExplicitly_withServiceIdentityAndRequestId() {
        givenShardsHealthy();
        when(dataShard.queryLogs(any(), any(), any(), any(), any()))
            .thenThrow(new RuntimeException("java.net.SocketTimeoutException: Read timed out"));

        // 服务层：显式失败载体保留下游服务标识与超时/响应摘要（plan.md#1.6）
        assertThatThrownBy(() -> service.queryLogs(anyQuery()))
            .isInstanceOf(RemoteServiceUnavailableException.class)
            .hasMessageContaining("data-service")
            .hasMessageContaining("Read timed out")
            .satisfies(e -> assertThat(((RemoteServiceUnavailableException) e).getDownstreamService())
                .as("失败载体必须保留下游服务标识（plan.md#2.6）").isEqualTo("data-service"));

        // API 层：503 契约错误体，诊断含服务标识与请求 ID；无 items/total = 不伪造空审计
        ResponseEntityView response = query(1, 20);
        assertThat(response.status).isEqualTo(503);
        Map<String, Object> body = response.body;
        assertThat(String.valueOf(body.get("message")))
            .as("失败诊断必须含失败分片服务标识（plan.md#2.6）").contains("data-service");
        assertThat(body.get("requestId"))
            .as("失败诊断必须含请求 ID（plan.md#2.6/4.3）").isEqualTo(REQUEST_ID);
        assertThat(body).doesNotContainKeys("items", "total");
    }

    @Test
    @DisplayName("[AC-39][REQ-29] plan.md#5.3：course 分片 HTTP 500 → 导出显式 503，不生成成功文件")
    void AC39_courseShardHttp500_exportMustFailExplicitly_withoutSuccessFile() {
        givenShardsHealthy();
        when(courseShard.queryLogs(any(), any(), any(), any(), any()))
            .thenThrow(new RuntimeException("status 500 reading CourseAuditClient#queryLogs"));

        ResponseEntityView response = export();
        assertThat(response.status).isEqualTo(503);
        Map<String, Object> body = response.body;
        assertThat(String.valueOf(body.get("message"))).contains("course-service");
        assertThat(body.get("requestId")).isEqualTo(REQUEST_ID);
        assertThat(body).doesNotContainKeys("items", "total");
        assertThat(String.valueOf(body.get("code"))).isEqualTo("SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("[AC-39][REQ-29] plan.md#5.3：data 分片非法响应 → 查询与导出均显式失败，不得以空分片冒充完整审计")
    void AC39_illegalShardResponse_queryAndExportMustFailExplicitly_notFakeEmptyAudit() {
        givenShardsHealthy();
        when(dataShard.queryLogs(any(), any(), any(), any(), any()))
            .thenThrow(new RuntimeException("feign.codec.DecodeException: 响应体不是契约 JSON"));

        // 查询：显式失败，本地/课程分片已有行也不得拼成"完整"审计返回
        ResponseEntityView queryResponse = query(1, 20);
        assertThat(queryResponse.status).isEqualTo(503);
        assertThat(queryResponse.body).doesNotContainKeys("items", "total");
        assertThat(String.valueOf(queryResponse.body.get("message")))
            .as("失败诊断必须含失败分片服务标识").contains("data-service");

        // 导出：同一分片失败同样显式失败，不生成成功文件
        ResponseEntityView exportResponse = export();
        assertThat(exportResponse.status).isEqualTo(503);
        assertThat(exportResponse.body).doesNotContainKeys("items", "total");
    }

    // ================= AC-39：导出与查询范围一致（同一范围语义） =================

    @Test
    @DisplayName("[AC-39] 导出 xlsx 与列表查询同一范围语义：同筛选同分片口径，导出为筛选全量（分页仅作用于查询）")
    void AC39_exportScopeMustEqualQueryScope_sameFiltersSameRows() {
        String operator = "张三";
        String action = "LOGIN";
        String targetType = "USER";
        String from = "2026-12-01T00:00:00";
        String to = "2026-12-02T00:00:00";
        LocalDateTime fromTime = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime toTime = LocalDateTime.of(2026, 12, 2, 0, 0);
        when(localMapper.selectFiltered(operator, action, targetType, fromTime, toTime))
            .thenReturn(new ArrayList<Map<String, Object>>(Collections.singletonList(
                shardRow(1, operator, action, "2026-12-01T10:00:00"))));
        when(dataShard.queryLogs(operator, action, targetType, from, to))
            .thenReturn(Collections.singletonList(shardRow(2, operator, "IMPORT", "2026-12-01T11:00:00")));
        when(courseShard.queryLogs(operator, action, targetType, from, to))
            .thenReturn(Collections.singletonList(shardRow(3, operator, "SUGGESTION", "2026-12-01T12:00:00")));

        // 查询：分页 size=1 只影响展示，total 为筛选全量
        Map<String, Object> page = service.queryLogs(
            AuditService.Query.of(operator, action, targetType, from, to, 1, 1));
        assertThat((Long) page.get("total")).isEqualTo(3L);

        // 导出：同一筛选条件 → xlsx 数据行为筛选全量（与查询 total 一致，不随分页缩水、不越界）
        byte[] bytes = service.exportLogs(
            AuditService.Query.of(operator, action, targetType, from, to, 1, 1));
        List<String> exportedActions = dataActions(bytes);
        assertThat(exportedActions)
            .as("导出范围必须与查询范围一致（AC-39）")
            .hasSize(3)
            .containsExactlyInAnyOrder("LOGIN", "IMPORT", "SUGGESTION");

        // 查询与导出以完全相同的筛选语义访问每个审计分片（范围口径一致）
        verify(dataShard, times(2)).queryLogs(operator, action, targetType, from, to);
        verify(courseShard, times(2)).queryLogs(operator, action, targetType, from, to);
        verify(localMapper, times(2)).selectFiltered(operator, action, targetType, fromTime, toTime);
    }

    @Test
    @DisplayName("[AC-39] 导出 xlsx 含查询字段、筛选条件和导出时间（报表元数据完整）")
    void AC39_exportMustContainQueryFieldsFilterSummaryAndExportTime() throws Exception {
        givenShardsHealthy();

        byte[] bytes = service.exportLogs(AuditService.Query.of("张三", null, null, null, null, 1, 20));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheetAt(0);
            Row meta0 = sheet.getRow(0);
            assertThat(meta0.getCell(0).getStringCellValue()).isEqualTo("导出时间");
            assertThat(meta0.getCell(1).getStringCellValue()).isNotBlank();
            Row meta1 = sheet.getRow(1);
            assertThat(meta1.getCell(0).getStringCellValue()).isEqualTo("筛选条件");
            assertThat(meta1.getCell(1).getStringCellValue()).contains("operator=张三");
            Row meta2 = sheet.getRow(2);
            assertThat(meta2.getCell(0).getStringCellValue()).isEqualTo("查询字段");
            assertThat(meta2.getCell(1).getStringCellValue()).contains("action");
        }
    }

    // ================= helpers =================

    /** 三分片均正常，各返回一行，用于失败场景下证明"分片失败不得被空分片/部分结果掩盖"。 */
    private void givenShardsHealthy() {
        when(localMapper.selectFiltered(any(), any(), any(), any(), any()))
            .thenReturn(new ArrayList<Map<String, Object>>(Collections.singletonList(
                shardRow(1, "张三", "LOGIN", "2026-12-01T10:00:00"))));
        when(dataShard.queryLogs(any(), any(), any(), any(), any()))
            .thenReturn(Collections.singletonList(shardRow(2, "李四", "IMPORT", "2026-12-01T11:00:00")));
        when(courseShard.queryLogs(any(), any(), any(), any(), any()))
            .thenReturn(Collections.singletonList(shardRow(3, "王五", "SUGGESTION", "2026-12-01T12:00:00")));
    }

    private ResponseEntityView query(int page, int size) {
        return new ResponseEntityView(controller.queryLogs(
            null, null, null, null, null, page, size, 7L, RoleCode.AUDITOR.getCode()));
    }

    private ResponseEntityView export() {
        return new ResponseEntityView(controller.exportLogs(
            null, null, null, null, null, 7L, RoleCode.AUDITOR.getCode()));
    }

    private static AuditService.Query anyQuery() {
        return AuditService.Query.of(null, null, null, null, null, 1, 20);
    }

    /** 分片行（snake_case，与 contracts/internal-audit-logs.sample.json 同形）。 */
    private static Map<String, Object> shardRow(long id, String username, String action, String createdAt) {
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("user_id", id);
        row.put("username", username);
        row.put("audit_type", "SYSTEM_OP");
        row.put("action", action);
        row.put("target_type", "CONFIG");
        row.put("target_id", id);
        row.put("detail", "{}");
        row.put("created_at", createdAt);
        return row;
    }

    /** 解析导出 xlsx 的数据行（Row3 表头，Row4 起数据）动作列，证明导出范围。 */
    private static List<String> dataActions(byte[] bytes) {
        List<String> actions = new ArrayList<String>();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheetAt(0);
            Row header = sheet.getRow(3);
            int actionColumn = -1;
            for (int i = 0; i < header.getLastCellNum(); i++) {
                if ("action".equals(header.getCell(i).getStringCellValue())) {
                    actionColumn = i;
                }
            }
            assertThat(actionColumn).as("报表必须含 action 列").isNotNegative();
            for (int r = 4; sheet.getRow(r) != null; r++) {
                actions.add(sheet.getRow(r).getCell(actionColumn).getStringCellValue());
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("导出 xlsx 解析失败", e);
        }
        return actions;
    }

    /** 控制器响应轻量视图（状态 + 契约错误体/结果体）。 */
    private static final class ResponseEntityView {

        private final int status;
        private final Map<String, Object> body;

        private ResponseEntityView(org.springframework.http.ResponseEntity<?> response) {
            this.status = response.getStatusCodeValue();
            Object raw = response.getBody();
            if (!(raw instanceof Map)) {
                throw new AssertionError("错误/结果体必须是结构化契约体，实际：" + raw);
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) raw;
            this.body = typed;
        }
    }
}
