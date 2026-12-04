package com.jLu.dto;

// Implements: [REQ-20] tasks.md T090 — POST /internal/ai/job-classifications 请求信封 {jobs, companies}
public class JobClassificationRequest {

    private java.util.List<AiJobInput> jobs;
    private java.util.List<CompanyInput> companies;

    public JobClassificationRequest() {
    }

    public JobClassificationRequest(java.util.List<AiJobInput> jobs, java.util.List<CompanyInput> companies) {
        this.jobs = jobs;
        this.companies = companies;
    }

    public java.util.List<AiJobInput> getJobs() { return jobs; }
    public void setJobs(java.util.List<AiJobInput> jobs) { this.jobs = jobs; }

    public java.util.List<CompanyInput> getCompanies() { return companies; }
    public void setCompanies(java.util.List<CompanyInput> companies) { this.companies = companies; }
}
