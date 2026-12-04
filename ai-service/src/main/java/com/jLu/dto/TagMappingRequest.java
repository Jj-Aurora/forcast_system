package com.jLu.dto;

// Implements: [REQ-19] tasks.md T084 — plan.md#3.4 标签映射提示词契约
// 标签映射请求：standardTags=系统标准技能标签字典（key=标签编码、value=标签名称）、rawTags=原始技能标签数组。
import java.util.List;
import java.util.Map;
import javax.validation.constraints.NotNull;

public class TagMappingRequest {

    @NotNull
    private Map<String, String> standardTags;
    @NotNull
    private List<RawTagInput> rawTags;

    public Map<String, String> getStandardTags() {
        return standardTags;
    }

    public void setStandardTags(Map<String, String> standardTags) {
        this.standardTags = standardTags;
    }

    public List<RawTagInput> getRawTags() {
        return rawTags;
    }

    public void setRawTags(List<RawTagInput> rawTags) {
        this.rawTags = rawTags;
    }
}
