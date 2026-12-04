package com.jLu.dto;

// Implements: [REQ-10][REQ-20][INV-04] tasks.md T086 — plan.md#3.4 软数智云企业判定提示词契约
// 元素保留原 id、companyName 并追加数字型 aiFlag（0/1）；未判定 NULL 不由 AI 服务产生（AI 未执行/失败由调用方保持 NULL，INV-04 无修正入口）。
public class MarkedCompany {

    private String id;
    private String companyName;
    private Integer aiFlag;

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

    public Integer getAiFlag() {
        return aiFlag;
    }

    public void setAiFlag(Integer aiFlag) {
        this.aiFlag = aiFlag;
    }
}
