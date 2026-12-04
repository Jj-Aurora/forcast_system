package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 远程调用故障
// Client 抛出含服务与 requestId 的异常（plan.md#4.1"远程调用故障"行、plan.md#4.3 错误响应携带同一 ID）；
// 失败显式：不吞错、不默认值、不降级（constitution 失败显式原则）。
// 服务名取自 Feign 目标（@FeignClient name，如 user-service/ai-service/course-service）；
// requestId 优先取透传的 X-Request-Id（config/AiFeignConfig），缺失时回退 MDC。
import com.jLu.config.LoggingConfig;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import feign.Request;
import feign.Response;
import feign.RetryableException;
import org.slf4j.MDC;

import java.util.Collection;

final class FeignFailureTranslator {

    private FeignFailureTranslator() {
    }

    /** 非 2xx 响应：503=下游服务不可用，其余=远程调用失败（plan.md#3.6 502/503 语义）。 */
    static RuntimeException httpError(String methodKey, Response response) {
        Request request = response.request();
        String service = serviceNameOf(request);
        String requestId = requestIdOf(request);
        String message = "下游调用失败：service=" + service + " endpoint=" + endpointOf(request)
                + " status=" + response.status() + " requestId=" + requestId;
        if (response.status() == 503) {
            return new RemoteServiceUnavailableException(service, message + "（下游服务不可用）");
        }
        return new DownstreamServiceException(service, message);
    }

    /** 传输故障（连接失败/读取超时，plan.md#4.1 超时按失败处理）：下游服务不可用语义。 */
    static RuntimeException transportError(RetryableException e) {
        Request request = e.hasRequest() ? e.request() : null;
        String service = serviceNameOf(request);
        String requestId = requestIdOf(request);
        return new RemoteServiceUnavailableException(service,
                "下游调用超时或连接失败：service=" + service + " endpoint=" + endpointOf(request)
                        + " requestId=" + requestId);
    }

    /** 响应结构非法（解析失败/类型不符，plan.md#3.6 显式失败）：远程调用失败语义。 */
    static RuntimeException decodeError(Response response, Exception cause) {
        Request request = response.request();
        String service = serviceNameOf(request);
        String requestId = requestIdOf(request);
        return new DownstreamServiceException(service,
                "下游响应结构非法：service=" + service + " endpoint=" + endpointOf(request)
                        + " status=" + response.status() + " requestId=" + requestId);
    }

    /** 下游服务名（Feign 目标名 = @FeignClient name）；无目标上下文时显式标注，不静默省略。 */
    private static String serviceNameOf(Request request) {
        if (request != null && request.requestTemplate() != null
                && request.requestTemplate().feignTarget() != null
                && request.requestTemplate().feignTarget().name() != null) {
            return request.requestTemplate().feignTarget().name();
        }
        return "未知下游服务";
    }

    /** 请求 ID：透传头优先（plan.md#4.3 下游 Client 继续透传），回退 MDC，缺失显式标注 "-"。 */
    private static String requestIdOf(Request request) {
        if (request != null) {
            Collection<String> ids = request.headers().get(LoggingConfig.REQUEST_ID_HEADER);
            if (ids != null && !ids.isEmpty()) {
                return ids.iterator().next();
            }
        }
        String fromMdc = MDC.get(LoggingConfig.REQUEST_ID_MDC_KEY);
        return fromMdc != null ? fromMdc : "-";
    }

    /** 端点=方法+路径（不携带内部主机地址，plan.md#4.3 日志脱敏口径）。 */
    private static String endpointOf(Request request) {
        if (request == null) {
            return "-";
        }
        return request.httpMethod().name() + " " + pathOf(request.url());
    }

    private static String pathOf(String url) {
        int authority = url.indexOf("://");
        int slash = url.indexOf('/', authority >= 0 ? authority + 3 : 0);
        return slash >= 0 ? url.substring(slash) : "/";
    }
}
