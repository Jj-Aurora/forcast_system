package com.jLu.dto;

// Implements: [REQ-04] tasks.md T063 — plan.md#3.3 POST /imports/upload-sessions 请求体
// （fileName、fileSize、totalChunks、contentType）
public class UploadSessionCreateRequest {

    private String fileName;
    private long fileSize;
    private int totalChunks;
    private String contentType;

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public int getTotalChunks() { return totalChunks; }
    public void setTotalChunks(int totalChunks) { this.totalChunks = totalChunks; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
}
