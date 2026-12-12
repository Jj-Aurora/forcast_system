package com.jLu.dto;

// Implements: [REQ-20] tasks.md T086 — plan.md#3.4 岗位分类/AI 协同/软数智云提示词契约
// 岗位分类与标记请求：jobs=岗位数组（元素 {id, jobName, jd, skills}，必填）、companies=企业数组（元素 {id, companyName}，可省略=跳过软数智云判定）。
import java.util.List;
import javax.validation.constraints.NotNull;

public class JobClassificationRequest {

    @NotNull
    private List<AiJobInput> jobs;
    private List<CompanyInput> companies;

    public List<AiJobInput> getJobs() {
        return jobs;
    }

    public void setJobs(List<AiJobInput> jobs) {
        this.jobs = jobs;
    }

    public List<CompanyInput> getCompanies() {
        return companies;
    }

    public void setCompanies(List<CompanyInput> companies) {
        this.companies = companies;
    }
}
