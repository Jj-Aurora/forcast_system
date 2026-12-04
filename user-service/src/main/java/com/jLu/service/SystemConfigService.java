package com.jLu.service;

// Implements: [REQ-03][REQ-13] tasks.md T055 — 系统参数维护与 school-city 内部读取
// plan.md#4.2 业务参数（学校城市等由用户服务统一保存并审计）、plan.md#3.4 内部端点（未配置/不可用不得猜测本地城市）
// 版本防并发（T054）：sys_system_config.version 乐观锁；长三角清单版本占位行（用户裁决 2026-11-30 方案 A：
//   清单本体存 sys_region_city 独立表，region-cities 占位行仅承载 version 做 CAS，冲突均 409）
import com.jLu.entity.SysRegionCity;
import com.jLu.entity.SystemConfig;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysRegionCityMapper;
import com.jLu.mapper.SysSystemConfigMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统参数服务（学校所在城市、长三角城市清单）。
 * <p>
 * 未配置语义（REQ-13）：参数行缺失或值空白 = 显式"未配置"（configured=false），
 * 不猜测本地城市；存储不可用时异常显式上抛（FAIL-FAST），不得降级为未配置。
 */
@Service
public class SystemConfigService {

    /** 长三角城市清单配置键（版本占位行；清单本体存 sys_region_city）。 */
    public static final String KEY_REGION_CITIES = "region-cities";

    private static final String DESC_REGION_CITIES = "长三角城市清单版本占位（清单本体存 sys_region_city）";

    private final SysSystemConfigMapper configMapper;
    private final SysRegionCityMapper regionCityMapper;
    private final AuditRecorder auditRecorder;

    public SystemConfigService(SysSystemConfigMapper configMapper,
                               SysRegionCityMapper regionCityMapper,
                               AuditRecorder auditRecorder) {
        this.configMapper = configMapper;
        this.regionCityMapper = regionCityMapper;
        this.auditRecorder = auditRecorder;
    }

    /** 按键读取参数详情；未知键显式 404。 */
    public Map<String, Object> getConfig(String key) {
        if (SystemConfig.KEY_SCHOOL_CITY.equals(key)) {
            return schoolCityView();
        }
        if (KEY_REGION_CITIES.equals(key)) {
            return regionCitiesView();
        }
        throw new ResourceNotFoundException("未知系统参数键：" + key);
    }

    /** 学校所在城市详情（全校统一参数，不按个人账户；REQ-13）。 */
    public Map<String, Object> schoolCityView() {
        return viewOf(load(SystemConfig.KEY_SCHOOL_CITY, SystemConfig::schoolCity));
    }

    /**
     * 更新学校所在城市（版本防并发）：expectedVersion 与当前版本不一致抛
     * {@link StateConflictException}（409），不覆盖、不写审计。
     */
    @Transactional
    public Map<String, Object> updateSchoolCity(String value, Long operatorId, long expectedVersion) {
        if (value == null || value.trim().isEmpty()) {
            throw new BusinessValidationException("value 不可为空");
        }
        String normalized = value.trim();
        Map<String, Object> row = configMapper.findByKey(SystemConfig.KEY_SCHOOL_CITY);
        boolean newRow = (row == null);
        SystemConfig config = newRow ? SystemConfig.schoolCity() : entityFrom(row);
        config.update(normalized, operatorId, expectedVersion);
        persist(config, newRow, expectedVersion);
        audit(config.configKey(), "{\"key\":\"" + config.configKey() + "\",\"value\":\"" + normalized
                + "\",\"version\":" + config.version() + "}", operatorId);
        return viewOf(config);
    }

    /** 长三角城市清单详情（版本取 region-cities 占位行；清单未维护时返回默认沪苏浙皖主要城市，REQ-02）。 */
    public Map<String, Object> regionCitiesView() {
        Map<String, Object> row = configMapper.findByKey(KEY_REGION_CITIES);
        long version = (row == null) ? 1L : ((Number) row.get("version")).longValue();
        Map<String, Object> view = new HashMap<>();
        view.put("key", KEY_REGION_CITIES);
        view.put("cities", effectiveCityNames());
        view.put("version", version);
        return view;
    }

    /**
     * 内部读取长三角城市清单（镜像 school-city 视图形状 {key, configured, value, version}，
     * tasks.md T109/T110 供数据服务区域对比）：configured=清单是否已显式维护（sys_region_city 非空）；
     * 未维护时显式 configured=false，value 仍为 REQ-02 默认清单（spec.md 术语表"清单默认含沪苏浙皖主要城市"），
     * 不猜测也不阻断区域对比；存储不可用时异常显式上抛（FAIL-FAST）。
     */
    public Map<String, Object> regionCitiesConfigView() {
        List<Map<String, Object>> rows = regionCityMapper.findAll();
        boolean configured = !rows.isEmpty();
        List<String> cities = new ArrayList<>();
        if (configured) {
            for (Map<String, Object> row : rows) {
                cities.add((String) row.get("city_name"));
            }
        } else {
            cities.addAll(defaultCityNames());
        }
        Map<String, Object> row = configMapper.findByKey(KEY_REGION_CITIES);
        Map<String, Object> view = new HashMap<>();
        view.put("key", KEY_REGION_CITIES);
        view.put("configured", configured);
        view.put("value", cities);
        view.put("version", row == null ? 1L : ((Number) row.get("version")).longValue());
        return view;
    }

