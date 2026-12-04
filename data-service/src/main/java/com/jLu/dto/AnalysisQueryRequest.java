package com.jLu.dto;

// Implements: [REQ-09][AC-11] tasks.md T115/T116 — POST /analysis/query 请求契约
// （自裁：plan.md 未细化请求形状）dimension=jobName|city|company|standardTag + AnalysisFilter 组合条件。
public class AnalysisQueryRequest {

    private String dimension;
    private AnalysisFilter filter;

    public String getDimension() { return dimension; }
    public void setDimension(String dimension) { this.dimension = dimension; }

    public AnalysisFilter getFilter() { return filter; }
    public void setFilter(AnalysisFilter filter) { this.filter = filter; }
}
