package com.jLu.dto;

// Implements: [REQ-19][AC-25] tasks.md T084 — plan.md#3.4 标签映射提示词契约
// 七字段固定结构（输出契约原文键名，不得自行改写）；一原始标签一映射，standardTagKey/Value 成对来自 standardTags。
public class TagMappingItem {

    private String rawTagId;
    private String rawTagText;
    private String standardTagKey;
    private String standardTagValue;
    private String matchType;
    private String level;
    private String status;

    public String getRawTagId() {
        return rawTagId;
    }

    public void setRawTagId(String rawTagId) {
        this.rawTagId = rawTagId;
    }

    public String getRawTagText() {
        return rawTagText;
    }

    public void setRawTagText(String rawTagText) {
        this.rawTagText = rawTagText;
    }

    public String getStandardTagKey() {
        return standardTagKey;
    }

    public void setStandardTagKey(String standardTagKey) {
        this.standardTagKey = standardTagKey;
    }

    public String getStandardTagValue() {
        return standardTagValue;
    }

    public void setStandardTagValue(String standardTagValue) {
        this.standardTagValue = standardTagValue;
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
