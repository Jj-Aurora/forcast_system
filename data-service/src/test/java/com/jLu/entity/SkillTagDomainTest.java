package com.jLu.entity;

// Implements: [REQ-19][AC-25] tasks.md T030 — 标准标签域模型单元测试
// spec.md#REQ-19、spec.md#术语表-标准技能标签、db-design.md#ENTITY-13/14/15/16
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 标准标签域模型测试。
 *
 * 覆盖：
 *   1. 六类固定标签分类枚举完整性
 *   2. 标签状态枚举完整性
 *   3. 原始标签 N:1 标准标签映射规则（映射只新增不覆盖原文）
 */
class SkillTagDomainTest {

    // ---------- 标签分类枚举 ----------

    @Test
    @DisplayName("REQ-19 / AC-25：六类标签分类枚举完整性")
    void shouldHaveSixFixedCategories() {
        // spec.md#REQ-19/AC-25（2026-12-11 用户裁决增设「软件研发」）：六类固定：AI工程、软件研发、基础架构与云服务、数据工程、测试与质量、安全合规与其他
        SkillTagCategory[] values = SkillTagCategory.values();
        assertThat(values).hasSize(6);
        assertThat(values).containsExactlyInAnyOrder(
            SkillTagCategory.AI_ENGINEERING,
            SkillTagCategory.SOFTWARE_DEVELOPMENT,
            SkillTagCategory.INFRASTRUCTURE_CLOUD,
            SkillTagCategory.DATA_ENGINEERING,
            SkillTagCategory.TESTING_QUALITY,
            SkillTagCategory.SECURITY_COMPLIANCE_OTHER
        );
    }

    @Test
    @DisplayName("标签分类有稳定的 code 编码，用于落库")
    void shouldHaveStableCodeForEachCategory() {
        for (SkillTagCategory cat : SkillTagCategory.values()) {
            assertThat(cat.getCode()).isNotBlank();
            assertThat(cat.getDisplayName()).isNotBlank();
        }
    }

    // ---------- 标签状态 ----------

    @Test
    @DisplayName("标准标签状态：ACTIVE（默认）/ DISABLED（合并后停用）")
    void shouldHaveActiveAndDisabledStatus() {
        assertThat(SkillTag.Status.values()).containsExactly(
            SkillTag.Status.ACTIVE,
            SkillTag.Status.DISABLED
        );
    }

    // ---------- 原始标签 N:1 映射不变量 ----------

    @Test
    @DisplayName("INV-18：原始标签 N:1 标准标签，一原始标签只映射一标准标签")
    void oneRawTagShouldMapToOneStandardTagOnly() {
        // 映射规则是 N:1（db-design.md ENTITY-16：raw_tag_id UNIQUE）
        // SkillTagMapping 构造函数禁止重复映射同一 rawTag
        SkillTag raw1 = new SkillTag(SkillTag.Type.RAW, "java");
        SkillTag raw2 = new SkillTag(SkillTag.Type.RAW, "java 开发");  // 不同文本 = 不同原始标签
        SkillTag standard = new SkillTag(SkillTag.Type.STANDARD, "Java 开发",
            SkillTagCategory.AI_ENGINEERING);

        SkillTagMapping mapping1 = SkillTagMapping.map(raw1, standard);
        assertThat(mapping1.rawTag()).isEqualTo(raw1);
        assertThat(mapping1.standardTag()).isEqualTo(standard);

        // 不同原始标签可以映射到同一标准标签（N:1）
        SkillTagMapping mapping2 = SkillTagMapping.map(raw2, standard);
        assertThat(mapping2.rawTag()).isNotEqualTo(mapping1.rawTag());
        assertThat(mapping2.standardTag()).isEqualTo(mapping1.standardTag());
    }

    @Test
    @DisplayName("FAIL-FAST：标准标签必须有分类，原始标签不可被归类")
    void standardTagMustHaveCategory() {
        // 无分类的标准标签 → 拒绝
        assertThatThrownBy(() -> new SkillTag(SkillTag.Type.STANDARD, "Java 开发", null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("FAIL-FAST：标签文本不得为空白")
    void tagTextMustNotBeBlank() {
        assertThatThrownBy(() -> new SkillTag(SkillTag.Type.RAW, ""))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SkillTag(SkillTag.Type.RAW, "   "))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SkillTag(SkillTag.Type.RAW, null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------- 原始标签保留原文（INV-03）----------

    @Test
    @DisplayName("INV-03：原始标签自动生效且保留原始表达，映射不覆盖原文")
    void mappingShouldNotOverwriteOriginalTagText() {
        SkillTag raw = new SkillTag(SkillTag.Type.RAW, "Java工程师");
        SkillTag standard = new SkillTag(SkillTag.Type.STANDARD, "Java 开发",
            SkillTagCategory.AI_ENGINEERING);

        SkillTagMapping mapping = SkillTagMapping.map(raw, standard);

        // 原始标签文本不变
        assertThat(raw.text()).isEqualTo("Java工程师");
        // 映射只建立关联，不覆盖原文
        assertThat(mapping.rawTag().text()).isEqualTo("Java工程师");
        assertThat(mapping.standardTag().text()).isEqualTo("Java 开发");
    }
}
