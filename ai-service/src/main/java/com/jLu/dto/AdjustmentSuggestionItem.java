package com.jLu.dto;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T136 — plan.md#3.4 专业调整建议生成提示词契约-落库衔接
// 响应元素：recommendedType 为 AI 词表三类之一（专业方向/课程内容/知识技能点，必带，一卡一范围）；
// recommendedTypeCode/level 为落库枚举翻译（plan.md#3.4：MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT、
// HIGH/MEDIUM/LOW），两套词表分列不混用；accordingTo 为建议依据（INV-11 可追溯）；
// changeItems 变更明细（2026-12-12 裁决方案 A：AI 直出变更载荷，落 major_suggestion_item，
// targetId 空=新增（回放置 is_new=1）、非空=修改合并字段，plan.md#3.4 2026-12-12 修订）。
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 专业调整建议元素（AI 生成，不保存成果，由调用方持久化，plan.md#2.1）。 */
public class AdjustmentSuggestionItem {

    /** 变更明细元素（固定三字段 targetType/targetId/changePayload，plan.md#3.4 changeItems 规则）。 */
    public static class ChangeItem {
        /** 变更对象类型：CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT。 */
        private String targetType;
        /** 修改现有对象=输入清单 ID；新增对象=空字符串。 */
        private String targetId;
        /** 行字段变更载荷（INSERT 必填字段/UPDATE 合并字段，plan.md#3.4）。 */
        private Map<String, Object> changePayload;

        public String getTargetType() { return targetType; }
        public void setTargetType(String targetType) { this.targetType = targetType; }

        public String getTargetId() { return targetId; }
        public void setTargetId(String targetId) { this.targetId = targetId; }

        public Map<String, Object> getChangePayload() { return changePayload; }
        public void setChangePayload(Map<String, Object> changePayload) { this.changePayload = changePayload; }
    }

    /** 建议范围（AI 词表）：专业方向/课程内容/知识技能点，必带。 */
    private String recommendedType;
    /** 落库枚举（plan.md#3.4 落库衔接）：MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT。 */
    private String recommendedTypeCode;
    /** 优先级（落库枚举）：HIGH/MEDIUM/LOW（由中文"高优先级/中优先级/低优先级"翻译）。 */
    private String level;
    private String title;
    private String desc;
    private List<String> accordingTo = new ArrayList<String>();
    /** 变更明细（允许空数组=无自动落地变更，采纳仅记录决策，plan.md#3.4）。 */
    private List<ChangeItem> changeItems = new ArrayList<ChangeItem>();

    public String getRecommendedType() { return recommendedType; }
    public void setRecommendedType(String recommendedType) { this.recommendedType = recommendedType; }

    public String getRecommendedTypeCode() { return recommendedTypeCode; }
    public void setRecommendedTypeCode(String recommendedTypeCode) { this.recommendedTypeCode = recommendedTypeCode; }

    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDesc() { return desc; }
    public void setDesc(String desc) { this.desc = desc; }

    public List<String> getAccordingTo() { return accordingTo; }
    public void setAccordingTo(List<String> accordingTo) { this.accordingTo = accordingTo; }

    public List<ChangeItem> getChangeItems() { return changeItems; }
    public void setChangeItems(List<ChangeItem> changeItems) { this.changeItems = changeItems; }
}
