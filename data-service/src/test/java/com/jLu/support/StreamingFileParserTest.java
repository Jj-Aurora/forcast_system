package com.jLu.support;

// Implements: [REQ-04][AC-48][AC-06] tasks.md T065 — 流式文件解析测试
// spec.md#REQ-04（CSV UTF-8 / XLSX Excel 2007+）、spec.md#SCN-02 详细旅程 1（超过阈值切割并分批读取/解析）
// plan.md#2.7 串行解析与大文件入库、plan.md#5.3"文件超过配置的大文件阈值"行
// 约定：CSV 按行边界切割分批；XLSX 用 POI 事件模型（SAX）；损坏/不支持/无表头显式失败（AC-06 不产生看似成功的空导入）
import com.jLu.service.support.StreamingFileParser;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamingFileParserTest {

    /** 解析结果捕获器：表头 + 批次列表 */
    private static final class Capture implements StreamingFileParser.RowHandler {
        List<String> header;
        final List<List<List<String>>> batches = new ArrayList<>();

        @Override
        public void onHeader(List<String> header) {
            this.header = header;
        }

        @Override
        public void onBatch(List<List<String>> rows) {
            batches.add(new ArrayList<>(rows));
        }
    }

    private static InputStream csv(String content) {
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
    }

    private static Capture parse(String fileName, String content, long batchSizeBytes) throws IOException {
        Capture capture = new Capture();
        new StreamingFileParser(batchSizeBytes).parse(fileName, csv(content), capture);
        return capture;
    }

    // ---------- CSV：表头 + 行 + 阈值切割（plan.md#5.3"文件超过阈值"行） ----------

    @Test
    @DisplayName("[REQ-04][AC-48] 超过阈值按行边界切割分批：每批行完整、顺序保持、表头仅一次")
    void shouldCutBatchesAtRowBoundaries_whenOverThreshold() throws IOException {
        StringBuilder sb = new StringBuilder("公司名称,岗位\n");
        for (int i = 0; i < 6; i++) {
            sb.append("企业").append(i).append(",岗位").append(i).append('\n');
        }
        // 阈值极小：每行约 20 字节 → 必然切割成多批
        Capture capture = parse("jobs.csv", sb.toString(), 20);

        assertThat(capture.header).containsExactly("公司名称", "岗位");
        assertThat(capture.batches.size()).isGreaterThanOrEqualTo(2);

        List<List<String>> allRows = new ArrayList<>();
        for (List<List<String>> batch : capture.batches) {
            assertThat(batch).isNotEmpty();          // 切割点在行边界：不产生空批
            allRows.addAll(batch);
        }
        assertThat(allRows).hasSize(6);
        assertThat(allRows.get(0)).containsExactly("企业0", "岗位0");   // 顺序保持
        assertThat(allRows.get(5)).containsExactly("企业5", "岗位5");
    }

    @Test
    @DisplayName("[REQ-04] 阈值内不切割：单批输出全部行；仅表头文件零批")
    void shouldEmitSingleBatch_whenUnderThreshold() throws IOException {
        Capture capture = parse("jobs.csv", "公司名称,岗位\n企业A,岗位A\n企业B,岗位B\n", 10_000_000);
        assertThat(capture.header).containsExactly("公司名称", "岗位");
        assertThat(capture.batches).hasSize(1);
        assertThat(capture.batches.get(0)).containsExactly(
                java.util.Arrays.asList("企业A", "岗位A"),
                java.util.Arrays.asList("企业B", "岗位B"));

        Capture headerOnly = parse("jobs.csv", "公司名称,岗位\n", 10_000_000);
        assertThat(headerOnly.header).containsExactly("公司名称", "岗位");
        assertThat(headerOnly.batches).isEmpty();
    }

    @Test
    @DisplayName("[REQ-04] CSV 引号字段（含逗号、换行、双引号转义）按 RFC4180 解析")
    void shouldParseQuotedFields_withCommaNewlineAndEscapedQuote() throws IOException {
        String content = "公司名称,岗位\n\"某公司, 有限\",\"Java\n开发\"\n\"含\"\"引号\",尾\n";
        Capture capture = parse("jobs.csv", content, 10_000_000);

        assertThat(capture.header).containsExactly("公司名称", "岗位");
        assertThat(capture.batches).hasSize(1);
        assertThat(capture.batches.get(0).get(0)).containsExactly("某公司, 有限", "Java\n开发");
        assertThat(capture.batches.get(0).get(1)).containsExactly("含\"引号", "尾");
    }

    // ---------- 显式失败（AC-06） ----------

    @Test
    @DisplayName("[AC-06] CSV 引号未闭合 → 显式失败，不静默截断")
    void shouldFailExplicitly_whenQuoteUnclosed() {
        assertThatThrownBy(() -> parse("jobs.csv", "公司名称,岗位\n\"未闭合,岗位\n", 10_000_000))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("引号");
    }

    @Test
    @DisplayName("[REQ-04] XLSX（POI 事件模型）表头与行解析")
    void shouldParseXlsxWithPoiEventModel() throws IOException {
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("sheet1");
            org.apache.poi.ss.usermodel.Row r0 = sheet.createRow(0);
            r0.createCell(0).setCellValue("公司名称");
            r0.createCell(1).setCellValue("岗位");
            org.apache.poi.ss.usermodel.Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("企业A");
            r1.createCell(1).setCellValue("岗位A");
            org.apache.poi.ss.usermodel.Row r2 = sheet.createRow(2);
            r2.createCell(0).setCellValue("企业B");
            r2.createCell(1).setCellValue("岗位B");
            wb.write(out);
            xlsx = out.toByteArray();
        }

        Capture capture = new Capture();
        new StreamingFileParser(10_000_000)
                .parse("jobs.xlsx", new ByteArrayInputStream(xlsx), capture);

        assertThat(capture.header).containsExactly("公司名称", "岗位");
        assertThat(capture.batches).hasSize(1);
        assertThat(capture.batches.get(0)).containsExactly(
                java.util.Arrays.asList("企业A", "岗位A"),
                java.util.Arrays.asList("企业B", "岗位B"));
    }

    @Test
    @DisplayName("[AC-06] 损坏 XLSX（非 zip 内容）→ 显式失败保留原因")
    void shouldFailExplicitly_whenXlsxDamaged() {
        byte[] garbage = "not-a-zip-file".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> new StreamingFileParser(10_000_000)
                .parse("jobs.xlsx", new ByteArrayInputStream(garbage), new Capture()))
                .isInstanceOf(IOException.class);
    }

    @Test
    @DisplayName("[REQ-04] 不支持的扩展名 → 显式失败（仅 .csv/.xlsx，spec.md#REQ-04）")
    void shouldFailExplicitly_whenExtensionUnsupported() {
        assertThatThrownBy(() -> parse("jobs.txt", "a,b\n1,2\n", 10_000_000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("扩展名");
    }

    @Test
    @DisplayName("[AC-06] 空文件（无表头行）→ 显式失败，不产生看似成功的空解析")
    void shouldFailExplicitly_whenNoHeaderRow() {
        assertThatThrownBy(() -> parse("jobs.csv", "", 10_000_000))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("表头");
    }
}
