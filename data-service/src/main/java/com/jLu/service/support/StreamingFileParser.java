package com.jLu.service.support;

// Implements: [REQ-04][AC-48][AC-06] tasks.md T066 — 大文件流式解析
// spec.md#REQ-04：支持 .xlsx（Excel 2007+）与 CSV（UTF-8）；
// spec.md#SCN-02/AC-48：超过大文件阈值切割并分批读取/解析（CSV 按行边界、XLSX 用 POI 事件模型），禁止整文件载入 JVM
// plan.md#2.7 串行解析与大文件入库、plan.md#4.4 导入性能（流式读写）
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import javax.xml.parsers.SAXParserFactory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 流式文件解析器：按行边界切割分批回调，全程不把整文件载入 JVM。
 * <p>
 * CSV（UTF-8）：逐字符状态机（引号、双引号转义、逗号、CRLF/LF），引号未闭合显式失败；
 * XLSX：POI 事件模型（SAX + 共享字符串表），损坏文件显式失败。
 * <p>
 * 批次切割：累计行字节达到 batchSizeBytes 即在行边界回调 onBatch；表头（首个非空行）回调 onHeader 一次。
 */
public final class StreamingFileParser {

    /** 行处理器：表头一次 + 数据行按批回调 */
    public interface RowHandler {
        void onHeader(List<String> header);

        void onBatch(List<List<String>> rows);
    }

    /** 表头 + 首个数据行结果（无数据行时 firstRow 为 null） */
    public static final class FirstRowResult {

        private final List<String> header;
        private final List<String> firstRow;

        FirstRowResult(List<String> header, List<String> firstRow) {
            this.header = header;
            this.firstRow = firstRow;
        }

        public List<String> getHeader() {
            return header;
        }

        public List<String> getFirstRow() {
            return firstRow;
        }
    }

    /** 提前终止读取的控制流信号（非业务异常，不携带堆栈） */
    private static final class StopParsing extends RuntimeException {

        static final StopParsing INSTANCE = new StopParsing();

        private StopParsing() {
            super(null, null, false, false);
        }
    }

    /**
     * 读取表头与首个数据行（确认数据首行，tasks.md T069 裁决 B）。
     * 取到首行即停止读取：大文件不整文件载入 JVM（T066 完成判据）。
     */
    public static FirstRowResult readHeaderAndFirstRow(String fileName, InputStream in) throws IOException {
        final List<String> header = new ArrayList<>();
        final List<String> firstRow = new ArrayList<>();
        try {
            new StreamingFileParser(1L).parse(fileName, in, new RowHandler() {

                @Override
                public void onHeader(List<String> h) {
                    header.addAll(h);
                }

                @Override
                public void onBatch(List<List<String>> rows) {
                    firstRow.addAll(rows.get(0));
                    throw StopParsing.INSTANCE;
                }
            });
        } catch (StopParsing stop) {
            // 首行已取到：显式提前终止读取
        }
        return new FirstRowResult(header, firstRow.isEmpty() ? null : firstRow);
    }

    private final long batchSizeBytes;

    public StreamingFileParser(long batchSizeBytes) {
        if (batchSizeBytes <= 0) {
            throw new IllegalArgumentException("batchSizeBytes 必须大于 0: " + batchSizeBytes);
        }
        this.batchSizeBytes = batchSizeBytes;
    }

    /** 解析入口。fileName 决定格式（仅 .csv/.xlsx，spec.md#REQ-04）。 */
    public void parse(String fileName, InputStream in, RowHandler handler) throws IOException {
        if (fileName == null) {
            throw new IllegalArgumentException("fileName 必填");
        }
        String lower = fileName.trim().toLowerCase();
        if (lower.endsWith(".csv")) {
            parseCsv(in, new Batcher(handler));
        } else if (lower.endsWith(".xlsx")) {
            parseXlsx(in, new Batcher(handler));
        } else {
            throw new IllegalArgumentException("不支持的文件扩展名（仅 .csv/.xlsx）：" + fileName);
        }
    }

    // ================= CSV（UTF-8 状态机） =================

    private void parseCsv(InputStream in, Batcher batcher) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        List<String> cells = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean quoteClosed = false;
        boolean skipLf = false;
        boolean recordHasContent = false;

