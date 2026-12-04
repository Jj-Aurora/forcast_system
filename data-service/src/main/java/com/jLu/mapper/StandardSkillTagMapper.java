package com.jLu.mapper;

// Implements: [REQ-19] tasks.md T090 — standard_skill_tag 标准技能标签（ENTITY-14）查询
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface StandardSkillTagMapper {

    /** 启用中的标准技能标签字典（标签映射请求 standardTags 来源，plan.md#3.4）。 */
    @Select("SELECT id, tag_name FROM standard_skill_tag WHERE status = 'ACTIVE' ORDER BY id")
    List<Map<String, Object>> findActiveStandardTags();
}
