package com.jLu.exception;

// Implements: [REQ-01] [AC-02] tasks.md T406-⑧ — plan.md#3.5 ApiError 契约体、plan.md#3.6 稳定错误码
// 与网关 com.jLu.filter.ApiErrors 同构：控制器/过滤器局部错误体统一投影为契约字段
// （code/message/requestId/service，details 空时省略），取代非契约 {"error":msg}
// 契约样例：contracts/api-error.sample.json
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.MDC;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 控制器/过滤器局部错误体工厂（ApiError 契约投影）。 */
public final class ApiErrors {

    /** 服务标识（plan.md#3.5 service）：与 application.yml spring.application.name 同值。 */
    static final String SERVICE = "user-service";
    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String REQUEST_ID_MDC_KEY = "requestId";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ApiErrors() {
    }

    /** 按状态码构造契约错误体（plan.md#3.5：code/message/requestId/service）。 */
    public static Map<String, Object> of(int status, String message) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("code", codeForStatus(status));
        body.put("message", message);
        body.put("requestId", resolveRequestId());
        body.put("service", SERVICE);
        return body;
    }

    /** 将契约错误体写入响应（过滤器场景，如 AuthFilter 401）。 */
    public static void write(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(MAPPER.writeValueAsString(of(status, message)));
    }

    /** plan.md#3.6 稳定错误码清单按状态码映射（状态码语义不得漂移）。 */
    public static String codeForStatus(int status) {
        switch (status) {
            case 400: return "INVALID_ARGUMENT";
            case 401: return "UNAUTHENTICATED";
            case 403: return "FORBIDDEN";
            case 404: return "NOT_FOUND";
            case 409: return "CONFLICT";
            case 413: return "PAYLOAD_TOO_LARGE";
            case 415: return "UNSUPPORTED_MEDIA_TYPE";
            case 422: return "UNPROCESSABLE";
            case 429: return "RATE_LIMITED";
            case 502: return "BAD_GATEWAY";
            case 503: return "SERVICE_UNAVAILABLE";
            default: return "INTERNAL_ERROR";
        }
    }

    /** 请求 ID 与 GlobalExceptionHandler 同规则（MDC → 请求头 → 生成）。 */
    private static String resolveRequestId() {
        String fromMdc = MDC.get(REQUEST_ID_MDC_KEY);
        if (fromMdc != null && !fromMdc.trim().isEmpty()) {
            return fromMdc.trim();
        }
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes) {
            String header = ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes())
                .getRequest().getHeader(REQUEST_ID_HEADER);
            if (header != null && !header.trim().isEmpty()) {
                return header.trim();
            }
        }
        return UUID.randomUUID().toString();
    }
}
