package com.jLu.dto;

// Implements: [REQ-22][AC-28][INV-06] tasks.md T131/T132 — 技能知识点视图（plan.md#3.3 GET /courses/{id}/knowledge-points）
// db-design.md#ENTITY-22：技能点编码、所属模块、知识技能点名称（name 单字段，不拆分）、能力目标、
// 新增标记 is_new（AC-34）；关联技能标签以独立 tagIds ID 列表表达（AC-28/INV-06 知识点与标签为
// 不同对象可追溯，经 knowledge_point_tag_rel N:M，本视图不合并进名称）；
// version=行内容指纹版本令牌（自裁，ENTITY-22 无 version 列）；ID/时间戳 String 序列化。
import java.util.ArrayList;
import java.util.List;

/** 技能知识点视图。 */
public class KnowledgePointView {

    private String id;
    private String moduleId;
    private String skillPointCode;
    private String name;
    private String abilityGoal;
    private List<String> tagIds = new ArrayList<String>();
    private boolean isNew;
    private String version;
    private String createdAt;
    private String updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getModuleId() { return moduleId; }
    public void setModuleId(String moduleId) { this.moduleId = moduleId; }

    public String getSkillPointCode() { return skillPointCode; }
    public void setSkillPointCode(String skillPointCode) { this.skillPointCode = skillPointCode; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getAbilityGoal() { return abilityGoal; }
    public void setAbilityGoal(String abilityGoal) { this.abilityGoal = abilityGoal; }

    public List<String> getTagIds() { return tagIds; }
    public void setTagIds(List<String> tagIds) { this.tagIds = tagIds; }

    public boolean getIsNew() { return isNew; }
    public void setIsNew(boolean isNew) { this.isNew = isNew; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
