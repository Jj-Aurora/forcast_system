package com.jLu.mapper;

// Implements: [REQ-10][AC-12][AC-13][AC-14][AC-15][INV-01][INV-13] tasks.md T102 — 看板 Mapper 聚合
// spec.md#REQ-10（四指标卡）、spec.md#AC-12/13/14/15；聚合在 SQL 层完成（plan.md#4.4），
// 正式/有效/非重复条件统一由 FormalRecordQueryMapper 片段施加（INV-01：重复/废弃/未发布记录不出现在任何统计）。
// SQL 见同包 DashboardMetricsMapper.xml。
// 口径（自裁，spec 未细化）：
//   去重标签数=筛选范围出现的标准技能标签去重数；按月柱状图=各月出现的去重标签数（缺发布时间记录不进月度）；
//   新增数=本期首次出现（相对全部历史正式数据，最早发布时间落在本期）的标签数；
//   季度新增企业数=最早发布时间落在"本期所在自然季度"的清洗后企业数。
import com.jLu.dto.AnalysisFilter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 看板查询族聚合查询（四指标卡/软件岗位趋势/技能热度/区域对比/AI 协同环形图；只聚合、不承载业务规则，plan.md#2.2）。 */
@Mapper
public interface DashboardMetricsMapper {

    /** 技能标签热度卡：筛选范围内去重标准技能标签数（AC-13）。 */
    long countDistinctTags(@Param("f") AnalysisFilter f);

    /** 技能标签热度卡：筛选范围内出现的标准技能标签 ID 集合（"课程未覆盖标签"计算输入，AC-13）。 */
    List<Long> findDistinctTagIds(@Param("f") AnalysisFilter f);

    /** 技能标签热度卡：按月去重标签数（AC-13 按月数量柱状图；缺发布时间记录不进月度）。 */
    List<Map<String, Object>> monthlyTagCounts(@Param("f") AnalysisFilter f);

    /** 技能标签热度卡：本期首次出现的标签数（AC-13 新增数；f.from 含、f.to 不含，相对全部历史正式数据）。 */
    long countNewTags(@Param("f") AnalysisFilter f);

    /** AI 协同岗位占比卡：AI 协同岗位数（AC-14 分子；分母=countFormal 全部岗位，INV-14 双口径隔离）。 */
    long countAiCollaborative(@Param("f") AnalysisFilter f);

    /** 数据覆盖企业卡：清洗后企业名称精确去重数（AC-15，不合并别名）。 */
    long countDistinctCompanies(@Param("f") AnalysisFilter f);

    /** 数据覆盖企业卡：覆盖城市数（AC-15）。 */
    long countDistinctCities(@Param("f") AnalysisFilter f);

    /** 数据覆盖企业卡：季度新增企业数（AC-15；最早发布时间落在 [from, to) 的清洗后企业数）。 */
    long countCompaniesFirstAppearedIn(@Param("f") AnalysisFilter f,
                                       @Param("from") String from, @Param("to") String to);

    // ================= 软件岗位趋势（REQ-11/AC-16，tasks.md T105/T106） =================

    /** 软件岗位趋势：[from, to) 按月聚合软件三类并集数与其他岗位数（缺发布时间记录不进桶，AC-16）。 */
    List<Map<String, Object>> monthlySoftwareCounts(@Param("f") AnalysisFilter f,
                                                    @Param("from") String from, @Param("to") String to);

    /** 软件岗位趋势：[from, to) 软件三类各自总量（底部分类总量及同比输入，REQ-11）。 */
    List<Map<String, Object>> categoryCounts(@Param("f") AnalysisFilter f,
                                             @Param("from") String from, @Param("to") String to);

    /** 软件岗位趋势：筛选维度内软件相关且发布时间缺失的记录数（AC-16 标记缺失，不进趋势桶）。 */
    long countMissingPublishTime(@Param("f") AnalysisFilter f);

    // ================= 技能热度（REQ-12/AC-17，tasks.md T107/T108） =================

    /** 技能热度：各标准标签需求频次（出现次数）与标签名（评分输入，Mapper 只聚合）。 */
    List<Map<String, Object>> skillFrequencies(@Param("f") AnalysisFilter f);

    /** 技能热度：各标准标签有可用薪资岗位的代表值计数与合计（B-02 薪资溢价输入，缺失薪资不计）。 */
    List<Map<String, Object>> skillSalaryStats(@Param("f") AnalysisFilter f);

    /** 技能热度：筛选范围内全部有可用薪资岗位的代表值计数与合计（B-02"其他技能岗位"基数）。 */
    Map<String, Object> globalSalaryStats(@Param("f") AnalysisFilter f);

    // ================= 区域对比（REQ-13/AC-18，tasks.md T109/T110） =================

    /** 区域对比：按城市汇总岗位数（降序，排序展示），空城市不入行。 */
    List<Map<String, Object>> cityCounts(@Param("f") AnalysisFilter f);

    // ================= 软件岗位 AI 协同占比环形图（AC-19/REQ-14，tasks.md T111/T112） =================

    /**
     * AI 协同环形图：软件三类并集的全部数与 AI 协同数（口径=spec.md 术语表
     * "AI 协同占比（环形图）"，分母=软件岗位，与指标卡分母=全部岗位隔离，INV-14）。
     */
    Map<String, Object> ringCounts(@Param("f") AnalysisFilter f);

    // ================= 岗位需求明细（REQ-15/AC-20，tasks.md T113/T114） =================

    /** 岗位需求明细：按岗位名称精确分组的命中记录数/企业命中数/最新发布时间（count 降序 + name 升序，分页有界）。 */
    List<Map<String, Object>> jobDemandRows(@Param("f") AnalysisFilter f,
                                            @Param("offset") long offset, @Param("limit") int size);

    /** 岗位需求明细：各岗位名称命中记录数（同比基期输入，REQ-15/AC-20）。 */
    List<Map<String, Object>> jobDemandCounts(@Param("f") AnalysisFilter f);

    /** 岗位需求明细：岗位分组行总数（hasMore 判定，T114 分页稳定排序）。 */
    long countJobDemandGroups(@Param("f") AnalysisFilter f);
}
