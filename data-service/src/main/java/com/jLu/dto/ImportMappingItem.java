package com.jLu.dto;

// Implements: [REQ-05][AC-07] tasks.md T068/T069 — plan.md#3.5 ImportMappingItem 契约
// 匹配方式仅五种、处理状态三态（AC-07）；未映射行 matchMethod 为 null（对齐 plan.md#3.4 翻译表 match_type=NULL）
public class ImportMappingItem {

    /** AC-07：匹配方式仅使用 缓存匹配/完全匹配/字典匹配/AI 语义匹配/人工匹配 五种 */
    public enum MatchMethod {
        CACHE, EXACT, DICTIONARY, AI_SEMANTIC, MANUAL
    }

    /** AC-07：处理状态 待确认/已确认/未映射 三态（DTO 词表；库内 PENDING/CONFIRMED/UNMAPPED 由翻译表换算） */
    public enum Status {
        PENDING_CONFIRMATION, CONFIRMED, UNMAPPED
    }

    private String sourceHeader;
    private String sourceSample;
    private String systemField;
    /** null = 未映射（plan.md#3.4 翻译表"待确认→match_type=NULL"，AC-07 未匹配字段不静默忽略） */
    private MatchMethod matchMethod;
    private Status status;
    private String diagnostic;

    public String getSourceHeader() { return sourceHeader; }
    public void setSourceHeader(String sourceHeader) { this.sourceHeader = sourceHeader; }

    public String getSourceSample() { return sourceSample; }
    public void setSourceSample(String sourceSample) { this.sourceSample = sourceSample; }

    public String getSystemField() { return systemField; }
    public void setSystemField(String systemField) { this.systemField = systemField; }

    public MatchMethod getMatchMethod() { return matchMethod; }
    public void setMatchMethod(MatchMethod matchMethod) { this.matchMethod = matchMethod; }

    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }

    public String getDiagnostic() { return diagnostic; }
    public void setDiagnostic(String diagnostic) { this.diagnostic = diagnostic; }
}
