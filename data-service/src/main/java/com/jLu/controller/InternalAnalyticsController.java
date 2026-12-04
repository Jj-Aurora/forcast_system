package com.jLu.controller;

// Implements: [REQ-24][REQ-27][INV-11] tasks.md T126 — plan.md#3.4 内部 API 数据服务 /internal/analytics
// POST /internal/analytics/adjustment-snapshot：课程服务调用（专业调整建议生成），返回建议所需的
// 正式分析聚合快照（仅软数智云企业数据、仅聚合口径，不暴露数据库，INV-11 来源导入批次可溯源）。
// /internal/** 不对外路由（plan.md#3.2/3.4），只做内部适配（plan.md#2.4，风格同
//   course-service InternalCourseCoverageController / 本服务 InternalAuditController）；
// 失败显式（plan.md#1.5）：参数/分页非法 → 400 {"error":msg}；数据不足以 dataSufficient=false
//   显式标记返回，不伪造空快照数值。ArchUnit: 经 Service 间接访问 Mapper。
import com.jLu.dto.AdjustmentSnapshot;
import com.jLu.dto.AdjustmentSnapshotRequest;
import com.jLu.service.AdjustmentSnapshotService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/internal/analytics")
public class InternalAnalyticsController {

    private final AdjustmentSnapshotService adjustmentSnapshotService;

    public InternalAnalyticsController(AdjustmentSnapshotService adjustmentSnapshotService) {
        this.adjustmentSnapshotService = adjustmentSnapshotService;
    }

    /**
     * 专业调整建议正式分析聚合快照（plan.md#3.4，调用方=课程服务）。
     * <p>
     * Implements: [REQ-24][INV-11] 分析范围仅限软数智云企业数据；仅聚合口径输出。
     */
    @PostMapping("/adjustment-snapshot")
    public ResponseEntity<?> adjustmentSnapshot(@RequestBody AdjustmentSnapshotRequest request) {
        try {
            AdjustmentSnapshot snapshot = adjustmentSnapshotService.buildAdjustmentSnapshot(request);
            return ResponseEntity.ok(snapshot);
        } catch (IllegalArgumentException e) {
            Map<String, Object> body = new HashMap<String, Object>();
            body.put("error", e.getMessage());
            return ResponseEntity.status(400).body(body);
        }
    }
}
