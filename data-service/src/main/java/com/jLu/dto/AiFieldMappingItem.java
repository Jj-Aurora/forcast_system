package com.jLu.dto;

// Implements: [REQ-05] tasks.md T068 — plan.md#3.4 AI 响应词表内部 DTO
// 六字段固定结构，拼写按契约原文（databseFieldKey/databseFieldValue 不得改写）；
// 词表：mappingField=表头；databseFieldKey=匹配到的标准编码；databseFieldValue=匹配到的标准中文名；
// matchType=完全匹配|AI 语义匹配|待确认；level=置信度（如 95%）或 -；status=已映射|待映射
public class AiFieldMappingItem {

    private String mappingField;
    private String databseFieldKey;
    private String databseFieldValue;
    private String matchType;
    private String level;
    private String status;

    public String getMappingField() { return mappingField; }
    public void setMappingField(String mappingField) { this.mappingField = mappingField; }

    public String getDatabseFieldKey() { return databseFieldKey; }
    public void setDatabseFieldKey(String databseFieldKey) { this.databseFieldKey = databseFieldKey; }

    public String getDatabseFieldValue() { return databseFieldValue; }
    public void setDatabseFieldValue(String databseFieldValue) { this.databseFieldValue = databseFieldValue; }

    public String getMatchType() { return matchType; }
    public void setMatchType(String matchType) { this.matchType = matchType; }

    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
