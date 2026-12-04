package com.jLu.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * RawRecruitmentRecordMapper — 原始招聘记录判重查询 + 人工确认批量更新
 * Implements: [ENTITY-10] [REQ-06/07] [INV-01/02] — tasks.md T070/T072
 * 索引依赖：idx_dedup (cleaned_company_name, cleaned_position_name, publish_time)
 */
@Mapper
public interface RawRecruitmentRecordMapper {

    // Implements: [REQ-04][AC-48] tasks.md T066 — 预映射建列暂存批量入库（分批切割，is_formal=0）
    // Implements: [REQ-07][AC-41] tasks.md T071 — 确认重建建列并含校验标记列（salary_min/max 由校验解析、missing_fields 缺失标记）
    // 列集合 = db-design 来源字段映射规范（仅保留列一并暂存）+ 判重派生列（cleaned_*）+ 标记列
    @Insert("<script>"
            + "INSERT INTO raw_recruitment_record (task_id, row_no, company_name, cleaned_company_name, "
            + "position_name, cleaned_position_name, publish_time, salary_text, salary_min, salary_max, missing_fields, "
            + "city, education, experience, jd_text, "
            + "related_company_name, work_region, department, welfare, subordinate_count, age_requirement, "
            + "language_requirement, job_type, major_requirement, gender_requirement, company_intro, company_size, "
            + "company_address, industry, job_status, recruitment_req, is_duplicate, is_discarded, discarded_at, is_formal) VALUES "
            + "<foreach collection='rows' item='r' separator=','>"
            + "(#{r.task_id}, #{r.row_no}, #{r.company_name,jdbcType=VARCHAR}, #{r.cleaned_company_name,jdbcType=VARCHAR}, "
            + "#{r.position_name,jdbcType=VARCHAR}, #{r.cleaned_position_name,jdbcType=VARCHAR}, "
            + "#{r.publish_time,jdbcType=TIMESTAMP}, #{r.salary_text,jdbcType=VARCHAR}, "
            + "#{r.salary_min,jdbcType=DECIMAL}, #{r.salary_max,jdbcType=DECIMAL}, #{r.missing_fields,jdbcType=VARCHAR}, "
            + "#{r.city,jdbcType=VARCHAR}, "
            + "#{r.education,jdbcType=VARCHAR}, #{r.experience,jdbcType=VARCHAR}, #{r.jd_text,jdbcType=VARCHAR}, "
            + "#{r.related_company_name,jdbcType=VARCHAR}, #{r.work_region,jdbcType=VARCHAR}, "
            + "#{r.department,jdbcType=VARCHAR}, #{r.welfare,jdbcType=VARCHAR}, #{r.subordinate_count,jdbcType=VARCHAR}, "
            + "#{r.age_requirement,jdbcType=VARCHAR}, #{r.language_requirement,jdbcType=VARCHAR}, "
            + "#{r.job_type,jdbcType=VARCHAR}, #{r.major_requirement,jdbcType=VARCHAR}, "
            + "#{r.gender_requirement,jdbcType=VARCHAR}, #{r.company_intro,jdbcType=VARCHAR}, "
            + "#{r.company_size,jdbcType=VARCHAR}, #{r.company_address,jdbcType=VARCHAR}, "
            + "#{r.industry,jdbcType=VARCHAR}, #{r.job_status,jdbcType=VARCHAR}, #{r.recruitment_req,jdbcType=VARCHAR}, "
            + "#{r.is_duplicate}, #{r.is_discarded}, #{r.discarded_at,jdbcType=TIMESTAMP}, #{r.is_formal})"
            + "</foreach></script>")
    int insertBatch(@Param("rows") List<Map<String, Object>> rows);

    // Implements: [REQ-07] tasks.md T071 — 确认重建前删除该任务既有暂存行（按最终映射重新建列）
    @Delete("DELETE FROM raw_recruitment_record WHERE task_id = #{taskId}")
    int deleteByTask(@Param("taskId") Long taskId);

