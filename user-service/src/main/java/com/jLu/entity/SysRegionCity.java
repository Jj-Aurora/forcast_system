package com.jLu.entity;

// Implements: [REQ-02][REQ-13][用户裁决 2026-11-27][用户裁决 2026-11-30 方案 A] tasks.md T047 — 长三角城市清单实体
// db-design.md#ENTITY-30 sys_region_city；实体字段与 DB 列一一对应：city_name / is_default / status
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 长三角城市清单（独立表 sys_region_city）。
 * <p>
 * 用户裁决 2026-11-27：长三角城市清单用独立表，
 * 不用系统参数 JSON；管理员维护、默认含沪苏浙皖主要城市。
 * 用户裁决 2026-11-30 方案 A：实体字段对齐 DB 列（city_name / is_default / status）。
 */
public final class SysRegionCity {

    private final String cityName;
    private final int isDefault;   // 1=默认清单（沪苏浙皖主要城市），0=管理员新增
    private final int status;      // 1=启用，0=停用

    public SysRegionCity(String cityName, int isDefault, int status) {
        if (cityName == null || cityName.trim().isEmpty()) {
            throw new IllegalArgumentException("cityName must not be blank");
        }
        this.cityName = cityName.trim();
        this.isDefault = isDefault;
        this.status = status;
    }

    public String cityName() { return cityName; }
    public int isDefault()   { return isDefault; }
    public int status()      { return status; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SysRegionCity)) return false;
        SysRegionCity that = (SysRegionCity) o;
        return Objects.equals(cityName, that.cityName);
    }

    @Override
    public int hashCode() { return Objects.hash(cityName); }

    @Override
    public String toString() { return cityName; }

    // ---------- 默认数据（沪苏浙皖主要城市，is_default=1、status=1） ----------

    /** 默认长三角城市清单。 */
    public static List<SysRegionCity> defaultCities() {
        List<SysRegionCity> list = new ArrayList<>();

        // 上海
        list.add(new SysRegionCity("上海", 1, 1));
        list.add(new SysRegionCity("宝山", 1, 1));
        list.add(new SysRegionCity("浦东", 1, 1));
        list.add(new SysRegionCity("闵行", 1, 1));
        list.add(new SysRegionCity("嘉定", 1, 1));
        list.add(new SysRegionCity("青浦", 1, 1));
        list.add(new SysRegionCity("松江", 1, 1));

        // 江苏
        list.add(new SysRegionCity("南京", 1, 1));
        list.add(new SysRegionCity("苏州", 1, 1));
        list.add(new SysRegionCity("无锡", 1, 1));
        list.add(new SysRegionCity("常州", 1, 1));
        list.add(new SysRegionCity("镇江", 1, 1));
        list.add(new SysRegionCity("南通", 1, 1));
        list.add(new SysRegionCity("徐州", 1, 1));
        list.add(new SysRegionCity("扬州", 1, 1));

        // 浙江
        list.add(new SysRegionCity("杭州", 1, 1));
        list.add(new SysRegionCity("宁波", 1, 1));
        list.add(new SysRegionCity("温州", 1, 1));
        list.add(new SysRegionCity("嘉兴", 1, 1));
        list.add(new SysRegionCity("湖州", 1, 1));
        list.add(new SysRegionCity("绍兴", 1, 1));

        // 安徽
        list.add(new SysRegionCity("合肥", 1, 1));
        list.add(new SysRegionCity("芜湖", 1, 1));
        list.add(new SysRegionCity("马鞍山", 1, 1));
        list.add(new SysRegionCity("安庆", 1, 1));
        list.add(new SysRegionCity("蚌埠", 1, 1));

        return Collections.unmodifiableList(list);
    }
}
