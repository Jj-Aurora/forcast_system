package com.jLu.mapper;

// Implements: [REQ-22][AC-27][INV-06] tasks.md T132 — 技能知识点查询与写入（course_db）
// db-design.md#ENTITY-22 skill_knowledge_point、ENTITY-23 knowledge_point_tag_rel（N:M 关联）。
// 保存即生效〔2026-12-11 裁决：课程更新免审批〕：维护服务新建/修改直接调用写入方法落实体行
//   （INSERT 置 is_new=1，UPDATE 不置；标签关联按 tagIds 整体替换）。
// 动态 SQL 一律走 MyBatis XML（同包 KnowledgePointMapper.xml）。
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/** 技能知识点查询与写入。 */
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

    // ---- 保存即生效正式写入（AC-27/AC-34，db-design.md#ENTITY-22/23） ----

    /** 落技能知识点实体行（AC-34 新增标记 is_new）。 */
    @Insert("INSERT INTO skill_knowledge_point (module_id, skill_point_code, name, ability_goal, is_new)"
            + " VALUES (#{moduleId}, #{skillPointCode}, #{name}, #{abilityGoal}, #{isNew})")
    int insertKnowledgePoint(@Param("moduleId") Long moduleId, @Param("skillPointCode") String skillPointCode,
                             @Param("name") String name, @Param("abilityGoal") String abilityGoal,
                             @Param("isNew") boolean isNew);

    /** 同连接最近一次插入自增 ID（insertKnowledgePoint 后取知识点 ID）。 */
    @Select("SELECT LAST_INSERT_ID()")
    long selectLastInsertId();

    /** 修改技能知识点既有行（AC-34 既有内容不置 is_new，名称单字段）。 */
    @Update("UPDATE skill_knowledge_point SET name = #{name}, ability_goal = #{abilityGoal} WHERE id = #{id}")
    int updateKnowledgePointFormal(@Param("id") long id, @Param("name") String name,
                                   @Param("abilityGoal") String abilityGoal);

    /** 写知识点标签关联（ENTITY-23，uk_kp_tag 成对唯一）。 */
    @Insert("INSERT INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id)"
            + " VALUES (#{knowledgePointId}, #{standardTagId})")
    int insertTagRel(@Param("knowledgePointId") long knowledgePointId, @Param("standardTagId") long standardTagId);

    /** 清空知识点标签关联（修改时按 payload.tagIds 整体替换）。 */
    @Delete("DELETE FROM knowledge_point_tag_rel WHERE knowledge_point_id = #{knowledgePointId}")
    int deleteTagRelsByKnowledgePointId(@Param("knowledgePointId") long knowledgePointId);
}
