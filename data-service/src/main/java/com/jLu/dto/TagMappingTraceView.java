package com.jLu.dto;

// Implements: [REQ-19][AC-25] tasks.md T312 — 映射追溯行（plan.md#3.3 GET /skills/tags/mappings）
// 行字段契约（plan.md#3.3）：rawTagId、rawTagText、status、standardTagName、mappedBy=AI/MANUAL。
// status 词表：已映射/待映射（plan.md#3.4 落库翻译表；待映射=不建映射行，不以默认标签掩盖，REQ-19）。
// mappedBy：AI=AI 自动映射 / MANUAL=数据分析员新增标准标签后映射（2026-12-08 裁决）；待映射为 null。
/** 原始技能标签 → 标准技能标签映射追溯行（含待映射）。 */
public class TagMappingTraceView {

    /** 原始标签 ID（字符串序列化） */
    private String rawTagId;
    /** 原始技能标签文本（INV-03/INV-18：原文保留，不改写、不覆盖） */
    private String rawTagText;
    /** 已映射 | 待映射 */
    private String status;
    /** 标准技能标签名（待映射为 null） */
    private String standardTagName;
    /** AI | MANUAL（待映射为 null） */
    private String mappedBy;

    public String getRawTagId() { return rawTagId; }
    public void setRawTagId(String rawTagId) { this.rawTagId = rawTagId; }

    public String getRawTagText() { return rawTagText; }
    public void setRawTagText(String rawTagText) { this.rawTagText = rawTagText; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getStandardTagName() { return standardTagName; }
    public void setStandardTagName(String standardTagName) { this.standardTagName = standardTagName; }

    public String getMappedBy() { return mappedBy; }
    public void setMappedBy(String mappedBy) { this.mappedBy = mappedBy; }
}
