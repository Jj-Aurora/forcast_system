package com.jLu.dto;

// Implements: [REQ-19] tasks.md T084 — plan.md#3.4 标签映射提示词契约输入元素
// 原始技能标签元素：{id: 原始标签编码, tagText: 从岗位文本抽出的原始写法}。
public class RawTagInput {

    private String id;
    private String tagText;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTagText() {
        return tagText;
    }

    public void setTagText(String tagText) {
        this.tagText = tagText;
    }
}
