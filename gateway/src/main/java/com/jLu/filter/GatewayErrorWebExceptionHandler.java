package com.jLu.filter;

// Implements: [REQ-02] [AC-02] tasks.md T405 — plan.md#3.6“下游服务不可用 | 503；携带 requestId 与服务标识，
// 不伪装空结果”行、plan.md#1.6 显式失败：下游连接失败/路由不可达/下游超时 → 503 + ApiError 契约体
// （contracts/api-error.sample.json），requestId=链路 X-Request-Id（plan.md#4.3）；
// 其余异常不吞不改写，原样交回 Spring Boot 默认错误处理，401/403/404 等既有状态码语义不漂移（plan.md#3.6）。
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.NotFoundException;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.URI;

/** 下游不可用错误投影：网关无法转发到下游时显式 503 ApiError，不返回白标 500、不伪装空结果（plan.md#3.6）。 */
@Component
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler, Ordered {

    /** 先于 Spring Boot 默认 ErrorWebExceptionHandler（-1）接管下游不可用；其余异常交回默认处理（语义不漂移）。 */
    private static final int ORDER = -2;

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (!isDownstreamUnavailable(ex)) {
            return Mono.error(ex);
        }
        String service = resolveTargetService(exchange);
        String requestId = exchange.getResponse().getHeaders().getFirst(RequestIdFilter.REQUEST_ID_HEADER);
        // 失败显式：完整异常只入日志，响应体不暴露连接内部信息（plan.md#3.6 500 行约束同样适用）
        log.warn("下游转发失败，显式投影 503 ApiError（plan.md#3.6）service={} requestId={}", service, requestId, ex);
        return ApiErrors.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "下游服务 " + service + " 不可达或超时", service);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    /** plan.md#3.6 下游不可用语义：连接失败、下游超时、连接提前关闭、路由不可达（lb 无可用实例 → 503）。 */
    private static boolean isDownstreamUnavailable(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof ConnectException
                    || t instanceof java.util.concurrent.TimeoutException
                    || t instanceof io.netty.handler.timeout.TimeoutException
                    || t instanceof reactor.netty.http.client.PrematureCloseException
                    || (t instanceof NotFoundException
                            && ((NotFoundException) t).getStatus() == HttpStatus.SERVICE_UNAVAILABLE)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /** 目标服务标识（plan.md#3.6）：路由 lb://<服务> 取服务名；直连替身（测试接缝）取网关自身。 */
    private static String resolveTargetService(ServerWebExchange exchange) {
        Object route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        if (route instanceof Route) {
            URI uri = ((Route) route).getUri();
            if (uri != null && "lb".equalsIgnoreCase(uri.getScheme())) {
                return uri.getHost();
            }
        }
        return ApiErrors.SERVICE;
    }
}
