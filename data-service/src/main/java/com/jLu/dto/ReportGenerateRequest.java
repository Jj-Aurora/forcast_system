package com.jLu.dto;

// Implements: [REQ-09][AC-11] tasks.md T117/T118 — POST /reports 请求契约
// （plan.md#3.3：filter、format=docx/pdf；自裁请求形状：AnalysisQueryRequest 同风格，format + AnalysisFilter）
public class ReportGenerateRequest {

    private String format;
    private AnalysisFilter filter;

    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }

    public AnalysisFilter getFilter() { return filter; }
    public void setFilter(AnalysisFilter filter) { this.filter = filter; }
}
