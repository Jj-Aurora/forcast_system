package com.jLu.entity;

// Implements: [REQ-01][INV-15] tasks.md T045 — 基础权限编码枚举
// plan.md#2.2 用户与权限（五类固定角色 + 固定权限矩阵）
/**
 * 基础权限编码（固定，不可动态扩展）。
 * <p>
 * 权限粒度：模块-动作，如 DATA_IMPORT_UPLOAD / DATA_IMPORT_CONFIRM。
 */
public enum PermissionCode {

    // ---- 导入 ----
    DATA_IMPORT_UPLOAD("DATA_IMPORT_UPLOAD", "数据导入-分片上传"),
    DATA_IMPORT_FINAL_CONFIRM("DATA_IMPORT_FINAL_CONFIRM", "数据导入-最终确认"),

    // ---- 分析 ----
    DATA_ANALYSIS_VIEW("DATA_ANALYSIS_VIEW", "数据分析-看板查看"),
    DATA_ANALYSIS_REPORT_GENERATE("DATA_ANALYSIS_REPORT_GENERATE", "数据分析-生成报告"),

    // ---- 标签 ----
    DATA_TAG_VIEW("DATA_TAG_VIEW", "技能标签-浏览"),
    DATA_TAG_MERGE("DATA_TAG_MERGE", "技能标签-合并"),

    // ---- 课程 ----
    CURRICULUM_VIEW("CURRICULUM_VIEW", "课程体系-浏览"),
    CURRICULUM_EDIT("CURRICULUM_EDIT", "课程体系-编辑"),
    COURSE_UPDATE_SUBMIT("COURSE_UPDATE_SUBMIT", "课程更新-提交建议"),
    COURSE_UPDATE_APPROVE("COURSE_UPDATE_APPROVE", "课程更新-审批"),

    // ---- 目标企业 ----
    TARGET_ENTERPRISE_MANAGE("TARGET_ENTERPRISE_MANAGE", "目标企业-清单维护"),

    // ---- 系统管理（spec.md#用户与角色：系统管理员职责，T406-①） ----
    SYS_USER_MANAGE("SYS_USER_MANAGE", "系统管理-用户与角色维护"),
    SYS_CONFIG_MANAGE("SYS_CONFIG_MANAGE", "系统管理-参数与学校所在城市配置"),
    SYS_JOB_MANAGE("SYS_JOB_MANAGE", "系统管理-任务调度"),
    SYS_BACKUP_MANAGE("SYS_BACKUP_MANAGE", "系统管理-备份恢复"),

    // ---- 建议 ----
    SUGGESTION_GENERATE("SUGGESTION_GENERATE", "专业调整建议-AI生成"),
    SUGGESTION_ADOPT("SUGGESTION_ADOPT", "专业调整建议-采纳"),
    SUGGESTION_DISCARD("SUGGESTION_DISCARD", "专业调整建议-不采纳"),

    // ---- AI 协同 ----
    AI_COLLABORATIVE_VIEW("AI_COLLABORATIVE_VIEW", "AI 协同岗位-浏览"),

    // ---- 模型用量 ----
    MODEL_USAGE_VIEW("MODEL_USAGE_VIEW", "模型用量-查看（仅管理员）"),

    // ---- 审计 ----
    AUDIT_VIEW("AUDIT_VIEW", "审计日志-只读");

    private final String code;
    private final String displayName;

    PermissionCode(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode()        { return code; }
    public String getDisplayName() { return displayName; }
}
