package com.jLu.mapper;

// Implements: [REQ-24][INV-11] tasks.md T138 — major_suggestion_batch 建议生成批次（db-design.md#ENTITY-29）
// batch_code 生成批次编码（唯一）；curriculum_id 目标课程体系；analysis_period 分析依据周期；
// scope 建议范围（逗号分隔组码）；remark 补充说明；sample_count 分析样本数；
// task_status RUNNING/SUCCEEDED/FAILED（异步生成任务，202 AI 任务）；ai_diagnostic 生成失败诊断显式暴露。
// 命中 idx_suggestion_batch_curriculum (curriculum_id, created_at)。
// 动态 SQL 才走 MyBatis XML；本接口为静态 SQL（项目硬约束）。
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MajorSuggestionBatchMapper {

    @Insert("INSERT INTO major_suggestion_batch " +
            "(batch_code, curriculum_id, analysis_period, scope, remark, sample_count, created_by, task_status) " +
            "VALUES (#{batchCode}, #{curriculumId}, #{analysisPeriod}, #{scope}, #{remark}, #{sampleCount}, " +
            "#{createdBy}, #{taskStatus})")
    int insertBatch(@Param("batchCode") String batchCode,
                    @Param("curriculumId") Long curriculumId,
                    @Param("analysisPeriod") String analysisPeriod,
                    @Param("scope") String scope,
                    @Param("remark") String remark,
                    @Param("sampleCount") Long sampleCount,
                    @Param("createdBy") Long createdBy,
                    @Param("taskStatus") String taskStatus);

    @Select("SELECT LAST_INSERT_ID()")
    long selectLastInsertId();

    @Update("UPDATE major_suggestion_batch SET batch_code = #{batchCode} WHERE id = #{id}")
    int updateBatchCode(@Param("id") Long id, @Param("batchCode") String batchCode);

    /** 生成结果落库：SUCCEEDED 带 sample_count；FAILED 带 ai_diagnostic（显式暴露，INV-07）。 */
    @Update("UPDATE major_suggestion_batch SET task_status = #{taskStatus}, sample_count = #{sampleCount}, " +
            "ai_diagnostic = #{aiDiagnostic} WHERE id = #{id}")
    int updateBatchResult(@Param("id") Long id,
                          @Param("taskStatus") String taskStatus,
                          @Param("sampleCount") Long sampleCount,
                          @Param("aiDiagnostic") String aiDiagnostic);
}
