package com.jLu.service;

// Implements: [REQ-02] [AC-03] tasks.md T402 — 查询结果缓存键必须含角色范围（防跨角色缓存污染，锚定测试）
// spec.md#非功能需求-缓存（缓存只提速不改口径）：同请求不同数据范围不得共用缓存条目，否则教师（本校）
// 与数据分析员（全量）结果互相污染。键构成=端点+角色范围标识+查询参数（AnalysisQueryService/
// DashboardService 注入 scope.cacheKey()），本用例锚定角色范围确实进入 Redis 键。
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.AnalysisQueryRequest;
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.mapper.AnalysisQueryMapper;
import com.jLu.mapper.DashboardMetricsMapper;
import com.jLu.mapper.FormalRecordQueryMapper;
import com.jLu.mapper.StandardSkillTagMapper;
import com.jLu.mapper.TargetEnterpriseMapper;
import com.jLu.service.support.QueryResultCache;
import com.jLu.support.FixedClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DataScopeCacheKeyTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private UserConfigClient userConfigClient;
    private AnalysisQueryService analysisQueryService;
    private DashboardService dashboardService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        redisTemplate = Mockito.mock(StringRedisTemplate.class, Mockito.RETURNS_DEEP_STUBS);
        valueOperations = redisTemplate.opsForValue();
        QueryResultCache cache = new QueryResultCache(redisTemplate, Duration.ofMinutes(5));

        AnalysisQueryMapper analysisQueryMapper = Mockito.mock(AnalysisQueryMapper.class);
        Mockito.when(analysisQueryMapper.aggregateBy(Mockito.any(AnalysisFilter.class), Mockito.anyString()))
                .thenReturn(new ArrayList<Map<String, Object>>());
        FormalRecordQueryMapper formalRecordQueryMapper = Mockito.mock(FormalRecordQueryMapper.class);
        StandardSkillTagMapper standardSkillTagMapper = Mockito.mock(StandardSkillTagMapper.class);
        Mockito.when(standardSkillTagMapper.findActiveStandardTags())
                .thenReturn(new ArrayList<Map<String, Object>>());
        DashboardMetricsMapper dashboardMetricsMapper = Mockito.mock(DashboardMetricsMapper.class);
        Mockito.when(dashboardMetricsMapper.monthlyTagCounts(Mockito.any(AnalysisFilter.class)))
                .thenReturn(new ArrayList<Map<String, Object>>());
        Map<String, Object> ring = new HashMap<String, Object>();
        ring.put("software_total", 0L);
        ring.put("collaborative_count", 0L);
        Mockito.when(dashboardMetricsMapper.ringCounts(Mockito.any(AnalysisFilter.class))).thenReturn(ring);

        userConfigClient = Mockito.mock(UserConfigClient.class);
        SchoolCityConfigView school = new SchoolCityConfigView();
        school.setKey("school-city");
        school.setConfigured(Boolean.TRUE);
        school.setValue("上海");
        RegionCitiesConfigView regions = new RegionCitiesConfigView();
        regions.setKey("region-cities");
        regions.setConfigured(Boolean.TRUE);
        regions.setValue(Arrays.asList("苏州", "杭州"));
        Mockito.when(userConfigClient.getSchoolCity()).thenReturn(school);
        Mockito.when(userConfigClient.getRegionCities()).thenReturn(regions);

        analysisQueryService = new AnalysisQueryService(
                analysisQueryMapper, formalRecordQueryMapper, cache, userConfigClient);
        dashboardService = new DashboardService(
                formalRecordQueryMapper, dashboardMetricsMapper,
                Mockito.mock(TargetEnterpriseMapper.class), standardSkillTagMapper,
                Mockito.mock(CourseCoverageClient.class), userConfigClient,
                FixedClock.at(Instant.parse("2026-12-03T10:00:00Z")), cache);
    }

    @Test
    @DisplayName("[REQ-02][AC-03] 缓存键含角色范围：同请求教师（本校）与数据分析员（全量）不共用缓存条目")
    void cacheKeys_shouldIncludeRoleScope_neverSharedAcrossScopes() {
        AnalysisQueryRequest request = new AnalysisQueryRequest();
        request.setDimension("city");
        request.setFilter(new AnalysisFilter());

        analysisQueryService.buildQuery(request, "TEACHER");
        analysisQueryService.buildQuery(request, "DATA_ANALYST");
        dashboardService.buildMetrics(new AnalysisFilter(), "TEACHER");
        dashboardService.buildMetrics(new AnalysisFilter(), "DATA_ANALYST");

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        Mockito.verify(valueOperations, Mockito.times(4))
                .set(keys.capture(), Mockito.anyString(), Mockito.any(Duration.class));
        List<String> captured = keys.getAllValues();
        assertThat(captured.get(0)).as("查询结果缓存键含角色范围（教师=本校上海）").contains("CITY:上海");
        assertThat(captured.get(1)).as("查询结果缓存键含角色范围（数据分析员=全量）").contains("FULL");
        assertThat(captured.get(2)).as("指标卡缓存键含角色范围（教师=本校上海）").contains("CITY:上海");
        assertThat(captured.get(3)).as("指标卡缓存键含角色范围（数据分析员=全量）").contains("FULL");
        assertThat(captured.get(0)).as("同请求不同角色范围缓存键互异（防跨角色缓存污染）")
                .isNotEqualTo(captured.get(1));
        assertThat(captured.get(2)).isNotEqualTo(captured.get(3));
    }

    @Test
    @DisplayName("[REQ-02][AC-03] 缓存键含角色范围：其余查询入口（jobs/skill-hotness/software-trend/regions/ai-collaboration）同样不跨范围共用缓存条目")
    void cacheKeys_remainingQueryEntries_shouldIncludeRoleScope_neverSharedAcrossScopes() {
        AnalysisFilter filter = new AnalysisFilter();

        dashboardService.buildJobDemand(filter, 1, 10, "TEACHER");
        dashboardService.buildJobDemand(filter, 1, 10, "DATA_ANALYST");
        dashboardService.buildSkillHotness(filter, 1, 10, "TEACHER");
        dashboardService.buildSkillHotness(filter, 1, 10, "DATA_ANALYST");
        dashboardService.buildSoftwareTrend(filter, 3, "TEACHER");
        dashboardService.buildSoftwareTrend(filter, 3, "DATA_ANALYST");
        dashboardService.buildRegionComparison(filter, "TEACHER");
        dashboardService.buildRegionComparison(filter, "DATA_ANALYST");
        dashboardService.buildAiCollaborationRing(filter, "TEACHER");
        dashboardService.buildAiCollaborationRing(filter, "DATA_ANALYST");

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        Mockito.verify(valueOperations, Mockito.times(10))
                .set(keys.capture(), Mockito.anyString(), Mockito.any(Duration.class));
        List<String> captured = keys.getAllValues();
        for (int i = 0; i < captured.size(); i += 2) {
            assertThat(captured.get(i)).as("缓存键含角色范围（教师=本校上海）").contains("CITY:上海");
            assertThat(captured.get(i + 1)).as("缓存键含角色范围（数据分析员=全量）").contains("FULL");
            assertThat(captured.get(i)).as("同请求不同角色范围缓存键互异（防跨角色缓存污染）")
                    .isNotEqualTo(captured.get(i + 1));
        }
    }

    @Test
    @DisplayName("[spec.md#用户与角色 2026-12-08 裁决] SUPER_ADMIN 不受角色功能划分限制：数据范围不限城市（缓存键=FULL）")
    void cacheKey_superAdmin_shouldResolveUnrestrictedScope() {
        AnalysisQueryRequest request = new AnalysisQueryRequest();
        request.setDimension("city");
        request.setFilter(new AnalysisFilter());

        analysisQueryService.buildQuery(request, "SUPER_ADMIN");

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        Mockito.verify(valueOperations).set(keys.capture(), Mockito.anyString(), Mockito.any(Duration.class));
        assertThat(keys.getValue()).as("超级管理员数据范围不限城市（GLOBAL→FULL）").contains("FULL");
    }
}
