package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 功能或数据范围越权 → 403（不得降级为空列表）
/** 功能或数据范围越权，映射 403。 */
public class ForbiddenOperationException extends RuntimeException {

    public ForbiddenOperationException(String message) {
        super(message);
    }
}
