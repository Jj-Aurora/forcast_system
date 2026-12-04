package com.jLu.dto;

// Implements: [REQ-24] tasks.md T137 — 专业调整建议生成请求
// spec.md#REQ-24：建议生成参数=目标课程体系（学年+版本号，以 curriculumId 定位并落
//   major_suggestion_batch.curriculum_id）+分析依据周期（可多个季度合并分析，如 "2026 Q1-Q2"）
//   +建议范围（专业方向/课程内容/知识技能点，可多选）+补充说明。
// plan.md#3.3 核心 Request：importId（来源导入批次，落 major_adjustment_suggestion.source_import_id，
//   逻辑引用 data_db.import_task.id，INV-11）、目标课程体系、分析依据周期、建议范围、补充说明。
import java.util.ArrayList;
import java.util.List;

public class SuggestionGenerationRequest {

    private Long curriculumId;
    private Long importId;
    private String analysisPeriod;
    private List<String> recommendedTypes = new ArrayList<String>();
    private String notes;

    public Long getCurriculumId() {
        return curriculumId;
    }

    public void setCurriculumId(Long curriculumId) {
        this.curriculumId = curriculumId;
    }

    public Long getImportId() {
        return importId;
    }

    public void setImportId(Long importId) {
        this.importId = importId;
    }

    public String getAnalysisPeriod() {
        return analysisPeriod;
    }

    public void setAnalysisPeriod(String analysisPeriod) {
        this.analysisPeriod = analysisPeriod;
    }

    public List<String> getRecommendedTypes() {
        return recommendedTypes;
    }

    public void setRecommendedTypes(List<String> recommendedTypes) {
        this.recommendedTypes = recommendedTypes;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }
}
