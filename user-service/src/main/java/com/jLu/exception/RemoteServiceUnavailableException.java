package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 下游服务不可用 → 503（携带 requestId 与服务标识，不伪装空结果）
/** 下游服务不可用，映射 503，保留下游服务标识（plan.md#1.6）。 */
public class RemoteServiceUnavailableException extends RuntimeException {

    private final String downstreamService;

    public RemoteServiceUnavailableException(String downstreamService, String message) {
        super(message);
        this.downstreamService = downstreamService;
    }

    public String getDownstreamService() {
        return downstreamService;
    }
}
