package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.2 连接/读取超时显式配置且必须生效
// OpenFeign 3.1.x 按 contextId 查找 feign.client.config.*（FeignClientFactoryBean.configureFeign），
//   服务名键（data-service）不匹配 contextId（adjustmentSnapshotClient/cacheInvalidateClient/
//   standardTagExistenceClient）→ 落回 Feign 默认 read 60s（隐式默认，违反 ADR-04 固定超时/禁隐式降级）。
//   本配置类经 @FeignClient(configuration=…) 绑定 Request.Options，预算仍以
//   application.yml feign.client.config.data-service 为单一事实来源（禁双份声明）。
//   本类不得标注 @Configuration（组件扫描会把超时提升为全局共享，Spring Cloud OpenFeign 惯例）。
import feign.Request;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.TimeUnit;

/**
 * 数据服务 Feign 客户端显式超时配置（预算来源 application.yml feign.client.config.data-service）。
 *
 * @author jLU
 * @date 2026-12-12
 */
public class DataServiceTimeoutConfig {

    /**
     * 构造数据服务请求超时（connect/read 毫秒预算取自 yml 服务声明，plan.md#4.2 显式配置、禁隐式默认）。
     *
     * @param connectTimeoutMs 连接超时（毫秒，yml feign.client.config.data-service.connectTimeout）
     * @param readTimeoutMs 读取超时（毫秒，yml feign.client.config.data-service.readTimeout）
     * @return Feign 请求超时配置（固定超时，不做隐式降级）
     */
    @Bean
    public Request.Options dataServiceRequestOptions(
            @Value("${feign.client.config.data-service.connectTimeout}") int connectTimeoutMs,
            @Value("${feign.client.config.data-service.readTimeout}") int readTimeoutMs) {
        return new Request.Options(connectTimeoutMs, TimeUnit.MILLISECONDS, readTimeoutMs, TimeUnit.MILLISECONDS, true);
    }
}
