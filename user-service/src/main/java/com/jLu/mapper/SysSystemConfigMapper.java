package com.jLu.mapper;

// Implements: [ENTITY-04] [REQ-03][REQ-13] tasks.md T055 — sys_system_config 系统参数（乐观锁）
// db-design.md#ENTITY-04：config_key UNIQUE，version 乐观锁（用户裁决 2026-11-30）
// 也承载 region-cities 版本占位行（值留空，仅 version 参与 CAS；用户裁决 2026-11-30 方案 A）
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Map;

/**
 * sys_system_config — 全校统一系统参数（值 + 乐观锁版本）。
 */
@Mapper
public interface SysSystemConfigMapper {

    /** 按参数键查询；无行返回 null（= 未配置初始态，version 基线 1）。 */
    @Select("SELECT config_key, config_value, description, updated_by, version " +
            "FROM sys_system_config WHERE config_key = #{configKey}")
    Map<String, Object> findByKey(@Param("configKey") String configKey);

    /** 首次配置插入（version 取实体更新后的值）。 */
    @Insert("INSERT INTO sys_system_config (config_key, config_value, description, updated_by, version) " +
            "VALUES (#{configKey}, #{configValue}, #{description}, #{updatedBy}, #{version})")
    int insert(@Param("configKey") String configKey,
               @Param("configValue") String configValue,
               @Param("description") String description,
               @Param("updatedBy") Long updatedBy,
               @Param("version") long version);

    /** 乐观锁 CAS 更新：仅当当前版本等于 expectedVersion 才更新；返回 0 = 版本冲突。 */
    @Update("UPDATE sys_system_config SET config_value = #{configValue}, updated_by = #{updatedBy}, " +
            "version = #{version} WHERE config_key = #{configKey} AND version = #{expectedVersion}")
    int updateValue(@Param("configKey") String configKey,
                    @Param("configValue") String configValue,
                    @Param("updatedBy") Long updatedBy,
                    @Param("version") long version,
                    @Param("expectedVersion") long expectedVersion);
}
