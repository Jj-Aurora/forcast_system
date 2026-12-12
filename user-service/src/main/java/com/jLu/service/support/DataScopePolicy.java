package com.jLu.service.support;

// Implements: [REQ-01][REQ-02][AC-03][INV-15][INV-16] tasks.md T045 — DataScopePolicy 数据范围判定
// spec.md#REQ-02 用户与角色数据范围表、spec.md#AC-03、spec.md#REQ-13、plan.md#B-04（已裁决 2026-11-24）
// plan.md#2.5：用户服务提供范围，业务服务执行服务端过滤/拒绝；不信任前端角色或范围参数
import com.jLu.entity.RoleCode;

import java.util.List;

/**
 * 数据范围策略：按记录城市归属判定角色可见的记录明细（spec.md#AC-03）。
 * <p>
 * 角色数据范围（spec.md#REQ-02 用户与角色数据范围表，T406-① 词表=plan.md#3.5 Role）：
 * <ul>
 *   <li>系统管理员（SYSTEM_ADMIN）：系统配置数据，不授予业务记录明细</li>
 *   <li>审计员（AUDITOR）：本校及长三角区域数据</li>
 *   <li>教师（TEACHER）：本校数据及公开统计数据——公开统计仅聚合口径、无记录明细（AC-03），
 *       故明细仅限本校城市</li>
 *   <li>数据分析员（DATA_ANALYST）：授权范围内的原始与治理数据（含全部导入城市，不按城市二次授权，B-04）</li>
 *   <li>专业负责人（PROGRAM_DIRECTOR）：全校业务数据</li>
 * </ul>
 *
 * <p>
 * 本校 = 学校所在城市（全校统一参数，REQ-13）；长三角 = 城市清单（sys_region_city，B-04）。
 * 学校城市未配置时不猜测本地城市（REQ-13）：本校明细显式拒绝，不得按任意城市放行。
 * <p>
 * 纯函数策略组件；输入来自服务端可信上下文（网关注入身份、系统参数、城市清单），
 * 不接受前端传入的角色或范围参数（plan.md#2.5）。
 */
public final class DataScopePolicy {

    private DataScopePolicy() {
    }

    /**
     * 判定指定角色是否可读某条记录的明细（AC-03：范围按记录城市归属判定）。
     *
     * @param role        角色（必填，FAIL-FAST）
     * @param recordCity  记录城市归属（必填，FAIL-FAST）
     * @param schoolCity  学校所在城市；null/空白表示未配置（REQ-13 不猜测）
     * @param regionCities 长三角城市清单；null/空表示清单为空
     * @return true=记录在该角色数据范围内
     */
    public static boolean canReadRecord(RoleCode role, String recordCity,
                                        String schoolCity, List<String> regionCities) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        if (recordCity == null || recordCity.trim().isEmpty()) {
            throw new IllegalArgumentException("recordCity must not be blank");
        }
        boolean local = isLocalRecord(recordCity, schoolCity);
        boolean region = isRegionRecord(recordCity, regionCities);
        switch (role) {
            case SUPER_ADMIN:
                // 超级管理员不受角色功能划分限制，数据范围不限城市（spec.md#用户与角色，2026-12-08 实现）
                return true;
            case PROGRAM_DIRECTOR:
            case DATA_ANALYST:
                // 全校业务数据 / 授权范围内全部原始与治理数据（不限城市，B-04）
                return true;
            case AUDITOR:
                // 本校及长三角区域数据（spec.md#REQ-02）
                return local || region;
            case TEACHER:
                // 本校数据及公开统计数据；公开统计仅聚合口径、无记录明细（AC-03）
                return local;
            case SYSTEM_ADMIN:
                // 系统配置数据（spec.md#REQ-02），不授予业务记录明细
                return false;
            default:
                throw new IllegalStateException("unmapped role for data scope: " + role);
        }
    }

    /** 本校记录：城市字段归属学校所在城市（spec.md#REQ-13）；学校城市未配置不猜测。 */
    private static boolean isLocalRecord(String recordCity, String schoolCity) {
        if (schoolCity == null || schoolCity.trim().isEmpty()) {
            return false;
        }
        return schoolCity.trim().equals(recordCity.trim());
    }

    /** 长三角区域记录：城市字段属于长三角城市清单（B-04 独立表 sys_region_city）。 */
    private static boolean isRegionRecord(String recordCity, List<String> regionCities) {
        if (regionCities == null || regionCities.isEmpty()) {
            return false;
        }
        return regionCities.contains(recordCity.trim());
    }
}
