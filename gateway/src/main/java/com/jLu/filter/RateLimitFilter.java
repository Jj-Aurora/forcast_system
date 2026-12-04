package com.jLu.filter;

// Implements: [REQ-02] tasks.md T014 — plan.md#3.6 请求超过限流阈值 → 429；携带 Retry-After
// （用户裁决 2026-11-30 补录），稳定错误码 RATE_LIMITED（plan.md#3.6 稳定错误码清单）；
// 网关内存限流（plan.md#2.1 限流基础配置），不写 Redis、不污染 plan.md#4.2 四个键空间。
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 网关内存限流：按客户端令牌桶限流，超阈值返回 429 + Retry-After + 稳定错误码 RATE_LIMITED（plan.md#3.6）。 */
@Component
public class RateLimitFilter implements GlobalFilter, Ordered {

    private final double requestsPerSecond;
    private final double burst;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(
            @Value("${gateway.rate-limit.requests-per-second:20}") double requestsPerSecond,
            @Value("${gateway.rate-limit.burst:40}") double burst) {
        if (requestsPerSecond <= 0 || burst <= 0) {
            throw new IllegalArgumentException("限流阈值必须为正数（gateway.rate-limit.*）");
        }
        this.requestsPerSecond = requestsPerSecond;
        this.burst = burst;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Bucket bucket = buckets.computeIfAbsent(clientKey(exchange.getRequest()), key -> new Bucket(burst));
        long retryAfterSeconds = bucket.tryConsume(requestsPerSecond);
        if (retryAfterSeconds == 0) {
            return chain.filter(exchange);
        }
        // plan.md#3.6：请求超过限流阈值 → 429；携带 Retry-After 与稳定错误码 RATE_LIMITED
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        return ApiErrors.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "请求超过限流阈值，请稍后重试");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }

    private static String clientKey(ServerHttpRequest request) {
        InetSocketAddress remote = request.getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    /** 单客户端令牌桶：容量=突发阈值，按 requestsPerSecond 匀速回填。 */
    private static final class Bucket {

        private final double capacity;
        private double tokens;
        private long lastRefillNanos;

        private Bucket(double capacity) {
            this.capacity = capacity;
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
        }

        private synchronized long tryConsume(double requestsPerSecond) {
            long now = System.nanoTime();
            tokens = Math.min(capacity, tokens + (now - lastRefillNanos) / 1_000_000_000d * requestsPerSecond);
            lastRefillNanos = now;
            if (tokens >= 1d) {
                tokens -= 1d;
                return 0L;
            }
            return Math.max(1L, (long) Math.ceil((1d - tokens) / requestsPerSecond));
        }
    }
}
