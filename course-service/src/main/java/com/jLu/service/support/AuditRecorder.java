package com.jLu.service.support;

// Implements: [REQ-29][AC-37] tasks.md T144 — 课程服务审计写入（course_audit_record，ENTITY-28）
// plan.md#2.5/4.3：用户/数据/课程服务分别将关键业务审计与本地事务一并提交；审计失败显式抛，不吞不降级。
// 「与业务事务同提交」：record(...) 通过注入的 CourseAuditRecordMapper 写入，Mapper 参与调用方当前事务
//   （业务 Service 在其 @Transactional 内调用本组件，审计与业务成果同提交/同回滚）。
// 生成/采纳/审批等关键课程操作留痕（完成判据 T144）：业务操作调用 record(...) 追加审计。
// 写法参考 data-service service/support/AuditRecorder.java（T080 已验收先例）。
import com.jLu.mapper.CourseAuditRecordMapper;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;

/** 课程操作审计写入器（写 course_db.course_audit_record，ENTITY-28）。 */
@Component
public final class AuditRecorder {

    private final CourseAuditRecordMapper mapper;

    public AuditRecorder(CourseAuditRecordMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    /**
     * 单条审计写入（与调用方业务事务同提交）。
     * <p>
     * FAIL-FAST：必填项缺失显式拒绝；写入失败由 Mapper 抛出，不吞、不静默降级。
     *
     * @param userId     操作人（逻辑引用 user，删除后审计保留）
     * @param username   操作人账号快照（身份上下文无账号名时为 null，诚实置空）
     * @param action     操作动作（专业调整建议生成/采纳/审批等，db-design ENTITY-28）
     * @param targetType 操作对象类型
     * @param targetId   操作对象 ID
     * @param detail     操作明细 JSON（可空）
     * @param createdAt  操作时刻
     */
    public void record(Long userId, String username, String action,
                       String targetType, Long targetId, String detail, LocalDateTime createdAt) {
        if (action == null || action.trim().isEmpty()) {
            throw new IllegalArgumentException("审计 action 必填（db-design ENTITY-28）");
        }
        if (createdAt == null) {
            throw new IllegalArgumentException("审计 createdAt 必填");
        }
        mapper.insert(userId, username, action, targetType, targetId, detail, createdAt);
    }
}
