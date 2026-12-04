package com.jLu.dto;

// Implements: [REQ-09][AC-11] tasks.md T115/T116 — 多维查询聚合视图契约（自裁：plan.md 未细化响应形状）
// {dimension, items:[{key,count}], totalCount}：dimension=jobName|city|company|standardTag 指定分组维度，
// items 按 count 降序（次级 key 升序稳定），totalCount=命中记录总数（INV-01 正式/有效/非重复口径）。
import java.util.ArrayList;
import java.util.List;

/** 多维查询聚合视图（响应契约：contracts/analysis-query-view.sample.json）。 */
public class AnalysisQueryView {

    private String dimension;
    private List<Item> items = new ArrayList<Item>();
    private long totalCount;

    public String getDimension() { return dimension; }
    public void setDimension(String dimension) { this.dimension = dimension; }

    public List<Item> getItems() { return items; }
    public void setItems(List<Item> items) { this.items = items; }

    public long getTotalCount() { return totalCount; }
    public void setTotalCount(long totalCount) { this.totalCount = totalCount; }

    /** 分组聚合行（key=维度取值，count=命中记录数）。 */
    public static class Item {
        private String key;
        private long count;

        public String getKey() { return key; }
        public void setKey(String key) { this.key = key; }

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }
}
