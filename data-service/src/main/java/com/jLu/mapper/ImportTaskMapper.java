package com.jLu.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * ImportTaskMapper — 导入任务查询与状态迁移
 * Implements: [ENTITY-09] [REQ-04/07] — tasks.md T070/T072
 */
@Mapper
public interface ImportTaskMapper {

    // Implements: [REQ-05][AC-07] tasks.md T069 — 查询分页列表（六态筛选；行键=SQL 列名，视图投影 buildTaskView）
    // created_by=导入人（upload_session.created_by），供 ImportTaskView.importerName（plan.md#3.5/AC-43，T077/T078）
    @Select("<script>SELECT id, task_code, upload_session_id, file_name, file_size, status, " +
            "diagnostic, created_at, pending_at, completed_at, confirmed_by, version, " +
            "(SELECT s.created_by FROM upload_session s WHERE s.id = import_task.upload_session_id) AS created_by " +
            "FROM import_task " +
            "<if test='status != null'>WHERE status = #{status}</if> " +
            "ORDER BY created_at DESC, id DESC LIMIT #{offset}, #{limit}</script>")
    List<Map<String, Object>> findPageRows(@Param("status") String status,
                                           @Param("offset") int offset,
                                           @Param("limit") int limit);

    // Implements: [REQ-05][AC-07] tasks.md T069 — 分页总数（数据范围过滤由服务端执行）
    @Select("<script>SELECT COUNT(*) FROM import_task " +
            "<if test='status != null'>WHERE status = #{status}</if></script>")
    long countRows(@Param("status") String status);

    // Implements: [AC-40] 待处理超时清理查询（idx_task_status_pending 命中）
    @Select("SELECT id FROM import_task WHERE status = 'PENDING' AND pending_at IS NOT NULL " +
            "AND pending_at &lt;= #{threshold}")
    List<Long> findPendingTimedOutIds(@Param("threshold") java.time.LocalDateTime threshold);

    // Implements: [AC-40] 条件删除（状态复查，计划.md#2.7 防御性删除）
    @Update("DELETE FROM import_task WHERE id = #{id} AND status = 'PENDING'")
    int deleteIfPending(@Param("id") Long id);

    // Implements: [REQ-07] 人工确认后状态迁移
    @Update("UPDATE import_task SET status = #{status}, confirmed_by = #{operatorId}, " +
            "confirmed_at = NOW(), updated_at = NOW() WHERE id = #{id} AND status = 'PROCESSED'")
    int updateStatusAfterHumanConfirm(@Param("id") Long id,
                                      @Param("status") String newStatus,
                                      @Param("operatorId") Long operatorId);

    // Implements: [REQ-04] 失败显式暴露（INV-07 诊断信息）
    @Update("UPDATE import_task SET status = 'FAILED', diagnostic = #{diagnostic}, updated_at = NOW() " +
            "WHERE id = #{id}")
    int markFailed(@Param("id") Long id, @Param("diagnostic") String diagnostic);

    // ===== tasks.md T064/T066/T069：上传完成建排队中任务、任务查询、状态原子迁移（列名以 db-design/DDL 为准） =====

    @Insert("INSERT INTO import_task (task_code, upload_session_id, file_name, file_size, status, version) "
            + "VALUES (#{taskCode}, #{uploadSessionId}, #{fileName}, #{fileSize}, #{importStatus}, 1)")
    int insertTask(@Param("taskCode") String taskCode, @Param("uploadSessionId") Long uploadSessionId,
                   @Param("fileName") String fileName, @Param("fileSize") Long fileSize,
                   @Param("importStatus") String importStatus);

    @Select("SELECT id, task_code, upload_session_id, file_name, file_size, status, "
            + "diagnostic, created_at, pending_at, completed_at, confirmed_by, version, "
            + "(SELECT s.created_by FROM upload_session s WHERE s.id = import_task.upload_session_id) AS created_by "
            + "FROM import_task WHERE upload_session_id = #{uploadSessionId} LIMIT 1")
    Map<String, Object> findTaskBySessionId(@Param("uploadSessionId") Long uploadSessionId);

    @Select("SELECT id, task_code, upload_session_id, file_name, file_size, status, "
            + "diagnostic, created_at, pending_at, completed_at, confirmed_by, version, "
            + "(SELECT s.created_by FROM upload_session s WHERE s.id = import_task.upload_session_id) AS created_by "
            + "FROM import_task WHERE id = #{id}")
    Map<String, Object> findTaskRowById(@Param("id") Long id);

