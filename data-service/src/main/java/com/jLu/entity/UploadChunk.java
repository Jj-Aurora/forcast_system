package com.jLu.entity;

// Implements: [REQ-04][AC-47] tasks.md T064 — db-design.md#ENTITY-08 upload_chunk
// UNIQUE(session_id, chunk_no) 承载断点续传与幂等重试语义（plan.md#5.3 分片表）
public class UploadChunk {

    private Long id;
    private Long sessionId;
    private Integer chunkNo;
    private String checksum;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getSessionId() { return sessionId; }
    public void setSessionId(Long sessionId) { this.sessionId = sessionId; }

    public Integer getChunkNo() { return chunkNo; }
    public void setChunkNo(Integer chunkNo) { this.chunkNo = chunkNo; }

    public String getChecksum() { return checksum; }
    public void setChecksum(String checksum) { this.checksum = checksum; }
}
