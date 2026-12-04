package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 防御性策略（Fail-Fast）
// 内部 Feign 客户端封装配置（写法对齐数据服务 config/AiFeignConfig.java）：
//   * 连接/读取超时显式配置见 application.yml feign.client.config.*（禁隐式默认）；
//   * 异常含服务名与 requestId（DownstreamErrorDecoder/DownstreamResponseDecoder/DownstreamNoRetryPolicy）；
//   * 非幂等 POST 不自动盲目重试（Retryer=NO_RETRY 显式等价物）；
//   * requestId 透传（plan.md#4.3 下游 Client 继续透传）。
import feign.Capability;
import feign.RequestInterceptor;
import feign.Retryer;
import feign.codec.Decoder;
import feign.codec.ErrorDecoder;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.jLu.config.LoggingConfig;

@Configuration
public class FeignClientConfig {

    /** requestId 透传（plan.md#4.3）：沿用 MDC 请求 ID，下游 Client 继续透传。 */
    @Bean
    public RequestInterceptor requestIdPropagationInterceptor() {
        return template -> {
            String requestId = MDC.get(LoggingConfig.REQUEST_ID_MDC_KEY);
            if (requestId != null) {
                template.header(LoggingConfig.REQUEST_ID_HEADER, requestId);
            }
        };
    }

    /** 下游非 2xx → 类型化异常（含服务名与 requestId）。 */
    @Bean
    public ErrorDecoder downstreamErrorDecoder() {
        return new DownstreamErrorDecoder();
    }

    /** 下游响应结构非法 → 类型化异常（含服务名与 requestId）。 */
    @Bean
    public Decoder downstreamResponseDecoder() {
        return new DownstreamResponseDecoder();
    }

    /** 不自动重试（plan.md#4.1）；连接/读取超时按失败处理并转类型化异常。 */
    @Bean
    public Retryer downstreamNoRetryPolicy() {
        return new DownstreamNoRetryPolicy();
    }

    /** 调用边界还原解码失败的类型化异常语义（DownstreamServiceException）。 */
    @Bean
    public Capability downstreamDecodeCapability() {
        return new DownstreamDecodeCapability();
    }
}