    // Implements: [REQ-06/INV-01] 批量判重查询 —— 走 idx_dedup 复合索引
    // 返回同 (cleaned_company_name, cleaned_position_name, publish_time) 的全部记录
    @Select("SELECT id, task_id, row_no, company_name, cleaned_company_name, " +
            "position_name, cleaned_position_name, publish_time, city " +
            "FROM raw_recruitment_record " +
            "WHERE task_id = #{taskId} " +
            "AND cleaned_company_name = #{cleanedCompanyName} " +
            "AND cleaned_position_name = #{cleanedPositionName} " +
            "AND (publish_time = #{publishTime} OR (publish_time IS NULL AND #{publishTime} IS NULL)) " +
            "ORDER BY row_no ASC")
    List<Map<String, Object>> findDedupGroup(@Param("taskId") Long taskId,
                                              @Param("cleanedCompanyName") String cleanedCompanyName,
                                              @Param("cleanedPositionName") String cleanedPositionName,
                                              @Param("publishTime") java.time.LocalDateTime publishTime);

    // Implements: [REQ-07/AC-41] 人工确认：标记单条为正式记录
    @Update("UPDATE raw_recruitment_record SET is_formal = 1, is_duplicate = 0, is_discarded = 0, " +
            "updated_at = NOW() WHERE id = #{id} AND task_id = #{taskId}")
    int markAsFormal(@Param("id") Long id, @Param("taskId") Long taskId);

