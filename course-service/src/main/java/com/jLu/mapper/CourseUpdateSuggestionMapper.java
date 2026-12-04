package com.jLu.mapper;

// Implements: [REQ-21][REQ-22][AC-27][INV-12] tasks.md T129~T132 — 课程更新建议与变更项写入
// db-design.md#ENTITY-26 course_update_suggestion（status=PENDING 待审批）、ENTITY-27 course_update_item
// （change_type=INSERT/UPDATE、target_type 四类对象、target_id 修改时定位对象、change_payload JSON）。
// 基础维护端点只写建议表，不写正式实体表（plan.md#3.3 附注）；本组只创建 PENDING，不动审批（T141/T142）。
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 课程更新建议（ENTITY-26/27）写入与重复提交查询。 */
@Mapper
public interface CourseUpdateSuggestionMapper {

    /** 新建课程更新建议（创建即提交→PENDING 待审批）。 */
    @Insert("INSERT INTO course_update_suggestion (status, created_by) VALUES (#{status}, #{createdBy})")
    int insertSuggestion(@Param("status") String status, @Param("createdBy") Long createdBy);

    /** 同连接最近一次插入自增 ID（insertSuggestion 后取建议 ID）。 */
    @Select("SELECT LAST_INSERT_ID()")
    long selectLastInsertId();

    /** 回填建议编码（uk_update_suggestion_code，确定性派生 CUS-{id}）。 */
    @Update("UPDATE course_update_suggestion SET suggestion_code = #{suggestionCode} WHERE id = #{id}")
    int updateSuggestionCode(@Param("id") Long id, @Param("suggestionCode") String suggestionCode);

    /** 新建变更项（change_payload 为 JSON 文本）。 */
    @Insert("INSERT INTO course_update_item (suggestion_id, change_type, target_type, target_id, change_payload)"
            + " VALUES (#{suggestionId}, #{changeType}, #{targetType}, #{targetId}, #{changePayload})")
    int insertItem(@Param("suggestionId") Long suggestionId, @Param("changeType") String changeType,
                   @Param("targetType") String targetType, @Param("targetId") Long targetId,
                   @Param("changePayload") String changePayload);

    /** 重复提交判定（plan.md#3.6）：待审批 INSERT 变更项的变更内容。 */
    @Select("SELECT i.change_payload FROM course_update_item i"
            + " JOIN course_update_suggestion s ON s.id = i.suggestion_id"
            + " WHERE s.status = 'PENDING' AND i.change_type = 'INSERT' AND i.target_type = #{targetType}")
    List<Map<String, Object>> findPendingInsertPayloads(@Param("targetType") String targetType);

    // ---- T141/T142 查询与提交/审批（REQ-26、AC-32/33/34、plan.md#2.7） ----

    /** 建议详情（ENTITY-26），无则 null。 */
    @Select("SELECT id, suggestion_code, status, created_by, version, review_comment, reviewed_by, reviewed_at,"
            + " created_at, updated_at FROM course_update_suggestion WHERE id = #{id}")
    Map<String, Object> selectById(@Param("id") long id);

    /** 建议列表（状态动态筛选，REQ-26；动态 SQL 见 XML）。 */
    List<Map<String, Object>> selectSuggestions(@Param("status") String status);

    /** 建议下的变更项（ENTITY-27）。 */
    @Select("SELECT id, suggestion_id, change_type, target_type, target_id, change_payload"
            + " FROM course_update_item WHERE suggestion_id = #{suggestionId} ORDER BY id")
    List<Map<String, Object>> findItemsBySuggestionId(@Param("suggestionId") long suggestionId);

    /** 替换变更项（PUT /course-updates/{id} 修改可编辑或驳回稿）。 */
    @Delete("DELETE FROM course_update_item WHERE suggestion_id = #{suggestionId}")
    int deleteItemsBySuggestionId(@Param("suggestionId") long suggestionId);

    /** 修改变更项后版本条件推进（可编辑或驳回稿，状态不变；plan.md#2.7 防丢失更新）。 */
    @Update("UPDATE course_update_suggestion SET version = version + 1"
            + " WHERE id = #{id} AND version = #{version} AND status IN ('PENDING', 'REJECTED')")
    int updateEdited(@Param("id") long id, @Param("version") int version);

    /** 驳回后重新提交：REJECTED→PENDING（AC-33，version 条件更新）。 */
    @Update("UPDATE course_update_suggestion SET status = 'PENDING', version = version + 1"
            + " WHERE id = #{id} AND version = #{version} AND status = 'REJECTED'")
    int updateResubmitted(@Param("id") long id, @Param("version") int version);

    /** 教师放弃：REJECTED→ABANDONED（AC-33 仅已驳回可放弃，version 条件更新）。 */
    @Update("UPDATE course_update_suggestion SET status = 'ABANDONED', version = version + 1"
            + " WHERE id = #{id} AND version = #{version} AND status = 'REJECTED'")
    int updateAbandoned(@Param("id") long id, @Param("version") int version);

    /**
     * 审批落库（乐观锁条件更新，plan.md#2.7）：仅 PENDING 且 version 匹配时
     * PENDING→EFFECTIVE（通过，单事务应用正式变更后）/REJECTED（驳回，不触碰实体）；
     * version 失配或状态已变更返回 0 行，由调用方显式 409。
     */
    @Update("UPDATE course_update_suggestion SET status = #{status}, review_comment = #{reviewComment},"
            + " reviewed_by = #{reviewedBy}, reviewed_at = #{reviewedAt}, version = version + 1"
            + " WHERE id = #{id} AND version = #{version} AND status = 'PENDING'")
    int updateApproval(@Param("id") long id, @Param("version") int version, @Param("status") String status,
                       @Param("reviewComment") String reviewComment, @Param("reviewedBy") Long reviewedBy,
                       @Param("reviewedAt") LocalDateTime reviewedAt);
}
