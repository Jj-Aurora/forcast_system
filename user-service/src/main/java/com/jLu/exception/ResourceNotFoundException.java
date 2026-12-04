package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 对象不存在或不可见 → 404
/** 对象不存在或不可见，映射 404。 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
