package com.jLu.dto;

// Implements: [REQ-10][AC-12][AC-13][AC-14][AC-15][AC-22][INV-13] tasks.md T103 — plan.md#3.5 DashboardMetrics 契约
// 四指标卡：岗位需求总量（含同比/环比）、技能标签热度卡、AI 协同岗位占比卡、数据覆盖企业卡。
// "课程未覆盖标签"口径（2026-12-03 用户裁决）：系统课程已经维护（课程技能知识点关联的标准标签，
// 经课程服务覆盖快照获取）但未出现在筛选范围岗位数据中的技能标签数（spec.md 术语表；方向与 AC-35 缺口相反，字段不复用）。
import java.util.ArrayList;
import java.util.List;

/** 看板四个指标卡（plan.md#3.5 DashboardMetrics）。 */
public class DashboardMetrics {

    private JobDemandTotal jobDemandTotal;
    private SkillTags skillTags;
    private AiCollaboration aiCollaboration;
    private Enterprises enterprises;

    public JobDemandTotal getJobDemandTotal() { return jobDemandTotal; }
    public void setJobDemandTotal(JobDemandTotal jobDemandTotal) { this.jobDemandTotal = jobDemandTotal; }

    public SkillTags getSkillTags() { return skillTags; }
    public void setSkillTags(SkillTags skillTags) { this.skillTags = skillTags; }

    public AiCollaboration getAiCollaboration() { return aiCollaboration; }
    public void setAiCollaboration(AiCollaboration aiCollaboration) { this.aiCollaboration = aiCollaboration; }

    public Enterprises getEnterprises() { return enterprises; }
    public void setEnterprises(Enterprises enterprises) { this.enterprises = enterprises; }

    /** 岗位需求总量卡：count + 同比 + 环比（AC-12）。 */
    public static class JobDemandTotal {
        private long count;
        private ComparisonValue yearOnYear;
        private ComparisonValue monthOnMonth;

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }

        public ComparisonValue getYearOnYear() { return yearOnYear; }
        public void setYearOnYear(ComparisonValue yearOnYear) { this.yearOnYear = yearOnYear; }

        public ComparisonValue getMonthOnMonth() { return monthOnMonth; }
        public void setMonthOnMonth(ComparisonValue monthOnMonth) { this.monthOnMonth = monthOnMonth; }
    }

    /** 技能标签热度卡（AC-13）：去重标签数、新增数、课程未覆盖标签数、按月数量柱状图。 */
    public static class SkillTags {
        private long distinctCount;
        private long newCount;
        private long courseUncoveredCount;
        private List<MonthlyCount> monthly = new ArrayList<MonthlyCount>();

        public long getDistinctCount() { return distinctCount; }
        public void setDistinctCount(long distinctCount) { this.distinctCount = distinctCount; }

        public long getNewCount() { return newCount; }
        public void setNewCount(long newCount) { this.newCount = newCount; }

        public long getCourseUncoveredCount() { return courseUncoveredCount; }
        public void setCourseUncoveredCount(long courseUncoveredCount) { this.courseUncoveredCount = courseUncoveredCount; }

        public List<MonthlyCount> getMonthly() { return monthly; }
        public void setMonthly(List<MonthlyCount> monthly) { this.monthly = monthly; }
    }

    /** 按月数量（plan.md#3.5 monthly: Array<{month, count}>）。 */
    public static class MonthlyCount {
        private String month;
        private long count;

        public MonthlyCount() {
        }

        public MonthlyCount(String month, long count) {
            this.month = month;
            this.count = count;
        }

        public String getMonth() { return month; }
        public void setMonth(String month) { this.month = month; }

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }

    /** AI 协同岗位占比卡（AC-14）：分母=全部岗位，含 PP 与进度。 */
    public static class AiCollaboration {
        private long numerator;
        private long denominator;
        private String ratio;
        private String ppToLastYear;
        private boolean comparisonAvailable;

        public long getNumerator() { return numerator; }
        public void setNumerator(long numerator) { this.numerator = numerator; }

        public long getDenominator() { return denominator; }
        public void setDenominator(long denominator) { this.denominator = denominator; }

        public String getRatio() { return ratio; }
        public void setRatio(String ratio) { this.ratio = ratio; }

        public String getPpToLastYear() { return ppToLastYear; }
        public void setPpToLastYear(String ppToLastYear) { this.ppToLastYear = ppToLastYear; }

        public boolean getComparisonAvailable() { return comparisonAvailable; }
        public void setComparisonAvailable(boolean comparisonAvailable) { this.comparisonAvailable = comparisonAvailable; }
    }

    /** 数据覆盖企业卡（AC-15）：清洗后名称精确去重、季度新增、覆盖城市、目标企业覆盖率。 */
    public static class Enterprises {
        private long distinctCount;
        private long quarterlyNewCount;
        private long cityCount;
        private String targetCoverageRate;
        private boolean targetCoverageAvailable;

        public long getDistinctCount() { return distinctCount; }
        public void setDistinctCount(long distinctCount) { this.distinctCount = distinctCount; }

        public long getQuarterlyNewCount() { return quarterlyNewCount; }
        public void setQuarterlyNewCount(long quarterlyNewCount) { this.quarterlyNewCount = quarterlyNewCount; }

        public long getCityCount() { return cityCount; }
        public void setCityCount(long cityCount) { this.cityCount = cityCount; }

        public String getTargetCoverageRate() { return targetCoverageRate; }
        public void setTargetCoverageRate(String targetCoverageRate) { this.targetCoverageRate = targetCoverageRate; }

        public boolean getTargetCoverageAvailable() { return targetCoverageAvailable; }
        public void setTargetCoverageAvailable(boolean targetCoverageAvailable) { this.targetCoverageAvailable = targetCoverageAvailable; }
    }
}
