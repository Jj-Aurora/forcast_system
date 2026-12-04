package com.jLu.dto;

// Implements: [REQ-15][AC-20][AC-22] tasks.md T113/T114 — 岗位需求明细视图契约
// spec.md#REQ-15（查看不同岗位的需求数量和同比）：岗位名称仅基础清洗精确分组（不合并同义/别名），
// count 降序 + 名称升序稳定分页（T114 完成判据）；不出现紧缺指数/紧缺状态字段。
// 口径（已定裁决）：count=命中记录数（非招聘人数）、total=企业命中数（组内去重企业数）、
// latest=最新发布时间；分页 page/size（size 默认 10），totalCount=查询命中记录总数（不是页大小），
// hasMore=还有下一页（jobs 为当前页条目）。
// yearOnYear=同比（REQ-15/AC-20 必备；基期=去年同区间 REQ-17，零基期 comparisonAvailable=false
// 且不给 rate，AC-22）。
import java.util.ArrayList;
import java.util.List;

/** 岗位需求明细视图（响应契约：contracts/job-demand-view.sample.json）。 */
public class JobDemandView {

    private List<Item> jobs = new ArrayList<Item>();
    private int page;
    private int size;
    private long totalCount;
    private boolean hasMore;

    public List<Item> getJobs() { return jobs; }
    public void setJobs(List<Item> jobs) { this.jobs = jobs; }

    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }

    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }

    public long getTotalCount() { return totalCount; }
    public void setTotalCount(long totalCount) { this.totalCount = totalCount; }

    public boolean getHasMore() { return hasMore; }
    public void setHasMore(boolean hasMore) { this.hasMore = hasMore; }

    /** 岗位明细行（基础清洗后精确分组，AC-20）。 */
    public static class Item {
        private String name;
        private long count;
        private Long total;
        private String latest;
        private ComparisonValue yearOnYear;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }

        public Long getTotal() { return total; }
        public void setTotal(Long total) { this.total = total; }

        public String getLatest() { return latest; }
        public void setLatest(String latest) { this.latest = latest; }

        public ComparisonValue getYearOnYear() { return yearOnYear; }
        public void setYearOnYear(ComparisonValue yearOnYear) { this.yearOnYear = yearOnYear; }
    }
}
