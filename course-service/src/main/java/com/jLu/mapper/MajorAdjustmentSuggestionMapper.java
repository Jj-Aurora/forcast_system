package com.jLu.mapper;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T138 — major_adjustment_suggestion 专业调整建议（db-design.md#ENTITY-24）
// 一卡一范围：recommended_type（MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT）+ priority（HIGH/MEDIUM/LOW）；
// 依据快照 snapshot_json 与来源批次 source_import_id（INV-11 可追溯产生依据）；status 初始=PENDING_UPDATE
//   （项目裁决：AI 生成后直接进入待更新，专业负责人采纳即生效，采纳逻辑属 T139/T140）。
// 落库翻译（plan.md#3.4）：recommendedType→recommended_type、level→priority、accordingTo→basis_source。
// 命中 idx_suggestion_batch (batch_id, status)。
// 动态 SQL 才走 MyBatis XML；本接口为静态 SQL（项目硬约束）。
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MajorAdjustmentSuggestionMapper {

    @Insert("INSERT INTO major_adjustment_suggestion " +
            "(batch_id, recommended_type, priority, title, description, basis_summary, basis_source, " +
            "source_import_id, status, snapshot_json, ai_diagnostic) " +
            "VALUES (#{batchId}, #{recommendedType}, #{priority}, #{title}, #{description}, #{basisSummary}, " +
            "#{basisSource}, #{sourceImportId}, #{status}, #{snapshotJson}, #{aiDiagnostic})")
    int insertSuggestion(@Param("batchId") Long batchId,
                         @Param("recommendedType") String recommendedType,
                         @Param("priority") String priority,
                         @Param("title") String title,
                         @Param("description") String description,
                         @Param("basisSummary") String basisSummary,
                         @Param("basisSource") String basisSource,
                         @Param("sourceImportId") Long sourceImportId,
                         @Param("status") String status,
                         @Param("snapshotJson") String snapshotJson,
                         @Param("aiDiagnostic") String aiDiagnostic);

    @Select("SELECT LAST_INSERT_ID()")
    long selectLastInsertId();

    @Update("UPDATE major_adjustment_suggestion SET suggestion_code = #{suggestionCode} WHERE id = #{id}")
    int updateSuggestionCode(@Param("id") Long id, @Param("suggestionCode") String suggestionCode);
}
