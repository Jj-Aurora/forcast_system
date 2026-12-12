package com.jLu.dto;

// Implements: [REQ-19][AC-46][INV-18] tasks.md T312 — 标签治理审计留痕行（plan.md#3.3 GET /skills/tags/audit）
// 行字段契约（plan.md#3.3）：auditId、createdAt、operator、action、target、detail、mergeId。
// action 词表（data_audit_record，ENTITY-18）：标准标签新增/标准标签修改/标签合并。
// operator=操作人用户名快照，缺失时回退用户 ID（不静默置空）；mergeId 仅「标签合并」行非空（可回查合并单进度）。
/** 标签治理操作审计留痕行。 */
public class TagAuditTraceView {

    /** 审计记录 ID（字符串序列化） */
    private String auditId;
    /** 操作时刻（yyyy-MM-dd'T'HH:mm:ss） */
    private String createdAt;
    /** 操作人（用户名快照，缺失回退用户 ID） */
    private String operator;
    /** 标准标签新增 | 标准标签修改 | 标签合并 */
    private String action;
    /** 操作对象展示（标签名（分类）或「源标签 → 保留标签」） */
    private String target;
    /** 操作明细（data_audit_record.detail 原文） */
    private String detail;
    /** 关联标签合并单（仅「标签合并」行非空） */
    private String mergeId;

    public String getAuditId() { return auditId; }
    public void setAuditId(String auditId) { this.auditId = auditId; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getOperator() { return operator; }
    public void setOperator(String operator) { this.operator = operator; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public String getTarget() { return target; }
    public void setTarget(String target) { this.target = target; }

    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }

    public String getMergeId() { return mergeId; }
    public void setMergeId(String mergeId) { this.mergeId = mergeId; }
}