    /**
     * 全量替换长三角城市清单（版本防并发）：先对 region-cities 占位行 CAS，
     * 成功后替换 sys_region_city 全量行（同一事务）；冲突抛 {@link StateConflictException}（409）。
     */
    @Transactional
    public Map<String, Object> updateRegionCities(List<String> cities, Long operatorId, long expectedVersion) {
        List<String> normalized = normalizeCities(cities);
        Map<String, Object> row = configMapper.findByKey(KEY_REGION_CITIES);
        boolean newRow = (row == null);
        SystemConfig placeholder = newRow
                ? SystemConfig.create(KEY_REGION_CITIES, DESC_REGION_CITIES)
                : entityFrom(row);
        placeholder.update(null, operatorId, expectedVersion);
        persist(placeholder, newRow, expectedVersion);

        regionCityMapper.deleteAll();
        Set<String> defaults = defaultCityNames();
        for (String city : normalized) {
            regionCityMapper.insertCity(city, defaults.contains(city) ? 1 : 0);
        }

        audit(KEY_REGION_CITIES, "{\"key\":\"" + KEY_REGION_CITIES + "\",\"cities\":\""
                + join(normalized) + "\",\"version\":" + placeholder.version() + "}", operatorId);

        Map<String, Object> view = new HashMap<>();
        view.put("key", KEY_REGION_CITIES);
        view.put("cities", normalized);
        view.put("version", placeholder.version());
        return view;
    }

    // ===== 内部 =====

    private SystemConfig load(String key, java.util.function.Supplier<SystemConfig> factory) {
        Map<String, Object> row = configMapper.findByKey(key);
        return (row == null) ? factory.get() : entityFrom(row);
    }

    private static SystemConfig entityFrom(Map<String, Object> row) {
        Number version = (Number) row.get("version");
        Number updatedBy = (Number) row.get("updated_by");
        return new SystemConfig((String) row.get("config_key"), (String) row.get("config_value"),
                (String) row.get("description"),
                updatedBy == null ? null : updatedBy.longValue(), version.longValue());
    }

    /** 持久化：新行插入；旧行乐观锁 CAS（0 行 = 并发冲突，409）。 */
    private void persist(SystemConfig config, boolean newRow, long expectedVersion) {
        if (newRow) {
            configMapper.insert(config.configKey(), config.configValue(), config.description(),
                    config.updatedBy(), config.version());
            return;
        }
        int updated = configMapper.updateValue(config.configKey(), config.configValue(),
                config.updatedBy(), config.version(), expectedVersion);
        if (updated == 0) {
            throw new StateConflictException("系统参数并发更新冲突：" + config.configKey());
        }
    }

    private void audit(String key, String detail, Long operatorId) {
        auditRecorder.record(AuditRecord.builder()
                .operationType("CONFIG_UPDATE")
                .targetType("CONFIG")
                .targetId(key)
                .actor(String.valueOf(operatorId != null ? operatorId : 0L))
                .scope("GLOBAL")
                .detail(detail)
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());
    }

    private static Map<String, Object> viewOf(SystemConfig config) {
        Map<String, Object> view = new HashMap<>();
        view.put("key", config.configKey());
        view.put("value", config.configValue());
        view.put("configured", config.isConfigured());
        view.put("version", config.version());
        return view;
    }

    /** 有效清单：表有行以表为准；未维护时返回默认沪苏浙皖主要城市（REQ-02 默认清单）。 */
    private List<String> effectiveCityNames() {
        List<Map<String, Object>> rows = regionCityMapper.findAll();
        if (rows.isEmpty()) {
            return new ArrayList<>(defaultCityNames());
        }
        List<String> names = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            names.add((String) row.get("city_name"));
        }
        return names;
    }

    private static Set<String> defaultCityNames() {
        Set<String> names = new LinkedHashSet<>();
        for (SysRegionCity city : SysRegionCity.defaultCities()) {
            names.add(city.cityName());
        }
        return names;
    }

    private static List<String> normalizeCities(List<String> cities) {
        if (cities == null || cities.isEmpty()) {
            throw new BusinessValidationException("cities 不可为空");
        }
        List<String> normalized = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String city : cities) {
            if (city == null || city.trim().isEmpty()) {
                throw new BusinessValidationException("城市名不可为空白");
            }
            String name = city.trim();
            if (!seen.add(name)) {
                throw new BusinessValidationException("城市名重复：" + name);
            }
            normalized.add(name);
        }
        return normalized;
    }

    private static String join(List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (String name : names) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(name);
        }
        return sb.toString();
    }
}
