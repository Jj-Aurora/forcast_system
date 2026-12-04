package com.jLu.dto;

// Implements: [REQ-10][REQ-20] tasks.md T090 — AI 服务内部契约企业输入 {id, companyName}
public class CompanyInput {

    private String id;
    private String companyName;

    public CompanyInput() {
    }

    public CompanyInput(String id, String companyName) {
        this.id = id;
        this.companyName = companyName;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCompanyName() { return companyName; }
    public void setCompanyName(String companyName) { this.companyName = companyName; }
}
