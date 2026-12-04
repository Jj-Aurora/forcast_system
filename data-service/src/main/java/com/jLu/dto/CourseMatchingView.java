package com.jLu.dto;

// Implements: [REQ-27][AC-35] tasks.md T134 — plan.md#3.3 课程匹配视图（覆盖、缺口、数据充分性）
// 缺口口径（AC-35，plan.md#1.3 风险①）：筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签，
// 方向与"课程未覆盖标签"（DashboardMetrics.courseUncoveredCount=课程关联标签−筛选范围岗位标签）相反，字段不复用。
// 数据充分性（REQ-27）：数据不足时显式"无法形成完整匹配结论"，不给伪 0 覆盖/缺口结论。
// ID 按契约样例字符串序列化（contracts/course-matching-view.sample.json）。
import java.util.ArrayList;
import java.util.List;

/** 课程匹配分析视图（plan.md#3.3：覆盖、缺口、数据充分性）。 */
public class CourseMatchingView {

    /** 标准技能标签比较项：按相同标准技能标签比较岗位需求与课程技能知识点关联（REQ-27）。 */
    public static class Item {
        private String standardTagId;
        private String tagName;
        private long demandCount;

        public String getStandardTagId() { return standardTagId; }
        public void setStandardTagId(String standardTagId) { this.standardTagId = standardTagId; }

        public String getTagName() { return tagName; }
        public void setTagName(String tagName) { this.tagName = tagName; }

        public long getDemandCount() { return demandCount; }
        public void setDemandCount(long demandCount) { this.demandCount = demandCount; }
    }

    /** 覆盖：筛选范围内岗位需求标签中被课程技能知识点关联的标签。 */
    private List<Item> coveredTags = new ArrayList<Item>();
    /** 缺口（AC-35）：筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签，可作为调整建议依据。 */
    private List<Item> gapTags = new ArrayList<Item>();
    private boolean dataSufficient;
    /** 数据充分性说明：数据不足时为"无法形成完整匹配结论：…"，充分时为空串。 */
    private String dataSufficiencyNote = "";

    public List<Item> getCoveredTags() { return coveredTags; }
    public void setCoveredTags(List<Item> coveredTags) { this.coveredTags = coveredTags; }

    public List<Item> getGapTags() { return gapTags; }
    public void setGapTags(List<Item> gapTags) { this.gapTags = gapTags; }

    public boolean getDataSufficient() { return dataSufficient; }
    public void setDataSufficient(boolean dataSufficient) { this.dataSufficient = dataSufficient; }

    public String getDataSufficiencyNote() { return dataSufficiencyNote; }
    public void setDataSufficiencyNote(String dataSufficiencyNote) { this.dataSufficiencyNote = dataSufficiencyNote; }
}
