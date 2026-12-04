package com.jLu.mapper;

import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Map;

/**
 * SysScheduledTaskMapper — 调度任务登记（ENTITY-06，REQ-03）
 * Implements: [REQ-03] — tasks.md T060/T061
 * version 为乐观锁（版本防并发覆盖，用户裁决 2026-12-01，与 sys_system_config.version 口径一致）
 */
@Mapper
public interface SysScheduledTaskMapper {

    /** 调度记录查询（类型/状态可选过滤） */
    @Select("SELECT task_code, task_name, schedule_expr, status, version, updated_at " +
            "FROM sys_scheduled_task WHERE 1=1 " +
            "<if test='type != null'>AND task_code = #{type}</if> " +
            "<if test='status != null'>AND status = #{status}</if> " +
            "ORDER BY updated_at DESC")
    List<Map<String, Object>> findTasks(@Param("type") String type, @Param("status") String status);

    /** 按调度编码查询（未登记返回 null） */
    @Select("SELECT task_code, task_name, schedule_expr, status, version, updated_at " +
            "FROM sys_scheduled_task WHERE task_code = #{taskCode}")
    Map<String, Object> findByCode(@Param("taskCode") String taskCode);

    /** CAS 更新调度配置（0 行 = 版本冲突，plan.md#3.6 409） */
    @Update("UPDATE sys_scheduled_task SET schedule_expr = #{scheduleExpr}, status = #{status}, " +
            "version = #{version} WHERE task_code = #{taskCode} AND version = #{expectedVersion}")
    int updateSchedule(@Param("taskCode") String taskCode,
                       @Param("scheduleExpr") String scheduleExpr,
                       @Param("status") String status,
                       @Param("version") long version,
                       @Param("expectedVersion") long expectedVersion);
}
