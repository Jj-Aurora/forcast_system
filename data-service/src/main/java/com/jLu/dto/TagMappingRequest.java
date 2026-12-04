package com.jLu.dto;

// Implements: [REQ-19] tasks.md T090 — POST /internal/ai/tag-mappings 请求信封 {standardTags, rawTags}
// standardTags=标准技能标签字典（key=标准标签 ID 字符串，value=标签名），rawTags=原始标签数组
public class TagMappingRequest {

    private java.util.Map<String, String> standardTags;
    private java.util.List<RawTagInput> rawTags;

    public TagMappingRequest() {
    }

    public TagMappingRequest(java.util.Map<String, String> standardTags, java.util.List<RawTagInput> rawTags) {
        this.standardTags = standardTags;
        this.rawTags = rawTags;
    }

    public java.util.Map<String, String> getStandardTags() { return standardTags; }
    public void setStandardTags(java.util.Map<String, String> standardTags) { this.standardTags = standardTags; }

    public java.util.List<RawTagInput> getRawTags() { return rawTags; }
    public void setRawTags(java.util.List<RawTagInput> rawTags) { this.rawTags = rawTags; }
}
