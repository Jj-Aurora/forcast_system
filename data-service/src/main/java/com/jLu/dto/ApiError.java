package com.jLu.dto;

// Implements: [REQ-01][AC-02] tasks.md T004 — plan.md#3.5 ApiError 契约（code/message/requestId/service/details）
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一错误响应体。
 * 结构与 {@code contracts/api-error.sample.json} 契约样例一致；details 为空时不出现在响应中。
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public class ApiError {

    /** 稳定错误码（plan.md#3.6），不得随实现漂移。 */
    private String code;
    private String message;
    private String requestId;
    /** 网关或下游服务标识，不含内部地址/堆栈。 */
    private String service;
    private List<Detail> details = new ArrayList<>();

    public ApiError() {
    }

    public ApiError(String code, String message, String requestId, String service) {
        this.code = code;
        this.message = message;
        this.requestId = requestId;
        this.service = service;
    }

    public ApiError addDetail(String field, String reason) {
        this.details.add(new Detail(field, reason));
        return this;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getService() {
        return service;
    }

    public void setService(String service) {
        this.service = service;
    }

    public List<Detail> getDetails() {
        return details;
    }

    public void setDetails(List<Detail> details) {
        this.details = details;
    }

    /** 字段级错误明细（field 可选、reason 必填，plan.md#3.5）。 */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public static class Detail {

        private String field;
        private String reason;

        public Detail() {
        }

        public Detail(String field, String reason) {
            this.field = field;
            this.reason = reason;
        }

        public String getField() {
            return field;
        }

        public void setField(String field) {
            this.field = field;
        }

        public String getReason() {
            return reason;
        }

        public void setReason(String reason) {
            this.reason = reason;
        }
    }
}
