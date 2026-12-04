package com.jLu.dto;

// Implements: [REQ-27][AC-13] tasks.md T125 — plan.md#3.4 课程服务 /internal/course-coverage 请求
// 请求指定标准标签集合（可选课程体系），返回课程覆盖快照与数据充分性（不暴露数据库）。
import java.util.ArrayList;
import java.util.List;

/** 课程覆盖快照请求（plan.md#3.4 内部 API）。 */
public class CourseCoverageRequest {

    private List<String> standardTagIds = new ArrayList<String>();
    private Long curriculumId;

    public List<String> getStandardTagIds() { return standardTagIds; }
    public void setStandardTagIds(List<String> standardTagIds) { this.standardTagIds = standardTagIds; }

    public Long getCurriculumId() { return curriculumId; }
    public void setCurriculumId(Long curriculumId) { this.curriculumId = curriculumId; }
}
