package com.jLu.entity;

// Implements: [REQ-19][REQ-18][INV-03] tasks.md T031 — 技能标签域模型
// db-design.md#ENTITY-13 raw_skill_tag、#ENTITY-14 standard_skill_tag
// 原始标签与标准标签共用 SkillTag 类型，通过 Type 区分

import java.util.Objects;

/**
 * 技能标签：统一表示原始标签（RAW，来自技能抽取）与标准标签（STANDARD，系统标准词表）。
 * <p>
 * 原始标签：由 AI 技能抽取产生，自动生效，保留原始表达（INV-03）。
 * 标准标签：数据分析员维护的标准词表，含分类（SkillTagCategory）。
 */
public final class SkillTag {

    /** 标签类型枚举。 */
    public enum Type {
        /** 原始标签：AI 抽取产物，自动生效 */
        RAW,
        /** 标准标签：系统标准词表 */
        STANDARD
    }

    /** 标准标签状态（仅对 STANDARD 类型生效）。 */
    public enum Status {
        /** 活跃（默认） */
        ACTIVE,
        /** 已停用（标签合并后） */
        DISABLED
    }

    private final Type type;
    private final String text;
    private final SkillTagCategory category;   // STANDARD 必有，RAW 为 null
    private Status status = Status.ACTIVE;     // 可变更

    // ---------- 构造 ----------

    /** 原始标签构造。 */
    public SkillTag(String text) {
        this(Type.RAW, text, null);
    }

    /** 原始标签（显式 type）。 */
    public SkillTag(Type type, String text) {
        this(type, text, null);
    }

    /** 标准标签构造（需分类）。 */
    public SkillTag(Type type, String text, SkillTagCategory category) {
        if (text == null || text.trim().isEmpty()) {
            throw new IllegalArgumentException("tag text must not be blank");
        }
        // STANDARD 必须有分类
        if (type == Type.STANDARD && category == null) {
            throw new IllegalArgumentException("STANDARD tag must have a category");
        }
        this.type = type;
        this.text = text.trim();
        this.category = category;
    }

    // ---------- 属性 ----------

    public Type type()                       { return type; }
    public String text()                     { return text; }
    public SkillTagCategory category()       { return category; }
    public Status status()                   { return status; }

    public void setStatus(Status status) {
        this.status = Objects.requireNonNull(status, "status must not be null");
    }

    /** 标准标签停用（标签合并后调用）。 */
    public void disable() {
        this.status = Status.DISABLED;
    }

    /** 原始标签自动生效（INV-03）。 */
    public boolean isAutoEffective() {
        return type == Type.RAW;
    }

    // ---------- equals / hashCode / toString ----------

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SkillTag)) return false;
        SkillTag that = (SkillTag) o;
        return type == that.type
            && Objects.equals(text, that.text)
            && Objects.equals(category, that.category);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, text, category);
    }

    @Override
    public String toString() {
        return "SkillTag{" + type + ":'" + text + "'"
            + (category != null ? "[" + category.getCode() + "]" : "") + "}";
    }
}
