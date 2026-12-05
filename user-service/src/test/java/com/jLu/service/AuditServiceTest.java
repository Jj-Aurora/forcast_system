package com.jLu.service;

// Implements: [REQ-29][REQ-30][AC-39] tasks.md T058/T059 — 审计汇总查询/导出语义测试
// spec.md#REQ-29（日志不可用显式提示，不得伪造空审计）、spec.md#REQ-30/AC-39（导出含查询字段/筛选条件/导出时间）
// plan.md#2.6（三分片合并；任一分片失败显式失败，不以空分片冒充完整审计）
import com.jLu.client.AuditShardClient;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.mapper.SysAuditRecordMapper;
import com.jLu.service.support.AuditExporter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditServiceTest {

    private SysAuditRecordMapper localMapper;
    private AuditShardClient dataShard;
    private AuditShardClient courseShard;
    private AuditService service;

    @BeforeEach
    void setUp() {
        localMapper = mock(SysAuditRecordMapper.class);
        dataShard = mock(AuditShardClient.class);
        courseShard = mock(AuditShardClient.class);
        service = new AuditService(localMapper, dataShard, courseShard, new AuditExporter());
    }

    /** 与 sys_audit_record 列一致的分片行（snake_case 键，内部契约与本地行同形）。 */
    static Map<String, Object> shardRow(long id, String username, String action, String createdAt) {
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

    private AuditService.Query anyQuery() {
        return AuditService.Query.of(null, null, null, null, null, 1, 20);
    }

    @Test
    @DisplayName("AC-03/REQ-29：三分片合并按时间倒序分页，total 为合并总量")
    void queryMergesShardsSortsAndSlices() {
        when(localMapper.selectFiltered(isNull(), isNull(), isNull(), isNull(), isNull()))
            .thenReturn(new ArrayList<Map<String, Object>>(Collections.singletonList(
                shardRow(1, "张三", "LOGIN", "2026-12-01T10:00:00"))));
        when(dataShard.queryLogs(null, null, null, null, null))
            .thenReturn(Collections.singletonList(shardRow(2, "李四", "IMPORT", "2026-12-01T12:00:00")));
        when(courseShard.queryLogs(null, null, null, null, null))
            .thenReturn(Collections.singletonList(shardRow(3, "王五", "SUGGESTION", "2026-12-01T11:00:00")));

        Map<String, Object> page = service.queryLogs(anyQuery());

        assertThat((Long) page.get("total")).isEqualTo(3L);
        List<Map<String, Object>> items = castItems(page.get("items"));
        assertThat(items).hasSize(3);
        // 倒序：12:00 → 11:00 → 10:00
        assertThat(items.get(0).get("action")).isEqualTo("IMPORT");
        assertThat(items.get(1).get("action")).isEqualTo("SUGGESTION");
        assertThat(items.get(2).get("action")).isEqualTo("LOGIN");
    }

    /**
     * T406-⑥ 契约缺口：审计记录公共视图必须与 contracts/internal-audit-logs.sample.json 严格同形
     * （snake_case 键，用户服务消费同形；前端 auditClient.ts 以该样例为唯一事实来源）。
     */
    @Test
    @DisplayName("T406-⑥：审计记录公共视图与 contracts/internal-audit-logs.sample.json 严格同形")
    void auditView_shouldMatchContractSampleShape() throws Exception {
        when(localMapper.selectFiltered(isNull(), isNull(), isNull(), isNull(), isNull()))
            .thenReturn(new ArrayList<Map<String, Object>>(Collections.singletonList(
                shardRow(1, "张三", "LOGIN", "2026-12-01T10:00:00"))));
        when(dataShard.queryLogs(null, null, null, null, null))
            .thenReturn(Collections.<Map<String, Object>>emptyList());
        when(courseShard.queryLogs(null, null, null, null, null))
            .thenReturn(Collections.<Map<String, Object>>emptyList());

        Map<String, Object> page = service.queryLogs(anyQuery());
        List<Map<String, Object>> items = castItems(page.get("items"));

        com.fasterxml.jackson.databind.JsonNode sample = new com.fasterxml.jackson.databind.ObjectMapper()
            .readTree(java.nio.file.Paths.get("..", "contracts", "internal-audit-logs.sample.json").toFile());
        List<String> expectedKeys = new ArrayList<String>();
        sample.get(0).fieldNames().forEachRemaining(expectedKeys::add);

        assertThat(new ArrayList<String>(items.get(0).keySet()))
            .as("公共视图键集必须与契约样例一致（禁止 camelCase/audit_type/source 等样例外字段）")
            .containsExactlyElementsOf(expectedKeys);
        assertThat(items.get(0).get("created_at")).isEqualTo("2026-12-01T10:00:00");
    }

    @Test
    @DisplayName("REQ-29 授权范围过滤：查询条件原样传递各审计分片（范围过滤由提供方按本地数据范围执行）")
    void queryPassesCriteriaToEveryShard() {
        when(localMapper.selectFiltered(anyString(), anyString(), anyString(), any(), any()))
            .thenReturn(new ArrayList<Map<String, Object>>());
        when(dataShard.queryLogs(anyString(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(Collections.<Map<String, Object>>emptyList());
        when(courseShard.queryLogs(anyString(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(Collections.<Map<String, Object>>emptyList());

        service.queryLogs(AuditService.Query.of("张三", "LOGIN", "USER", "2026-12-01T00:00:00", "2026-12-02T00:00:00", 1, 20));

        verify(dataShard).queryLogs("张三", "LOGIN", "USER", "2026-12-01T00:00:00", "2026-12-02T00:00:00");
        verify(courseShard).queryLogs("张三", "LOGIN", "USER", "2026-12-01T00:00:00", "2026-12-02T00:00:00");
    }

    @Test
    @DisplayName("REQ-29/plan.md#2.6：任一分片失败显式失败（503 语义），不得返回空审计冒充完整")
    void anyShardFailureFailsExplicitly() {
        when(localMapper.selectFiltered(isNull(), isNull(), isNull(), isNull(), isNull()))
            .thenReturn(new ArrayList<Map<String, Object>>(Collections.singletonList(
                shardRow(1, "张三", "LOGIN", "2026-12-01T10:00:00"))));
        when(dataShard.queryLogs(null, null, null, null, null))
            .thenThrow(new IllegalStateException("connection refused"));
        when(courseShard.queryLogs(null, null, null, null, null))
            .thenReturn(Collections.<Map<String, Object>>emptyList());

        assertThatThrownBy(() -> service.queryLogs(anyQuery()))
            .isInstanceOf(RemoteServiceUnavailableException.class)
            .hasMessageContaining("data-service");
    }

    @Test
    @DisplayName("REQ-29：本地审计分片（user_db）不可用同样显式失败，不静默降级")
    void localShardFailureFailsExplicitly() {
        when(localMapper.selectFiltered(isNull(), isNull(), isNull(), isNull(), isNull()))
            .thenThrow(new IllegalStateException("db down"));
        assertThatThrownBy(() -> service.queryLogs(anyQuery()))
            .isInstanceOf(RemoteServiceUnavailableException.class)
            .hasMessageContaining("user-service");
    }

    @Test
    @DisplayName("AC-39/REQ-30：导出 xlsx 含查询字段、筛选条件和导出时间，且数据与查询范围一致")
    void exportContainsQueryFieldsFiltersAndExportTime() throws Exception {
        when(localMapper.selectFiltered(anyString(), isNull(), isNull(), isNull(), isNull()))
            .thenReturn(new ArrayList<Map<String, Object>>(Collections.singletonList(
                rowWithTimestamp(1, "张三", "LOGIN", Timestamp.valueOf(LocalDateTime.of(2026, 12, 1, 10, 0))))));
        when(dataShard.queryLogs(anyString(), isNull(), isNull(), isNull(), isNull()))
            .thenReturn(Collections.<Map<String, Object>>emptyList());
        when(courseShard.queryLogs(anyString(), isNull(), isNull(), isNull(), isNull()))
            .thenReturn(Collections.<Map<String, Object>>emptyList());

        AuditService.Query query = AuditService.Query.of("张三", null, null, null, null, 1, 20);
        byte[] bytes = service.exportLogs(query);
        assertThat(bytes).isNotEmpty();

        XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes));
        try {
            Sheet sheet = workbook.getSheetAt(0);
            // 导出时间（AC-39）
            Row meta0 = sheet.getRow(0);
            assertThat(meta0.getCell(0).getStringCellValue()).isEqualTo("导出时间");
            assertThat(meta0.getCell(1).getStringCellValue()).isNotBlank();
            // 筛选条件（AC-39）
            Row meta1 = sheet.getRow(1);
            assertThat(meta1.getCell(0).getStringCellValue()).isEqualTo("筛选条件");
            assertThat(meta1.getCell(1).getStringCellValue()).contains("张三");
            // 查询字段（AC-39）
            Row meta2 = sheet.getRow(2);
            assertThat(meta2.getCell(0).getStringCellValue()).isEqualTo("查询字段");
            assertThat(meta2.getCell(1).getStringCellValue()).contains("action");
            // 数据与查询范围一致（AC-39）：表头 + 1 行数据
            Row header = sheet.getRow(3);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("id");
            Row dataRow = sheet.getRow(4);
            boolean found = false;
            for (int i = 0; i < header.getLastCellNum(); i++) {
                if ("LOGIN".equals(dataRow.getCell(i).getStringCellValue())) {
                    found = true;
                }
            }
            assertThat(found).as("导出行必须包含查询范围内的记录").isTrue();
        } finally {
            workbook.close();
        }
    }

    @Test
    @DisplayName("FAIL-FAST：分页参数非法显式拒绝（400 语义），时间格式错误显式拒绝")
    void invalidQueryParametersRejected() {
        assertThatThrownBy(() -> AuditService.Query.of(null, null, null, null, null, 0, 20))
            .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> AuditService.Query.of(null, null, null, null, null, 1, 500))
            .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> AuditService.Query.of(null, null, null, "not-a-date", null, 1, 20))
            .isInstanceOf(BusinessValidationException.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castItems(Object items) {
        return (List<Map<String, Object>>) items;
    }

    private static Map<String, Object> rowWithTimestamp(long id, String username, String action, Timestamp createdAt) {
        Map<String, Object> row = shardRow(id, username, action, null);
        row.put("created_at", createdAt);
        return row;
    }
}
