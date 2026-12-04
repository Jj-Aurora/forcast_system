package com.jLu.filter;

// Implements: [ARCH-ADR-04] tasks.md T006 — plan.md#4.3 网关生成/透传 X-Request-Id，写入 MDC，错误响应携带同一 ID
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** 请求 ID 过滤器：全链路统一 X-Request-Id（缺失时生成，存在时原样透传）。 */
@Component
public class RequestIdFilter implements GlobalFilter, Ordered {

    static final String REQUEST_ID_HEADER = "X-Request-Id";
    static final String REQUEST_ID_MDC_KEY = "requestId";

    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String requestId = resolveRequestId(exchange.getRequest());
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> headers.set(REQUEST_ID_HEADER, requestId))
                .build();
        // 响应头在链路执行前写入，保证错误响应同样携带同一 requestId（plan.md#4.3）
        exchange.getResponse().getHeaders().set(REQUEST_ID_HEADER, requestId);
        MDC.put(REQUEST_ID_MDC_KEY, requestId);
        log.debug("网关请求开始 requestId={} path={}", requestId, request.getPath().value());
        return chain.filter(exchange.mutate().request(request).build())
                .doFinally(signalType -> MDC.remove(REQUEST_ID_MDC_KEY));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    private static String resolveRequestId(ServerHttpRequest request) {
        String incoming = request.getHeaders().getFirst(REQUEST_ID_HEADER);
        if (incoming != null && !incoming.trim().isEmpty()) {
            return incoming.trim();
        }
        return UUID.randomUUID().toString();
    }
}
