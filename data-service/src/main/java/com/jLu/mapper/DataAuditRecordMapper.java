package com.jLu.mapper;

// Implements: [REQ-29][AC-37] tasks.md T080 — data_audit_record 审计写入（ENTITY-18）+ 内部审计查询
// db-design.md#ENTITY-18 data_audit_record（id/user_id/username/action/target_type/target_id/detail/created_at）
// 内部端点 GET /internal/audit/logs 消费方契约（T059，AuditShardClient/AuditServiceTest）：
//   分片行键与 user_db.sys_audit_record 列同形（snake_case，含 audit_type）；data_audit_record 无 audit_type，
//   查询以 NULL AS audit_type 补齐契约形状（数据操作为系统操作，无登录/登出之分，诚实置空）。
// 索引依赖：idx_audit_user_time (user_id, created_at), idx_audit_time (created_at)
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface DataAuditRecordMapper {

    // ===== 审计写入（T080，plan.md#4.3 与业务事务同提交） =====

    /** 插入一条数据操作审计（判重/合并/目标企业等关键操作留痕，完成判据 T080）。 */
    @Insert("INSERT INTO data_audit_record " +
            "(user_id, username, action, target_type, target_id, detail, created_at) " +
            "VALUES (#{userId}, #{username}, #{action}, #{targetType}, #{targetId}, #{detail}, #{createdAt})")
    int insert(@Param("userId") Long userId,
               @Param("username") String username,
               @Param("action") String action,
               @Param("targetType") String targetType,
               @Param("targetId") Long targetId,
               @Param("detail") String detail,
               @Param("createdAt") LocalDateTime createdAt);

    // ===== 内部审计查询（T079/T080，plan.md#2.6 本地审计分片读取） =====

    /**
     * 按操作者/动作/对象类型/时间筛选本地审计分片（参数为 null 表示该维度不限）。
     * Implements: [AC-37] 行键为 data_audit_record 列（snake_case，命名与 sys_audit_record 同形）。
     * data_audit_record（ENTITY-18）无 audit_type 列——数据操作皆系统操作，无登录/登出之分；
     * 消费方（AuditShardClient）对 audit_type 可空（viewOf.get 返回 null），诚实不伪造该列。
     * 命中 idx_audit_time（时间）/idx_audit_user_time（operator）。
     */
    @Select("<script>SELECT id, user_id, username, action, target_type, target_id, detail, created_at " +
            "FROM data_audit_record WHERE 1=1 " +
            "<if test='operator != null'>AND username = #{operator}</if> " +
            "<if test='action != null'>AND action = #{action}</if> " +
            "<if test='targetType != null'>AND target_type = #{targetType}</if> " +
            "<if test='from != null'>AND created_at &gt;= #{from}</if> " +
            "<if test='to != null'>AND created_at &lt;= #{to}</if> " +
            "ORDER BY created_at DESC</script>")
    List<Map<String, Object>> selectFiltered(@Param("operator") String operator,
                                             @Param("action") String action,
                                             @Param("targetType") String targetType,
                                             @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to);
}
