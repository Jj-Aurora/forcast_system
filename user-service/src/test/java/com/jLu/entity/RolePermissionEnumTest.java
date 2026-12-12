package com.jLu.entity;

// Implements: [REQ-01][REQ-02][REQ-03][INV-05][INV-15][INV-16] tasks.md T404-① — 用户与权限枚举测试
// spec.md#用户与角色（职责表）、plan.md#3.5 Role 词表（T406-① 词汇对齐：SYSTEM_ADMIN/SUPER_ADMIN/TEACHER/
// DATA_ANALYST/PROGRAM_DIRECTOR/AUDITOR 逐字映射 spec 角色名，权限矩阵按 spec 职责重锚）
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 角色 / 权限 / 数据范围枚举测试。
 * <p>
 * 六类固定角色（plan.md#3.5 Role 词表，spec.md#用户与角色）：
 * SYSTEM_ADMIN（系统管理员）/ SUPER_ADMIN（超级管理员）/ TEACHER（教师）/ DATA_ANALYST（数据分析员）/
 * PROGRAM_DIRECTOR（专业负责人）/ AUDITOR（审计员）
 */
class RolePermissionEnumTest {

    // ---------- 角色枚举 ----------

    @Test
    @DisplayName("REQ-01：六类固定角色枚举与 plan.md#3.5 Role 词表逐字一致")
    void shouldHaveSixFixedRoles() {
        RoleCode[] values = RoleCode.values();
        assertThat(values).hasSize(6);
        assertThat(values).containsExactlyInAnyOrder(
            RoleCode.SYSTEM_ADMIN,
            RoleCode.SUPER_ADMIN,
            RoleCode.TEACHER,
            RoleCode.DATA_ANALYST,
            RoleCode.PROGRAM_DIRECTOR,
            RoleCode.AUDITOR
        );
        // 词表逐字（plan.md#3.5 type Role）：code = 枚举名
        for (RoleCode role : RoleCode.values()) {
            assertThat(role.getCode()).isEqualTo(role.name());
        }
    }

    @Test
    @DisplayName("spec#用户与角色：超级管理员不受角色功能划分限制，拥有全部权限与全校数据")
    void superAdminShouldHaveAllPermissions() {
        assertThat(RoleCode.SUPER_ADMIN.getPermissions())
            .containsExactlyInAnyOrder(PermissionCode.values());
    }

    @Test
    @DisplayName("每个角色有稳定 code / displayName")
    void eachRoleShouldHaveCodeAndDisplayName() {
        for (RoleCode role : RoleCode.values()) {
            assertThat(role.getCode()).isNotBlank();
            assertThat(role.getDisplayName()).isNotBlank();
        }
    }

    @Test
    @DisplayName("REQ-03：系统管理员=系统管理职责（用户与角色/参数/调度/备份/城市配置/模型用量），不参与业务审批（INV-16）")
    void systemAdminShouldHaveSystemManagementOnly() {
        assertThat(RoleCode.SYSTEM_ADMIN.getPermissions()).containsExactlyInAnyOrder(
            PermissionCode.SYS_USER_MANAGE,       // 用户与角色维护
            PermissionCode.SYS_CONFIG_MANAGE,     // 参数配置、学校所在城市配置
            PermissionCode.SYS_JOB_MANAGE,        // 任务调度
            PermissionCode.SYS_BACKUP_MANAGE,     // 备份恢复
            PermissionCode.MODEL_USAGE_VIEW       // 模型用量查看
        );
        assertThat(RoleCode.SYSTEM_ADMIN.getPermissions()).doesNotContain(
            PermissionCode.COURSE_UPDATE_APPROVE, PermissionCode.SUGGESTION_ADOPT,
            PermissionCode.DATA_IMPORT_UPLOAD, PermissionCode.DATA_IMPORT_FINAL_CONFIRM);
    }

    @Test
    @DisplayName("INV-15：审计员只读+导出（AUDIT_VIEW），不得修改业务数据")
    void auditorShouldBeReadOnly() {
        assertThat(RoleCode.AUDITOR.getPermissions()).containsExactly(
            PermissionCode.AUDIT_VIEW);
    }

