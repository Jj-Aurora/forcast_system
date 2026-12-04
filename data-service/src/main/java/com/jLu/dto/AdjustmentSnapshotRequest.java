package com.jLu.dto;

// Implements: [REQ-24][INV-11] tasks.md T125/T126 — plan.md#3.4 数据服务 /internal/analytics/adjustment-snapshot 请求
// 调用方=课程服务（专业调整建议生成）：分析依据周期（必填）+ 聚合分页（page/pageSize，可空=1/50）。
/** 专业调整建议分析快照请求。 */
public class AdjustmentSnapshotRequest {

    /** 分析依据周期（必填，可多季度合并为一个区间） */
    private AnalysisPeriod analysisPeriod;
    /** 聚合页码（默认 1） */
    private Integer page;
    /** 聚合页大小（默认 50，上限 500） */
    private Integer pageSize;

    public AnalysisPeriod getAnalysisPeriod() { return analysisPeriod; }
    public void setAnalysisPeriod(AnalysisPeriod analysisPeriod) { this.analysisPeriod = analysisPeriod; }

    public Integer getPage() { return page; }
    public void setPage(Integer page) { this.page = page; }

    public Integer getPageSize() { return pageSize; }
    public void setPageSize(Integer pageSize) { this.pageSize = pageSize; }
}
