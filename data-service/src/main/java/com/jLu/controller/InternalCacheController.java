package com.jLu.controller;

import com.jLu.exception.ApiErrors;

// Implements: [REQ-09][REQ-10][REQ-11][REQ-12][REQ-13][REQ-14][REQ-15][ARCH-ADR-05] tasks.md T147 —
// 看板/查询结果缓存内部失效端点（plan.md#3.4 内部 API 表）：
//   数据服务 POST /internal/cache/invalidate（调用方=课程服务，课程内容/建议生效时）
//   失效看板/查询结果缓存（键前缀 dash:，按查询参数维度的键族整体失效）。
// /internal/** 不对外路由（plan.md#3.2/3.4 网关不对外路由），不提供任何对外缓存管理接口；
// 失败显式（plan.md#1.5）：失效失败显式 503，调用方记录日志并下次查询回源、不阻断课程生效。
// ArchUnit: 经 service.support.QueryResultCache 间接访问 Redis，Controller 不直访 Mapper/Client。
import com.jLu.service.support.QueryResultCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/** 看板/查询结果缓存失效端点（仅内部路由，plan.md#3.4）。 */
@RestController
@RequestMapping("/internal/cache")
public class InternalCacheController {

    private static final Logger log = LoggerFactory.getLogger(InternalCacheController.class);

    private final QueryResultCache queryResultCache;

    public InternalCacheController(QueryResultCache queryResultCache) {
        this.queryResultCache = queryResultCache;
    }

    /** 全量失效 dash: 键族（plan.md#3.4：课程内容/建议生效后由课程服务调用）。 */
    @PostMapping("/invalidate")
    public ResponseEntity<?> invalidate() {
        try {
            queryResultCache.invalidateAll();
            Map<String, Object> body = new HashMap<String, Object>();
            body.put("service", "data-service");
            body.put("status", "ok");
            body.put("message", "看板/查询结果缓存已失效（键前缀 dash:）");
            return ResponseEntity.ok(body);
        } catch (RuntimeException e) {
            log.error("查询结果缓存失效失败（键前缀 dash:）：原因：{}", e.getMessage(), e);
            // T406-⑧：错误体为 ApiError 契约体（plan.md#3.5/§3.6），禁止 {"error":msg}
            return ResponseEntity.status(503)
                .body(ApiErrors.of(503, "查询结果缓存失效失败：" + e.getMessage()));
        }
    }
}