    // Implements: [REQ-07/AC-41] 人工确认：批量标记为重复
    @Update("<script>" +
            "UPDATE raw_recruitment_record SET is_formal = 0, is_duplicate = 1, is_discarded = 0, updated_at = NOW() " +
            "WHERE task_id = #{taskId} AND id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    int markBatchAsDuplicate(@Param("taskId") Long taskId, @Param("ids") List<Long> ids);

    // Implements: [REQ-07/AC-41] 人工确认：批量标记为废弃
    @Update("<script>" +
            "UPDATE raw_recruitment_record SET is_formal = 0, is_duplicate = 0, is_discarded = 1, updated_at = NOW() " +
            "WHERE task_id = #{taskId} AND id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    int markBatchAsDiscarded(@Param("taskId") Long taskId, @Param("ids") List<Long> ids);

    // Implements: [AC-07] 查询指定任务的正式记录（人工确认后）
    @Select("SELECT id, task_id, row_no, company_name, position_name, publish_time, city, " +
            "salary_text, salary_min, salary_max, education, experience, jd_text, created_at " +
            "FROM raw_recruitment_record WHERE task_id = #{taskId} AND is_formal = 1 " +
            "ORDER BY row_no ASC")
    List<Map<String, Object>> findFormalByTask(@Param("taskId") Long taskId);

    // Implements: [REQ-05] tasks.md T069 — 待确认记录摘要（GET /imports/{id} 确认数据 rawRecordCount）
    @Select("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = #{taskId}")
    int countByTask(@Param("taskId") Long taskId);

    // Implements: [REQ-04] 查询指定任务的待确认记录
    @Select("SELECT id, task_id, row_no, company_name, position_name, publish_time, " +
            "cleaned_company_name, cleaned_position_name " +
            "FROM raw_recruitment_record WHERE task_id = #{taskId} AND is_formal = 0 AND is_duplicate = 0 AND is_discarded = 0 " +
            "ORDER BY row_no ASC LIMIT #{limit}")
    List<Map<String, Object>> findPendingConfirmByTask(@Param("taskId") Long taskId, @Param("limit") int limit);

    // ===== tasks.md T089/T090：AI 打标输入查询与结果回填（[REQ-08][REQ-18/20][REQ-10]） =====
    // AI 分析输入仅有效记录（非重复非废弃，INV-01 重复项排除 AI 分析）；仅保留列一并查询

    /** 打标输入：任务内有效记录（技能抽取/岗位分类/AI 协同按记录处理）。 */
    @Select("SELECT id, position_name, jd_text, cleaned_company_name FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 ORDER BY row_no, id")
    List<Map<String, Object>> findValidByTask(@Param("taskId") Long taskId);

    /** 岗位族归类未完成记录（software_category IS NULL=未判定，不以 OTHER 冒充，INV-04/plan.md#3.4）。 */
    @Select("SELECT id, position_name, jd_text FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND software_category IS NULL ORDER BY row_no, id")
    List<Map<String, Object>> findValidWithoutSoftwareCategory(@Param("taskId") Long taskId);

    /** AI 协同未判定记录（is_ai_collaborative IS NULL=未判定，不以 0 冒充，INV-04/plan.md#3.4）。 */
    @Select("SELECT id, position_name, jd_text FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND is_ai_collaborative IS NULL ORDER BY row_no, id")
    List<Map<String, Object>> findValidWithoutAiCollaborative(@Param("taskId") Long taskId);

    /** 软数智云未判定企业（按清洗后企业名称去重，enterprise_track IS NULL）。 */
    @Select("SELECT DISTINCT cleaned_company_name FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND cleaned_company_name IS NOT NULL AND enterprise_track IS NULL ORDER BY cleaned_company_name")
    List<String> findDistinctCompaniesWithoutEnterpriseTrack(@Param("taskId") Long taskId);

    /** 岗位族归类回填（plan.md#3.4 翻译表：软件研发/数据与 AI/测试运维/其他岗位→SOFTWARE_DEV/DATA_AI/TEST_OPS/OTHER）。 */
    @Update("UPDATE raw_recruitment_record SET software_category = #{category}, updated_at = NOW() "
            + "WHERE id = #{id} AND software_category IS NULL")
    int updateSoftwareCategory(@Param("id") Long id, @Param("category") String category);

    /** AI 协同标记回填（数字 0/1；未判定保持 NULL，INV-04 不可人工修正）。 */
    @Update("UPDATE raw_recruitment_record SET is_ai_collaborative = #{flag}, updated_at = NOW() "
            + "WHERE id = #{id} AND is_ai_collaborative IS NULL")
    int updateAiCollaborative(@Param("id") Long id, @Param("flag") Integer flag);

    /** 软数智云企业标记回填（aiFlag→enterprise_track：1=是/0=否；未判定保持 NULL，INV-04）。 */
    @Update("UPDATE raw_recruitment_record SET enterprise_track = #{flag}, updated_at = NOW() "
            + "WHERE task_id = #{taskId} AND cleaned_company_name = #{company} AND enterprise_track IS NULL")
    int updateEnterpriseTrackByCompany(@Param("taskId") Long taskId, @Param("company") String company,
                                       @Param("flag") Integer flag);

    // ===== tasks.md T093/T094：TaggingTaskView 计数派生（[REQ-08][AC-42]，2026-12-03 裁决口径） =====

    /** 有效记录数（技能抽取/岗位分类/AI 协同条目基数，INV-01 重复/废弃不进入 AI 分析）。 */
    @Select("SELECT COUNT(*) FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0")
    int countValidByTask(@Param("taskId") Long taskId);

    /** 岗位族归类已判定有效记录数（software_category NOT NULL=已持久化成果）。 */
    @Select("SELECT COUNT(*) FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND software_category IS NOT NULL")
    int countValidWithSoftwareCategory(@Param("taskId") Long taskId);

    /** AI 协同已判定有效记录数（is_ai_collaborative NOT NULL=已持久化成果，不以 0 冒充未判定）。 */
    @Select("SELECT COUNT(*) FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND is_ai_collaborative IS NOT NULL")
    int countValidWithAiCollaborative(@Param("taskId") Long taskId);

    /** 有效记录企业去重数（软数智云标记条目基数，按清洗后企业名称去重）。 */
    @Select("SELECT COUNT(DISTINCT cleaned_company_name) FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND cleaned_company_name IS NOT NULL")
    int countDistinctValidCompanies(@Param("taskId") Long taskId);

    /** 软数智云已判定企业去重数（enterprise_track NOT NULL=已持久化成果）。 */
    @Select("SELECT COUNT(DISTINCT cleaned_company_name) FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND cleaned_company_name IS NOT NULL AND enterprise_track IS NOT NULL")
    int countDistinctCompaniesWithEnterpriseTrack(@Param("taskId") Long taskId);

    // ===== tasks.md T095/T096：自动正式发布（[REQ-28][AC-09][INV-10]） =====

    /** 自动正式导入：有效记录转正式（INV-01 重复/INV-08 废弃不进入正式统计，REQ-28）。 */
    @Update("UPDATE raw_recruitment_record SET is_formal = 1, updated_at = NOW() "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0")
    int markValidRecordsFormal(@Param("taskId") Long taskId);

    // ===== tasks.md T099/T100：导入结果面板计数与岗位分页（[REQ-07][REQ-16][AC-43]） =====

    /** 重复记录数（AC-43）。 */
    @Select("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = #{taskId} AND is_duplicate = 1")
    int countDuplicateByTask(@Param("taskId") Long taskId);

    /** 废弃记录数（AC-43）。 */
    @Select("SELECT COUNT(*) FROM raw_recruitment_record WHERE task_id = #{taskId} AND is_discarded = 1")
    int countDiscardedByTask(@Param("taskId") Long taskId);

    /** 软件相关记录数（REQ-20 软件三类并集；仅有效记录，REQ-16/AC-21 不含重复/废弃）。 */
    @Select("SELECT COUNT(*) FROM raw_recruitment_record "
            + "WHERE task_id = #{taskId} AND is_duplicate = 0 AND is_discarded = 0 "
            + "AND software_category IN ('SOFTWARE_DEV','DATA_AI','TEST_OPS')")
    int countSoftwareRelatedByTask(@Param("taskId") Long taskId);

    /** 岗位分页列表（AC-43）：全部记录（含重复/废弃，状态列区分），按行序稳定分页。 */
    @Select("SELECT id, company_name, position_name, is_duplicate, is_discarded, missing_fields "
            + "FROM raw_recruitment_record WHERE task_id = #{taskId} "
            + "ORDER BY row_no, id LIMIT #{offset}, #{limit}")
    List<Map<String, Object>> findResultJobPage(@Param("taskId") Long taskId,
                                                @Param("offset") int offset, @Param("limit") int limit);

    // ===== tasks.md T071：人工确认单事务判重（[REQ-06][AC-08][INV-01]） =====
    // 判重范围（2026-12-03 裁决，依据 INV-02"同一岗位需求在清洗口径下仅应形成一条有效记录"+"先出现者有效"）：
    // 仅有效记录参与判重——校验废弃行不占先出现者、历史废弃/重复行不立键，历史先出现者=最早有效记录

    // Implements: [REQ-06][INV-01] 当前任务判重输入（仅有效记录），按行序（row_no）返回，"先出现者有效"依据
    @Select("SELECT id, row_no, company_name, position_name, publish_time " +
            "FROM raw_recruitment_record WHERE task_id = #{taskId} AND is_discarded = 0 AND is_duplicate = 0 " +
            "ORDER BY row_no ASC, id ASC")
    List<Map<String, Object>> findDedupInputsByTask(@Param("taskId") Long taskId);

    // Implements: [REQ-06][INV-01] 历史有效记录判重键批量加载（一次查询，内存哈希比对，禁逐行扫描）
    // 比较范围含历史原始记录（task_id != 当前）；"先入库者为准"= 有效记录中 id 升序首条
    @Select("SELECT id, company_name, position_name, publish_time " +
            "FROM raw_recruitment_record " +
            "WHERE task_id != #{taskId} AND is_discarded = 0 AND is_duplicate = 0 ORDER BY id ASC")
    List<Map<String, Object>> findHistoryDedupKeys(@Param("taskId") Long taskId);

    // Implements: [REQ-06][INV-01] 按先出现者（duplicate_of_id）分组批量标记重复（组合索引 idx_dedup 加速比对；重复记录保留仅标记）
    @Update("<script>" +
            "UPDATE raw_recruitment_record SET is_duplicate = 1, duplicate_of_id = #{duplicateOfId}, updated_at = NOW() " +
            "WHERE task_id = #{taskId} AND id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    int markAsDuplicateGroup(@Param("taskId") Long taskId, @Param("duplicateOfId") Long duplicateOfId,
                             @Param("ids") List<Long> ids);
}
