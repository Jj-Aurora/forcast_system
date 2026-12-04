package com.jLu.dto;

// Implements: [REQ-19][AC-46][INV-18] tasks.md T122 — 标签合并单视图（ENTITY-31 tag_merge_order）
// ID/时间戳 String 序列化；契约样例 contracts/tag-merge-result.sample.json（assertSameShape）。
// status：PENDING/IN_PROGRESS/SUCCEEDED/FAILED（FAILED 可重试，plan.md#5.3 合并失败/重试）；
// courseStep/localStep：PENDING/SUCCEEDED（plan.md#2.7 合并单持久化进度）。
import java.util.ArrayList;
import java.util.List;

/** 标签合并单结果/进度视图。 */
public class TagMergeOrderView {

    /** 合并单编码（API 对外 mergeId，幂等键，uk_tag_merge_code） */
    private String mergeId;
    private List<String> sourceTagIds = new ArrayList<String>();
    private String targetTagId;
    /** PENDING | IN_PROGRESS | SUCCEEDED | FAILED */
    private String status;
    /** PENDING | SUCCEEDED */
    private String courseStep;
    /** PENDING | SUCCEEDED */
    private String localStep;
    /** 失败诊断（显式暴露，INV-07） */
    private String diagnostic;
    /** 乐观锁（retry 接口版本，plan.md#3.3 409） */
    private int version;
    private String createdAt;
    private String updatedAt;

    public String getMergeId() { return mergeId; }
    public void setMergeId(String mergeId) { this.mergeId = mergeId; }

    public List<String> getSourceTagIds() { return sourceTagIds; }
    public void setSourceTagIds(List<String> sourceTagIds) { this.sourceTagIds = sourceTagIds; }

    public String getTargetTagId() { return targetTagId; }
    public void setTargetTagId(String targetTagId) { this.targetTagId = targetTagId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCourseStep() { return courseStep; }
    public void setCourseStep(String courseStep) { this.courseStep = courseStep; }

    public String getLocalStep() { return localStep; }
    public void setLocalStep(String localStep) { this.localStep = localStep; }

    public String getDiagnostic() { return diagnostic; }
    public void setDiagnostic(String diagnostic) { this.diagnostic = diagnostic; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
