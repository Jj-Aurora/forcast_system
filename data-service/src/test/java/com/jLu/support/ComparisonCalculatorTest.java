package com.jLu.support;

// Implements: [REQ-17][AC-22][INV-13] tasks.md T024 — 通用对比与零基期规则测试
// plan.md#5.3 对比、零基期与指标分母表前 4 行
import com.jLu.service.support.ComparisonCalculator;
import com.jLu.service.support.ComparisonCalculator.Value;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通用对比计算器测试。
 *
 * 类型：
 *   - YOY (同比)：(current - baseline) / baseline * 100
 *   - MOM (环比)：同上公式（不同期间口径）
 *   - PP (百分点差)：currentPct - baselinePct（不除以 baseline）
 *
 * 零基期规则（plan.md §5.3 第 3 行）：
 *   - baseline == 0 → comparisonAvailable=false，rate=null，本期值仍保留
 *   - 不得用 0% 或 Infinity 冒充（spec.md#REQ-17）
 */
class ComparisonCalculatorTest {

    private static Value abs(Double baseline, Double current) {
        return ComparisonCalculator.absolute(baseline, current);
    }

    private static Value pp(Double baselinePct, Double currentPct) {
        return ComparisonCalculator.percentagePoint(baselinePct, currentPct);
    }

    /** plan.md §5.3 对比表前 4 行 */
    static Stream<Arguments> comparisonTable() {
        return Stream.of(
            // 行 1：同比正常 120 / 100 → rate=20%
            Arguments.of(abs(100.0, 120.0), true, 120.0, 100.0, 20.0),
            // 行 2：环比下降 80 / 100 → rate=-20%
            Arguments.of(abs(100.0, 80.0), true, 80.0, 100.0, -20.0),
            // 行 3：零基期 10 / 0 → rate=null, available=false, current 仍保留
            Arguments.of(abs(0.0, 10.0), false, 10.0, 0.0, null),
            // 行 4：PP 本期 30% / 去年 25% → +5 个百分点
            Arguments.of(pp(25.0, 30.0), true, 30.0, 25.0, 5.0)
        );
    }

    @ParameterizedTest(name = "baseline={1}, current={2}, rate={4}")
    @MethodSource("comparisonTable")
    @DisplayName("plan.md 对比表前 4 行：覆盖同比/环比/零基期/PP")
    void shouldComputeComparison(Value v, boolean available, Double current, Double baseline, Double rate) {
        assertThat(v.comparisonAvailable()).isEqualTo(available);
        assertThat(v.current()).isEqualTo(current);
        assertThat(v.baseline()).isEqualTo(baseline);
        if (rate == null) {
            assertThat(v.rate()).isNull();
        } else {
            assertThat(v.rate()).isCloseTo(rate, org.assertj.core.data.Offset.offset(0.001));
        }
    }

    // --- 补充边界测试 ---

    @Test
    @DisplayName("基期为 0 时不得返回 0% 或 Infinity（spec#REQ-17 FAIL-FAST）")
    void shouldNotProduceZeroPercentOrInfinityForZeroBaseline() {
        Value v = abs(0.0, 10.0);
        assertThat(v.comparisonAvailable()).isFalse();
        assertThat(v.rate()).isNull();
        // 本期值仍保留
        assertThat(v.current()).isEqualTo(10.0);
        assertThat(v.baseline()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("本期也为 0 且基期为 0 → 仍不可计算，不得返回 0% 冒充")
    void shouldNotProduceZeroPercentWhenBothZero() {
        Value v = abs(0.0, 0.0);
        assertThat(v.comparisonAvailable()).isFalse();
        assertThat(v.rate()).isNull();
    }

    @Test
    @DisplayName("基期为 0 但本期为 0.0 → 同理不可计算")
    void shouldNotCalculateWhenBaselineZeroAndCurrentSmall() {
        Value v = abs(0.0, 0.0);
        assertThat(v.comparisonAvailable()).isFalse();
    }

    @Test
    @DisplayName("PP 两个 0 → 差为 0 但 available=true（PP 公式不除 baseline）")
    void ppWithBothZeroIsZero() {
        Value v = pp(0.0, 0.0);
        assertThat(v.comparisonAvailable()).isTrue();
        assertThat(v.rate()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("本期与基期相同 → rate=0（非零基期）")
    void equalValuesProduceZeroRate() {
        Value v = abs(100.0, 100.0);
        assertThat(v.comparisonAvailable()).isTrue();
        assertThat(v.rate()).isEqualTo(0.0);
    }
}