    /** 按创建顺序领取下一个排队中任务（plan.md#2.7 单消费者按创建顺序领取执行权）。 */
    @Select("SELECT id, task_code, upload_session_id, file_name, status FROM import_task "
            + "WHERE status = 'QUEUED' ORDER BY created_at, id LIMIT 1")
    Map<String, Object> findNextQueued();

    /** 原子状态迁移（INV-17，plan.md#2.3）：仅 QUEUED→PENDING，成功即记录 pendingAt（AC-40 清理起算点）。 */
    @Update("UPDATE import_task SET status = 'PENDING', pending_at = #{now} "
            + "WHERE id = #{id} AND status = 'QUEUED'")
    int transitionQueuedToPending(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 预映射失败诊断保存（AC-44：显式暴露失败和诊断信息，任务保持待处理、允许人工全量映射）。 */
    @Update("UPDATE import_task SET diagnostic = #{diagnostic} WHERE id = #{id}")
    int updateDiagnostic(@Param("id") Long id, @Param("diagnostic") String diagnostic);

    /** 解析失败显式转失败并保留诊断（AC-06：不产生看似成功的空导入）。 */
    @Update("UPDATE import_task SET status = 'FAILED', completed_at = NOW(), diagnostic = #{diagnostic} "
            + "WHERE id = #{id} AND status IN ('QUEUED','PENDING')")
    int markFailedById(@Param("id") Long id, @Param("diagnostic") String diagnostic);

    // ===== tasks.md T071：人工确认单事务（[REQ-07][AC-41]）=====

    /** 锁定待处理任务（plan.md#2.7 单事务锁定；FOR UPDATE 行锁，与超时清理竞争至多一方生效）。 */
    @Select("SELECT id, task_code, upload_session_id, file_name, status FROM import_task "
            + "WHERE id = #{id} FOR UPDATE")
    Map<String, Object> selectForUpdate(@Param("id") Long id);

    /** 校验判重完成后转已处理（REQ-07 流程）；条件迁移（status='PENDING'），0 行=竞争失败显式冲突。 */
    @Update("UPDATE import_task SET status = 'PROCESSED', confirmed_by = #{operatorId}, "
            + "confirmed_at = NOW(), updated_at = NOW() WHERE id = #{id} AND status = 'PENDING'")
    int transitionPendingToProcessed(@Param("id") Long id, @Param("operatorId") Long operatorId);

    // ===== tasks.md T089/T090：AI 打标编排状态迁移（[REQ-08][INV-17] 条件状态迁移） =====

    /** 已处理→分析中：人工确认后自动启动异步打标与分析（plan.md#2.7 自动启动）；0 行=非已处理。 */
    @Update("UPDATE import_task SET status = 'ANALYZING', updated_at = NOW() "
            + "WHERE id = #{id} AND status = 'PROCESSED'")
    int transitionProcessedToAnalyzing(@Param("id") Long id);

    /** 失败→分析中：仅重试失败/未完成环节（plan.md#2.3、AC-45）。 */
    @Update("UPDATE import_task SET status = 'ANALYZING', diagnostic = NULL, updated_at = NOW() "
            + "WHERE id = #{id} AND status = 'FAILED'")
    int transitionFailedToAnalyzing(@Param("id") Long id);

    /** 分析中→失败：任一 AI 环节失败，保留诊断（plan.md#2.3、INV-07）。 */
    @Update("UPDATE import_task SET status = 'FAILED', diagnostic = #{diagnostic}, updated_at = NOW() "
            + "WHERE id = #{id} AND status = 'ANALYZING'")
    int transitionAnalyzingToFailed(@Param("id") Long id, @Param("diagnostic") String diagnostic);

    /** 分析中→已完成：全部 AI 环节成功后原子自动发布（plan.md#2.7、REQ-28）；0 行=并发回调已发布。 */
    @Update("UPDATE import_task SET status = 'COMPLETED', completed_at = #{now}, diagnostic = NULL, "
            + "updated_at = NOW() WHERE id = #{id} AND status = 'ANALYZING'")
    int transitionAnalyzingToCompleted(@Param("id") Long id, @Param("now") java.time.LocalDateTime now);
}
