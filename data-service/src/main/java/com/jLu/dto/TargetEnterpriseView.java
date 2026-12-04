package com.jLu.dto;

// Implements: [REQ-10][AC-15][INV-04] tasks.md T123/T124 — 目标企业视图（ID/时间戳 String 序列化，contracts 口径）
// softDataIntelCloud=软数智云归属（AI 判定：1=是/0=否/null=未判定），只读事实字段：
// 自动生效、不可人工修正（INV-04），无任何写入口。
// version=乐观锁（target_enterprise.version，删除带版本 → 409 防覆盖，plan.md#3.3）。
/** 目标企业视图。 */
public class TargetEnterpriseView {

    /** 目标企业 ID（字符串序列化） */
    private String id;
    /** 企业名称（基础清洗后） */
    private String enterpriseName;
    /** MANUAL=手工 / IMPORT=导入（db-design.md#ENTITY-17 source） */
    private String source;
    private String status;
    /** 维护人（逻辑引用 user，字符串序列化） */
    private String createdBy;
    /** 软数智云归属：1=是 / 0=否 / null=未判定（AI 异步判定，INV-04 不可人工修正） */
    private Integer softDataIntelCloud;
    /** 乐观锁版本（字符串序列化） */
    private String version;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getEnterpriseName() { return enterpriseName; }
    public void setEnterpriseName(String enterpriseName) { this.enterpriseName = enterpriseName; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }

    public Integer getSoftDataIntelCloud() { return softDataIntelCloud; }
    public void setSoftDataIntelCloud(Integer softDataIntelCloud) { this.softDataIntelCloud = softDataIntelCloud; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
