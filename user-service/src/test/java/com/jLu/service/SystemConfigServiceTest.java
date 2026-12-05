package com.jLu.service;

// Implements: [REQ-03][REQ-13] tasks.md T054 — 系统参数 API 测试
// 验收追溯（tasks.md T054）：
//   ① GET/PUT /admin/configs/{key}（学校城市、长三角清单），版本防并发；
//   ② GET /internal/configs/school-city 供数据服务读取，未配置时显式返回未配置状态（REQ-13 不得猜测）。
// 长三角清单口径（用户裁决 2026-11-30 方案 A）：清单本体存 sys_region_city 独立表，
//   sys_system_config 仅存 region-cities 版本占位行做乐观锁，两 key 版本语义统一、冲突均 409。
import com.jLu.entity.SysRegionCity;
import com.jLu.entity.SystemConfig;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysRegionCityMapper;
import com.jLu.mapper.SysSystemConfigMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SystemConfigServiceTest {

    private SysSystemConfigMapper configMapper;
    private SysRegionCityMapper cityMapper;
    private List<AuditRecord> auditWritten;
    private SystemConfigService service;

    @BeforeEach
    void setUp() {
        configMapper = mock(SysSystemConfigMapper.class);
        cityMapper = mock(SysRegionCityMapper.class);
        auditWritten = new ArrayList<>();
        AuditRecorder recorder = new AuditRecorder(auditWritten::add, "user-service");
        service = new SystemConfigService(configMapper, cityMapper, recorder);
    }

    /** sys_system_config 行（键名与 DB 列名一致）。 */
    private static Map<String, Object> configRow(String key, String value, long version) {
        Map<String, Object> row = new HashMap<>();
        row.put("config_key", key);
        row.put("config_value", value);
        row.put("description", "参数");
        row.put("updated_by", 1L);
        row.put("version", version);
        return row;
    }

    private static Map<String, Object> cityRow(String cityName) {
        Map<String, Object> row = new HashMap<>();
        row.put("city_name", cityName);
        return row;
    }

    // ===== 学校城市：未配置显式态（REQ-13 不得猜测） =====

    @Test
    @DisplayName("REQ-13 未配置不猜测：无参数行时显式返回 configured=false、value=null、version=1")
    void getSchoolCity_noRow_returnsExplicitUnconfigured() {
        when(configMapper.findByKey("school-city")).thenReturn(null);

        Map<String, Object> view = service.getConfig(SystemConfig.KEY_SCHOOL_CITY);

        assertThat(view.get("configured")).isEqualTo(false);
        assertThat(view.get("value")).isNull();
        assertThat(view.get("version")).isEqualTo(1L);
    }

    @Test
    @DisplayName("REQ-13 未配置不猜测：值为空白仍显式返回未配置态")
    void getSchoolCity_blankValue_returnsUnconfigured() {
        when(configMapper.findByKey("school-city")).thenReturn(configRow("school-city", "  ", 3L));

        Map<String, Object> view = service.getConfig(SystemConfig.KEY_SCHOOL_CITY);

        assertThat(view.get("configured")).isEqualTo(false);
        assertThat(view.get("value")).isEqualTo("  ");
        assertThat(view.get("version")).isEqualTo(3L);
    }

    @Test
    @DisplayName("已配置时返回参数值与版本")
    void getSchoolCity_configured_returnsValueAndVersion() {
        when(configMapper.findByKey("school-city")).thenReturn(configRow("school-city", "上海", 2L));

        Map<String, Object> view = service.getConfig(SystemConfig.KEY_SCHOOL_CITY);

        assertThat(view.get("configured")).isEqualTo(true);
        assertThat(view.get("value")).isEqualTo("上海");
        assertThat(view.get("version")).isEqualTo(2L);
    }

    // ===== 版本防并发（T054 核心） =====

    @Test
    @DisplayName("版本防并发：expectedVersion 与当前版本不一致抛冲突，不落库不写审计")
    void updateSchoolCity_staleVersion_conflictNoWriteNoAudit() {
        when(configMapper.findByKey("school-city")).thenReturn(configRow("school-city", "上海", 2L));

        assertThatThrownBy(() -> service.updateSchoolCity("南京", 1L, 1L))
                .isInstanceOf(StateConflictException.class);

        verify(configMapper, never()).updateValue(anyString(), anyString(), org.mockito.ArgumentMatchers.<Long>any(),
                anyLong(), anyLong());
        verify(configMapper, never()).insert(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.<Long>any(), anyLong());
        assertThat(auditWritten).isEmpty();
    }

    @Test
    @DisplayName("版本一致更新成功：版本递增、返回新视图、写本地审计（T055 判据）")
    void updateSchoolCity_success_updatesRowIncrementsVersionWritesAudit() {
        when(configMapper.findByKey("school-city")).thenReturn(configRow("school-city", "上海", 2L));
        when(configMapper.updateValue("school-city", "南京", 42L, 3L, 2L)).thenReturn(1);

        Map<String, Object> view = service.updateSchoolCity("南京", 42L, 2L);

        assertThat(view.get("value")).isEqualTo("南京");
        assertThat(view.get("version")).isEqualTo(3L);
        assertThat(view.get("configured")).isEqualTo(true);
        verify(configMapper).updateValue("school-city", "南京", 42L, 3L, 2L);

        assertThat(auditWritten).hasSize(1);
        AuditRecord record = auditWritten.get(0);
        assertThat(record.operationType()).isEqualTo("CONFIG_UPDATE");
        assertThat(record.targetType()).isEqualTo("CONFIG");
        assertThat(record.targetId()).isEqualTo("school-city");
        assertThat(record.actor()).isEqualTo("42");
    }

    @Test
    @DisplayName("首次配置：无参数行时以 version=1 为基线插入，更新后 version=2")
    void updateSchoolCity_firstWrite_insertsWithVersion2() {
        when(configMapper.findByKey("school-city")).thenReturn(null);

        Map<String, Object> view = service.updateSchoolCity("上海", 7L, 1L);

        assertThat(view.get("version")).isEqualTo(2L);
        verify(configMapper).insert("school-city", "上海", "学校所在城市（全校统一参数）", 7L, 2L);
        assertThat(auditWritten).hasSize(1);
    }

    @Test
    @DisplayName("版本防并发：读取后行被并发改写（CAS 影响行数=0）抛冲突")
    void updateSchoolCity_casLost_raceConflict() {
        when(configMapper.findByKey("school-city")).thenReturn(configRow("school-city", "上海", 2L));
        when(configMapper.updateValue("school-city", "南京", 42L, 3L, 2L)).thenReturn(0);

        assertThatThrownBy(() -> service.updateSchoolCity("南京", 42L, 2L))
                .isInstanceOf(StateConflictException.class);

        assertThat(auditWritten).isEmpty();
    }

    @Test
    @DisplayName("value 空白抛业务校验异常（400 语义）")
    void updateSchoolCity_blankValue_validationError() {
        assertThatThrownBy(() -> service.updateSchoolCity("  ", 1L, 1L))
                .isInstanceOf(BusinessValidationException.class);
        verify(configMapper, never()).insert(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.<Long>any(), anyLong());
    }

    // ===== 长三角清单（key=region-cities） =====

    @Test
    @DisplayName("REQ-02 默认清单：清单未维护时返回默认沪苏浙皖主要城市，版本 1（T406-⑦ 参数详情形态 value/configured）")
    void getRegionCities_noRows_returnsDefaultCities() {
        when(configMapper.findByKey("region-cities")).thenReturn(null);
        when(cityMapper.findAll()).thenReturn(Collections.<Map<String, Object>>emptyList());

        Map<String, Object> view = service.getConfig(SystemConfigService.KEY_REGION_CITIES);

        @SuppressWarnings("unchecked")
        List<String> cities = (List<String>) view.get("value");
        assertThat(view.get("key")).isEqualTo("region-cities");
        assertThat(view.get("configured")).isEqualTo(false);
        assertThat(cities).containsExactlyInAnyOrderElementsOf(defaultCityNames());
        assertThat(view.get("version")).isEqualTo(1L);
    }

    @Test
    @DisplayName("已维护清单返回行内容与版本占位行版本（参数详情形态 value/configured）")
    void getRegionCities_returnsRowsAndPlaceholderVersion() {
        when(configMapper.findByKey("region-cities")).thenReturn(configRow("region-cities", null, 3L));
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(cityRow("上海"));
        rows.add(cityRow("南京"));
        when(cityMapper.findAll()).thenReturn(rows);

        Map<String, Object> view = service.getConfig(SystemConfigService.KEY_REGION_CITIES);

        assertThat(view.get("configured")).isEqualTo(true);
        assertThat(view.get("value")).isEqualTo(java.util.Arrays.asList("上海", "南京"));
        assertThat(view.get("version")).isEqualTo(3L);
    }

    @Test
    @DisplayName("替换清单成功：版本占位行 CAS 递增、全量替换 sys_region_city、写审计（T055 判据）")
    void updateRegionCities_success_replacesListBumpsVersionWritesAudit() {
        when(configMapper.findByKey("region-cities")).thenReturn(configRow("region-cities", null, 3L));
        when(configMapper.updateValue(org.mockito.ArgumentMatchers.eq("region-cities"),
                org.mockito.ArgumentMatchers.<String>any(), org.mockito.ArgumentMatchers.eq(5L),
                org.mockito.ArgumentMatchers.eq(4L), org.mockito.ArgumentMatchers.eq(3L))).thenReturn(1);

        Map<String, Object> view = service.updateRegionCities(java.util.Arrays.asList("上海", "信阳"), 5L, 3L);

        assertThat(view.get("version")).isEqualTo(4L);
        assertThat(view.get("configured")).isEqualTo(true);   // 维护后清单已显式配置（T406-⑦ 参数详情形态）
        assertThat(view.get("value")).isEqualTo(java.util.Arrays.asList("上海", "信阳"));
        verify(configMapper).updateValue(org.mockito.ArgumentMatchers.eq("region-cities"),
                org.mockito.ArgumentMatchers.<String>any(), org.mockito.ArgumentMatchers.eq(5L),
                org.mockito.ArgumentMatchers.eq(4L), org.mockito.ArgumentMatchers.eq(3L));
        verify(cityMapper).deleteAll();
        verify(cityMapper).insertCity("上海", 1);  // 沪苏浙皖默认清单成员
        verify(cityMapper).insertCity("信阳", 0);  // 管理员新增城市
        assertThat(auditWritten).hasSize(1);
        assertThat(auditWritten.get(0).targetId()).isEqualTo("region-cities");
    }

    @Test
    @DisplayName("版本防并发：长三角清单版本占位行冲突抛冲突，不替换清单")
    void updateRegionCities_staleVersion_conflictNoReplace() {
        when(configMapper.findByKey("region-cities")).thenReturn(configRow("region-cities", null, 3L));

        assertThatThrownBy(() -> service.updateRegionCities(java.util.Collections.singletonList("上海"), 5L, 1L))
                .isInstanceOf(StateConflictException.class);

        verify(cityMapper, never()).deleteAll();
        assertThat(auditWritten).isEmpty();
    }

    @Test
    @DisplayName("城市重复抛业务校验异常（400 语义）")
    void updateRegionCities_duplicateCity_validationError() {
        assertThatThrownBy(() -> service.updateRegionCities(java.util.Arrays.asList("上海", "上海"), 1L, 1L))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    @DisplayName("空清单抛业务校验异常（400 语义）")
    void updateRegionCities_emptyList_validationError() {
        assertThatThrownBy(() -> service.updateRegionCities(java.util.Collections.<String>emptyList(), 1L, 1L))
                .isInstanceOf(BusinessValidationException.class);
    }

    // ===== 公共 =====

    @Test
    @DisplayName("未知参数键抛资源未找到（404 语义）")
    void getConfig_unknownKey_throwsNotFound() {
        assertThatThrownBy(() -> service.getConfig("no-such-key"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("契约：school-city 视图结构与 contracts/internal-configs-school-city.sample.json 一致（tasks.md T054）")
    void schoolCityView_matchesContractSampleStructure() throws java.io.IOException {
        when(configMapper.findByKey("school-city")).thenReturn(configRow("school-city", "上海", 2L));

        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode actual =
                mapper.valueToTree(service.getConfig(SystemConfig.KEY_SCHOOL_CITY));
        com.fasterxml.jackson.databind.JsonNode sample =
                mapper.readTree(readContractSample());

        assertThat(fieldNames(actual)).isEqualTo(fieldNames(sample));
    }

    // ===== 长三角清单内部读取（镜像 school-city 写法，tasks.md T109/T110 供数据服务区域对比） =====

    @Test
    @DisplayName("region-cities 内部视图：清单未维护显式 configured=false，value 为 REQ-02 默认清单")
    void regionCitiesConfigView_unmaintained_returnsConfiguredFalseWithDefaultList() {
        when(configMapper.findByKey("region-cities")).thenReturn(null);
        when(cityMapper.findAll()).thenReturn(new ArrayList<Map<String, Object>>());

        Map<String, Object> view = service.regionCitiesConfigView();

        assertThat(view.get("key")).isEqualTo("region-cities");
        assertThat(view.get("configured")).isEqualTo(false);
        assertThat((List<Object>) view.get("value")).contains("上海", "南京", "杭州", "合肥");
        assertThat(view.get("version")).isEqualTo(1L);
    }

    @Test
    @DisplayName("region-cities 内部视图：维护后 configured=true，value 为清单本体（sys_region_city）")
    void regionCitiesConfigView_maintained_returnsConfiguredTrueWithMaintainedList() {
        when(configMapper.findByKey("region-cities")).thenReturn(configRow("region-cities", null, 2L));
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(cityRow("上海"));
        rows.add(cityRow("苏州"));
        when(cityMapper.findAll()).thenReturn(rows);

        Map<String, Object> view = service.regionCitiesConfigView();

        assertThat(view.get("configured")).isEqualTo(true);
        assertThat((List<Object>) view.get("value")).containsExactly("上海", "苏州");
        assertThat(view.get("version")).isEqualTo(2L);
    }

    private static java.util.Set<String> fieldNames(com.fasterxml.jackson.databind.JsonNode node) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static String readContractSample() throws java.io.IOException {
        java.nio.file.Path p = java.nio.file.Paths.get("contracts", "internal-configs-school-city.sample.json");
        if (!java.nio.file.Files.exists(p)) {
            p = java.nio.file.Paths.get("..", "contracts", "internal-configs-school-city.sample.json");
        }
        return new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static List<String> defaultCityNames() {
        List<String> names = new ArrayList<>();
        for (SysRegionCity city : SysRegionCity.defaultCities()) {
            names.add(city.cityName());
        }
        return names;
    }
}
