package com.jLu.service.support;

// Implements: [REQ-14][AC-19][INV-14] tasks.md T029 — AI 协同比率计算器
// spec.md#REQ-14、spec.md#AC-19、plan.md#5.3 对比表后 4 行、plan.md#1.3 风险①②
// 两口径独立计算：指标卡（分母=全部岗位）/ 环形图（分母=软件三类并集）

import java.util.List;

/**
 * AI 协同岗位占比计算器。
 * <p>
 * 两种独立口径：
 * <ol>
 *   <li><b>指标卡口径</b>（{@link #overallRatio}）：numerator=AI协同数 / denominator=全部岗位数 → REQ-14</li>
 *   <li><b>环形图口径</b>（{@link #softwareRatio}）：numerator=软件AI协同数 / denominator=软件岗位数 → AC-19</li>
 * </ol>
 * <p>
 * 空分母 → available=false、value=null，禁止冒充 0%。
 * 其他岗位（非软件）不进入环形图分母。
 */
public final class AiCollaborationRatioCalculator {

    private AiCollaborationRatioCalculator() {
    }

    /** 岗位记录：携带 AI 协同标记与软件岗位分类标记。 */
    public static final class Record {
        private final boolean aiCollaborative;
        private final boolean softwarePosition;

        public Record(boolean aiCollaborative, boolean softwarePosition) {
            this.aiCollaborative = aiCollaborative;
            this.softwarePosition = softwarePosition;
        }

        public boolean aiCollaborative() { return aiCollaborative; }
        public boolean softwarePosition() { return softwarePosition; }
    }

    /** 比率结果值。空分母时 available=false、value=null。 */
    public static final class RatioValue {
        private final int numerator;
        private final int denominator;
        private final Double value;   // null 表示不可计算
        private final boolean available;

        RatioValue(int numerator, int denominator, Double value, boolean available) {
            this.numerator = numerator;
            this.denominator = denominator;
            this.value = value;
            this.available = available;
        }

        public int numerator()     { return numerator; }
        public int denominator()   { return denominator; }
        public Double value()      { return value; }
        public boolean available() { return available; }
    }

    /**
     * 指标卡口径：AI 协同岗位占比（分母 = 全部岗位）。
     * spec.md#REQ-14
     */
    public static RatioValue overallRatio(List<Record> records) {
        if (records == null) {
            throw new IllegalArgumentException("records must not be null");
        }
        int total = records.size();
        int ai = 0;
        for (Record r : records) {
            if (r.aiCollaborative()) {
                ai++;
            }
        }
        if (total == 0) {
            return new RatioValue(ai, total, null, false);
        }
        double value = (double) ai / total * 100.0;
        return new RatioValue(ai, total, value, true);
    }

    /**
     * 环形图口径：软件岗位 AI 协同占比（分母 = 软件岗位，排除其他岗位）。
     * spec.md#AC-19
     */
    public static RatioValue softwareRatio(List<Record> records) {
        if (records == null) {
            throw new IllegalArgumentException("records must not be null");
        }
        int software = 0;
        int softwareAi = 0;
        for (Record r : records) {
            if (r.softwarePosition()) {
                software++;
                if (r.aiCollaborative()) {
                    softwareAi++;
                }
            }
        }
        if (software == 0) {
            return new RatioValue(softwareAi, software, null, false);
        }
        double value = (double) softwareAi / software * 100.0;
        return new RatioValue(softwareAi, software, value, true);
    }
}
