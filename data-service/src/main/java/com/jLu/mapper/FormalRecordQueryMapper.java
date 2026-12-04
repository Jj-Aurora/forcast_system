package com.jLu.mapper;

// Implements: [REQ-09][REQ-10][INV-01][INV-13] tasks.md T102/T115 — plan.md#2.5 FormalRecordQueryMapper
// 数据服务统一施加"正式、有效、非重复"条件（r.is_formal=1 AND r.is_duplicate=0 AND r.is_discarded=0），
// 不接收前端拼接 SQL；重复/废弃/未发布记录不出现在任何统计（INV-01）。
// 共享条件片段唯一维护点：com/jLu/mapper/FormalRecordQueryMapper.xml（formalScope/formalPeriod），
// 看板与分析 Mapper 经 <include refid="com.jLu.mapper.FormalRecordQueryMapper.xxx"/> 复用，条件只维护一份。
// 时间语义（自裁，plan.md 未细化）：f.from 含、f.to 不含（服务层归一化为 [起始日 00:00, 结束日+1 天)）；
// 未给时间范围时统计全部历史正式数据，对比不可用。
import com.jLu.dto.AnalysisFilter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 正式记录统一查询入口（聚合均在 SQL 层完成，禁止 10 万行载入 JVM，plan.md#4.4）。 */
@Mapper
public interface FormalRecordQueryMapper {

    /** 正式/有效/非重复记录总数（岗位需求总量=去重后的岗位需求记录数，spec.md 术语表）。 */
    long countFormal(@Param("f") AnalysisFilter f);
}
