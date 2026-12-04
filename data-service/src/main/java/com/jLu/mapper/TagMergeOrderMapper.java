package com.jLu.mapper;

// Implements: [REQ-19][AC-46][INV-18] tasks.md T122 — tag_merge_order 标签合并单（ENTITY-31）
// plan.md#2.7：合并单持久化进度（course_step/local_step），接口按 mergeId 幂等（uk_tag_merge_code）；
// version=乐观锁（retry 接口版本，plan.md#3.3 409）；诊断显式暴露（INV-07）。
// 动态 SQL 一律走 MyBatis XML（同包 TagMergeOrderMapper.xml）。
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface TagMergeOrderMapper {

    /** 创建合并单（PENDING/PENDING/PENDING，进度从创建即持久化）。 */
    int insert(@Param("mergeCode") String mergeCode, @Param("sourceTagIds") String sourceTagIds,
               @Param("targetTagId") Long targetTagId, @Param("createdBy") Long createdBy);

    /** 合并单查询（幂等键=merge_code，API 对外 mergeId），无则 null。 */
    Map<String, Object> findByMergeCode(@Param("mergeCode") String mergeCode);

    /** 开始执行（PENDING→IN_PROGRESS）。 */
    int markInProgress(@Param("mergeCode") String mergeCode);

    /** 课程关联迁移步骤完成（课程服务幂等迁移成功后落进度）。 */
    int markCourseStepSucceeded(@Param("mergeCode") String mergeCode);

    /** 失败显式：FAILED + 诊断（可重试，INV-18 源标签保持启用）。 */
    int markFailed(@Param("mergeCode") String mergeCode, @Param("diagnostic") String diagnostic);

    /** 最终提交：local_step=SUCCEEDED、status=SUCCEEDED（全部步骤成功才报告完成）。 */
    int markSucceeded(@Param("mergeCode") String mergeCode);

    /** 重试领取（乐观锁）：版本匹配且未成功才生效，0 行=版本不匹配/状态已变化。 */
    int claimForRetry(@Param("mergeCode") String mergeCode, @Param("version") int version);
}
