package com.jLu.dto;

// Implements: [REQ-20][REQ-10] tasks.md T086 — plan.md#3.4 软数智云企业判定提示词契约输入元素
// 企业元素：{id: 公司编码, companyName: 公司名称}。
public class CompanyInput {

    private String id;
    private String companyName;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getCompanyName() {
        return companyName;
    }

    public void setCompanyName(String companyName) {
        this.companyName = companyName;
    }
}
