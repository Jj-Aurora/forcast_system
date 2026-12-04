package com.jLu.dto;

// Implements: [REQ-10] tasks.md T090 — POST /internal/ai/enterprise-markings 请求信封 {companies}
public class EnterpriseMarkingRequest {

    private java.util.List<CompanyInput> companies;

    public EnterpriseMarkingRequest() {
    }

    public EnterpriseMarkingRequest(java.util.List<CompanyInput> companies) {
        this.companies = companies;
    }

    public java.util.List<CompanyInput> getCompanies() { return companies; }
    public void setCompanies(java.util.List<CompanyInput> companies) { this.companies = companies; }
}
