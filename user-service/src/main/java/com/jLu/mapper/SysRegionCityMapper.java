package com.jLu.mapper;

// Implements: [ENTITY-30] [REQ-02] tasks.md T055 — sys_region_city 长三角城市清单（独立表）
// 用户裁决 2026-11-27：城市清单用独立表、不用系统参数 JSON；管理员可维护、默认含沪苏浙皖主要城市。
// 用户裁决 2026-11-30 方案 A：清单版本防并发由 sys_system_config 的 region-cities 占位行统一承载。
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * sys_region_city — 长三角城市清单本体（REQ-02 数据范围口径）。
 */
@Mapper
public interface SysRegionCityMapper {

    /** 清单全量（按插入序）。 */
    @Select("SELECT id, city_name, is_default, status FROM sys_region_city ORDER BY id")
    List<Map<String, Object>> findAll();

    /** 全量替换前置清空（由业务 Service 事务包裹，失败整体回滚）。 */
    @Delete("DELETE FROM sys_region_city")
    int deleteAll();

    /** 追加城市（isDefault：1=沪苏浙皖默认清单成员，0=管理员新增）。 */
    @Insert("INSERT INTO sys_region_city (city_name, is_default, status) VALUES (#{cityName}, #{isDefault}, 1)")
    int insertCity(@Param("cityName") String cityName, @Param("isDefault") int isDefault);
}
