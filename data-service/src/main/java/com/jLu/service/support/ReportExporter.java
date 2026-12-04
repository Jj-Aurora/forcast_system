package com.jLu.service.support;

// Implements: [REQ-09][AC-11] tasks.md T118 — 报告导出器（plan.md#2.5 ReportExporter）
// spec.md#REQ-09：使用固定分析报告模板导出 Word 或 PDF（B-05 仅文档导出）；
// 导出失败显式抛出（REQ-09/REQ-30 边界：不生成"成功的不完整产物"）。
// 不重新计算业务口径（plan.md#2.5）：只做格式分派与内容类型/文件名封装，渲染由 ReportTemplateRenderer 完成。
import java.util.Objects;

/** 固定模板报告导出器（format=docx/pdf → 文档字节流）。 */
public final class ReportExporter {

    /** 导出格式（plan.md#3.3：format=docx/pdf）。 */
    public static final String FORMAT_DOCX = "docx";
    public static final String FORMAT_PDF = "pdf";

    public static final String CONTENT_TYPE_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    public static final String CONTENT_TYPE_PDF = "application/pdf";

    /** 导出产物：文档字节流 + 内容类型 + 文件名。 */
    public static final class Document {

        private final byte[] content;
        private final String contentType;
        private final String fileName;

        public Document(byte[] content, String contentType, String fileName) {
            this.content = Objects.requireNonNull(content, "content");
            this.contentType = Objects.requireNonNull(contentType, "contentType");
            this.fileName = Objects.requireNonNull(fileName, "fileName");
        }

        public byte[] getContent() { return content; }
        public String getContentType() { return contentType; }
        public String getFileName() { return fileName; }
    }

    private final ReportTemplateRenderer renderer;

    public ReportExporter(ReportTemplateRenderer renderer) {
        this.renderer = Objects.requireNonNull(renderer, "renderer");
    }

    /** 按格式导出；不支持的格式显式拒绝（不静默降级）。 */
    public Document export(ReportTemplateRenderer.Report report, String format) {
        if (FORMAT_DOCX.equals(format)) {
            return new Document(renderer.renderDocx(report), CONTENT_TYPE_DOCX, "report.docx");
        }
        if (FORMAT_PDF.equals(format)) {
            return new Document(renderer.renderPdf(report), CONTENT_TYPE_PDF, "report.pdf");
        }
        throw new IllegalArgumentException("format 仅支持 docx/pdf：" + format);
    }
}
