package com.jLu.dto;

// Implements: [REQ-24][AC-30] tasks.md T138 — AI 建议响应项（POST /internal/ai/adjustment-suggestions）
// 契约：contracts/internal-ai-adjustment-suggestions.sample.json（字段同形，样例为类型唯一事实来源）：
//   recommendedType 三类中文、recommendedTypeCode 组码（落 major_adjustment_suggestion.recommended_type）、
//   level HIGH|MEDIUM|LOW（落 priority）、title/desc/accordingTo 依据（落 basis_source 与快照 snapshot_json）。
import java.util.ArrayList;
import java.util.List;

public class AdjustmentSuggestionItem {

    private String recommendedType;
    private String recommendedTypeCode;
    private String level;
    private String title;
    private String desc;
    private List<String> accordingTo = new ArrayList<String>();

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
}
