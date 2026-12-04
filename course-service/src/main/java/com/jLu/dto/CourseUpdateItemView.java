package com.jLu.dto;

// Implements: [REQ-26] tasks.md T141 — 课程更新变更项视图（db-design.md#ENTITY-27）
// （changeType/targetType/targetId 与维护链路 payload schema 同源，ID String 序列化）。
import java.util.Map;

/** 课程更新变更项视图。 */
public class CourseUpdateItemView {

    private String id;
    private String changeType;
    private String targetType;
    private String targetId;
    private Map<String, Object> changePayload;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getChangeType() { return changeType; }
    public void setChangeType(String changeType) { this.changeType = changeType; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }

    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }

    public Map<String, Object> getChangePayload() { return changePayload; }
    public void setChangePayload(Map<String, Object> changePayload) { this.changePayload = changePayload; }
}
