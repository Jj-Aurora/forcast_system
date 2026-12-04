package com.jLu.dto;

// Implements: [REQ-10][INV-04] tasks.md T090 — AI 服务内部契约软数智云判定结果项
// aiFlag 数字 0/1；未判定不置值（plan.md#3.4 落库翻译，不以 0 冒充）
public class MarkedCompany {

    private String id;
    private String companyName;
    private Integer aiFlag;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCompanyName() { return companyName; }
    public void setCompanyName(String companyName) { this.companyName = companyName; }

    public Integer getAiFlag() { return aiFlag; }
    public void setAiFlag(Integer aiFlag) { this.aiFlag = aiFlag; }
}
