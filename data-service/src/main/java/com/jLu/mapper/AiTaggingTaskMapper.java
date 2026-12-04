package com.jLu.mapper;

// Implements: [REQ-08][INV-09][INV-17] tasks.md T089/T090 — ai_tagging_task 打标子任务持久化
// plan.md#2.3 AI 打标任务状态机、plan.md#2.7"AI 批次领取"（条件更新领取、唯一幂等键 UNIQUE(task_id, tag_type)）
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface AiTaggingTaskMapper {

    /** 创建打标子任务（唯一幂等键 uk_tagging_task_type 防重复结果：重复创建不新增行，plan.md#2.7）。 */
    @Insert("INSERT IGNORE INTO ai_tagging_task (task_id, tag_type, status, retry_count) "
            + "VALUES (#{taskId}, #{tagType}, #{status}, 0)")
    int insertIfAbsent(@Param("taskId") Long taskId, @Param("tagType") String tagType,
                       @Param("status") String status);

    @Select("SELECT id, task_id, tag_type, status, retry_count, diagnostic, started_at, finished_at "
            + "FROM ai_tagging_task WHERE task_id = #{taskId} ORDER BY id")
    List<Map<String, Object>> findByTaskId(@Param("taskId") Long taskId);

    @Select("SELECT id, task_id, tag_type, status, retry_count, diagnostic, started_at, finished_at "
            + "FROM ai_tagging_task WHERE id = #{id}")
    Map<String, Object> findById(@Param("id") Long id);

    /** 批次条件领取（INV-17）：取最早待执行子任务。 */
    @Select("SELECT id, task_id, tag_type, status FROM ai_tagging_task "
            + "WHERE status = 'PENDING' ORDER BY id LIMIT 1")
    Map<String, Object> findNextPending();

    /** 条件状态迁移 PENDING→RUNNING：0 行=已被其他执行者领取，不得重复执行产生重复结果。 */
    @Update("UPDATE ai_tagging_task SET status = 'RUNNING', started_at = #{now}, updated_at = NOW() "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int claimForExecution(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** RUNNING→SUCCESS：结果校验并持久化成功；幂等重试复用结果（AC-45）。 */
    @Update("UPDATE ai_tagging_task SET status = 'SUCCESS', finished_at = #{now}, diagnostic = NULL, "
            + "updated_at = NOW() WHERE id = #{id} AND status = 'RUNNING'")
    int markSucceeded(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** RUNNING→FAILED：保留诊断（INV-07），失败成果不回滚。 */
    @Update("UPDATE ai_tagging_task SET status = 'FAILED', diagnostic = #{diagnostic}, finished_at = #{now}, "
            + "retry_count = retry_count + 1, updated_at = NOW() WHERE id = #{id} AND status = 'RUNNING'")
    int markFailed(@Param("id") Long id, @Param("diagnostic") String diagnostic,
                   @Param("now") LocalDateTime now);

    /** FAILED/未完成（RUNNING）→PENDING：独立重试仅重置本环节（AC-45、INV-17）。 */
    @Update("UPDATE ai_tagging_task SET status = 'PENDING', started_at = NULL, finished_at = NULL, "
            + "diagnostic = NULL, retry_count = retry_count + 1, updated_at = NOW() "
            + "WHERE id = #{id} AND status IN ('FAILED','RUNNING')")
    int resetForRetry(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 打标子任务总数（AI 打标成功率分母，T099/T100 计数派生）。 */
    @Select("SELECT COUNT(*) FROM ai_tagging_task WHERE task_id = #{taskId}")
    int countByTask(@Param("taskId") Long taskId);

    /** 打标子任务成功数（AI 打标成功率分子，T099/T100 计数派生）。 */
    @Select("SELECT COUNT(*) FROM ai_tagging_task WHERE task_id = #{taskId} AND status = 'SUCCESS'")
    int countSuccessByTask(@Param("taskId") Long taskId);
}
