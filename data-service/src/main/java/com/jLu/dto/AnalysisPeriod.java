package com.jLu.dto;

// Implements: [REQ-24][INV-11] tasks.md T125/T126 — 分析依据周期（REQ-24 可多季度合并分析）
// 期间口径（spec.md#REQ-17 派生）：from 含、to 不含，服务层归一化为 [from 日 00:00, to 日 +1 天)。
/** 分析依据周期（ISO 8601 日期字符串）。 */
public class AnalysisPeriod {

    private String from;
    private String to;

    public AnalysisPeriod() {
    }

    public AnalysisPeriod(String from, String to) {
        this.from = from;
        this.to = to;
    }

    public String getFrom() { return from; }
    public void setFrom(String from) { this.from = from; }

    public String getTo() { return to; }
    public void setTo(String to) { this.to = to; }
}
