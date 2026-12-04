package com.jLu.dto;

// Implements: [REQ-05][AC-44] tasks.md T082 — plan.md#3.4 字段映射提示词契约
// 六字段固定结构；databseFieldKey/databseFieldValue 拼写按提示词原文，不得自行改写（plan.md#3.4）。
public class FieldMappingItem {

    private String mappingField;
    private String databseFieldKey;
    private String databseFieldValue;
    private String matchType;
    private String level;
    private String status;

    public String getMappingField() {
        return mappingField;
    }

    public void setMappingField(String mappingField) {
        this.mappingField = mappingField;
    }

    public String getDatabseFieldKey() {
        return databseFieldKey;
    }

    public void setDatabseFieldKey(String databseFieldKey) {
        this.databseFieldKey = databseFieldKey;
    }

    public String getDatabseFieldValue() {
        return databseFieldValue;
    }

    public void setDatabseFieldValue(String databseFieldValue) {
        this.databseFieldValue = databseFieldValue;
    }

    public String getMatchType() {
        return matchType;
    }

    public void setMatchType(String matchType) {
        this.matchType = matchType;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
