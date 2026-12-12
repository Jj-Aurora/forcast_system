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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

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

    /** 建议项落库（ENTITY-25，2026-12-12 方案 A：AI 直出变更载荷；targetId 空=新增落 NULL）。 */
    @Insert("INSERT INTO major_suggestion_item (suggestion_id, target_type, target_id, change_payload)"
            + " VALUES (#{suggestionId}, #{targetType}, #{targetId}, #{changePayload})")
    int insertItem(@Param("suggestionId") long suggestionId, @Param("targetType") String targetType,
                   @Param("targetId") Long targetId, @Param("changePayload") String changePayload);

    // ---- T139/T140 查询与评审（REQ-25、AC-31、plan.md#2.7） ----
    // 动态筛选查询走 XML（MajorAdjustmentSuggestionMapper.selectSuggestions/countByStatus）。

    /** 评审查询单条建议（含批次编码，db-design.md#ENTITY-24/29）。 */
    @Select("SELECT s.id, s.batch_id, b.batch_code, s.suggestion_code, s.recommended_type, s.priority, s.title,"
            + " s.description, s.basis_summary, s.basis_source, s.responsible_unit, s.target_grade, s.affected_desc,"
            + " s.ai_confidence, s.source_import_id, s.status, s.snapshot_json, s.ai_diagnostic, s.version,"
            + " s.review_comment, s.reviewed_by, s.reviewed_at, s.created_at, s.updated_at"
            + " FROM major_adjustment_suggestion s JOIN major_suggestion_batch b ON b.id = s.batch_id"
            + " WHERE s.id = #{id}")
    Map<String, Object> selectById(@Param("id") long id);

    /**
     * 评审落库（乐观锁条件更新，plan.md#2.7）：仅 PENDING_UPDATE 且 version 匹配时
     * PENDING_UPDATE→EFFECTIVE/NOT_ADOPTED（2026-12-11 裁决：采纳=专业调整决策生效，
     * 且单事务内应用建议项变更写入课程四类实体）；version 失配或状态已变更返回 0 行，由调用方显式 409。
     */
    @Update("UPDATE major_adjustment_suggestion SET status = #{status}, review_comment = #{reviewComment},"
            + " reviewed_by = #{reviewedBy}, reviewed_at = #{reviewedAt}, version = version + 1"
            + " WHERE id = #{id} AND version = #{version} AND status = 'PENDING_UPDATE'")
    int updateReview(@Param("id") long id, @Param("version") int version, @Param("status") String status,
                     @Param("reviewComment") String reviewComment, @Param("reviewedBy") Long reviewedBy,
                     @Param("reviewedAt") LocalDateTime reviewedAt);

    /** 建议项明细（ENTITY-25）：采纳落库读取变更载荷（2026-12-11 裁决，plan.md#2.3）。 */
    @Select("SELECT id, target_type, target_id, change_payload FROM major_suggestion_item"
            + " WHERE suggestion_id = #{suggestionId} ORDER BY id")
    List<Map<String, Object>> selectItemsBySuggestionId(@Param("suggestionId") long suggestionId);

    /** 建议列表（批次/状态/类型动态筛选，REQ-25；动态 SQL 见 XML）。 */
    List<Map<String, Object>> selectSuggestions(@Param("batchId") Long batchId,
                                                @Param("status") String status,
                                                @Param("recommendedType") String recommendedType);

    /** 本轮（本批次）评审进度：状态分布计数（REQ-25）。 */
    List<Map<String, Object>> countByStatus(@Param("batchId") Long batchId);
}
