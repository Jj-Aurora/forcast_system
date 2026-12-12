package com.jLu.support;

// Implements: [REQ-01][REQ-02][AC-03][INV-15][INV-16] tasks.md T044 — DataScopePolicy 数据范围判定测试
// spec.md#REQ-02 用户与角色数据范围表、spec.md#AC-03、spec.md#REQ-13、plan.md#B-04（已裁决 2026-11-24）
import com.jLu.entity.RoleCode;
import com.jLu.service.support.DataScopePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 数据范围判定测试（spec.md#AC-03：本校/长三角按记录城市归属判定，公开统计数据仅含聚合口径，
 * 数据分析员授权范围为全部原始与治理数据，专业负责人范围为全校业务数据）。
 */
class DataScopePolicyTest {

    private static final String SCHOOL_CITY = "上海";
    private static final List<String> REGION_CITIES =
        Arrays.asList("上海", "南京", "杭州", "合肥");

    @Test
    @DisplayName("AC-03 本校按记录城市归属判定：教师仅可读学校所在城市记录")
    void localScopeIsSchoolCity() {
        assertThat(DataScopePolicy.canReadRecord(RoleCode.TEACHER, "上海", SCHOOL_CITY, REGION_CITIES)).isTrue();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.TEACHER, "苏州", SCHOOL_CITY, REGION_CITIES)).isFalse();
    }

    @Test
    @DisplayName("AC-03 长三角按记录城市归属判定：审计员可读本校及清单内城市（B-04 长三角=清单表）")
    void regionScopeIsConfiguredCityList() {
        // 清单内非本校城市：可读
        assertThat(DataScopePolicy.canReadRecord(RoleCode.AUDITOR, "南京", SCHOOL_CITY, REGION_CITIES)).isTrue();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.AUDITOR, "上海", SCHOOL_CITY, REGION_CITIES)).isTrue();
        // 清单外城市：拒绝
        assertThat(DataScopePolicy.canReadRecord(RoleCode.AUDITOR, "北京", SCHOOL_CITY, REGION_CITIES)).isFalse();
    }

    @Test
    @DisplayName("AC-03 公开统计数据仅含聚合口径：教师范围含公开统计但不因此获得记录明细")
    void publicStatisticsExposeAggregatesOnly() {
        // 教师数据范围 = 本校数据 + 公开统计数据；公开统计仅聚合呈现、无记录明细，
        // 故清单内非本校城市明细对教师仍为拒绝（不因公开统计放宽明细）。
        assertThat(DataScopePolicy.canReadRecord(RoleCode.TEACHER, "杭州", SCHOOL_CITY, REGION_CITIES)).isFalse();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.TEACHER, "北京", SCHOOL_CITY, REGION_CITIES)).isFalse();
    }

    @Test
    @DisplayName("AC-03 数据分析员授权范围为全部原始与治理数据：不限城市（B-04）")
    void dataAnalystScopeIsAllImportedCities() {
        assertThat(DataScopePolicy.canReadRecord(RoleCode.DATA_ANALYST, "上海", SCHOOL_CITY, REGION_CITIES)).isTrue();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.DATA_ANALYST, "北京", SCHOOL_CITY, REGION_CITIES)).isTrue();
    }

    @Test
    @DisplayName("AC-03 专业负责人范围为全校业务数据（spec.md#REQ-02）")
    void programDirectorScopeIsWholeSchool() {
        assertThat(DataScopePolicy.canReadRecord(RoleCode.PROGRAM_DIRECTOR, "上海", SCHOOL_CITY, REGION_CITIES)).isTrue();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.PROGRAM_DIRECTOR, "北京", SCHOOL_CITY, REGION_CITIES)).isTrue();
    }

    @Test
    @DisplayName("REQ-02 管理员数据范围为系统配置数据：不授予业务记录明细")
    void systemAdminScopeIsSystemConfigOnly() {
        assertThat(DataScopePolicy.canReadRecord(RoleCode.SYSTEM_ADMIN, "上海", SCHOOL_CITY, REGION_CITIES)).isFalse();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.SYSTEM_ADMIN, "北京", SCHOOL_CITY, REGION_CITIES)).isFalse();
    }

    @Test
    @DisplayName("spec.md#用户与角色（2026-12-08 实现）超级管理员不受角色功能划分限制：数据范围不限城市")
    void superAdminScopeIsUnrestricted() {
        assertThat(DataScopePolicy.canReadRecord(RoleCode.SUPER_ADMIN, "上海", SCHOOL_CITY, REGION_CITIES)).isTrue();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.SUPER_ADMIN, "北京", SCHOOL_CITY, REGION_CITIES)).isTrue();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.SUPER_ADMIN, "北京", null, REGION_CITIES))
            .as("SUPER_ADMIN 不受限于本校/清单范围，学校城市未配置亦不阻断").isTrue();
    }

    @Test
    @DisplayName("REQ-13 学校城市未配置时不猜测本地城市：本校明细显式拒绝而非按任意城市放行")
    void unconfiguredSchoolCityMustNotGuessLocal() {
        assertThat(DataScopePolicy.canReadRecord(RoleCode.TEACHER, "上海", null, REGION_CITIES)).isFalse();
        assertThat(DataScopePolicy.canReadRecord(RoleCode.TEACHER, "上海", "  ", REGION_CITIES)).isFalse();
    }

    @Test
    @DisplayName("FAIL-FAST：角色与记录城市必填，缺失显式抛错")
    void blankInputFailsFast() {
        assertThatThrownBy(() -> DataScopePolicy.canReadRecord(null, "上海", SCHOOL_CITY, REGION_CITIES))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DataScopePolicy.canReadRecord(RoleCode.TEACHER, "", SCHOOL_CITY, REGION_CITIES))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
