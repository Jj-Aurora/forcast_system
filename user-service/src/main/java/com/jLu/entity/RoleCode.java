package com.jLu.entity;

// Implements: [REQ-01][REQ-02][REQ-03][INV-15][INV-16] tasks.md T406-① — 角色编码枚举
// plan.md#3.5 Role 词表 + spec.md#用户与角色（职责表）逐字映射（T406-① 词汇对齐），
// 权限矩阵按 spec.md#用户与角色 职责重锚（2026-12-05 用户裁决"按文档为准全修"）
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * 六类固定角色（不可动态扩展），code=plan.md#3.5 Role 词表逐字：
 * SYSTEM_ADMIN / SUPER_ADMIN / TEACHER / DATA_ANALYST / PROGRAM_DIRECTOR / AUDITOR。
 * <p>
 * 固定权限矩阵见 {@link #getPermissions()}（spec.md#用户与角色 职责→权限映射）。
 * 系统管理员不参与业务数据或课程更新审批（INV-16），审计员只读+导出（INV-15）。
 */
public enum RoleCode {

    /** 系统管理员：用户与角色维护、参数配置、任务调度、备份恢复、学校所在城市配置、模型用量查看（spec#用户与角色） */
    SYSTEM_ADMIN("系统管理员", EnumSet.of(
        PermissionCode.SYS_USER_MANAGE,
        PermissionCode.SYS_CONFIG_MANAGE,
        PermissionCode.SYS_JOB_MANAGE,
        PermissionCode.SYS_BACKUP_MANAGE,
        PermissionCode.MODEL_USAGE_VIEW
    )),

    /** 超级管理员：不受角色功能划分限制，全部功能与全校数据（spec.md#用户与角色） */
    SUPER_ADMIN("超级管理员", EnumSet.allOf(PermissionCode.class)),

    /** 教师：查询岗位技能与趋势、维护全校课程体系/课程/模块/技能知识点（经审批生效）、提交课程更新建议 */
    TEACHER("教师", EnumSet.of(
        PermissionCode.DATA_ANALYSIS_VIEW,
        PermissionCode.AI_COLLABORATIVE_VIEW,
        PermissionCode.DATA_TAG_VIEW,
        PermissionCode.CURRICULUM_VIEW,
        PermissionCode.CURRICULUM_EDIT,
        PermissionCode.COURSE_UPDATE_SUBMIT
    )),

    /** 数据分析员：手工文件导入、字段映射、数据质量管理、导入数据人工确认、标签新增与合并、目标企业清单维护、报告编制 */
    DATA_ANALYST("数据分析员", EnumSet.of(
        PermissionCode.DATA_IMPORT_UPLOAD,
        PermissionCode.DATA_IMPORT_FINAL_CONFIRM,
        PermissionCode.DATA_ANALYSIS_VIEW,
        PermissionCode.DATA_ANALYSIS_REPORT_GENERATE,
        PermissionCode.DATA_TAG_VIEW,
        PermissionCode.DATA_TAG_MERGE,
        PermissionCode.TARGET_ENTERPRISE_MANAGE
    )),

    /** 专业负责人：审阅专业调整建议并采纳/不采纳（采纳直接生效）、最终审批课程更新建议；全校业务数据 */
    PROGRAM_DIRECTOR("专业负责人", EnumSet.of(
        PermissionCode.DATA_ANALYSIS_VIEW,
        PermissionCode.AI_COLLABORATIVE_VIEW,
        PermissionCode.DATA_TAG_VIEW,
        PermissionCode.CURRICULUM_VIEW,
        PermissionCode.COURSE_UPDATE_APPROVE,
        PermissionCode.SUGGESTION_GENERATE,
        PermissionCode.SUGGESTION_ADOPT,
        PermissionCode.SUGGESTION_DISCARD
    )),

    /** 审计员：查看操作日志、登录审计、导出 Excel 审计报表（INV-15 只读+导出） */
    AUDITOR("审计员", EnumSet.of(
        PermissionCode.AUDIT_VIEW
    ));

    private final String displayName;
    /** 固定权限集合（不可变）。 */
    private final Set<PermissionCode> permissions;

    RoleCode(String displayName, Set<PermissionCode> permissions) {
        this.displayName = displayName;
        this.permissions = Collections.unmodifiableSet(EnumSet.copyOf(permissions));
    }

    /** 角色编码=plan.md#3.5 Role 词表逐字（T406-①：code=枚举名） */
    public String getCode()        { return name(); }
    public String getDisplayName() { return displayName; }

    /** 固定权限集合（不可变）。 */
    public Set<PermissionCode> getPermissions() {
        return permissions;
    }

    /** 检查是否拥有指定权限。 */
    public boolean hasPermission(PermissionCode perm) {
        return permissions.contains(perm);
    }
}
