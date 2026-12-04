package com.jLu.dto;

// Implements: [REQ-20] tasks.md T086 — plan.md#3.3 内部 API（岗位族、AI协同、软数智云标记）
// 岗位分类与标记合并结果（实现口径：按 index 合并三次模型调用结果，tasks.md T086 备注）。
import java.util.List;

public class JobClassificationResult {

    private List<ClassifiedJob> jobs;
    private List<MarkedCompany> companies;

    public List<ClassifiedJob> getJobs() {
        return jobs;
    }

    public void setJobs(List<ClassifiedJob> jobs) {
        this.jobs = jobs;
    }

    public List<MarkedCompany> getCompanies() {
        return companies;
    }

    public void setCompanies(List<MarkedCompany> companies) {
        this.companies = companies;
    }
}
