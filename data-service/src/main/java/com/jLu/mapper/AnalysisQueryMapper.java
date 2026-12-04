package com.jLu.mapper;

// Implements: [REQ-09][AC-11][INV-01] tasks.md T115/T116 — 多维查询组合筛选聚合 Mapper
// spec.md#REQ-09/AC-11：组合条件（时间/企业/区域/岗位/技能）过滤有效正式数据、排除重复记录；
// 报告数据取自以往全部导入数据汇总、可按条件收窄。
// 正式/有效/非重复条件统一复用 FormalRecordQueryMapper.formalPeriod 片段（INV-01：重复/废弃/未发布
// 记录不出现在任何统计）；聚合在 SQL 层完成、分组输出有界，禁止 10 万行载入 JVM（plan.md#4.4）。
// SQL 见同包 AnalysisQueryMapper.xml。
import com.jLu.dto.AnalysisFilter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 多维查询组合筛选聚合（Mapper 只聚合，口径在 Service，plan.md#2.2）。 */
@Mapper
public interface AnalysisQueryMapper {

    /**
     * 按维度分组聚合命中记录数（自裁形状）：dimension=jobName|city|company|standardTag，
     * 返回 item_key/cnt，cnt 降序、item_key 升序稳定（standardTag 维 key=标准技能标签名称）。
     */
    List<Map<String, Object>> aggregateBy(@Param("f") AnalysisFilter f, @Param("dimension") String dimension);
}