        int read;
        while ((read = reader.read()) != -1) {
            char ch = (char) read;
            if (skipLf) {
                skipLf = false;
                if (ch == '\n') {
                    continue;
                }
            }
            if (inQuotes) {
                recordHasContent = true;
                if (ch == '"') {
                    inQuotes = false;
                    quoteClosed = true;
                } else {
                    field.append(ch);
                }
            } else if (quoteClosed) {
                if (ch == '"') {
                    recordHasContent = true;
                    field.append('"');   // 双引号转义（RFC4180 ""→"），回到引号内
                    quoteClosed = false;
                    inQuotes = true;
                } else if (ch == ',') {
                    recordHasContent = true;
                    cells.add(field.toString());
                    field.setLength(0);
                    quoteClosed = false;
                } else if (ch == '\n' || ch == '\r') {
                    endCsvRecord(batcher, cells, field, recordHasContent);
                    recordHasContent = false;
                    quoteClosed = false;
                    if (ch == '\r') {
                        skipLf = true;
                    }
                } else {
                    recordHasContent = true;
                    throw new IOException("CSV 引号闭合后存在非法字符：" + ch);
                }
            } else if (ch == '"') {
                recordHasContent = true;
                if (field.length() > 0) {
                    throw new IOException("CSV 字段引号前存在非法字符（字段已开始）");
                }
                inQuotes = true;
            } else if (ch == ',') {
                recordHasContent = true;
                cells.add(field.toString());
                field.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                endCsvRecord(batcher, cells, field, recordHasContent);
                recordHasContent = false;
                if (ch == '\r') {
                    skipLf = true;
                }
            } else {
                recordHasContent = true;
                field.append(ch);
            }
        }
        if (inQuotes) {
            throw new IOException("CSV 引号未闭合");
        }
        if (recordHasContent) {
            endCsvRecord(batcher, cells, field, true);
        }
        batcher.end();
    }

    private void endCsvRecord(Batcher batcher, List<String> cells, StringBuilder field,
                              boolean recordHasContent) {
        if (!recordHasContent) {
            return;   // 空行跳过（不产生空记录）
        }
        cells.add(field.toString());
        field.setLength(0);
        batcher.row(cells);
        cells.clear();
    }

    // ================= XLSX（POI 事件模型） =================

    private void parseXlsx(InputStream in, Batcher batcher) throws IOException {
        // POI 4.x open(InputStream) 会把 zip 条目整体载入堆；落临时文件后按 File 打开（ZipFile 随机访问流式读取），
        // 保证大文件解析不整文件载入 JVM（T066 完成判据、plan.md#723）
        Path temp = Files.createTempFile("import-parse-", ".xlsx");
        try {
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            parseXlsxFile(temp, batcher);
        } catch (StopParsing stop) {
            throw stop;   // 提前终止控制流，不包装为解析失败
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Excel 文件解析失败：" + e.getMessage(), e);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException e) {
                throw new IllegalStateException("Excel 解析临时文件清理失败：" + temp, e);
            }
        }
        batcher.end();
    }

    private void parseXlsxFile(Path file, Batcher batcher) throws Exception {
        try (OPCPackage pkg = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            XSSFReader reader = new XSSFReader(pkg);
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            StylesTable styles = reader.getStylesTable();
            XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
            if (!sheets.hasNext()) {
                throw new IOException("Excel 文件不含工作表");
            }
            try (InputStream sheet = sheets.next()) {
                SAXParserFactory factory = SAXParserFactory.newInstance();
                factory.setNamespaceAware(true);   // XSSFSheetXMLHandler 按 localName 匹配元素
                XMLReader parser = factory.newSAXParser().getXMLReader();
                parser.setContentHandler(new XSSFSheetXMLHandler(styles, null, strings,
                        new XSSFSheetXMLHandler.SheetContentsHandler() {

                            private List<String> row;

                            @Override
                            public void startRow(int rowNum) {
                                row = new ArrayList<>();
                            }

                            @Override
                            public void cell(String cellReference, String formattedValue, XSSFComment comment) {
                                int col = colIndex(cellReference);
                                while (row.size() <= col) {
                                    row.add("");
                                }
                                row.set(col, formattedValue == null ? "" : formattedValue);
                            }

                            @Override
                            public void endRow(int rowNum) {
                                if (!row.isEmpty()) {
                                    batcher.row(row);
                                }
                            }

                            @Override
                            public void headerFooter(String text, boolean isHeader, String tagName) {
                                // 不处理页眉页脚
                            }
                        }, new DataFormatter(), false));
                parser.parse(new InputSource(sheet));
            }
        }
    }

    /** 单元格引用（如 "C5"）→ 列下标（0 起） */
    static int colIndex(String cellReference) {
        int index = 0;
        for (int i = 0; i < cellReference.length(); i++) {
            char ch = cellReference.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                index = index * 26 + (ch - 'A' + 1);
            } else if (ch >= 'a' && ch <= 'z') {
                index = index * 26 + (ch - 'a' + 1);
            } else {
                break;
            }
        }
        return index - 1;
    }

    // ================= 批次切割（按行边界，plan.md#5.3"文件超过阈值"行） =================

    private final class Batcher {

        private final RowHandler handler;
        private List<String> header;
        private List<List<String>> rows = new ArrayList<>();
        private long bytes;

        Batcher(RowHandler handler) {
            this.handler = handler;
        }

        void row(List<String> cells) {
            if (header == null) {
                header = new ArrayList<>(cells);
                handler.onHeader(header);
                return;
            }
            rows.add(new ArrayList<>(cells));
            bytes += estimatedBytes(cells);
            if (bytes >= batchSizeBytes) {
                flush();
            }
        }

        void flush() {
            if (!rows.isEmpty()) {
                handler.onBatch(rows);
                rows = new ArrayList<>();
                bytes = 0;
            }
        }

        void end() throws IOException {
            if (header == null) {
                throw new IOException("文件不含表头行（空文件无法解析）");
            }
            flush();
        }

        private long estimatedBytes(List<String> cells) {
            long total = 1;   // 记录分隔符
            for (String cell : cells) {
                total += cell == null ? 0 : cell.getBytes(StandardCharsets.UTF_8).length + 1;
            }
            return total;
        }
    }
}
