package com.jLu.support;

// Implements: [REQ-06][AC-08][INV-01] tasks.md T018 — 基础清洗单元测试
// spec.md#术语表-基础清洗、plan.md#5.3 基础清洗与判重表前 3 行 + "岗位同义而非精确相同"行
import com.jLu.service.support.BasicNameCleaner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 基础清洗器表格驱动单元测试。
 * 清洗规则（spec.md#术语表-基础清洗）：
 *   1. 统一首尾空白（trim）
 *   2. 折叠连续空白为单空格
 *   3. 英文大小写（toLowerCase）
 *   4. 全角英文字母/数字转半角
 *   5. 不合并同义岗位或不同写法的企业、岗位名称
 */
class BasicNameCleanerTest {

    // --- 表格驱动用例来源（plan.md §5.3 基础清洗与判重表前 3 行） ---

    /** 首尾空白 & 连续空白：` ACME  Corp` → `acme corp` */
    static Stream<Arguments> trimAndCollapseWhitespace() {
        return Stream.of(
            Arguments.of(" ACME  Corp", "acme corp"),
            Arguments.of("Java  开发", "java 开发"),   // 中文岗位的连续空白也折叠
            Arguments.of("  两端都是空白  ", "两端都是空白"),
            Arguments.of("Acme", "acme")                 // 无空白
        );
    }

    /** 英文大小写：`AcMe` → `acme` */
    static Stream<Arguments> englishCaseFolding() {
        return Stream.of(
            Arguments.of("AcMe", "acme"),
            Arguments.of("JAVA", "java"),
            Arguments.of("jAvA", "java"),
            Arguments.of("ACME CORP", "acme corp")
        );
    }

    /** 全半角转换：全角英文字母/数字 → 半角 */
    static Stream<Arguments> fullWidthToHalfWidth() {
        return Stream.of(
            Arguments.of("ＡＣＭＥ", "acme"),                    // 全角大写字母
            Arguments.of("Ｊａｖａ", "java"),                    // 全角混合大小写
            Arguments.of("Ｇｏ Ｃｏｒｅ", "go core"),            // 全角大写 + 空格
            Arguments.of("ＡＣＭＥ１２３", "acme123")             // 全角字母 + 全角数字
        );
    }

    /** 全半角混合 + 空白折叠（plan.md 第 3 行完整用例） */
    static Stream<Arguments> fullWidthMixedWithWhitespace() {
        return Stream.of(
            Arguments.of("  ＡＣＭＥ  ", "acme"),
            Arguments.of("Ｊａｖａ　开发", "java 开发")           // 全角空格也应归一
        );
    }

    /** 中文内容不受大小写影响，仅做空白处理 */
    static Stream<Arguments> chineseContent() {
        return Stream.of(
            Arguments.of("  高级  Java 开发  ", "高级 java 开发"),
            Arguments.of("前端 工程师", "前端 工程师")
        );
    }

    /** 空字符串与 null 安全：不抛异常、返回原值 */
    static Stream<Arguments> emptyAndNullSafety() {
        return Stream.of(
            Arguments.of("", ""),
            Arguments.of("   ", ""),
            Arguments.of((String) null, null)
        );
    }

    // --- 断言 ---

    @ParameterizedTest(name = "trim & collapse: [{0}] -> [{1}]")
    @MethodSource("trimAndCollapseWhitespace")
    @DisplayName("基础清洗：首尾空白与连续空白折叠")
    void shouldTrimAndCollapseWhitespace(String input, String expected) {
        assertThat(BasicNameCleaner.clean(input)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "case fold: [{0}] -> [{1}]")
    @MethodSource("englishCaseFolding")
    @DisplayName("基础清洗：英文字母转小写")
    void shouldLowerCaseEnglish(String input, String expected) {
        assertThat(BasicNameCleaner.clean(input)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "full->half: [{0}] -> [{1}]")
    @MethodSource("fullWidthToHalfWidth")
    @DisplayName("基础清洗：全角英文字母/数字转半角")
    void shouldConvertFullWidthLetters(String input, String expected) {
        assertThat(BasicNameCleaner.clean(input)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "mixed: [{0}] -> [{1}]")
    @MethodSource("fullWidthMixedWithWhitespace")
    @DisplayName("基础清洗：全半角与空白折叠组合")
    void shouldHandleFullWidthWithWhitespace(String input, String expected) {
        assertThat(BasicNameCleaner.clean(input)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "chinese: [{0}] -> [{1}]")
    @MethodSource("chineseContent")
    @DisplayName("基础清洗：中文仅做空白处理，不受大小写影响")
    void shouldHandleChineseContent(String input, String expected) {
        assertThat(BasicNameCleaner.clean(input)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "empty/null: [{0}] -> [{1}]")
    @MethodSource("emptyAndNullSafety")
    @DisplayName("基础清洗：空字符串与 null 安全处理")
    void shouldHandleEmptyAndNull(String input, String expected) {
        assertThat(BasicNameCleaner.clean(input)).isEqualTo(expected);
    }

    /**
     * 核心不变量：清洗不会合并同义名称。
     * plan.md#5.3 "岗位同义而非精确相同"行：`Java开发` ≠ `后端开发`
     * spec.md#术语表-基础清洗：不合并同义岗位或不同写法的企业、岗位名称
     */
    @org.junit.jupiter.api.Test
    @DisplayName("基础清洗不得合并同义名称（INV-01 口径）")
    void shouldNotMergeSynonymousNames() {
        // 同义但写法不同 → 清洗后仍然不同
        assertThat(BasicNameCleaner.clean("Java 开发")).isNotEqualTo(BasicNameCleaner.clean("后端开发"));
        assertThat(BasicNameCleaner.clean("高级前端工程师")).isNotEqualTo(BasicNameCleaner.clean("资深前端开发"));
        assertThat(BasicNameCleaner.clean("ACME")).isNotEqualTo(BasicNameCleaner.clean("Acme Technologies"));
    }

    /**
     * 多字段组合清洗键：验证公司 + 岗位组合后作为判重键使用时，
     * 仅在基础清洗规则下相同才匹配（plan.md §5.3 前 3 行）
     */
    @org.junit.jupiter.api.Test
    @DisplayName("基础清洗后的公司+岗位组合键与 plan.md §5.3 前 3 行一致")
    void shouldProduceSameKeyForEquivalentNames() {
        // 第 1 行：首尾与连续空白不同 → 清洗后相同
        assertThat(BasicNameCleaner.clean(" ACME  Corp")).isEqualTo(BasicNameCleaner.clean("acme corp"));
        assertThat(BasicNameCleaner.clean("Java  开发")).isEqualTo(BasicNameCleaner.clean("java 开发"));

        // 第 2 行：英文大小写不同 → 清洗后相同
        assertThat(BasicNameCleaner.clean("AcMe")).isEqualTo(BasicNameCleaner.clean("aCmE"));
        assertThat(BasicNameCleaner.clean("JAVA")).isEqualTo(BasicNameCleaner.clean("java"));

        // 第 3 行：全半角不同 → 清洗后相同
        assertThat(BasicNameCleaner.clean("ＡＣＭＥ")).isEqualTo(BasicNameCleaner.clean("acme"));
        assertThat(BasicNameCleaner.clean("Ｊａｖａ　开发")).isEqualTo(BasicNameCleaner.clean("java 开发"));
    }
}
