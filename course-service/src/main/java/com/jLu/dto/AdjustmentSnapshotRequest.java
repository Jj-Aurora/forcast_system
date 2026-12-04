package com.jLu.dto;

// Implements: [REQ-24] tasks.md T138 — 数据快照请求（POST /internal/analytics/adjustment-snapshot）
// 契约：contracts/internal-analytics-snapshot.sample.json；仅按分析依据周期请求软数智云企业聚合快照
//   （scope=软数智云企业 是数据服务固定口径，plan.md#3.4 内部 API 表）。
// 有界分页（plan.md#4.4）：jobGroups/skillDemands 以 MAX_PAGE_SIZE 取全量聚合，保证调整依据完整（AC-30）。
public class AdjustmentSnapshotRequest {

    private static final int MAX_PAGE_SIZE = 500;

    private AnalysisPeriod analysisPeriod;
    private Integer page;
    private Integer pageSize;

    public AdjustmentSnapshotRequest() {
    }

    public AdjustmentSnapshotRequest(AnalysisPeriod analysisPeriod) {
        this.analysisPeriod = analysisPeriod;
        this.page = 1;
        this.pageSize = MAX_PAGE_SIZE;
    }

    public AnalysisPeriod getAnalysisPeriod() {
        return analysisPeriod;
    }

    public void setAnalysisPeriod(AnalysisPeriod analysisPeriod) {
        this.analysisPeriod = analysisPeriod;
    }

    public Integer getPage() {
        return page;
    }

    public void setPage(Integer page) {
        this.page = page;
    }

    public Integer getPageSize() {
        return pageSize;
    }

    public void setPageSize(Integer pageSize) {
        this.pageSize = pageSize;
    }
}
