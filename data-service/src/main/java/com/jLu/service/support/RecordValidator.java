package com.jLu.service.support;

// Implements: [REQ-07][AC-41][INV-08] tasks.md T023 — 数据校验器
// spec.md#REQ-07、plan.md#5.3 数据校验与趋势适用性表
// 注意：项目为 Java 8，不使用 record / var 等 Java 14+ 语法

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * 原始招聘记录数据校验器。
 * <p>
 * 规则（plan.md §5.3）：
 * <ol>
 *   <li>公司/岗位必填，缺失 → DISCARDED</li>
 *   <li>薪资非负；下限与上限都存在时须下限≤上限；否则 → DISCARDED</li>
 *   <li>薪资可整体缺失 → VALID + missingSalary=true</li>
 *   <li>发布时间可缺失 → VALID + missingPublishDate=true + trendEligible=false</li>
 *   <li>DISCARDED 的记录不进入趋势统计（INV-08）</li>
 * </ol>
 */
public final class RecordValidator {

    public static final String DISCARD_COMPANY_MISSING      = "COMPANY_MISSING";
    public static final String DISCARD_POSITION_MISSING     = "POSITION_MISSING";
    public static final String DISCARD_NEGATIVE_SALARY      = "NEGATIVE_SALARY";
    public static final String DISCARD_SALARY_RANGE_INVALID = "SALARY_RANGE_INVALID";

    private RecordValidator() {
    }

    /** 原始记录输入。纯数据载体。 */
    public static final class RecordInput {
        private final String company;
        private final String position;
        private final BigDecimal salaryMin;
        private final BigDecimal salaryMax;
        private final LocalDate publishDate;

        public RecordInput(String company, String position,
                           BigDecimal salaryMin, BigDecimal salaryMax,
                           LocalDate publishDate) {
            this.company = company;
            this.position = position;
            this.salaryMin = salaryMin;
            this.salaryMax = salaryMax;
            this.publishDate = publishDate;
        }

        public String company()       { return company; }
        public String position()      { return position; }
        public BigDecimal salaryMin() { return salaryMin; }
        public BigDecimal salaryMax() { return salaryMax; }
        public LocalDate publishDate(){ return publishDate; }
    }

    /** 校验结果。 */
    public static final class Result {

        public enum Status { VALID, DISCARDED }

        private final Status status;
        private final boolean missingSalary;
        private final boolean missingPublishDate;
        private final boolean trendEligible;
        private final String discardReason;

        Result(Status status, boolean missingSalary, boolean missingPublishDate,
               boolean trendEligible, String discardReason) {
            this.status = status;
            this.missingSalary = missingSalary;
            this.missingPublishDate = missingPublishDate;
            this.trendEligible = trendEligible;
            this.discardReason = discardReason;
        }

        public Status status()             { return status; }
        public boolean missingSalary()     { return missingSalary; }
        public boolean missingPublishDate(){ return missingPublishDate; }
        public boolean trendEligible()     { return trendEligible; }
        public String discardReason()      { return discardReason; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Result)) return false;
            Result that = (Result) o;
            return missingSalary == that.missingSalary
                && missingPublishDate == that.missingPublishDate
                && trendEligible == that.trendEligible
                && status == that.status
                && Objects.equals(discardReason, that.discardReason);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, missingSalary, missingPublishDate,
                                trendEligible, discardReason);
        }
    }

    /**
     * 校验一条原始记录。
     *
     * @param input 原始记录，不得为 null
     * @return 类型化校验结果
     * @throws IllegalArgumentException input 为 null
     */
    public static Result validate(RecordInput input) {
        if (input == null) {
            throw new IllegalArgumentException("RecordInput must not be null");
        }

        // ---- 必填校验 ----
        if (input.company() == null || input.company().trim().isEmpty()) {
            return discarded(DISCARD_COMPANY_MISSING);
        }
        if (input.position() == null || input.position().trim().isEmpty()) {
            return discarded(DISCARD_POSITION_MISSING);
        }

        // ---- 薪资校验 ----
        BigDecimal min = input.salaryMin();
        BigDecimal max = input.salaryMax();

        // 薪资整体缺失：都为 null → 允许 + 标记
        boolean salaryMissing = (min == null && max == null);

        // 单边取值时直接使用对应边界（plan.md#B-02 已裁决）
        // 任何存在的薪资值不得为负
        if (min != null && min.signum() < 0) {
            return discarded(DISCARD_NEGATIVE_SALARY);
        }
        if (max != null && max.signum() < 0) {
            return discarded(DISCARD_NEGATIVE_SALARY);
        }
        // 双边都存在时须 min <= max
        if (min != null && max != null && min.compareTo(max) > 0) {
            return discarded(DISCARD_SALARY_RANGE_INVALID);
        }

        // ---- 发布时间校验 ----
        boolean dateMissing = (input.publishDate() == null);
        boolean trendEligible = !dateMissing;  // 发布时间缺失 → 不参与趋势

        return new Result(Result.Status.VALID, salaryMissing, dateMissing, trendEligible, null);
    }

    private static Result discarded(String reason) {
        return new Result(Result.Status.DISCARDED, false, false, false, reason);
    }
}
