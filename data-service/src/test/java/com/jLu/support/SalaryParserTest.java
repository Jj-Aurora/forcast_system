package com.jLu.support;

// Implements: [REQ-07][AC-41] tasks.md T071 — 薪资文本解析（2026-12-03 用户裁决）
// 规则：k/K/千=千位读数（作用于整个数值段）；数值段后缀（元/月/·13薪 等）一律忽略、单位不换算（db-design 假设 R-C）；
// 数值段须位于文本起始（允许前导空白），至多两个数（"-"分隔）；起始无数值段=格式错误；空/空白=缺失；
// 保留负号以便 RecordValidator 判"薪资为负→废弃"（AC-41）。

import com.jLu.service.support.SalaryParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;

import java.math.BigDecimal;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 薪资文本解析测试（表驱动）。
 * <p>
 * 用例直接对应 2026-12-03 用户裁决的解析规则与 AC-41 判废弃输入（负数/下限>上限由 RecordValidator 判定，
 * 解析器只负责"解析或显式报错/缺失"）。
 */
class SalaryParserTest {

    static Stream<Arguments> parseTable() {
        return Stream.of(
            // 契约样例：k 作用于整个数值段
            Arguments.of("15-25K·13薪", SalaryParser.Status.PARSED, "15000", "25000"),
            // 每个数自带 k
            Arguments.of("15K-25K", SalaryParser.Status.PARSED, "15000", "25000"),
            // 无 k：数字原样（单位不换算，R-C）
            Arguments.of("8000-12000元/月", SalaryParser.Status.PARSED, "8000", "12000"),
            // 单值 = 上下限同值
            Arguments.of("8000", SalaryParser.Status.PARSED, "8000", "8000"),
            Arguments.of("8K", SalaryParser.Status.PARSED, "8000", "8000"),
            Arguments.of("8千", SalaryParser.Status.PARSED, "8000", "8000"),
            // 允许空白
            Arguments.of("  15 - 25K  ", SalaryParser.Status.PARSED, "15000", "25000"),
            // 小数
            Arguments.of("8.5K-12K", SalaryParser.Status.PARSED, "8500", "12000"),
            // 负号保留（供 RecordValidator 判"薪资为负→废弃"）
            Arguments.of("-5000", SalaryParser.Status.PARSED, "-5000", "-5000"),
            // 下限>上限原样透传（由 RecordValidator 判 SALARY_RANGE_INVALID）
            Arguments.of("5000-3000", SalaryParser.Status.PARSED, "5000", "3000"),
            // 格式错误：无数值段 / 数值段不在起始
            Arguments.of("面议", SalaryParser.Status.FORMAT_ERROR, null, null),
            Arguments.of("月薪8000", SalaryParser.Status.FORMAT_ERROR, null, null),
            Arguments.of("K15-25", SalaryParser.Status.FORMAT_ERROR, null, null),
            // 边界：万 不在裁决的千位读数集合（k/K/千）内 → 作为后缀忽略、不换算（R-C）
            Arguments.of("1.2万", SalaryParser.Status.PARSED, "1.2", "1.2")
        );
    }

    @ParameterizedTest(name = "{0} => {1}")
    @MethodSource("parseTable")
    @DisplayName("[AC-41] 薪资文本解析：k/K/千=千位读数、后缀忽略、格式错误显式返回")
    void shouldParseSalaryText(String text, SalaryParser.Status expectedStatus,
                               String expectedMin, String expectedMax) {
        SalaryParser.Result result = SalaryParser.parse(text);
        assertThat(result.status()).isEqualTo(expectedStatus);
        if (expectedStatus == SalaryParser.Status.PARSED) {
            assertThat(result.salaryMin()).isEqualByComparingTo(new BigDecimal(expectedMin));
            assertThat(result.salaryMax()).isEqualByComparingTo(new BigDecimal(expectedMax));
        }
    }

    @ParameterizedTest(name = "空输入[{0}] => MISSING")
    @NullSource
    @EmptySource
    @CsvSource({"' '", "'   '"})
    @DisplayName("[AC-41] 薪资文本空/空白 → MISSING（标记缺失，不判废弃）")
    void shouldReportMissingForBlank(String text) {
        assertThat(SalaryParser.parse(text).status()).isEqualTo(SalaryParser.Status.MISSING);
    }
}
