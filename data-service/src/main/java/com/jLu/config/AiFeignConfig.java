package com.jLu.config;

// Implements: [REQ-08] tasks.md T090 — plan.md#2.5 AiCapabilityClient：requestId 透传
// 下游调用继续透传 X-Request-Id（plan.md#2.5，T005 链路一致性）；固定超时见 application.yml
// feign.client.config.ai-service（connectTimeout/readTimeout），不做隐式降级（plan.md#1.7 ADR-04）。
import feign.RequestInterceptor;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiFeignConfig {

    @Bean
    public RequestInterceptor requestIdPropagationInterceptor() {
        return template -> {
            String requestId = MDC.get(LoggingConfig.REQUEST_ID_MDC_KEY);
            if (requestId != null) {
                template.header(LoggingConfig.REQUEST_ID_HEADER, requestId);
            }
        };
    }
}
