package com.jLu.dto;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T136 — plan.md#3.4 专业调整建议生成提示词契约-落库衔接
// 响应元素：recommendedType 为 AI 词表三类之一（专业方向/课程内容/知识技能点，必带，一卡一范围）；
// recommendedTypeCode/level 为落库枚举翻译（plan.md#3.4：MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT、
// HIGH/MEDIUM/LOW），两套词表分列不混用；accordingTo 为建议依据（INV-11 可追溯）。
import java.util.ArrayList;
import java.util.List;

/** 专业调整建议元素（AI 生成，不保存成果，由调用方持久化，plan.md#2.1）。 */
public class AdjustmentSuggestionItem {

    /** 建议范围（AI 词表）：专业方向/课程内容/知识技能点，必带。 */
    private String recommendedType;
    /** 落库枚举（plan.md#3.4 落库衔接）：MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT。 */
    private String recommendedTypeCode;
    /** 优先级（落库枚举）：HIGH/MEDIUM/LOW（由中文"高优先级/中优先级/低优先级"翻译）。 */
    private String level;
    private String title;
    private String desc;
    private List<String> accordingTo = new ArrayList<String>();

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
}
