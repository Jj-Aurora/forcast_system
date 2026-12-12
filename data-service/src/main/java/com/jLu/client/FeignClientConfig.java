package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 防御性策略（Fail-Fast）
// 内部 Feign 客户端封装配置（写法对齐 config/AiFeignConfig.java）：
//   * 连接/读取超时显式配置见 application.yml feign.client.config.*（禁隐式默认；OpenFeign 按 contextId 查配置）；
//   * 异常含服务名与 requestId（DownstreamErrorDecoder/DownstreamResponseDecoder/DownstreamNoRetryPolicy）；
//   * 非幂等 POST 不自动盲目重试（Retryer=NO_RETRY 显式等价物）；
//   * requestId 透传拦截器在 config/AiFeignConfig（全局，对所有下游客户端生效），此处不重复注册。
import feign.Capability;
import feign.Retryer;
import feign.codec.Decoder;
import feign.codec.ErrorDecoder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FeignClientConfig {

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
