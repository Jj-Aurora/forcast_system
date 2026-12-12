package com.jLu.service.support;

// Implements: [REQ-02] [AC-03] tasks.md T402 — 数据范围判定纯函数组件（口径对齐 user-service DataScopePolicy）
// spec.md#REQ-02（数据范围按记录城市字段归属判定：本校数据=学校所在城市记录；长三角区域数据=城市属于
//   系统参数维护清单的记录；公开统计数据=仅聚合口径不含原始记录明细；授权范围=数据分析员职责内全部
//   原始与治理数据不限城市）、spec.md#AC-03（结果仅包含其数据范围内的数据，越权访问被拒绝并明确提示）、
//   spec.md#REQ-13（学校所在城市未配置不猜测本地城市）、spec.md#INV-15/16（审计员只读；系统管理员
//   数据范围=系统配置数据，不授予业务记录明细）、plan.md#B-04（已裁决：按城市归属判定，长三角=城市
//   清单 sys_region_city，管理员可改；数据分析员授权范围不限城市）、plan.md#2.5（用户服务提供范围，
//   业务服务执行服务端过滤/拒绝；不信任前端角色或范围参数）、plan.md#错误处理（功能或数据范围越权
//   403，不得降级为空列表）。
// 角色→数据范围（五类，spec.md 用户与角色数据范围表）：
//   ①教师=本校数据+公开统计（公开统计仅聚合口径，聚合结果同样按城市归属过滤，教师=本校）；
//   ②审计员=本校+长三角清单；③数据分析员=授权范围内全部（不限城市）；④专业负责人=全校业务数据；
//   ⑤系统管理员=系统配置数据（不授予业务记录明细）。
// 多角色取并集（任一角色不限城市即不限城市）。学校城市未配置（REQ-13）：教师本校明细显式拒绝 409，
//   不猜测本地城市、不放行全部城市、不降级空列表冒充无数据；审计员退化为仅长三角清单。
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.exception.ForbiddenOperationException;
import com.jLu.exception.StateConflictException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 数据范围策略（纯函数组件）：按记录城市归属判定角色可见数据的城市范围（spec.md#AC-03）。
 * <p>
 * 输入为服务端可信上下文（网关注入角色、用户服务系统参数与城市清单），不接受前端传入的范围参数
 * （plan.md#2.5）；本组件只判定范围，SQL 层过滤由 FormalRecordQueryMapper.formalScope 统一施加。
 */
public final class DataScopePolicy {

    private DataScopePolicy() {
    }

    /**
     * 解析角色数据范围（五角色→允许城市集合，plan.md#B-04 按城市归属判定）。
     *
     * @param userRoles    网关注入角色（X-User-Roles，多个以英文逗号分隔；必填，FAIL-FAST）
     * @param schoolCity   用户服务 school-city 配置；null/未配置表示学校所在城市未配置（REQ-13 不猜测）
     * @param regionCities 用户服务 region-cities 配置（长三角城市清单，B-04）；null 表示清单为空
     * @return 数据范围（不限城市 / 允许城市集合 / 学校城市未配置标记）
     */
    public static DataScope resolve(String userRoles, SchoolCityConfigView schoolCity,
                                    RegionCitiesConfigView regionCities) {
        if (userRoles == null || userRoles.trim().isEmpty()) {
            throw new IllegalArgumentException("userRoles must not be blank");
        }
        String schoolCityName = schoolCityName(schoolCity);
        List<String> regionCityNames = regionCityNames(regionCities);
        boolean unrestricted = false;
        boolean schoolCityUnresolved = false;
        Set<String> cities = new TreeSet<String>();
        for (String candidate : userRoles.split(",")) {
            String role = candidate.trim();
            if (role.isEmpty()) {
                continue;
            }
            if ("SUPER_ADMIN".equals(role)) {
                // 超级管理员不受角色功能划分限制，数据范围不限城市（spec.md#用户与角色，2026-12-08 实现）
                unrestricted = true;
                continue;
            }
            if ("SYSTEM_ADMIN".equals(role)) {
                // 系统配置数据（INV-15/16），不授予业务记录明细；功能门在控制器显式 403
                continue;
            }
            if ("DATA_ANALYST".equals(role) || "PROGRAM_DIRECTOR".equals(role)) {
                // 数据分析员授权范围=职责内全部原始与治理数据不限城市；专业负责人=全校业务数据（B-04）
                unrestricted = true;
            } else if ("TEACHER".equals(role)) {
                // 教师=本校数据+公开统计；本校=学校所在城市（REQ-13）；未配置不猜测 → 显式拒绝
                if (schoolCityName == null) {
                    schoolCityUnresolved = true;
                } else {
                    cities.add(schoolCityName);
                }
            } else if ("AUDITOR".equals(role)) {
                // 审计员=本校+长三角（清单）；学校城市未配置退化为仅长三角清单（不猜测本校）
                if (schoolCityName != null) {
                    cities.add(schoolCityName);
                }
                cities.addAll(regionCityNames);
            } else {
                throw new IllegalStateException("unmapped role for data scope: " + role);
            }
        }
        return new DataScope(unrestricted, cities, schoolCityUnresolved);
    }

