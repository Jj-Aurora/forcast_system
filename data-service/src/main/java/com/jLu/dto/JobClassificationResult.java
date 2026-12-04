package com.jLu.dto;

// Implements: [REQ-20] tasks.md T090 — POST /internal/ai/job-classifications 响应信封 {jobs, companies}
public class JobClassificationResult {

    private java.util.List<ClassifiedJob> jobs;
    private java.util.List<MarkedCompany> companies;

    public JobClassificationResult() {
    }

    public JobClassificationResult(java.util.List<ClassifiedJob> jobs, java.util.List<MarkedCompany> companies) {
        this.jobs = jobs;
        this.companies = companies;
    }

    public java.util.List<ClassifiedJob> getJobs() { return jobs; }
    public void setJobs(java.util.List<ClassifiedJob> jobs) { this.jobs = jobs; }

    public java.util.List<MarkedCompany> getCompanies() { return companies; }
    public void setCompanies(java.util.List<MarkedCompany> companies) { this.companies = companies; }
}
