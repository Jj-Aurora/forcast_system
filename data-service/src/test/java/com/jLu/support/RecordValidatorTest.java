package com.jLu.support;

// Implements: [REQ-07][AC-41][INV-08] tasks.md T022 — 数据校验表格驱动单元测试
// plan.md#5.3 数据校验与趋势适用性表 7 行
import com.jLu.service.support.RecordValidator;
import com.jLu.service.support.RecordValidator.RecordInput;
import com.jLu.service.support.RecordValidator.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 原始记录数据校验器测试。
 *
 * 规则（plan.md §5.3 7 行）：
 *   1. 公司/岗位必填；缺失 → DISCARDED
 *   2. 薪资非负且下限≤上限；否则 → DISCARDED
 *   3. 薪资缺失 → VALID + missingSalary=true
 *   4. 发布时间缺失 → VALID + missingPublishDate=true + trendEligible=false
 *   5. 薪资格式错误 → DISCARDED
 */
class RecordValidatorTest {

    private static BigDecimal money(String s) {
        return s == null ? null : new BigDecimal(s);
    }

    private static LocalDate date(String s) {
        return s == null ? null : LocalDate.parse(s);
    }

    private static RecordInput input(String company, String position,
                                     BigDecimal salaryMin, BigDecimal salaryMax,
                                     LocalDate publishDate) {
        return new RecordInput(company, position, salaryMin, salaryMax, publishDate);
    }

    private static Result.Status VALID()     { return Result.Status.VALID; }
    private static Result.Status DISCARDED() { return Result.Status.DISCARDED; }

    /** plan.md §5.3 数据校验表 7 行完整覆盖 */
    static Stream<Arguments> validationTable() {
        return Stream.of(
            // 行 1：完整 → 校验通过 + 趋势参与
            Arguments.of(
                input("ACME", "Java开发", money("15000"), money("25000"), date("2026-01-01")),
                VALID(), false, false, true, null),
            // 行 2：完整 + 薪资缺失 → VALID + missingSalary
            Arguments.of(
                input("ACME", "Java开发", null, null, date("2026-01-01")),
                VALID(), true, false, true, null),
            // 行 3：完整 + 发布时间缺失 → VALID + missingPublishDate + trendEligible=false
            Arguments.of(
                input("ACME", "Java开发", money("15000"), money("25000"), null),
                VALID(), false, true, false, null),
            // 行 4：公司缺失 → DISCARDED
            Arguments.of(
                input("", "Java开发", money("15000"), money("25000"), date("2026-01-01")),
                DISCARDED(), false, false, false, RecordValidator.DISCARD_COMPANY_MISSING),
            // 行 4 变体：岗位缺失
            Arguments.of(
                input("ACME", null, money("15000"), money("25000"), date("2026-01-01")),
                DISCARDED(), false, false, false, RecordValidator.DISCARD_POSITION_MISSING),
            // 行 5：薪资负数 → DISCARDED
            Arguments.of(
                input("ACME", "Java开发", money("-5000"), money("25000"), date("2026-01-01")),
                DISCARDED(), false, false, false, RecordValidator.DISCARD_NEGATIVE_SALARY),
            // 行 6：下限 > 上限 → DISCARDED
            Arguments.of(
                input("ACME", "Java开发", money("30000"), money("15000"), date("2026-01-01")),
                DISCARDED(), false, false, false, RecordValidator.DISCARD_SALARY_RANGE_INVALID),
            // 行 7 补充：单边有薪资 → 允许
            Arguments.of(
                input("ACME", "Java开发", money("15000"), null, date("2026-01-01")),
                VALID(), false, false, true, null),
            Arguments.of(
                input("ACME", "Java开发", null, money("25000"), date("2026-01-01")),
                VALID(), false, false, true, null),
            // 薪资为 0 也合法（非负）
            Arguments.of(
                input("ACME", "Java开发", money("0"), money("0"), date("2026-01-01")),
                VALID(), false, false, true, null)
        );
    }

    @ParameterizedTest(name = "status={1}, missSal={2}, missDate={3}, trend={4}, reason={5}")
    @MethodSource("validationTable")
    @DisplayName("plan.md 数据校验表 7 行：覆盖全部校验场景")
    void shouldValidateRecord(RecordInput in,
                              Result.Status status,
                              boolean missSal,
                              boolean missDate,
                              boolean trend,
                              String discardReason) {
        RecordValidator.Result actual = RecordValidator.validate(in);
        assertThat(actual.status()).isEqualTo(status);
        assertThat(actual.missingSalary()).isEqualTo(missSal);
        assertThat(actual.missingPublishDate()).isEqualTo(missDate);
        assertThat(actual.trendEligible()).isEqualTo(trend);
        assertThat(actual.discardReason()).isEqualTo(discardReason);
    }

    @Test
    @DisplayName("FAIL-FAST：输入 null → 抛显式异常，不静默返回")
    void shouldRejectNullInput() {
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> RecordValidator.validate(null)
        );
    }

    @Test
    @DisplayName("DISCARD 记录的 trendEligible 必须为 false（INV-08 口径）")
    void shouldAlwaysExcludeDiscardedFromTrend() {
        Result r1 = RecordValidator.validate(input("", "Java", money("10000"), money("20000"), date("2026-01-01")));
        assertThat(r1.status()).isEqualTo(DISCARDED());
        assertThat(r1.trendEligible()).isFalse();

        Result r2 = RecordValidator.validate(input("ACME", "Java", money("-1"), money("100"), date("2026-01-01")));
        assertThat(r2.status()).isEqualTo(DISCARDED());
        assertThat(r2.trendEligible()).isFalse();
    }
}
