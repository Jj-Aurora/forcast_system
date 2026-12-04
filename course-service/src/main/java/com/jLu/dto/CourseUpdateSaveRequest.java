package com.jLu.dto;

// Implements: [REQ-26] tasks.md T141/T142 — 课程更新建议提交/修改请求（plan.md#3.3：
// POST /course-updates 查询或变更项；PUT /course-updates/{id} 变更项、版本）。
// version=乐观锁版本（plan.md#2.7 防丢失更新，失配 409），修改时必填。
import java.util.ArrayList;
import java.util.List;

/** 课程更新建议提交/修改请求。 */
public class CourseUpdateSaveRequest {

    private Integer version;
    private List<CourseUpdateItemRequest> items = new ArrayList<CourseUpdateItemRequest>();

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    public List<CourseUpdateItemRequest> getItems() { return items; }
    public void setItems(List<CourseUpdateItemRequest> items) { this.items = items; }
}
