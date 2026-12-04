package com.jLu.dto;

// Implements: [REQ-27][AC-13] tasks.md T104/T125 — plan.md#3.4 课程服务 /internal/course-coverage 响应
// 指定标准标签的课程覆盖快照（coveredTagIds=被课程技能知识点关联的标签 ID）与数据充分性。
// "课程未覆盖标签"（指标卡）= coveredTagIds 中未出现在筛选范围岗位数据中的标签数（spec.md 术语表，方向与 AC-35 相反）。
import java.util.ArrayList;
import java.util.List;

/** 课程覆盖快照（plan.md#3.4 内部 API；契约样例 contracts/internal-course-coverage.sample.json）。 */
public class CourseCoverageSnapshot {

    private List<String> coveredTagIds = new ArrayList<String>();
    private boolean dataSufficient;

    public List<String> getCoveredTagIds() { return coveredTagIds; }
    public void setCoveredTagIds(List<String> coveredTagIds) { this.coveredTagIds = coveredTagIds; }

    public boolean getDataSufficient() { return dataSufficient; }
    public void setDataSufficient(boolean dataSufficient) { this.dataSufficient = dataSufficient; }
}
