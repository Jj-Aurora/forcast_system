package com.jLu;

// Implements: [ARCH-ADR-04] tasks.md T005 — plan.md#4.3 可观测性：网关生成/透传 X-Request-Id，
// 错误响应携带同一 ID，MDC 写入与清理。
import com.jLu.filter.RequestIdFilter;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestIdFilterTest {

    private static final String HEADER = "X-Request-Id";

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void requestId_shouldBeGeneratedAndEchoed_whenHeaderMissing() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/test"));
        AtomicReference<ServerWebExchange> chainedExchange = new AtomicReference<>();

        filter.filter(exchange, capture(chainedExchange)).block();

        String requestId = chainedExchange.get().getRequest().getHeaders().getFirst(HEADER);
        assertThat(requestId).as("缺失 X-Request-Id 时网关必须生成可追踪 ID（plan.md#4.3）").isNotBlank();
        assertThat(exchange.getResponse().getHeaders().getFirst(HEADER))
                .as("响应必须携带同一 requestId").isEqualTo(requestId);
    }

    @Test
    void requestId_shouldBePropagatedUnchanged_whenHeaderPresent() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/test").header(HEADER, "test-req-0002"));
        AtomicReference<ServerWebExchange> chainedExchange = new AtomicReference<>();

        filter.filter(exchange, capture(chainedExchange)).block();

        assertThat(chainedExchange.get().getRequest().getHeaders().getFirst(HEADER))
                .as("透传的 X-Request-Id 不得被改写").isEqualTo("test-req-0002");
        assertThat(exchange.getResponse().getHeaders().getFirst(HEADER)).isEqualTo("test-req-0002");
    }

    @Test
    void requestId_shouldBeOnErrorResponse_whenChainFails() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/test").header(HEADER, "test-req-0003"));
        GatewayFilterChain failingChain = ex -> Mono.error(new IllegalStateException("boom"));

        assertThatThrownBy(() -> filter.filter(exchange, failingChain).block())
                .isInstanceOf(IllegalStateException.class);

        assertThat(exchange.getResponse().getHeaders().getFirst(HEADER))
                .as("错误响应必须携带同一 requestId（plan.md#4.3）").isEqualTo("test-req-0003");
    }

    @Test
    void requestId_shouldBeInMdcDuringChain_andClearedAfter() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/test").header(HEADER, "test-req-0004"));
        AtomicReference<String> mdcDuringChain = new AtomicReference<>();

        filter.filter(exchange, ex -> {
            mdcDuringChain.set(MDC.get("requestId"));
            return Mono.empty();
        }).block();

        assertThat(mdcDuringChain.get()).isEqualTo("test-req-0004");
        assertThat(MDC.get("requestId")).as("请求结束后必须清理 MDC，避免串号").isNull();
    }

    private static GatewayFilterChain capture(AtomicReference<ServerWebExchange> target) {
        return ex -> {
            target.set(ex);
            return Mono.empty();
        };
    }
}
