package com.jLu.dto;

// Implements: [REQ-10][INV-04] tasks.md T123/T124 — plan.md#3.3 目标企业手工新增请求（企业项）
// 仅含企业名称；软数智云归属由 AI 自动判定（is_soft_data_intel_cloud），
// 不提供任何人工修正字段（INV-04：数据服务与前端均不提供人工修改入口）。
/** 目标企业手工新增请求。 */
public class TargetEnterpriseSaveRequest {

    /** 企业名称（服务端基础清洗后保存，spec.md 术语表"基础清洗"）。 */
    private String enterpriseName;

    public String getEnterpriseName() { return enterpriseName; }
    public void setEnterpriseName(String enterpriseName) { this.enterpriseName = enterpriseName; }
}
