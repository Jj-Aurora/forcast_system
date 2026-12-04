package com.jLu.dto;

// Implements: [REQ-04][AC-47] tasks.md T063 — plan.md#3.5 ImportUploadSessionView 契约
// 契约样例：contracts/import-upload-session.sample.json
import java.util.ArrayList;
import java.util.List;

public class ImportUploadSessionView {

    private String uploadId;
    private String fileName;
    private long fileSize;
    private long chunkSize;
    private int totalChunks;
    private List<Integer> uploadedChunkIndexes = new ArrayList<>();
    private String taskId;

    public String getUploadId() { return uploadId; }
    public void setUploadId(String uploadId) { this.uploadId = uploadId; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public long getChunkSize() { return chunkSize; }
    public void setChunkSize(long chunkSize) { this.chunkSize = chunkSize; }

    public int getTotalChunks() { return totalChunks; }
    public void setTotalChunks(int totalChunks) { this.totalChunks = totalChunks; }

    public List<Integer> getUploadedChunkIndexes() { return uploadedChunkIndexes; }
    public void setUploadedChunkIndexes(List<Integer> uploadedChunkIndexes) {
        this.uploadedChunkIndexes = uploadedChunkIndexes;
    }

    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
}
