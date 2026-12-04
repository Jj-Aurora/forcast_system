package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 状态迁移、版本冲突、重复提交 → 409
/** 状态迁移、版本冲突或重复提交，映射 409。 */
public class StateConflictException extends RuntimeException {

    public StateConflictException(String message) {
        super(message);
    }
}
