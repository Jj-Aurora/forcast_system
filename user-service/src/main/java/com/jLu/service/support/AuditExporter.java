package com.jLu.service.support;

// Implements: [REQ-30][AC-39] tasks.md T059 — 审计报表 xlsx 导出
// spec.md#REQ-30：xlsx 报表必须包含查询字段、筛选条件和导出时间；
// spec.md#AC-39：导出与查询范围一致；失败时不得报告成功（不生成不完整却标记成功的文件）
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** 审计报表导出器（xlsx，plan.md#2.5 AuditExporter）。 */
@Component
public class AuditExporter {

    /**
     * 报表数据列（与审计记录公共视图一致）。
     * T406-⑥：列键与 contracts/internal-audit-logs.sample.json 严格同形（snake_case）。
     */
    private static final String[] COLUMNS = {
        "id", "user_id", "username", "action",
        "target_type", "target_id", "detail", "created_at"
    };

    /**
     * 生成审计报表 xlsx：Row0 导出时间、Row1 筛选条件、Row2 查询字段、Row3 表头、Row4 起数据。
     */
    public byte[] export(List<Map<String, Object>> items, String filterSummary, String queryFields) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("审计日志");
            writeMeta(sheet, 0, "导出时间", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            writeMeta(sheet, 1, "筛选条件", filterSummary);
            writeMeta(sheet, 2, "查询字段", queryFields);

            Row header = sheet.createRow(3);
            for (int i = 0; i < COLUMNS.length; i++) {
                header.createCell(i).setCellValue(COLUMNS[i]);
            }
            int rowIndex = 4;
            for (Map<String, Object> item : items) {
                Row row = sheet.createRow(rowIndex++);
                for (int i = 0; i < COLUMNS.length; i++) {
                    Object value = item.get(COLUMNS[i]);
                    // 全列统一文本单元格，避免数值/文本混排导致离线读取丢值
                    row.createCell(i).setCellValue(value == null ? "" : String.valueOf(value));
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("审计导出失败：" + e.getMessage(), e);
        }
    }

    private static void writeMeta(Sheet sheet, int rowIndex, String label, String value) {
        Row row = sheet.createRow(rowIndex);
        row.createCell(0).setCellValue(label);
        row.createCell(1).setCellValue(value == null ? "" : value);
    }
}
