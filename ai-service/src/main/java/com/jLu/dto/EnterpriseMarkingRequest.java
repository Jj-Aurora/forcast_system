package com.jLu.dto;

// Implements: [REQ-10][INV-04] tasks.md T088 — plan.md#3.4 软数智云企业判定提示词契约
// 目标企业软数智云判定请求：companies=企业数组（元素 {id: 公司编码, companyName: 公司名称}）；
// 无标记修正入口——软数智云归属由 AI 自动判定，不可人工修正（spec.md#INV-04）。
import java.util.List;
import javax.validation.constraints.NotNull;

public class EnterpriseMarkingRequest {

    @NotNull
    private List<CompanyInput> companies;

    public List<CompanyInput> getCompanies() {
        return companies;
    }

    public void setCompanies(List<CompanyInput> companies) {
        this.companies = companies;
    }
}
