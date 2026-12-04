package com.jLu.mapper;

// Implements: [REQ-27][AC-35][INV-01] tasks.md T134 — 课程匹配聚合查询
// Mapper 只聚合（plan.md#2.2）；"正式、有效、非重复"条件经 FormalRecordQueryMapper 片段统一施加（INV-01）。
// 需求侧口径：筛选范围内岗位需求记录关联的标准技能标签及需求数量（与课程覆盖快照按相同标准技能标签比较）。
// 本聚合与 DashboardMetrics.courseUncoveredCount 的 SQL 相互独立（plan.md#1.3 风险①，方向相反不得复用）。
import com.jLu.dto.AnalysisFilter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 课程匹配聚合查询入口（聚合在 SQL 层完成，别名 r、参数 f，复用 formalPeriod 片段）。 */
@Mapper
public interface CourseMatchingMapper {

    /** 筛选范围内岗位需求标准技能标签聚合：tag_id/tag_name/demand_count（按 tag_id 升序）。 */
    List<Map<String, Object>> findDemandTagCounts(@Param("f") AnalysisFilter f);
}
