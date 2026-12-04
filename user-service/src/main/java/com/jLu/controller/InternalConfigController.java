package com.jLu.controller;

// Implements: [REQ-13] tasks.md T055 — /internal/configs/school-city（供数据服务读取）
// plan.md#3.4 内部端点：获取全校城市；未配置/不可用不得猜测本地城市
// 未配置时显式返回 configured=false（200），存储不可用时异常显式上抛（FAIL-FAST）
import com.jLu.entity.SystemConfig;
import com.jLu.service.SystemConfigService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 内部参数端点（仅服务间调用，网关不对外路由 /internal/**）。
 */
@RestController
@RequestMapping("/internal/configs")
public class InternalConfigController {

    private final SystemConfigService configService;

    public InternalConfigController(SystemConfigService configService) {
        this.configService = configService;
    }

    /** 学校所在城市（全校统一参数）；未配置时显式返回未配置状态，不猜测。 */
    @GetMapping("/school-city")
    public ResponseEntity<Map<String, Object>> schoolCity() {
        return ResponseEntity.ok(configService.getConfig(SystemConfig.KEY_SCHOOL_CITY));
    }

    /** 长三角城市清单（镜像 school-city 写法，tasks.md T109/T110）；未维护时显式 configured=false。 */
    @GetMapping("/region-cities")
    public ResponseEntity<Map<String, Object>> regionCities() {
        return ResponseEntity.ok(configService.regionCitiesConfigView());
    }
}
