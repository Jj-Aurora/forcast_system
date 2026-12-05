package com.jLu.controller;

// Implements: [REQ-27][AC-35] tasks.md T133 — 课程匹配 API 测试
// spec.md#REQ-27（按相同标准技能标签匹配岗位需求与课程技能知识点关联；技能知识点与技能标签是不同对象；
//                数据不足时明确提示无法形成完整匹配结论）、spec.md#AC-35（Given 某岗位标准技能标签未被任何课程技能知识点关联 /
//                When 执行课程匹配分析 / Then 按相同标准技能标签识别该缺口并作为调整建议依据）。
// 口径（plan.md#1.3 风险①）：本 API 缺口=筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签（AC-35 方向），
// 与 DashboardMetrics.courseUncoveredCount（课程关联标签−筛选范围岗位标签，spec 术语表"课程未覆盖标签"）方向相反；
// 禁止复用其字段或 SQL，本测试独立断言缺口方向（plan.md#1.3）。
// 远程（课程服务覆盖快照）失败 → 整体显式不可用 503，不伪造覆盖/缺口结论（plan.md#1.5、plan.md#2.6 课程匹配）；
// 数据不足（无岗位需求标签/无课程关联）→ 显式数据充分性标记"无法形成完整匹配结论"，不给伪 0（REQ-27 异常处理）。
// 响应结构逐字段对齐 contracts/course-matching-view.sample.json（契约同形断言，ID 字符串序列化）。
// 权限沿用 JobDemandControllerTest 既有矩阵（未登录 401、SYSTEM_ADMIN 403、
// TEACHER/DATA_ANALYST/PROGRAM_DIRECTOR/AUDITOR 放行，INV-15/16）。
// 测试范式（tasks.md T133 硬约束）：POJO 直接 new Controller，不开 Spring；Mapper/远程 Client 以 Mockito 打桩。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.client.CourseCoverageClient;
import com.jLu.client.UserConfigClient;
import com.jLu.dto.AnalysisFilter;
import com.jLu.dto.CourseCoverageRequest;
import com.jLu.dto.CourseCoverageSnapshot;
import com.jLu.dto.RegionCitiesConfigView;
import com.jLu.dto.SchoolCityConfigView;
import com.jLu.mapper.CourseMatchingMapper;
import com.jLu.service.CourseMatchingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CourseMatchingControllerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private CourseMatchingMapper courseMatchingMapper;
    private CourseCoverageClient courseCoverageClient;
    private CourseMatchingController controller;

    @BeforeEach
    void setup() {
        courseMatchingMapper = Mockito.mock(CourseMatchingMapper.class);
        courseCoverageClient = Mockito.mock(CourseCoverageClient.class);
        // 数据范围配置（[REQ-02] [AC-03]）：本校=上海（Mapper 打桩出数，范围过滤不改变既有口径数值）
        UserConfigClient userConfigClient = Mockito.mock(UserConfigClient.class);
        SchoolCityConfigView school = new SchoolCityConfigView();
        school.setKey("school-city");
        school.setConfigured(Boolean.TRUE);
        school.setValue("上海");
        RegionCitiesConfigView regions = new RegionCitiesConfigView();
        regions.setKey("region-cities");
        regions.setConfigured(Boolean.TRUE);
        regions.setValue(Arrays.asList("上海", "苏州"));
        Mockito.when(userConfigClient.getSchoolCity()).thenReturn(school);
        Mockito.when(userConfigClient.getRegionCities()).thenReturn(regions);
        controller = new CourseMatchingController(
                new CourseMatchingService(courseMatchingMapper, courseCoverageClient, userConfigClient));
    }

    // ================= Happy Path：覆盖/缺口按相同标准技能标签比较（REQ-27/AC-35） =================

    @Test
    @DisplayName("[REQ-27][AC-35] 岗位需求标签未被课程技能知识点关联 → 识别为缺口；被关联 → 覆盖；按相同标准技能标签比较")
    void courseMatching_shouldSplitDemandTagsIntoCoveredAndGap_bySameStandardTag() {
        // 筛选范围内岗位需求标签：9001/9002/9003；课程技能知识点仅关联 9002
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any())).thenReturn(Arrays.asList(
                demandRow(9001L, "Java", 3L),
                demandRow(9002L, "MySQL", 2L),
                demandRow(9003L, "Kubernetes", 1L)));
        Mockito.when(courseCoverageClient.getCoverage(Mockito.any(CourseCoverageRequest.class)))
                .thenReturn(snapshot(Arrays.asList("9002"), true));

        ResponseEntity<?> response = controller.courseMatching("2026-03-01", "2026-03-31",
                null, null, null, null, 7L, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        // 覆盖：被课程技能知识点关联的岗位需求标签
        assertThat(body.path("coveredTags")).hasSize(1);
        assertThat(body.path("coveredTags").get(0).path("standardTagId").asText()).isEqualTo("9002");
        assertThat(body.path("coveredTags").get(0).path("tagName").asText()).isEqualTo("MySQL");
        assertThat(body.path("coveredTags").get(0).path("demandCount").asLong()).isEqualTo(2L);
        // 缺口（AC-35）：筛选范围内岗位需求标签中未被课程技能知识点覆盖的标签，可作为调整建议依据；
        // 方向与"课程未覆盖标签"（课程关联标签−筛选范围岗位标签）相反，不复用其字段（plan.md#1.3）
        assertThat(body.path("gapTags")).hasSize(2);
        assertThat(body.path("gapTags").get(0).path("standardTagId").asText()).isEqualTo("9001");
        assertThat(body.path("gapTags").get(0).path("demandCount").asLong()).isEqualTo(3L);
        assertThat(body.path("gapTags").get(1).path("standardTagId").asText()).isEqualTo("9003");
        assertThat(body.path("dataSufficient").asBoolean()).isTrue();
        assertThat(body.path("dataSufficiencyNote").asText()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-27] 覆盖快照按相同标准技能标签请求：携带筛选范围内需求标签全集与可选课程体系")
    void courseMatching_shouldRequestCoverageSnapshot_withDemandTagIdsAndCurriculum() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any())).thenReturn(Arrays.asList(
                demandRow(9001L, "Java", 3L),
                demandRow(9002L, "MySQL", 2L)));
        Mockito.when(courseCoverageClient.getCoverage(Mockito.any(CourseCoverageRequest.class)))
                .thenReturn(snapshot(Arrays.asList("9001"), true));

        controller.courseMatching(null, null, null, null, null, null, 7L, 1L, "TEACHER");

        ArgumentCaptor<CourseCoverageRequest> captor = ArgumentCaptor.forClass(CourseCoverageRequest.class);
        Mockito.verify(courseCoverageClient).getCoverage(captor.capture());
        assertThat(captor.getValue().getStandardTagIds()).containsExactly("9001", "9002");
        assertThat(captor.getValue().getCurriculumId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("[plan.md#3.5] 响应结构与 contracts/course-matching-view.sample.json 同形（契约测试，ID 字符串序列化）")
    void courseMatching_shouldMatchContractSampleShape() throws Exception {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any())).thenReturn(Arrays.asList(
                demandRow(9002L, "MySQL", 2L),
                demandRow(9003L, "Kubernetes", 1L)));
        Mockito.when(courseCoverageClient.getCoverage(Mockito.any(CourseCoverageRequest.class)))
                .thenReturn(snapshot(Arrays.asList("9002"), true));

        ResponseEntity<?> response = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "TEACHER");
        JsonNode actual = OBJECT_MAPPER.valueToTree(response.getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "course-matching-view.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "course-matching-view.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    // ================= 数据充分性：显式"无法形成完整匹配结论"，不给伪 0（REQ-27） =================

    @Test
    @DisplayName("[REQ-27] 无岗位需求标签（数据不足）：显式提示无法形成完整匹配结论，不给伪 0 结论")
    void courseMatching_noDemandTags_shouldMarkInsufficientWithoutFakeZeroConclusion() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any()))
                .thenReturn(new ArrayList<Map<String, Object>>());

        ResponseEntity<?> response = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("dataSufficient").asBoolean()).isFalse();
        assertThat(body.path("dataSufficiencyNote").asText()).contains("无法形成完整匹配结论");
        // 不给伪 0：不输出看似成立的空覆盖/空缺口结论
        assertThat(body.path("coveredTags")).isEmpty();
        assertThat(body.path("gapTags")).isEmpty();
        // 无需求标签时不发起远程调用
        Mockito.verifyNoInteractions(courseCoverageClient);
    }

    @Test
    @DisplayName("[REQ-27] 课程关联数据不足（覆盖快照 dataSufficient=false）：显式提示无法形成完整匹配结论，不伪造覆盖/缺口")
    void courseMatching_insufficientCoverageSnapshot_shouldMarkInsufficientWithoutFabricatedResult() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any()))
                .thenReturn(Arrays.asList(demandRow(9001L, "Java", 3L)));
        Mockito.when(courseCoverageClient.getCoverage(Mockito.any(CourseCoverageRequest.class)))
                .thenReturn(snapshot(new ArrayList<String>(), false));

        ResponseEntity<?> response = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        assertThat(body.path("dataSufficient").asBoolean()).isFalse();
        assertThat(body.path("dataSufficiencyNote").asText()).contains("无法形成完整匹配结论");
        assertThat(body.path("coveredTags")).isEmpty();
        assertThat(body.path("gapTags")).isEmpty();
    }

    // ================= 远程失败：整体显式不可用 503（plan.md#1.5/2.6） =================

    @Test
    @DisplayName("[plan.md#1.5][plan.md#2.6] 课程服务覆盖快照失败：整体显式不可用 503，不伪造覆盖/缺口结论")
    void courseMatching_courseCoverageUnavailable_shouldReturn503Explicitly() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any()))
                .thenReturn(Arrays.asList(demandRow(9001L, "Java", 3L)));
        Mockito.when(courseCoverageClient.getCoverage(Mockito.any(CourseCoverageRequest.class)))
                .thenThrow(new RuntimeException("connect timeout"));

        ResponseEntity<?> response = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "DATA_ANALYST");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(503);
        // 显式失败保留服务与诊断上下文（plan.md#1.6），不以 0/空结论冒充
        assertThat(body.path("message").asText()).contains("/internal/course-coverage");
    }

    @Test
    @DisplayName("[plan.md#1.5] 覆盖快照为空响应：显式 503，不以空快照冒充无覆盖")
    void courseMatching_nullCoverageSnapshot_shouldReturn503() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any()))
                .thenReturn(Arrays.asList(demandRow(9001L, "Java", 3L)));
        Mockito.when(courseCoverageClient.getCoverage(Mockito.any(CourseCoverageRequest.class)))
                .thenReturn(null);

        ResponseEntity<?> response = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(503);
    }

    // ================= 权限矩阵（INV-15/16，沿用 JobDemandControllerTest） =================

    @Test
    @DisplayName("[INV-15/16] 鉴权：未登录 401；系统管理员数据范围为系统配置数据 → 403；业务四角色放行")
    void courseMatching_shouldEnforceRoleGate() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any()))
                .thenReturn(new ArrayList<Map<String, Object>>());

        ResponseEntity<?> unauthenticated = controller.courseMatching(null, null,
                null, null, null, null, null, null, null);
        ResponseEntity<?> admin = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "SYSTEM_ADMIN");
        ResponseEntity<?> teacher = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "TEACHER");
        ResponseEntity<?> analyst = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "DATA_ANALYST");
        ResponseEntity<?> director = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "PROGRAM_DIRECTOR");
        ResponseEntity<?> auditor = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "AUDITOR");
        ResponseEntity<?> stranger = controller.courseMatching(null, null,
                null, null, null, null, null, 1L, "UNKNOWN_ROLE");

        assertThat(unauthenticated.getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.getStatusCodeValue()).isEqualTo(403);
        assertThat(teacher.getStatusCodeValue()).isEqualTo(200);
        assertThat(analyst.getStatusCodeValue()).isEqualTo(200);
        assertThat(director.getStatusCodeValue()).isEqualTo(200);
        assertThat(auditor.getStatusCodeValue()).isEqualTo(200);
        assertThat(stranger.getStatusCodeValue()).isEqualTo(403);
    }

    // ================= 参数与统计口径 =================

    @Test
    @DisplayName("[plan.md#3.3] 非法参数：standardTagIds 非数字或时间格式非法 → 400 显式拒绝")
    void courseMatching_invalidFilter_shouldReturn400() {
        ResponseEntity<?> badTagIds = controller.courseMatching(null, null,
                null, null, null, Arrays.asList("not-a-number"), null, 1L, "DATA_ANALYST");
        ResponseEntity<?> badFrom = controller.courseMatching("2026-13-99", null,
                null, null, null, null, null, 1L, "DATA_ANALYST");

        assertThat(badTagIds.getStatusCodeValue()).isEqualTo(400);
        assertThat(badFrom.getStatusCodeValue()).isEqualTo(400);
    }

    @Test
    @DisplayName("[统计口径] 期间归一化：from 含、to 不含（[日 00:00, to 日+1)）后才进入聚合 SQL（INV-01）")
    void courseMatching_shouldNormalizePeriod_beforeAggregation() {
        Mockito.when(courseMatchingMapper.findDemandTagCounts(Mockito.any()))
                .thenReturn(new ArrayList<Map<String, Object>>());

        controller.courseMatching("2026-03-01", "2026-03-31",
                null, null, null, null, null, 1L, "DATA_ANALYST");

        ArgumentCaptor<AnalysisFilter> captor = ArgumentCaptor.forClass(AnalysisFilter.class);
        Mockito.verify(courseMatchingMapper).findDemandTagCounts(captor.capture());
        assertThat(captor.getValue().getFrom()).isEqualTo("2026-03-01 00:00:00");
        assertThat(captor.getValue().getTo()).isEqualTo("2026-04-01 00:00:00");
    }

    // ================= 契约同形断言工具 =================

    private static void assertSameShape(JsonNode expected, JsonNode actual) {
        assertThat(actual.getNodeType()).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            List<String> expectedNames = new ArrayList<String>();
            expected.fieldNames().forEachRemaining(expectedNames::add);
            List<String> actualNames = new ArrayList<String>();
            actual.fieldNames().forEachRemaining(actualNames::add);
            assertThat(actualNames).containsExactlyInAnyOrderElementsOf(expectedNames);
            for (String name : expectedNames) {
                assertSameShape(expected.get(name), actual.get(name));
            }
        } else if (expected.isArray()) {
            assertThat(actual.size()).isEqualTo(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                assertSameShape(expected.get(i), actual.get(i));
            }
        }
    }

    // ================= 夹具 =================

    private static Map<String, Object> demandRow(long tagId, String tagName, long demandCount) {
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("tag_id", tagId);
        row.put("tag_name", tagName);
        row.put("demand_count", demandCount);
        return row;
    }

    private static CourseCoverageSnapshot snapshot(List<String> coveredTagIds, boolean dataSufficient) {
        CourseCoverageSnapshot snapshot = new CourseCoverageSnapshot();
        snapshot.setCoveredTagIds(coveredTagIds);
        snapshot.setDataSufficient(dataSufficient);
        return snapshot;
    }
}
