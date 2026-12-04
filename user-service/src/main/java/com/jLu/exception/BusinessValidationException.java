package com.jLu.exception;

// Implements: [REQ-01][AC-02] plan.md#3.6 业务字段/内容校验失败 → 422（明确字段、行号和原因）
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 业务字段/内容校验失败，映射 422，携带字段级明细。 */
public class BusinessValidationException extends RuntimeException {

    private final List<Detail> details = new ArrayList<>();

    public BusinessValidationException(String message) {
        super(message);
    }

    public BusinessValidationException addDetail(String field, String reason) {
        details.add(new Detail(field, reason));
        return this;
    }

    public List<Detail> getDetails() {
        return Collections.unmodifiableList(details);
    }

    /** 字段级校验失败明细。 */
    public static class Detail {

        private final String field;
        private final String reason;

        public Detail(String field, String reason) {
            this.field = field;
            this.reason = reason;
        }

        public String getField() {
            return field;
        }

        public String getReason() {
            return reason;
        }
    }
}
