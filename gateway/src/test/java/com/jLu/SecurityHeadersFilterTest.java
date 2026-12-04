package com.jLu;

// Implements: [REQ-02] tasks.md T014 — plan.md#4.4 应用安全：安全响应头
// （X-Content-Type-Options: nosniff、X-Frame-Options: DENY、Referrer-Policy: no-referrer）
import com.jLu.filter.SecurityHeadersFilter;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityHeadersFilterTest {

    private final SecurityHeadersFilter filter = new SecurityHeadersFilter();

    @Test
    void securityHeaders_shouldBeAddedToResponse_andChainContinues() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/test"));
        AtomicReference<ServerWebExchange> chained = new AtomicReference<>();

        filter.filter(exchange, capture(chained)).block();

        assertThat(chained.get()).as("安全头不得阻断业务链路").isNotNull();
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Content-Type-Options"))
                .as("plan.md#4.4 安全响应头：X-Content-Type-Options: nosniff").isEqualTo("nosniff");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Frame-Options"))
                .as("plan.md#4.4 安全响应头：X-Frame-Options: DENY").isEqualTo("DENY");
        assertThat(exchange.getResponse().getHeaders().getFirst("Referrer-Policy"))
                .as("plan.md#4.4 安全响应头：Referrer-Policy: no-referrer").isEqualTo("no-referrer");
    }

    @Test
    void securityHeaders_shouldBeOnErrorResponse_whenChainFails() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/test"));
        GatewayFilterChain failingChain = ex -> Mono.error(new IllegalStateException("boom"));

        assertThatThrownBy(() -> filter.filter(exchange, failingChain).block())
                .isInstanceOf(IllegalStateException.class);

        assertThat(exchange.getResponse().getHeaders().getFirst("X-Content-Type-Options"))
                .as("错误响应同样必须携带安全头").isEqualTo("nosniff");
    }

    private static GatewayFilterChain capture(AtomicReference<ServerWebExchange> target) {
        return ex -> {
            target.set(ex);
            return Mono.empty();
        };
    }
}
