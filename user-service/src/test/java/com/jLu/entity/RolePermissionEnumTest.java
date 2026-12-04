package com.jLu.entity;

// Implements: [REQ-01][REQ-02][INV-05][INV-15][INV-16] tasks.md T044 — 用户与权限枚举测试
// spec.md#REQ-01、plan.md#2.2 用户与权限、用户裁决 2026-11-25 五类固定角色
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 角色 / 权限 / 数据范围枚举测试。
 *
 * 五类固定角色（plan.md §2.2）：
 *   ADMIN（系统管理员）/ USER（普通用户）/ HEAD（专业负责人）/
 *   AUDITOR（审计员，只读）/ DATA_MAINTENANCE（数据维护员）
 */
class RolePermissionEnumTest {

    // ---------- 角色枚举 ----------

    @Test
    @DisplayName("REQ-01：五类固定角色枚举完整性")
    void shouldHaveFiveFixedRoles() {
        RoleCode[] values = RoleCode.values();
        assertThat(values).hasSize(5);
        assertThat(values).containsExactlyInAnyOrder(
            RoleCode.ADMIN,
            RoleCode.USER,
            RoleCode.HEAD,
            RoleCode.AUDITOR,
            RoleCode.DATA_MAINTENANCE
        );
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
    @DisplayName("INV-15/16：角色与基础权限的固定矩阵（不可动态扩展）")
    void rolesShouldHaveFixedPermissions() {
        // ADMIN：除 COURSE_UPDATE_APPROVE 外拥有所有权限（plan.md §2.2 明确 ADMIN 不审批）
        assertThat(RoleCode.ADMIN.getPermissions()).doesNotContain(
            PermissionCode.COURSE_UPDATE_APPROVE);
        // ADMIN 其他全有
        for (PermissionCode p : PermissionCode.values()) {
            if (p != PermissionCode.COURSE_UPDATE_APPROVE) {
                assertThat(RoleCode.ADMIN.getPermissions()).contains(p);
            }
        }
        // AUDITOR：只读（AUDIT_VIEW）
        assertThat(RoleCode.AUDITOR.getPermissions()).containsExactly(
            PermissionCode.AUDIT_VIEW);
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
            DataScope.CUSTOM        // 自定义（管理员）
        );
    }

    @Test
    @DisplayName("INV-05：数据范围枚举不可绕过，服务端强制执行")
    void dataScopeShouldBeFixed() {
        // 不提供通配 ALL / ACCESS_ALL 等绕过值
        assertThat(DataScope.values().length).isEqualTo(4);
    }
}
