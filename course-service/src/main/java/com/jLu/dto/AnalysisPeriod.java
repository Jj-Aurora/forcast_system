package com.jLu.dto;

// Implements: [REQ-24] tasks.md T138 — 分析依据周期（可多个季度合并分析）区间
// 快照请求区间为 ISO 日期串（from 含、to 不含由数据服务归一化，plan.md#3.4 内部 API 表）。
public class AnalysisPeriod {

    private String from;
    private String to;

    public AnalysisPeriod() {
    }

    public AnalysisPeriod(String from, String to) {
        this.from = from;
        this.to = to;
    }

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public String getTo() {
        return to;
    }

    public void setTo(String to) {
        this.to = to;
    }
}
