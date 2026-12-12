package com.jLu.client;

// Implements: [REQ-24][INV-11] tasks.md T138 — 数据快照 Feign 客户端
// data-service 被调端点：POST /internal/analytics/adjustment-snapshot（plan.md#3.4 内部 API 表
//   "课程服务基于数据快照生成建议"，路由以既有 Controller 实际路径为准；
//   契约 contracts/internal-analytics-snapshot.sample.json）。
// 仅取软数智云企业正式分析快照（scope 固定口径），不暴露数据服务数据库（plan.md#3.2）。
// 范式参考 client/StandardTagExistenceClient.java。
import com.jLu.dto.AdjustmentSnapshot;
import com.jLu.dto.AdjustmentSnapshotRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "data-service", contextId = "adjustmentSnapshotClient", path = "/internal/analytics",
        configuration = DataServiceTimeoutConfig.class)
public interface AdjustmentSnapshotClient {

    /** 按分析依据周期取软数智云企业正式分析快照（含 jobGroups/skillDemands/sourceImportBatches/dataSufficient）。 */
    @PostMapping("/adjustment-snapshot")
    AdjustmentSnapshot fetchSnapshot(@RequestBody AdjustmentSnapshotRequest request);
}
