package com.jLu.service.support;

// Implements: [REQ-17][AC-22][INV-13] tasks.md T025 — 通用对比计算器
// spec.md#REQ-17、plan.md#5.3 对比、零基期与指标分母表
// 零基期返回 comparisonAvailable=false，不得用 0% 或 Infinity 冒充

/**
 * 通用对比计算器。支持同比/环比（增长率）与百分点差（PP）。
 * <p>
 * 零基期规则：baseline == 0 时返回 {@link Value#comparisonAvailable()} 为 false，
 * {@link Value#rate()} 为 null，但保留 current / baseline 值（plan.md §5.3 第 3 行）。
 */
public final class ComparisonCalculator {

    private ComparisonCalculator() {
    }

    /** 对比结果值。不可变。 */
    public static final class Value {
        private final Double current;
        private final Double baseline;
        private final Double rate;
        private final boolean comparisonAvailable;

        Value(Double current, Double baseline, Double rate, boolean comparisonAvailable) {
            this.current = current;
            this.baseline = baseline;
            this.rate = rate;
            this.comparisonAvailable = comparisonAvailable;
        }

        /** 本期值，总是保留。 */
        public Double current() { return current; }
        /** 基期值。 */
        public Double baseline() { return baseline; }
        /** 增长率/百分点差值；零基期或不可计算时为 null。 */
        public Double rate() { return rate; }
        /** 对比是否可用；false 时 rate 必定为 null。 */
        public boolean comparisonAvailable() { return comparisonAvailable; }
    }

    /**
     * 绝对值增长率（同比 / 环比）。
     * <p>
     * 公式：(current - baseline) / baseline * 100
     * <p>
     * baseline 为 0 时返回 available=false、rate=null。
     *
     * @param baseline 基期值，可为 null（视为 0）
     * @param current  本期值，可为 null（视为 0）
     */
    public static Value absolute(Double baseline, Double current) {
        double b = baseline == null ? 0.0 : baseline;
        double c = current == null ? 0.0 : current;

        if (b == 0.0) {
            return new Value(c, b, null, false);
        }
        double rate = (c - b) / b * 100.0;
        return new Value(c, b, rate, true);
    }

    /**
     * 百分点差（PP）。
     * <p>
     * 公式：currentPct - baselinePct（不除以 baseline，因此即使 baseline 为 0 也合法）
     */
    public static Value percentagePoint(Double baselinePct, Double currentPct) {
        double b = baselinePct == null ? 0.0 : baselinePct;
        double c = currentPct == null ? 0.0 : currentPct;
        double diff = c - b;
        return new Value(c, b, diff, true);
    }
}
