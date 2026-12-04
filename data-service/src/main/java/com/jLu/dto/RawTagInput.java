package com.jLu.dto;

// Implements: [REQ-19] tasks.md T090 — AI 服务内部契约原始标签输入 {id, tagText}
public class RawTagInput {

    private String id;
    private String tagText;

    public RawTagInput() {
    }

    public RawTagInput(String id, String tagText) {
        this.id = id;
        this.tagText = tagText;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTagText() { return tagText; }
    public void setTagText(String tagText) { this.tagText = tagText; }
}
