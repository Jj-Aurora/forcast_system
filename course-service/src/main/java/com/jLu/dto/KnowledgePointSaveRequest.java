package com.jLu.dto;

// Implements: [REQ-22][AC-27] tasks.md T132 — 技能知识点新建/修改请求（plan.md#3.3 POST /courses/{id}/knowledge-points、
// PUT /knowledge-points/{id}：编码、模块、单一名称、目标、tagIds、版本）。
// spec.md#REQ-22：字段为技能点编码、所属模块、知识技能点名称、能力目标、关联技能标签；
// 名称只使用一个字段（name，不拆分）；tagIds 为关联标准技能标签 ID（INV-06 独立对象，N:M 关联）。
// 新建用 skillPointCode/moduleId/name/tagIds；修改用 name/abilityGoal/tagIds/version（版本令牌）。
import java.util.ArrayList;
import java.util.List;

/** 技能知识点新建/修改请求。 */
public class KnowledgePointSaveRequest {

    private String skillPointCode;
    private String moduleId;
    private String name;
    private String abilityGoal;
    private List<String> tagIds = new ArrayList<String>();
    private String version;

    public String getSkillPointCode() { return skillPointCode; }
    public void setSkillPointCode(String skillPointCode) { this.skillPointCode = skillPointCode; }

    public String getModuleId() { return moduleId; }
    public void setModuleId(String moduleId) { this.moduleId = moduleId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getAbilityGoal() { return abilityGoal; }
    public void setAbilityGoal(String abilityGoal) { this.abilityGoal = abilityGoal; }

    public List<String> getTagIds() { return tagIds; }
    public void setTagIds(List<String> tagIds) { this.tagIds = tagIds; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
}
