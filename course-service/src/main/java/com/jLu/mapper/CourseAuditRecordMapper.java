package com.jLu.mapper;

// Implements: [REQ-29][AC-37] tasks.md T144 — course_audit_record 审计写入（ENTITY-28）+ 内部审计分片查询
// db-design.md#ENTITY-28 course_audit_record（user_id/username/action/target_type/target_id/detail/created_at，
//   结构同 sys_audit_record / data_audit_record，含 created_at 通用列）。
// 内部端点 GET /internal/audit/logs 消费方契约（plan.md#2.6，用户服务汇总消费方）：
//   分片行键与 contracts/internal-audit-logs.sample.json 同形（snake_case）。
// 动态 SQL 一律走 MyBatis XML（同包 CourseAuditRecordMapper.xml，项目硬约束）。
// 索引依赖：idx_audit_user_time (user_id, created_at)、idx_audit_time (created_at)。
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface CourseAuditRecordMapper {

    // ===== 审计写入（T144，plan.md#4.3 与业务事务同提交） =====

    /** 插入一条课程操作审计（生成/采纳/审批等关键操作留痕，ENTITY-28）。 */
    @Insert("INSERT INTO course_audit_record " +
            "(user_id, username, action, target_type, target_id, detail, created_at) " +
            "VALUES (#{userId}, #{username}, #{action}, #{targetType}, #{targetId}, #{detail}, #{createdAt})")
    int insert(@Param("userId") Long userId,
               @Param("username") String username,
               @Param("action") String action,
               @Param("targetType") String targetType,
               @Param("targetId") Long targetId,
               @Param("detail") String detail,
               @Param("createdAt") LocalDateTime createdAt);

    // ===== 内部审计分片查询（T143/T144，plan.md#2.6 本地审计分片读取） =====

    /**
     * 按操作者/动作/对象类型/时间筛选本地审计分片（参数为 null 表示该维度不限）。
     * Implements: [AC-37] 行键为 course_audit_record 列（snake_case，与共享样例同形）；
     * 查询故障由 Mapper 抛出（FAIL-FAST），不吞、不返回空成功冒充完整审计。
     * 命中 idx_audit_time（时间）/idx_audit_user_time（operator）。
     */
    List<Map<String, Object>> selectFiltered(@Param("operator") String operator,
                                             @Param("action") String action,
                                             @Param("targetType") String targetType,
                                             @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to);
}
