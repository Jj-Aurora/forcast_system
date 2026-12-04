package com.jLu.dto;

// Implements: [REQ-26][AC-32] tasks.md T141/T142 — 课程更新变更项请求（plan.md#3.3 变更项）
// db-design.md#ENTITY-27：change_type=INSERT/UPDATE（与 recommendedType 解绑）、target_type 四类对象
// （CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT）、target_id 修改时定位对象（INSERT 时为空）、
// change_payload 变更内容（与维护链路 payload schema 严格对称，同一 payload 可回放为实体写入）。
import java.util.Map;

/** 课程更新变更项请求。 */
public class CourseUpdateItemRequest {

    private String changeType;
    private String targetType;
    private String targetId;
    private Map<String, Object> changePayload;

    public String getChangeType() { return changeType; }
    public void setChangeType(String changeType) { this.changeType = changeType; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }

    public Map<String, Object> getChangePayload() { return changePayload; }
    public void setChangePayload(Map<String, Object> changePayload) { this.changePayload = changePayload; }
}
