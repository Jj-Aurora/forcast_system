package com.jLu.config;

// Implements: [ARCH-ADR-04] tasks.md T006 — plan.md#4.3 requestId 写入 MDC、日志脱敏规则生效
import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 日志与请求 ID 配置：
 * 1. 请求 ID 过滤器——解析/生成 X-Request-Id，写入 MDC 并随响应透传；
 * 2. 日志脱敏转换器——logback-spring.xml 以 %maskedMsg 引用，密码/令牌/密钥不落日志，
 *    超长文本（如完整 JD）截断，不整段落盘。
 */
@Configuration
public class LoggingConfig {

    public static final String REQUEST_ID_MDC_KEY = "requestId";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String MASKED_MESSAGE_PATTERN_WORD = "maskedMsg";
    static final int MAX_LOG_MESSAGE_LENGTH = 500;

    private static final Pattern SENSITIVE_VALUE_PATTERN = Pattern.compile(
            "(?i)(\"?(?:password|passwd|token|secret|api[-_]?key|authorization)\"?\\s*[=:]\\s*)"
                    + "(\"[^\"]*\"|'[^']*'|(?:[Bb]earer\\s+)?[^\\s;]+)");

    @Bean
    public RequestIdMdcFilter requestIdMdcFilter() {
        return new RequestIdMdcFilter();
    }

    /** 请求 ID 过滤器（plan.md#4.3：所有服务写入 MDC，错误响应携带同一 ID）。 */
    public static class RequestIdMdcFilter extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain filterChain) throws ServletException, IOException {
            String requestId = resolveRequestId(request);
            MDC.put(REQUEST_ID_MDC_KEY, requestId);
            response.setHeader(REQUEST_ID_HEADER, requestId);
            try {
                filterChain.doFilter(request, response);
            } finally {
                MDC.remove(REQUEST_ID_MDC_KEY);
            }
        }

        /** 优先透传 X-Request-Id，缺失时生成可追踪 ID。 */
        private static String resolveRequestId(HttpServletRequest request) {
            String incoming = request.getHeader(REQUEST_ID_HEADER);
            if (incoming != null && !incoming.trim().isEmpty()) {
                return incoming.trim();
            }
            return UUID.randomUUID().toString();
        }
    }

    /** 日志脱敏转换器，由 logback-spring.xml 以 %maskedMsg 引用。 */
    public static class MaskingMessageConverter extends MessageConverter {

        @Override
        public String convert(ILoggingEvent event) {
            return sanitize(event.getFormattedMessage());
        }
    }

    /** 敏感字段脱敏 + 超长文本截断（plan.md#4.3：密码/令牌/密钥/完整 JD 不落日志）。 */
    public static String sanitize(String message) {
        if (message == null) {
            return "";
        }
        String masked = SENSITIVE_VALUE_PATTERN.matcher(message).replaceAll("$1***");
        if (masked.length() > MAX_LOG_MESSAGE_LENGTH) {
            int hidden = masked.length() - MAX_LOG_MESSAGE_LENGTH;
            return masked.substring(0, MAX_LOG_MESSAGE_LENGTH) + "...[truncated " + hidden + " chars]";
        }
        return masked;
    }
}
