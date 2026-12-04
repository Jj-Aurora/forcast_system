package com.jLu.dto;

// Implements: [REQ-24][AC-30] tasks.md T138 — 建议生成任务视图（202 AI 任务，plan.md#3.3）
// 任务状态机（db-design.md#ENTITY-29 task_status）：RUNNING/SUCCEEDED/FAILED；
// ID 字符串序列化（plan.md#3.5）。
public class SuggestionGenerationView {

    private String batchId;
    private String batchCode;
    private String taskStatus;
    private int suggestionCount;

    public String getBatchId() {
        return batchId;
    }

    public void setBatchId(String batchId) {
        this.batchId = batchId;
    }

    public String getBatchCode() {
        return batchCode;
    }

    public void setBatchCode(String batchCode) {
        this.batchCode = batchCode;
    }

    public String getTaskStatus() {
        return taskStatus;
    }

    public void setTaskStatus(String taskStatus) {
        this.taskStatus = taskStatus;
    }

    public int getSuggestionCount() {
        return suggestionCount;
    }

    public void setSuggestionCount(int suggestionCount) {
        this.suggestionCount = suggestionCount;
    }
}
