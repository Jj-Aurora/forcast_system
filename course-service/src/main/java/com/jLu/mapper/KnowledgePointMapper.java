package com.jLu.mapper;

// Implements: [REQ-22][AC-27][INV-06] tasks.md T132 — 技能知识点只读查询（course_db）
// db-design.md#ENTITY-22 skill_knowledge_point、ENTITY-23 knowledge_point_tag_rel（N:M 关联）。
// 基础维护端点不写实体表（维护→建议→审批链路，plan.md#3.3 附注）。
// 动态 SQL 一律走 MyBatis XML（同包 KnowledgePointMapper.xml）。
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 技能知识点只读查询。 */
@Mapper
public interface KnowledgePointMapper {

    /** 课程下的技能知识点列表（经所属模块归属课程）。 */
    List<Map<String, Object>> listKnowledgePointsByCourseId(@Param("courseId") Long courseId);

    /** 技能知识点详情，无则 null。 */
    Map<String, Object> findKnowledgePointById(@Param("id") Long id);

    /** 技能点编码定位（uk_skp_code），无则 null。 */
    Long findKnowledgePointIdByCode(@Param("skillPointCode") String skillPointCode);

    /** 知识点关联的标准技能标签 ID（ENTITY-23，INV-06 不同对象经关联协作）。 */
    List<Map<String, Object>> findTagIdsByKnowledgePointIds(
            @Param("knowledgePointIds") List<Long> knowledgePointIds);
}
