package com.jLu.mapper;

// Implements: [REQ-24][REQ-27][INV-11][INV-01] tasks.md T125/T126 — 专业调整建议分析快照聚合 SQL 入口
// 分析范围仅限软数智云企业数据（REQ-24/INV-11）：enterprise_track=1 叠加于
// FormalRecordQueryMapper.formalScope/formalPeriod 共享片段之上（INV-01 正式/有效/非重复条件
// 唯一维护点，禁止另写判重/正式口径 SQL）；聚合全部在 SQL 层完成（plan.md#4.4），
// 不向调用方暴露原始记录明细。
import com.jLu.dto.AnalysisFilter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 专业调整建议分析快照聚合（动态 SQL 见同包 XML）。 */
@Mapper
public interface AdjustmentSnapshotMapper {

    /** 期间内软数智云企业正式岗位需求量（去重记录数）。 */
    long countSoftFormal(@Param("f") AnalysisFilter f);

    /** 岗位需求聚合行（岗位名精确分组，count 降序 + name 升序稳定分页）。 */
    List<Map<String, Object>> jobGroupRows(@Param("f") AnalysisFilter f,
                                           @Param("limit") long limit,
                                           @Param("offset") long offset);

    /** 岗位需求聚合组数（分页 total）。 */
    long countJobGroups(@Param("f") AnalysisFilter f);

    /** 岗位需求聚合全量（name→cnt，供同比基期比对；聚合行数有界=岗位名去重数）。 */
    List<Map<String, Object>> jobGroupCounts(@Param("f") AnalysisFilter f);

    /** 技能需求聚合行（标准技能标签分组，count 降序 + tag_id 升序稳定分页）。 */
    List<Map<String, Object>> skillDemandRows(@Param("f") AnalysisFilter f,
                                              @Param("limit") long limit,
                                              @Param("offset") long offset);

    /** 技能需求聚合组数（分页 total）。 */
    long countSkillDemands(@Param("f") AnalysisFilter f);

    /** 来源导入批次溯源（INV-11：贡献记录的导入任务）。 */
    List<Map<String, Object>> sourceImportBatches(@Param("f") AnalysisFilter f);
}