    @Test
    @DisplayName("spec#用户与角色：教师=查询岗位技能趋势+课程体系/课程/模块/知识点维护+提交课程更新建议（无导入权限）")
    void teacherShouldMatchSpecDuties() {
        assertThat(RoleCode.TEACHER.getPermissions()).containsExactlyInAnyOrder(
            PermissionCode.DATA_ANALYSIS_VIEW,     // 查询岗位技能与趋势
            PermissionCode.AI_COLLABORATIVE_VIEW,
            PermissionCode.DATA_TAG_VIEW,
            PermissionCode.CURRICULUM_VIEW,
            PermissionCode.CURRICULUM_EDIT,        // 维护全校课程体系、课程、模块、技能知识点
            PermissionCode.COURSE_UPDATE_SUBMIT    // 提交课程更新建议
        );
        assertThat(RoleCode.TEACHER.getPermissions())
                .as("教师无数据导入职责（spec#用户与角色：导入=数据分析员）")
                .doesNotContain(PermissionCode.DATA_IMPORT_UPLOAD, PermissionCode.DATA_IMPORT_FINAL_CONFIRM);
    }

    @Test
    @DisplayName("spec#用户与角色：数据分析员=导入/映射/质量管理/人工确认/标签新增合并/目标企业/报告")
    void dataAnalystShouldMatchSpecDuties() {
        assertThat(RoleCode.DATA_ANALYST.getPermissions()).containsExactlyInAnyOrder(
            PermissionCode.DATA_IMPORT_UPLOAD,          // 手工文件导入
            PermissionCode.DATA_IMPORT_FINAL_CONFIRM,   // 字段映射、数据质量管理、人工确认
            PermissionCode.DATA_ANALYSIS_VIEW,
            PermissionCode.DATA_ANALYSIS_REPORT_GENERATE, // 报告编制
            PermissionCode.DATA_TAG_VIEW,
            PermissionCode.DATA_TAG_MERGE,              // 标签新增与合并
            PermissionCode.TARGET_ENTERPRISE_MANAGE     // 目标企业清单维护
        );
    }

    @Test
    @DisplayName("spec#用户与角色：专业负责人=全校数据、采纳/不采纳建议、最终审批课程更新（无课程编辑、无导入）")
    void programDirectorShouldMatchSpecDuties() {
        assertThat(RoleCode.PROGRAM_DIRECTOR.getPermissions()).containsExactlyInAnyOrder(
            PermissionCode.DATA_ANALYSIS_VIEW,      // 全校业务数据、建议依据/评审进度/影响评估
            PermissionCode.AI_COLLABORATIVE_VIEW,
            PermissionCode.DATA_TAG_VIEW,
            PermissionCode.CURRICULUM_VIEW,
            PermissionCode.COURSE_UPDATE_APPROVE,   // 最终审批课程更新建议（INV-12）
            PermissionCode.SUGGESTION_GENERATE,
            PermissionCode.SUGGESTION_ADOPT,        // 采纳后直接生效
            PermissionCode.SUGGESTION_DISCARD       // 不采纳
        );
        assertThat(RoleCode.PROGRAM_DIRECTOR.getPermissions()).doesNotContain(
            PermissionCode.CURRICULUM_EDIT, PermissionCode.DATA_IMPORT_UPLOAD);
    }

    // ---------- 数据范围 ----------

    @Test
    @DisplayName("REQ-02：数据范围策略枚举")
    void shouldHaveDataScopeEnums() {
        DataScope[] values = DataScope.values();
        assertThat(values).containsExactlyInAnyOrder(
            DataScope.GLOBAL,       // 全校（专业负责人）
            DataScope.DEPARTMENT,   // 本部门
            DataScope.PERSONAL,     // 仅本人
            DataScope.CUSTOM        // 自定义
        );
    }

    @Test
    @DisplayName("INV-05：数据范围枚举不可绕过，服务端强制执行")
    void dataScopeShouldBeFixed() {
        // 不提供通配 ALL / ACCESS_ALL 等绕过值
        assertThat(DataScope.values().length).isEqualTo(4);
    }
}
