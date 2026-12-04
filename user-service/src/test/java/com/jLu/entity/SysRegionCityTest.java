package com.jLu.entity;

// Implements: [REQ-02][REQ-13][用户裁决 2026-11-30 方案 A] tasks.md T047 — 长三角城市清单测试
// db-design.md#ENTITY-30 sys_region_city（city_name/is_default/status）；实体字段与 DB 列一一对应
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 长三角城市清单（sys_region_city）测试。
 *
 * 默认含沪苏浙皖主要城市；管理员维护（REQM-2026-11-27 裁决）。
 * 实体字段对齐 DB 列（用户裁决 2026-11-30 方案 A）：city_name / is_default / status。
 */
class SysRegionCityTest {

    @Test
    @DisplayName("默认含沪苏浙皖主要城市（spec.md REQ-13）")
    void defaultCitiesShouldCoverFourProvinces() {
        List<SysRegionCity> defaults = SysRegionCity.defaultCities();

        // 至少 20 个
        assertThat(defaults).hasSizeGreaterThanOrEqualTo(20);

        // 覆盖沪苏浙皖代表城市
        assertThat(defaults).extracting(SysRegionCity::cityName)
            .contains("上海", "南京", "杭州", "合肥");
    }

    @Test
    @DisplayName("默认清单行对齐 ENTITY-30：is_default=1、status=1（启用）")
    void defaultCityRowsShouldAlignWithDbColumns() {
        List<SysRegionCity> defaults = SysRegionCity.defaultCities();
        assertThat(defaults).allSatisfy(city -> {
            assertThat(city.isDefault()).isEqualTo(1);
            assertThat(city.status()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("FAIL-FAST：city_name 不能为空（ENTITY-30 NOT NULL）")
    void cityNameMustNotBeBlank() {
        assertThatThrownBy(() -> new SysRegionCity("", 1, 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SysRegionCity(null, 1, 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SysRegionCity("   ", 1, 1))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("city_name 在清单中唯一（ENTITY-30 uk_city_name）")
    void cityNameShouldBeUniqueWithinList() {
        List<SysRegionCity> defaults = SysRegionCity.defaultCities();
        // 不允许重复城市名（DB UNIQUE 约束）
        long distinct = defaults.stream()
            .map(SysRegionCity::cityName)
            .distinct()
            .count();
        assertThat(distinct).isEqualTo(defaults.size());
    }
}
