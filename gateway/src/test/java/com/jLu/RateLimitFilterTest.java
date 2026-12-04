package com.jLu;

// Implements: [REQ-02] tasks.md T013 — plan.md#3.6 请求超过限流阈值 → 429；携带 Retry-After
// （用户裁决 2026-11-30 补录），稳定错误码 RATE_LIMITED（plan.md#3.6 稳定错误码清单）；
// 网关内存限流（plan.md#2.1 限流基础配置），不写 Redis、不污染 plan.md#4.2 四个键空间。
import com.jLu.filter.RateLimitFilter;
import com.jLu.filter.RequestIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    @Test
    void requestsBeyondThreshold_shouldReject429_withRateLimitedCodeAndRetryAfter() {
        // 回填速率=1/秒：测试窗口内（毫秒级）无回填，断言确定；突发容量=2 即阈值边界
        RateLimitFilter filter = new RateLimitFilter(1, 2);
        AtomicInteger passed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        for (int i = 0; i < 5; i++) {
            MockServerWebExchange exchange = exchangeFrom("10.0.0.1");
            AtomicReference<ServerWebExchange> chained = new AtomicReference<>();
            filter.filter(exchange, capture(chained)).block();
            if (chained.get() != null) {
                passed.incrementAndGet();
                continue;
            }
            rejected.incrementAndGet();
            assertThat(exchange.getResponse().getStatusCode())
                    .as("第 %d 个请求超过限流阈值必须 429（plan.md#3.6）", i + 1)
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(exchange.getResponse().getBodyAsString().block())
                    .as("错误响应必须携带稳定错误码 RATE_LIMITED（plan.md#3.6 稳定错误码清单）")
                    .contains("\"code\":\"RATE_LIMITED\"");
            String retryAfter = exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
            assertThat(retryAfter)
                    .as("429 必须携带 Retry-After（plan.md#3.6）")
                    .isNotBlank();
            assertThat(Long.parseLong(retryAfter)).isGreaterThanOrEqualTo(1L);
        }

        assertThat(passed.get()).as("突发容量=2，阈值内请求必须放行").isEqualTo(2);
        assertThat(rejected.get()).as("超出阈值的请求必须被拒绝（plan.md#3.6）").isEqualTo(3);
    }

    @Test
    void limit_shouldBeIsolatedPerClient() {
        // plan.md#2.1 限流基础配置：阈值按客户端隔离，单客户端耗尽不影响其他客户端
        RateLimitFilter filter = new RateLimitFilter(1, 1);

        assertThat(passed(filter, "10.0.0.1")).as("客户端 A 首个请求在阈值内").isTrue();
        assertThat(passed(filter, "10.0.0.1")).as("客户端 A 超阈值请求必须被拒绝").isFalse();
        assertThat(passed(filter, "10.0.0.2")).as("客户端 B 不受客户端 A 耗尽影响").isTrue();
    }

    @Test
    void rateLimitFilter_shouldRunAfterRequestIdFilter() {
        assertThat(new RateLimitFilter(1, 1).getOrder())
                .as("限流必须在请求 ID 建立之后执行，429 错误响应携带同一 requestId（plan.md#4.3）")
                .isGreaterThan(new RequestIdFilter().getOrder());
    }

    private static boolean passed(RateLimitFilter filter, String clientIp) {
        MockServerWebExchange exchange = exchangeFrom(clientIp);
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();
        filter.filter(exchange, capture(chained)).block();
        return chained.get() != null;
    }

    private static MockServerWebExchange exchangeFrom(String clientIp) {
        return MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/imports/upload-sessions")
                        .remoteAddress(new InetSocketAddress(clientIp, 51000))
                        .build());
    }

    private static GatewayFilterChain capture(AtomicReference<ServerWebExchange> target) {
        return ex -> {
            target.set(ex);
            return Mono.empty();
        };
    }
}
