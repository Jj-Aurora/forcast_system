package com.jLu.client;

// Implements: [REQ-13] tasks.md T110 — plan.md#3.4 用户服务 /internal/configs（调用方=数据服务）
// school-city（获取全校城市；未配置/不可用不得猜测本地城市）与 region-cities（长三角城市清单，B-04）。
// plan.md#1.7 ADR-04 内部 REST（OpenFeign + Nacos 服务发现），写法参照 CourseCoverageClient。
// 失败策略（plan.md#1.5 显式失败）：远程失败由调用方显式 503，不猜默认城市。
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

@FeignClient(name = "user-service", contextId = "userConfigClient", path = "/internal/configs")
public interface UserConfigClient {

    /** 学校所在城市（全校统一参数）；未配置时 configured=false，调用方不得猜测。 */
    @GetMapping("/school-city")
    SchoolCityConfigView getSchoolCity();

    /** 长三角城市清单（value=城市名数组；未显式维护时 configured=false，value 为 REQ-02 默认清单）。 */
    @GetMapping("/region-cities")
    RegionCitiesConfigView getRegionCities();
}
