package com.jLu.mapper;

// Implements: [REQ-19] tasks.md T091/T092 — skill_tag_mapping 标签映射（ENTITY-16）
// 多对一裁决：一原始标签只映射一标准标签（uk_tag_mapping_raw）；mapped_by=AI/MANUAL
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface SkillTagMappingMapper {

    /** 新增标签映射（只新增关联，不覆盖原始标签原文，INV-03）。 */
    @Insert("INSERT INTO skill_tag_mapping (raw_tag_id, standard_tag_id, mapped_by) "
            + "VALUES (#{rawTagId}, #{standardTagId}, #{mappedBy})")
    int insertMapping(@Param("rawTagId") Long rawTagId, @Param("standardTagId") Long standardTagId,
                      @Param("mappedBy") String mappedBy);

    /** 任务维度映射清单（打标结果查询/统计用）。 */
    @Select("SELECT m.id, m.raw_tag_id, m.standard_tag_id, m.mapped_by "
            + "FROM skill_tag_mapping m "
            + "JOIN raw_skill_tag t ON t.id = m.raw_tag_id "
            + "JOIN raw_recruitment_record r ON r.id = t.record_id "
            + "WHERE r.task_id = #{taskId} ORDER BY m.id")
    List<Map<String, Object>> findByTaskId(@Param("taskId") Long taskId);

    /** 打标进度：已映射原始标签数（标签映射已持久化成果，T093/T094 计数派生）。 */
    @Select("SELECT COUNT(*) FROM skill_tag_mapping m "
            + "JOIN raw_skill_tag t ON t.id = m.raw_tag_id "
            + "JOIN raw_recruitment_record r ON r.id = t.record_id WHERE r.task_id = #{taskId}")
    int countByTask(@Param("taskId") Long taskId);
}
