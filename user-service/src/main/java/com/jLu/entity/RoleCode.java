package com.jLu.entity;

// Implements: [REQ-01][INV-15][INV-16] tasks.md T045 — 角色编码枚举
// plan.md#2.2 用户与权限、用户裁决 2026-11-25 五类固定角色
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * 五类固定角色（不可动态扩展）。
 * <p>
 * 固定权限矩阵见 {@link #getPermissions()}。
 * ADMIN 不审批（plan.md §2.2 明确），HEAD（专业负责人）负责审批与采纳。
 */
public enum RoleCode {

    /** 系统管理员：拥有所有权限，不审批（plan.md §2.2 明确） */
    ADMIN("ADMIN", "系统管理员",
        excludedAllOf(PermissionCode.COURSE_UPDATE_APPROVE)),

    /** 普通用户：上传 + 看板查看 + 标签浏览 + 课程浏览 */
    USER("USER", "普通用户", EnumSet.of(
        PermissionCode.DATA_IMPORT_UPLOAD,
        PermissionCode.DATA_ANALYSIS_VIEW,
        PermissionCode.DATA_TAG_VIEW,
        PermissionCode.CURRICULUM_VIEW,
        PermissionCode.AI_COLLABORATIVE_VIEW
    )),

    /** 专业负责人：全校数据范围，审批/采纳/建议 */
    HEAD("HEAD", "专业负责人", EnumSet.of(
        PermissionCode.DATA_IMPORT_UPLOAD,
        PermissionCode.DATA_IMPORT_FINAL_CONFIRM,
        PermissionCode.DATA_ANALYSIS_VIEW,
        PermissionCode.DATA_ANALYSIS_REPORT_GENERATE,
        PermissionCode.DATA_TAG_VIEW,
        PermissionCode.CURRICULUM_VIEW,
        PermissionCode.CURRICULUM_EDIT,
        PermissionCode.COURSE_UPDATE_APPROVE,
        PermissionCode.SUGGESTION_GENERATE,
        PermissionCode.SUGGESTION_ADOPT,
        PermissionCode.SUGGESTION_DISCARD,
        PermissionCode.AI_COLLABORATIVE_VIEW
    )),

    /** 审计员：只读（仅 AUDIT_VIEW） */
    AUDITOR("AUDITOR", "审计员", EnumSet.of(
        PermissionCode.AUDIT_VIEW
    )),

    /** 数据维护员：导入 + 标签合并 */
    DATA_MAINTENANCE("DATA_MAINTENANCE", "数据维护员", EnumSet.of(
        PermissionCode.DATA_IMPORT_UPLOAD,
        PermissionCode.DATA_IMPORT_FINAL_CONFIRM,
        PermissionCode.DATA_TAG_VIEW,
        PermissionCode.DATA_TAG_MERGE
    ));

    private final String code;
    private final String displayName;
    /** 固定权限集合（不可变）。 */
    private final Set<PermissionCode> permissions;

    /** 辅助：全量权限集合减去若干排除项。 */
    private static Set<PermissionCode> excludedAllOf(PermissionCode... excluded) {
        Set<PermissionCode> all = EnumSet.allOf(PermissionCode.class);
        all.removeAll(Arrays.asList(excluded));
        return all;
    }

    RoleCode(String code, String displayName, Set<PermissionCode> permissions) {
        this.code = code;
        this.displayName = displayName;
        this.permissions = Collections.unmodifiableSet(EnumSet.copyOf(permissions));
    }

    public String getCode()        { return code; }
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
