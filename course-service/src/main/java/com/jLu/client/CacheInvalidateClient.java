package com.jLu.client;

// Implements: [REQ-09][REQ-10][REQ-11][REQ-12][REQ-13][REQ-14][REQ-15][ARCH-ADR-05] tasks.md T147 —
// 数据服务查询结果缓存失效 Feign 客户端。
// data-service 被调端点：POST /internal/cache/invalidate（plan.md#3.4 内部 API 表：
//   课程服务在课程内容/建议生效时调用，失效看板/查询结果缓存（键前缀 dash:）；
//   调用失败记录日志并下次查询回源，不阻断课程生效）。
// 范式参考 client/AdjustmentSnapshotClient.java（T138）。
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;

@FeignClient(name = "data-service", contextId = "cacheInvalidateClient", path = "/internal/cache",
        configuration = DataServiceTimeoutConfig.class)
public interface CacheInvalidateClient {

    /** 全量失效看板/查询结果缓存键族 dash:*（plan.md#3.4）。 */
    @PostMapping("/invalidate")
    void invalidate();
}
