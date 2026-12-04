package com.jLu.entity;

// Implements: [REQ-24] tasks.md T037 — 建议范围枚举
// 用户裁决 2026-11-27：十类已废止，一卡一范围，三类范围
/**
 * 专业调整建议范围枚举（三类）。
 * <p>
 * 一卡一范围：每条建议只标注一个范围，优先级独立（高/中/低）。
 */
public enum RecommendedType {

    /** 专业方向调整建议 */
    MAJOR_DIRECTION("MAJOR_DIRECTION", "专业方向"),
    /** 课程内容调整建议 */
    COURSE_CONTENT("COURSE_CONTENT", "课程内容"),
    /** 知识技能点调整建议 */
    SKILL_POINT("SKILL_POINT", "知识技能点");

    private final String code;
    private final String displayName;

    RecommendedType(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode()        { return code; }
    public String getDisplayName() { return displayName; }
}
