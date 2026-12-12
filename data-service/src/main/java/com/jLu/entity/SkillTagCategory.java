package com.jLu.entity;

// Implements: [REQ-19][AC-25] tasks.md T031 — 五类固定标签分类枚举
// db-design.md#ENTITY-15 skill_tag_category、plan.md#5.4 AC-25
/**
 * 标准技能标签分类（六类固定，不得扩展）。
 * <p>
 * AC-25：六类固定：AI 工程、软件研发、基础架构与云服务、数据工程、测试与质量、安全合规与其他
 * （2026-12-11 用户裁决增设「软件研发」，spec.md#REQ-19/AC-25 同步）。
 */
public enum SkillTagCategory {

    AI_ENGINEERING("AI_ENGINEERING", "AI 工程", 1),
    SOFTWARE_DEVELOPMENT("SOFTWARE_DEVELOPMENT", "软件研发", 2),
    INFRASTRUCTURE_CLOUD("INFRASTRUCTURE_CLOUD", "基础架构与云服务", 3),
    DATA_ENGINEERING("DATA_ENGINEERING", "数据工程", 4),
    TESTING_QUALITY("TESTING_QUALITY", "测试与质量", 5),
    SECURITY_COMPLIANCE_OTHER("SECURITY_COMPLIANCE_OTHER", "安全合规与其他", 6);

    private final String code;
    private final String displayName;
    private final int sortNo;

    SkillTagCategory(String code, String displayName, int sortNo) {
        this.code = code;
        this.displayName = displayName;
        this.sortNo = sortNo;
    }

    public String getCode()        { return code; }
    public String getDisplayName() { return displayName; }
    public int getSortNo()         { return sortNo; }
}
