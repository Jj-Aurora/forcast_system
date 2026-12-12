package com.jLu.dto;

// Implements: [REQ-24][AC-30] tasks.md T138 — AI 建议响应项（POST /internal/ai/adjustment-suggestions）
// 契约：contracts/internal-ai-adjustment-suggestions.sample.json（字段同形，样例为类型唯一事实来源）：
//   recommendedType 三类中文、recommendedTypeCode 组码（落 major_adjustment_suggestion.recommended_type）、
//   level HIGH|MEDIUM|LOW（落 priority）、title/desc/accordingTo 依据（落 basis_source 与快照 snapshot_json）。
// changeItems 变更明细（2026-12-12 裁决方案 A：AI 直出变更载荷，落 major_suggestion_item，
//   targetId 空=新增/非空=修改，plan.md#3.4 2026-12-12 修订）。
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AdjustmentSuggestionItem {

    private String recommendedType;
    private String recommendedTypeCode;
    private String level;
    private String title;
    private String desc;
    private List<String> accordingTo = new ArrayList<String>();
    /** 变更明细（允许空数组=无自动落地变更，采纳仅记录决策，plan.md#3.4）。 */
    private List<ChangeItem> changeItems = new ArrayList<ChangeItem>();

    public String getRecommendedType() {
        return recommendedType;
    }

    public void setRecommendedType(String recommendedType) {
        this.recommendedType = recommendedType;
    }

    public String getRecommendedTypeCode() {
        return recommendedTypeCode;
    }

    public void setRecommendedTypeCode(String recommendedTypeCode) {
        this.recommendedTypeCode = recommendedTypeCode;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDesc() {
        return desc;
    }

    public void setDesc(String desc) {
        this.desc = desc;
    }

    public List<String> getAccordingTo() {
        return accordingTo;
    }

    public void setAccordingTo(List<String> accordingTo) {
        this.accordingTo = accordingTo;
    }

    public List<ChangeItem> getChangeItems() {
        return changeItems;
    }

    public void setChangeItems(List<ChangeItem> changeItems) {
        this.changeItems = changeItems;
    }

    /** 变更明细元素（固定三字段 targetType/targetId/changePayload，plan.md#3.4 changeItems 规则）。 */
    public static class ChangeItem {
        /** 变更对象类型：CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT。 */
        private String targetType;
        /** 修改现有对象=输入清单 ID；新增对象=空字符串。 */
        private String targetId;
        /** 行字段变更载荷（INSERT 必填字段/UPDATE 合并字段，plan.md#3.4）。 */
        private Map<String, Object> changePayload;

        public String getTargetType() {
            return targetType;
        }

        public void setTargetType(String targetType) {
            this.targetType = targetType;
        }

        public String getTargetId() {
            return targetId;
        }

        public void setTargetId(String targetId) {
            this.targetId = targetId;
        }

        public Map<String, Object> getChangePayload() {
            return changePayload;
        }

        public void setChangePayload(Map<String, Object> changePayload) {
            this.changePayload = changePayload;
        }
    }
}
