package com.jLu.dto;

// Implements: [REQ-18] tasks.md T090 — POST /internal/ai/skill-extractions 请求信封 {jobs}
public class SkillExtractionRequest {

    private java.util.List<AiJobInput> jobs;

    public SkillExtractionRequest() {
    }

    public SkillExtractionRequest(java.util.List<AiJobInput> jobs) {
        this.jobs = jobs;
    }

    public java.util.List<AiJobInput> getJobs() { return jobs; }
    public void setJobs(java.util.List<AiJobInput> jobs) { this.jobs = jobs; }
}
