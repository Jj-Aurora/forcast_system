package com.jLu.filter;

// Implements: [REQ-01] tasks.md T004/T014 — plan.md#3.5 ApiError 契约在网关侧的错误投影、
// plan.md#3.6 状态码与稳定错误码清单；错误响应携带同一 requestId（plan.md#4.3）
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Map;

/** 网关错误响应投影：统一 ApiError 结构（code/message/requestId/service），稳定错误码见 plan.md#3.6。 */
final class ApiErrors {

    static final String SERVICE = "gateway";

    private static final ObjectMapper JSON = new ObjectMapper();

    private ApiErrors() {
    }

    static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        return write(exchange, status, code, message, SERVICE);
    }

    static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code, String message, String service) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        String requestId = response.getHeaders().getFirst(RequestIdFilter.REQUEST_ID_HEADER);
        if (requestId != null) {
            body.put("requestId", requestId);
        }
        body.put("service", service);
        try {
            DataBuffer buffer = response.bufferFactory().wrap(JSON.writeValueAsBytes(body));
            return response.writeWith(Mono.just(buffer));
        } catch (JsonProcessingException e) {
            return Mono.error(new IllegalStateException("ApiError 响应序列化失败", e));
        }
    }
}
