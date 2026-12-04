package com.jLu.service.support;

// Implements: [REQ-07][AC-41] tasks.md T071 — 薪资文本解析（2026-12-03 用户裁决）
// 规则：k/K/千=千位读数（作用于整个数值段）；数值段须位于文本起始（允许前导空白），
// 至多两个数（"-"分隔，单值=上下限同值）；数值段之后（元/月/·13薪 等）一律忽略、单位不换算（db-design 假设 R-C）；
// 起始无数值段=格式错误（AC-41 判废弃输入）；空/空白=缺失（标记缺失）；负号保留供 RecordValidator 判"薪资为负"。

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 薪资文本（salary_text）解析器。
 * <p>
 * 将待遇原值解析为 {@code salary_min}/{@code salary_max}（db-design ENTITY-10：由待遇解析）。
 * 解析器只负责"解析或显式报告格式错误/缺失"；薪资非负、下限≤上限等业务校验由 {@link RecordValidator} 判定。
 */
public final class SalaryParser {

    /** 解析状态。 */
    public enum Status {
        /** 解析成功：salaryMin/salaryMax 有值。 */
        PARSED,
        /** 缺失：文本为空或空白（AC-41 标记缺失，不判废弃）。 */
        MISSING,
        /** 格式错误：起始无数值段（AC-41 判废弃输入）。 */
        FORMAT_ERROR
    }

    /**
     * 数值段文法：{@code number (k)? ( '-' number (k)? )?}，其中 number 允许负号与小数。
     * 段后任意内容（元/月/·13薪 等）不参与匹配、忽略。
     */
    private static final Pattern SEGMENT = Pattern.compile(
            "^([+-]?\\d+(?:\\.\\d+)?)(\\s*[kK千])?(?:\\s*-\\s*([+-]?\\d+(?:\\.\\d+)?)(\\s*[kK千])?)?");

    private SalaryParser() {
    }

    /** 解析结果。MISSING / FORMAT_ERROR 时 salaryMin/salaryMax 均为 null。 */
    public static final class Result {
        private final Status status;
        private final BigDecimal salaryMin;
        private final BigDecimal salaryMax;

        private Result(Status status, BigDecimal salaryMin, BigDecimal salaryMax) {
            this.status = status;
            this.salaryMin = salaryMin;
            this.salaryMax = salaryMax;
        }

        public Status status() { return status; }

        public BigDecimal salaryMin() { return salaryMin; }

        public BigDecimal salaryMax() { return salaryMax; }

        @Override
        public String toString() {
            return "Result{status=" + status + ", salaryMin=" + salaryMin + ", salaryMax=" + salaryMax + "}";
        }
    }

    /**
     * 解析薪资文本。
     *
     * @param salaryText 待遇原值，可为 null
     * @return 类型化解析结果；空/空白→{@link Status#MISSING}，起始无数值段→{@link Status#FORMAT_ERROR}
     */
    public static Result parse(String salaryText) {
        if (salaryText == null || salaryText.trim().isEmpty()) {
            return new Result(Status.MISSING, null, null);
        }
        Matcher m = SEGMENT.matcher(salaryText.trim());
        if (!m.find()) {
            return new Result(Status.FORMAT_ERROR, null, null);
        }
        BigDecimal first = new BigDecimal(m.group(1));
        boolean kPresent = m.group(2) != null || m.group(4) != null;
        BigDecimal factor = kPresent ? BigDecimal.valueOf(1000) : BigDecimal.ONE;
        BigDecimal min = first.multiply(factor);
        BigDecimal max = m.group(3) == null ? min : new BigDecimal(m.group(3)).multiply(factor);
        return new Result(Status.PARSED, min, max);
    }
}
