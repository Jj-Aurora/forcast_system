package com.jLu.dto;

// Implements: [REQ-11][AC-16][AC-22] tasks.md T105/T106 — 软件岗位趋势视图
// 契约样例 contracts/software-trend-view.sample.json（前端类型唯一事实来源，tasks.md §1.4）。
// 口径（2026-12-03 裁决）：monthly 按月聚合 softwareCount（软件三类并集）/otherCount/softwareRatio；
// monthOnMonth=相邻自然月软件岗位数环比（baseline=上月新增数，REQ-11 悬浮）；
// categoryTotals=软件三类各自总量及同比（基期=去年同区间）；缺发布时间记录不进趋势桶，
// 以 missingPublishTimeCount 标记缺失（AC-16）。softwareRatio 数值为百分数字符串（HALF_UP 两位+%）。
import java.util.ArrayList;
import java.util.List;

/** 软件岗位趋势视图（GET /dashboard/software-trend）。 */
public class SoftwareTrendView {

    private List<MonthlyPoint> monthly = new ArrayList<MonthlyPoint>();
    private List<CategoryTotal> categoryTotals = new ArrayList<CategoryTotal>();
    private long missingPublishTimeCount;

    public List<MonthlyPoint> getMonthly() { return monthly; }
    public void setMonthly(List<MonthlyPoint> monthly) { this.monthly = monthly; }

    public List<CategoryTotal> getCategoryTotals() { return categoryTotals; }
    public void setCategoryTotals(List<CategoryTotal> categoryTotals) { this.categoryTotals = categoryTotals; }

    public long getMissingPublishTimeCount() { return missingPublishTimeCount; }
    public void setMissingPublishTimeCount(long missingPublishTimeCount) { this.missingPublishTimeCount = missingPublishTimeCount; }

    /** 月度点（横轴月份）：软件三类并集数、其他岗位数、软件占比、月环比。 */
    public static class MonthlyPoint {
        private String month;
        private long softwareCount;
        private long otherCount;
        private String softwareRatio;
        private ComparisonValue monthOnMonth;

        public String getMonth() { return month; }
        public void setMonth(String month) { this.month = month; }

        public long getSoftwareCount() { return softwareCount; }
        public void setSoftwareCount(long softwareCount) { this.softwareCount = softwareCount; }

        public long getOtherCount() { return otherCount; }
        public void setOtherCount(long otherCount) { this.otherCount = otherCount; }

        public String getSoftwareRatio() { return softwareRatio; }
        public void setSoftwareRatio(String softwareRatio) { this.softwareRatio = softwareRatio; }

        public ComparisonValue getMonthOnMonth() { return monthOnMonth; }
        public void setMonthOnMonth(ComparisonValue monthOnMonth) { this.monthOnMonth = monthOnMonth; }
    }

    /** 分类总量及同比（软件研发/数据与 AI/测试运维，底部展示）。 */
    public static class CategoryTotal {
        private String category;
        private long count;
        private ComparisonValue yearOnYear;

        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }

        public ComparisonValue getYearOnYear() { return yearOnYear; }
        public void setYearOnYear(ComparisonValue yearOnYear) { this.yearOnYear = yearOnYear; }
    }
}
