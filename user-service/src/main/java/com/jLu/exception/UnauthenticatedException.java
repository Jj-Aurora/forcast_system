package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 未登录/令牌失效 → 401
/** 未登录或令牌失效，映射 401。 */
public class UnauthenticatedException extends RuntimeException {

    public UnauthenticatedException(String message) {
        super(message);
    }
}
