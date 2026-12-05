package com.jLu.support;

// Implements: [REQ-01][REQ-02] tasks.md T401/T405 测试基建 — 经网关外部 HTTP 端口发请求（plan.md#3.7 前端只访问网关），
// 断言网关对外响应；X-Request-Id 由调用方显式给出以便断言错误体 requestId 一致（plan.md#4.3）。
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.LinkedHashMap;
import java.util.Map;

/** 网关外部端口 HTTP 客户端（Java 8）：返回状态/响应头/响应体供严格断言。 */
public final class GatewayClient {

    private final WebTestClient client;

    public GatewayClient(WebTestClient client) {
        this.client = client;
    }

    public Result get(String path, String token, String requestId, Map<String, String> extraHeaders) {
        return exchange("GET", path, token, requestId, null, extraHeaders);
    }

    public Result post(String path, String token, String requestId, String jsonBody, Map<String, String> extraHeaders) {
        return exchange("POST", path, token, requestId, jsonBody, extraHeaders);
    }

    public Result put(String path, String token, String requestId, String jsonBody, Map<String, String> extraHeaders) {
        return exchange("PUT", path, token, requestId, jsonBody, extraHeaders);
    }

    public Result exchange(String method, String path, String token, String requestId, String jsonBody,
                           Map<String, String> extraHeaders) {
        WebTestClient.RequestBodySpec request = client.method(HttpMethod.valueOf(method)).uri(path)
                .header("X-Request-Id", requestId);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        Map<String, String> headers = extraHeaders == null ? new LinkedHashMap<String, String>() : extraHeaders;
        for (Map.Entry<String, String> header : headers.entrySet()) {
            request.header(header.getKey(), header.getValue());
        }
        if (jsonBody != null) {
            request.contentType(MediaType.APPLICATION_JSON).bodyValue(jsonBody);
        }
        EntityExchangeResult<String> result = request.exchange().expectBody(String.class).returnResult();
        return new Result(result);
    }

    /** 网关响应（失败显式：状态/体一律公开给断言，不做宽松匹配）。 */
    public static final class Result {

        private final EntityExchangeResult<String> result;

        private Result(EntityExchangeResult<String> result) {
            this.result = result;
        }

        public int status() {
            return result.getStatus() == null ? -1 : result.getStatus().value();
        }

        public String body() {
            return result.getResponseBody() == null ? "" : result.getResponseBody();
        }

        public String header(String name) {
            return result.getResponseHeaders().getFirst(name);
        }
    }
}
