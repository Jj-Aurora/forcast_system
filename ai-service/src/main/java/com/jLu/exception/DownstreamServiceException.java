package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 AI 上游同步调用失败 → 502（不得返回伪成功）
/** AI 上游等远程同步调用失败，映射 502，保留下游服务标识（plan.md#1.6）。 */
public class DownstreamServiceException extends RuntimeException {

    private final String downstreamService;

    public DownstreamServiceException(String downstreamService, String message) {
        super(message);
        this.downstreamService = downstreamService;
    }

    public String getDownstreamService() {
        return downstreamService;
    }
}
