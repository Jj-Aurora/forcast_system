package com.jLu.dto;

// Implements: [REQ-04][REQ-05] tasks.md T063/T069 — plan.md#3.5 ImportTaskView 契约
// （id、taskCode、fileName、importerName、createdAt/pendingAt/completedAt、importStatus、taggingStatus、
//   exceptionReason、confirmation、version）；六态任务状态（plan.md#2.3）
// 契约样例：contracts/import-task-view.sample.json
public class ImportTaskView {

    private String id;
    private String taskCode;
    private String fileName;
    private String importerName;
    private String createdAt;
    private String pendingAt;
    private String completedAt;
    /** 六态：QUEUED | PENDING | PROCESSED | ANALYZING | COMPLETED | FAILED（plan.md#2.3） */
    private String importStatus;
    /** NOT_STARTED | PENDING | RUNNING | SUCCEEDED | FAILED（plan.md#3.5 TaggingTaskView 状态词表） */
    private String taggingStatus;
    private String exceptionReason;
    private ImportConfirmationData confirmation;
    private int version;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getImporterName() { return importerName; }
    public void setImporterName(String importerName) { this.importerName = importerName; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getPendingAt() { return pendingAt; }
    public void setPendingAt(String pendingAt) { this.pendingAt = pendingAt; }

    public String getCompletedAt() { return completedAt; }
    public void setCompletedAt(String completedAt) { this.completedAt = completedAt; }

    public String getImportStatus() { return importStatus; }
    public void setImportStatus(String importStatus) { this.importStatus = importStatus; }

    public String getTaggingStatus() { return taggingStatus; }
    public void setTaggingStatus(String taggingStatus) { this.taggingStatus = taggingStatus; }

    public String getExceptionReason() { return exceptionReason; }
    public void setExceptionReason(String exceptionReason) { this.exceptionReason = exceptionReason; }

    public ImportConfirmationData getConfirmation() { return confirmation; }
    public void setConfirmation(ImportConfirmationData confirmation) { this.confirmation = confirmation; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
}
