package com.jLu.dto;

// Implements: [REQ-19][AC-25] tasks.md T090 — AI 服务内部契约标签映射结果项（七字段，plan.md#3.4）
// status 词表：已映射/待映射（AI 响应词表，落库翻译见 plan.md#3.4，两套词表不得混用）
public class TagMappingItem {

    private String rawTagId;
    private String rawTagText;
    private String standardTagKey;
    private String standardTagValue;
    private String matchType;
    private String level;
    private String status;

    public String getRawTagId() { return rawTagId; }
    public void setRawTagId(String rawTagId) { this.rawTagId = rawTagId; }

    public String getRawTagText() { return rawTagText; }
    public void setRawTagText(String rawTagText) { this.rawTagText = rawTagText; }

    public String getStandardTagKey() { return standardTagKey; }
    public void setStandardTagKey(String standardTagKey) { this.standardTagKey = standardTagKey; }

    public String getStandardTagValue() { return standardTagValue; }
    public void setStandardTagValue(String standardTagValue) { this.standardTagValue = standardTagValue; }

    public String getMatchType() { return matchType; }
    public void setMatchType(String matchType) { this.matchType = matchType; }

    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
