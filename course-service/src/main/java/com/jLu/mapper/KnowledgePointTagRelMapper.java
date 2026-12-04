package com.jLu.mapper;

// Implements: [REQ-27][AC-13][INV-06] tasks.md T125 — knowledge_point_tag_rel 知识点标签关联
// 课程服务仅引用标准技能标签 ID（INV-06）；覆盖快照聚合查询（plan.md#3.4 内部 API）。
// Implements: [AC-46][INV-18] tasks.md T128 — 标签合并课程关联迁移（plan.md#2.7 幂等）。
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 知识点-标准标签关联查询（course_db）。 */
@Mapper
public interface KnowledgePointTagRelMapper {

    /** 指定标准标签中被课程技能知识点关联的标签 ID（覆盖快照；curriculumId 可选限定课程体系）。 */
    @Select("<script>"
            + "SELECT DISTINCT rel.standard_tag_id FROM knowledge_point_tag_rel rel "
            + "JOIN skill_knowledge_point kp ON kp.id = rel.knowledge_point_id "
            + "JOIN course_module m ON m.id = kp.module_id "
            + "JOIN course c ON c.id = m.course_id "
            + "WHERE rel.standard_tag_id IN "
            + "<foreach collection='tagIds' item='it' open='(' separator=',' close=')'>#{it}</foreach> "
            + "<if test='curriculumId != null'>AND c.curriculum_id = #{curriculumId}</if> "
            + "ORDER BY rel.standard_tag_id"
            + "</script>")
    List<Long> findCoveredTagIds(@Param("tagIds") List<Long> tagIds, @Param("curriculumId") Long curriculumId);

    /** 课程技能知识点总数（数据充分性：无知识点即课程结构数据不足，明确提示不伪造覆盖结论）。 */
    @Select("SELECT COUNT(*) FROM skill_knowledge_point")
    long countKnowledgePoints();

    /** 标签合并迁移：把源标签关联补落到目标标签（目标已存在不重复插入，uk_kp_tag 幂等落位）。 */
    @Insert("INSERT INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id) "
            + "SELECT src.knowledge_point_id, #{targetTagId} FROM knowledge_point_tag_rel src "
            + "WHERE src.standard_tag_id = #{sourceTagId} "
            + "AND NOT EXISTS (SELECT 1 FROM knowledge_point_tag_rel dup "
            + "WHERE dup.knowledge_point_id = src.knowledge_point_id AND dup.standard_tag_id = #{targetTagId})")
    int insertTargetTagRelsIfAbsent(@Param("sourceTagId") Long sourceTagId, @Param("targetTagId") Long targetTagId);

    /** 标签合并迁移：删除源标签的课程关联，返回删除行数（本次迁出的关联行数）。 */
    @Delete("DELETE FROM knowledge_point_tag_rel WHERE standard_tag_id = #{standardTagId}")
    int deleteTagRelsByTagId(@Param("standardTagId") Long standardTagId);
}
