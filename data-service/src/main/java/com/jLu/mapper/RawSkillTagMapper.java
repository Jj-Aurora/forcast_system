package com.jLu.mapper;

// Implements: [REQ-18][INV-03] tasks.md T091/T092 — raw_skill_tag 原始技能标签（ENTITY-13）
// 按记录保存、不去重、原文保留（不改写/不翻译/不统一大小写）
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface RawSkillTagMapper {

    /** 批量插入原始技能标签（tag_text=原文，行键 snake_case：record_id/tag_text）。 */
    @Insert("<script>INSERT INTO raw_skill_tag (record_id, tag_text) VALUES "
            + "<foreach collection='rows' item='r' separator=','>"
            + "(#{r.record_id}, #{r.tag_text})</foreach></script>")
    int insertBatch(@Param("rows") List<Map<String, Object>> rows);

    @Select("SELECT id, record_id, tag_text FROM raw_skill_tag WHERE record_id = #{recordId} ORDER BY id")
    List<Map<String, Object>> findByRecordId(@Param("recordId") Long recordId);

    /** 批量回读原文技能标签（结果面板 jobs.items.skills，INV-03 原文保留、按 id 升序）。 */
    @Select("<script>SELECT id, record_id, tag_text FROM raw_skill_tag WHERE record_id IN "
            + "<foreach collection='recordIds' item='rid' open='(' separator=',' close=')'>#{rid}</foreach> "
            + "ORDER BY id</script>")
    List<Map<String, Object>> findByRecordIds(@Param("recordIds") List<Long> recordIds);

    /** 已映射标准技能标签名（岗位分类/AI 协同输入 skills 参考，plan.md#3.4；按 record_id,标准标签 id 升序）。 */
    @Select("<script>SELECT t.record_id, s.tag_name FROM raw_skill_tag t "
            + "JOIN skill_tag_mapping m ON m.raw_tag_id = t.id "
            + "JOIN standard_skill_tag s ON s.id = m.standard_tag_id "
            + "WHERE t.record_id IN "
            + "<foreach collection='recordIds' item='rid' open='(' separator=',' close=')'>#{rid}</foreach> "
            + "ORDER BY t.record_id, s.id</script>")
    List<Map<String, Object>> findStandardTagNamesByRecordIds(@Param("recordIds") List<Long> recordIds);

    /** 已有原始标签成果的记录（重试复用成功结果依据，AC-45）。 */
    @Select("SELECT DISTINCT t.record_id FROM raw_skill_tag t "
            + "JOIN raw_recruitment_record r ON r.id = t.record_id WHERE r.task_id = #{taskId}")
    List<Long> findRecordIdsWithRawTags(@Param("taskId") Long taskId);

    /** 尚无标准映射的原始标签（含待映射重试输入，AC-45 仅重试未完成环节）。 */
    @Select("SELECT t.id, t.tag_text FROM raw_skill_tag t "
            + "JOIN raw_recruitment_record r ON r.id = t.record_id "
            + "LEFT JOIN skill_tag_mapping m ON m.raw_tag_id = t.id "
            + "WHERE r.task_id = #{taskId} AND m.id IS NULL ORDER BY t.id")
    List<Map<String, Object>> findRawTagsWithoutMapping(@Param("taskId") Long taskId);

    /** 打标进度：原始标签行数（标签映射条目基数，T093/T094 计数派生）。 */
    @Select("SELECT COUNT(*) FROM raw_skill_tag t "
            + "JOIN raw_recruitment_record r ON r.id = t.record_id WHERE r.task_id = #{taskId}")
    int countByTask(@Param("taskId") Long taskId);

    /** 打标进度：已有原始标签成果的记录数（技能抽取已持久化成果，T093/T094 计数派生）。 */
    @Select("SELECT COUNT(DISTINCT t.record_id) FROM raw_skill_tag t "
            + "JOIN raw_recruitment_record r ON r.id = t.record_id WHERE r.task_id = #{taskId}")
    int countRecordsWithRawTags(@Param("taskId") Long taskId);
}
