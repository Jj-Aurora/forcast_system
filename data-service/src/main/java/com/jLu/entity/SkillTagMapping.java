package com.jLu.entity;

// Implements: [REQ-19][INV-18] tasks.md T031 — 标签映射
// db-design.md#ENTITY-16 skill_tag_mapping（多对一裁决：一原始标签只映射一标准标签）

/**
 * 原始标签 → 标准标签的映射。
 * <p>
 * 规则（db-design.md ENTITY-16）：
 *   - N:1：多个原始标签可映射到同一标准标签
 *   - 一原始标签只映射一标准标签（unique raw_tag_id）
 *   - 映射只新增关联，不覆盖原始标签原文
 */
public final class SkillTagMapping {

    /** 映射方式：AI 自动映射 / 人工校正。 */
    public enum MappedBy {
        AI, MANUAL
    }

    private final SkillTag rawTag;
    private final SkillTag standardTag;
    private final MappedBy mappedBy;

    private SkillTagMapping(SkillTag rawTag, SkillTag standardTag, MappedBy mappedBy) {
        this.rawTag = rawTag;
        this.standardTag = standardTag;
        this.mappedBy = mappedBy;
    }

    /**
     * AI 自动映射（默认方式）。
     * 失败时 AI 返回待映射，由 MANUAL 后续补齐。
     */
    public static SkillTagMapping map(SkillTag rawTag, SkillTag standardTag) {
        return new SkillTagMapping(rawTag, standardTag, MappedBy.AI);
    }

    /** 人工校正时创建新映射（MappedBy.MANUAL）。 */
    public SkillTagMapping manualOverride() {
        return new SkillTagMapping(this.rawTag, this.standardTag, MappedBy.MANUAL);
    }

    public SkillTag rawTag()       { return rawTag; }
    public SkillTag standardTag()  { return standardTag; }
    public MappedBy mappedBy()     { return mappedBy; }
}