    /** 学校所在城市：显式配置才可用；null 视图/未配置/空值均不得猜测（REQ-13）。 */
    private static String schoolCityName(SchoolCityConfigView schoolCity) {
        if (schoolCity == null || !Boolean.TRUE.equals(schoolCity.getConfigured())
                || schoolCity.getValue() == null || schoolCity.getValue().trim().isEmpty()) {
            return null;
        }
        return schoolCity.getValue().trim();
    }

    /** 长三角城市清单（B-04）；null 视图/空清单视为空清单。 */
    private static List<String> regionCityNames(RegionCitiesConfigView regionCities) {
        if (regionCities == null || regionCities.getValue() == null) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<String>();
        for (String city : regionCities.getValue()) {
            if (city != null && !city.trim().isEmpty()) {
                names.add(city.trim());
            }
        }
        return names;
    }

    /** 角色数据范围（plan.md#2.5：业务服务执行服务端过滤/拒绝）。 */
    public static final class DataScope {

        private final boolean unrestricted;
        private final Set<String> cities;
        private final boolean schoolCityUnresolved;

        private DataScope(boolean unrestricted, Set<String> cities, boolean schoolCityUnresolved) {
            this.unrestricted = unrestricted;
            this.cities = cities;
            this.schoolCityUnresolved = schoolCityUnresolved;
        }

        /** true=授权范围内全部数据（不限城市，B-04）。 */
        public boolean isUnrestricted() {
            return unrestricted;
        }

        /** 允许城市集合（升序）；null=不限城市。下推 formalScope 按城市归属过滤（AC-03）。 */
        public List<String> getCities() {
            return unrestricted ? null : new ArrayList<String>(cities);
        }

        /** 学校所在城市未配置且本校数据不可判定（REQ-13）：显式拒绝，不得按任意城市放行。 */
        public boolean isSchoolCityUnresolved() {
            return schoolCityUnresolved && !unrestricted;
        }

        /** 缓存键角色范围标识（防跨角色缓存污染）：不限城市=FULL，否则=范围内城市集合。 */
        public String cacheKey() {
            if (unrestricted) {
                return "FULL";
            }
            StringBuilder key = new StringBuilder("CITY:");
            for (String city : cities) {
                if (key.length() > "CITY:".length()) {
                    key.append('|');
                }
                key.append(city);
            }
            return key.toString();
        }

        /**
         * 校验请求显式城市参数落在数据范围内（spec.md#AC-03 越权必须被拒绝并明确提示）。
         * 学校所在城市未配置 → 409 显式拒绝（不猜测）；范围外城市 → 403 显式拒绝（不得降级为空列表）。
         */
        public void checkRequest(List<String> requestedCities) {
            if (isSchoolCityUnresolved()) {
                throw new StateConflictException(
                        "学校所在城市未配置，无法判定本校数据范围；请系统管理员先配置学校所在城市后再查询"
                                + "（REQ-13 不猜测本地城市，不得按任意城市放行）");
            }
            if (unrestricted || requestedCities == null) {
                return;
            }
            for (String city : requestedCities) {
                if (city == null || city.trim().isEmpty()) {
                    continue;
                }
                if (!cities.contains(city.trim())) {
                    throw new ForbiddenOperationException(
                            "数据范围越权：城市" + city.trim() + "不在当前用户数据范围内"
                                    + "（plan.md#错误处理：越权 403 不得降级为空列表）");
                }
            }
        }
    }
}
