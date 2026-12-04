package com.jLu.entity;

// Implements: [REQ-24] tasks.md T037 — 建议优先级
public enum Priority {
    HIGH("HIGH", "高"),
    MEDIUM("MEDIUM", "中"),
    LOW("LOW", "低");

    private final String code;
    private final String displayName;

    Priority(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode()        { return code; }
    public String getDisplayName() { return displayName; }
}
