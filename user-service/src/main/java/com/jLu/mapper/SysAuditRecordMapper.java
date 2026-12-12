package com.jLu.mapper;

import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Map;

/**
 * SysAuditRecordMapper — 用户审计分片纯 INSERT
 * Implements: [ENTITY-05] — tasks.md T057
 * 注意：不实现 RecordWriter（DB 列与 AuditRecord 字段不一一对应）
 * 字段转换由 SysAuditWriteAdapter（implements RecordWriter）完成
 */
@Mapper
public interface SysAuditRecordMapper {

    /** 插入一条审计记录（字段已由 SysAuditWriteAdapter 转换对齐） */
    @Insert("INSERT INTO sys_audit_record " +
            "(user_id, username, audit_type, action, target_type, target_id, detail, created_at) " +
            "VALUES (#{userId}, #{username}, #{auditType}, #{action}, #{targetType}, #{targetId}, #{detail}, #{createdAt})")
    void insert(@Param("userId") Long userId,
                @Param("username") String username,
                @Param("auditType") String auditType,
                @Param("action") String action,
                @Param("targetType") String targetType,
                @Param("targetId") Long targetId,
                @Param("detail") String detail,
                @Param("createdAt") java.time.LocalDateTime createdAt);

    // ===== 审计汇总查询（ENTITY-05，tasks.md T058/T059）=====
    // Implements: [REQ-29] spec.md#REQ-29（审计员查询授权范围日志）、plan.md#2.6（本地审计分片读取）

    /** 按操作者/动作/对象类型/时间筛选本地审计分片（参数为 null 表示该维度不限） */
    @Select("<script>SELECT id, user_id, username, audit_type, action, target_type, target_id, detail, created_at " +
            "FROM sys_audit_record WHERE 1=1 " +
            "<if test='operator != null'>AND username = #{operator}</if> " +
            "<if test='action != null'>AND action = #{action}</if> " +
            "<if test='targetType != null'>AND target_type = #{targetType}</if> " +
            "<if test='from != null'>AND created_at &gt;= #{from}</if> " +
            "<if test='to != null'>AND created_at &lt;= #{to}</if> " +
            "ORDER BY created_at DESC</script>")
    List<Map<String, Object>> selectFiltered(@Param("operator") String operator,
                                             @Param("action") String action,
                                             @Param("targetType") String targetType,
                                             @Param("from") java.time.LocalDateTime from,
                                             @Param("to") java.time.LocalDateTime to);
}
