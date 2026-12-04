package com.jLu.dto;

// Implements: [REQ-13][AC-18] tasks.md T109/T110 — 区域对比视图
// 契约样例 contracts/region-comparison.sample.json（tasks.md §1.4 前端类型唯一事实来源）。
// 视图字段布局自裁定型（tasks.md 未列该响应契约，2026-12-03 自裁）：regions=本校/长三角/公开三范围
// （可重叠：本校=city==schoolCity、长三角=city∈清单、公开=全部）；cities=城市岗位数降序
// （city/count/local/yangtzeDelta）；regionExtremum=城市计数最大值-最小值（spec 术语表-区域极差，
// 不展示倍数；无城市数据为空态 null 不冒充 0）；schoolCityConfigured 标记本地标记依据已配置学校城市。
import java.util.ArrayList;
import java.util.List;

/** 区域对比视图（GET /dashboard/regions）。 */
public class RegionComparisonView {

    private List<RegionRow> regions = new ArrayList<RegionRow>();
    private List<CityRow> cities = new ArrayList<CityRow>();
    private Long regionExtremum;
    private boolean schoolCityConfigured;

    public List<RegionRow> getRegions() { return regions; }
    public void setRegions(List<RegionRow> regions) { this.regions = regions; }

    public List<CityRow> getCities() { return cities; }
    public void setCities(List<CityRow> cities) { this.cities = cities; }

    public Long getRegionExtremum() { return regionExtremum; }
    public void setRegionExtremum(Long regionExtremum) { this.regionExtremum = regionExtremum; }

    public boolean getSchoolCityConfigured() { return schoolCityConfigured; }
    public void setSchoolCityConfigured(boolean schoolCityConfigured) { this.schoolCityConfigured = schoolCityConfigured; }

    /** 三范围一行（name/count）：本校 / 长三角 / 公开。 */
    public static class RegionRow {
        private String name;
        private long count;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }

    /** 城市行（排序展示）：岗位数、是否本校城市、是否长三角城市。 */
    public static class CityRow {
        private String city;
        private long count;
        private boolean local;
        private boolean yangtzeDelta;

        public String getCity() { return city; }
        public void setCity(String city) { this.city = city; }

        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }

        public boolean getLocal() { return local; }
        public void setLocal(boolean local) { this.local = local; }

        public boolean getYangtzeDelta() { return yangtzeDelta; }
        public void setYangtzeDelta(boolean yangtzeDelta) { this.yangtzeDelta = yangtzeDelta; }
    }
}
