package com.jLu.controller;

// Implements: [REQ-25][AC-31][INV-11] tasks.md T139 — 专业调整建议查询与评审 API 测试（红→绿 TDD）
// plan.md#3.3：GET /adjustments/suggestions（批次/状态/类型筛选、评审进度）、GET /adjustments/suggestions/{id}
//   （依据快照、影响评估、依据充分性）、POST /adjustments/suggestions/{id}/review
//   （decision、comment、version；采纳单事务状态生效/不采纳；版本防覆盖 409）；对外路由套 /api/v1 既有约定。
// spec.md#REQ-25 异常分支：依据不足（ai_diagnostic 非空或 snapshot_json 缺失）不得以完整依据状态展示，
//   视图必须显式标注 basisSufficient=false + 说明（分支判定在 Service 层测试覆盖，本测试断言视图显式暴露）。
// 角色门（spec.md 用户与角色、INV-15/16 自裁矩阵）：读=TEACHER/PROGRAM_DIRECTOR/AUDITOR；
//   评审=仅 PROGRAM_DIRECTOR（REQ-25 专业负责人评审）；SYSTEM_ADMIN→403（AC-04）；未登录 401。
// Controller 范式：POJO 直接 new Controller 测试（Mockito mock Service，不开 Spring）；
//   错误体 ApiError 契约体（T406-⑧）（plan.md#3.6）；400 参数非法 / 404 不存在 / 409 状态或版本冲突。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.MajorSuggestionListView;
import com.jLu.dto.MajorSuggestionView;
import com.jLu.dto.SuggestionReviewRequest;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.SuggestionReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdjustmentReviewControllerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SuggestionReviewService service;
    private AdjustmentReviewController controller;

    @BeforeEach
    void setup() {
        service = mock(SuggestionReviewService.class);
        controller = new AdjustmentReviewController(service);
    }

    // ================= 列表：筛选 + 评审进度（REQ-25、AC-31） =================

    @Test
    @DisplayName("[REQ-25][AC-31] GET /adjustments/suggestions 批次/状态/类型筛选 + 本轮评审进度（待更新/已生效/不采纳计数）")
    void list_shouldFilterAndReturnReviewProgress() {
        when(service.listSuggestions(3L, "PENDING_UPDATE", "MAJOR_DIRECTION")).thenReturn(listView());

        ResponseEntity<?> response = controller.list(3L, "PENDING_UPDATE", "MAJOR_DIRECTION", 2L, "PROGRAM_DIRECTOR");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        verify(service).listSuggestions(3L, "PENDING_UPDATE", "MAJOR_DIRECTION");
        assertThat(body.path("items")).hasSize(1);
        assertThat(body.path("items").get(0).path("id").asText()).isEqualTo("12");
        JsonNode progress = body.path("reviewProgress");
        assertThat(progress.path("pendingUpdate").asInt()).isEqualTo(2);
        assertThat(progress.path("effective").asInt()).isEqualTo(1);
        assertThat(progress.path("notAdopted").asInt()).isEqualTo(1);
    }

    // ================= 详情：依据快照/影响评估/依据充分性（REQ-25、AC-31） =================

    @Test
    @DisplayName("[REQ-25][AC-31] GET /adjustments/suggestions/{id} 返回依据快照、影响评估与依据充分性；不存在 → 404")
    void detail_shouldReturnBasisSnapshotImpactAndSufficiency_or404() {
        when(service.getSuggestion(12L)).thenReturn(sampleView());

        ResponseEntity<?> response = controller.detail(12L, 1L, "AUDITOR");
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        verify(service).getSuggestion(12L);
        // 依据快照（INV-11 可追溯产生依据）
        assertThat(body.path("snapshot").path("jobDemandTotal").asInt()).isEqualTo(1280);
        // 影响评估（affected_desc）
        assertThat(body.path("affectedDesc").asText()).isEqualTo("影响 2027 级 2 个教学班共 80 名学生");
        // 依据充分性
        assertThat(body.path("basisSufficient").asBoolean()).isTrue();

        when(service.getSuggestion(999L)).thenThrow(new ResourceNotFoundException("专业调整建议不存在：999"));
        ResponseEntity<?> missing = controller.detail(999L, 1L, "AUDITOR");
        assertThat(missing.getStatusCodeValue()).isEqualTo(404);
        assertThat(errorOf(missing)).isNotEmpty();
    }

    @Test
    @DisplayName("[plan.md#3.3] 建议视图与 contracts/major-suggestion-view.sample.json 同形（契约测试，ID/时间戳 String 序列化）")
    void detail_shouldMatchContractSampleShape() throws Exception {
        when(service.getSuggestion(12L)).thenReturn(sampleView());

        JsonNode actual = OBJECT_MAPPER.valueToTree(controller.detail(12L, 1L, "TEACHER").getBody());

        JsonNode expected;
        try (InputStream in = Files.newInputStream(Paths.get("..", "contracts", "major-suggestion-view.sample.json"))) {
            expected = OBJECT_MAPPER.readTree(in);
        } catch (java.nio.file.NoSuchFileException e) {
            expected = OBJECT_MAPPER.readTree(
                    Files.newInputStream(Paths.get("contracts", "major-suggestion-view.sample.json")));
        }
        assertSameShape(expected, actual);
    }

    @Test
    @DisplayName("[REQ-25 异常分支] 依据不足不得以完整依据状态展示：basisSufficient=false + 说明显式暴露")
    void detail_insufficientBasis_shouldNotPresentAsComplete() {
        MajorSuggestionView insufficient = sampleView();
        insufficient.setSnapshot(null);
        insufficient.setAiDiagnostic("分析样本不足，依据有限");
        insufficient.setBasisSufficient(false);
        insufficient.setBasisInsufficientReason("依据快照缺失；AI 生成诊断：分析样本不足，依据有限");
        when(service.getSuggestion(12L)).thenReturn(insufficient);

        JsonNode body = OBJECT_MAPPER.valueToTree(controller.detail(12L, 2L, "PROGRAM_DIRECTOR").getBody());

        assertThat(body.path("basisSufficient").asBoolean()).isFalse();
        assertThat(body.path("basisInsufficientReason").asText()).isNotEmpty();
    }

    // ================= 评审：采纳/不采纳（AC-31、AC-32） =================

    @Test
    @DisplayName("[AC-31][AC-32] POST review 采纳 → EFFECTIVE（已生效）；不采纳 → NOT_ADOPTED")
    void review_shouldMapDecisionToEffectiveOrNotAdopted() {
        MajorSuggestionView effective = sampleView();
        effective.setStatus("EFFECTIVE");
        when(service.review(eq(12L), any(SuggestionReviewRequest.class), eq(66L))).thenReturn(effective);

        ResponseEntity<?> adopted = controller.review(12L, request("采纳", "同意采纳", 1), 66L, "PROGRAM_DIRECTOR");
        JsonNode adoptedBody = OBJECT_MAPPER.valueToTree(adopted.getBody());

        assertThat(adopted.getStatusCodeValue()).isEqualTo(200);
        assertThat(adoptedBody.path("status").asText()).isEqualTo("EFFECTIVE");
        verify(service).review(eq(12L), any(SuggestionReviewRequest.class), eq(66L));

        MajorSuggestionView notAdopted = sampleView();
        notAdopted.setStatus("NOT_ADOPTED");
        when(service.review(eq(13L), any(SuggestionReviewRequest.class), eq(66L))).thenReturn(notAdopted);
        ResponseEntity<?> rejected = controller.review(13L, request("不采纳", "依据不足", 1), 66L, "PROGRAM_DIRECTOR");

        assertThat(rejected.getStatusCodeValue()).isEqualTo(200);
        assertThat(OBJECT_MAPPER.valueToTree(rejected.getBody()).path("status").asText()).isEqualTo("NOT_ADOPTED");
    }

    @Test
    @DisplayName("[plan.md#2.7][plan.md#3.6] review 版本失配/重复评审 → 409 显式；记录不存在 → 404；decision 非法/缺 version → 400")
    void review_shouldMapFailuresExplicitly() {
        when(service.review(eq(12L), any(SuggestionReviewRequest.class), eq(66L)))
                .thenThrow(new StateConflictException("版本失配，评审未应用（提交 version=2，当前 version=1）"));
        ResponseEntity<?> versionConflict = controller.review(12L, request("采纳", null, 2), 66L, "PROGRAM_DIRECTOR");
        assertThat(versionConflict.getStatusCodeValue()).isEqualTo(409);
        assertThat(errorOf(versionConflict)).contains("版本");

        when(service.review(eq(12L), any(SuggestionReviewRequest.class), eq(66L)))
                .thenThrow(new StateConflictException("专业调整建议已评审（当前状态：EFFECTIVE），不得重复评审"));
        ResponseEntity<?> repeated = controller.review(12L, request("采纳", null, 1), 66L, "PROGRAM_DIRECTOR");
        assertThat(repeated.getStatusCodeValue()).isEqualTo(409);
        assertThat(errorOf(repeated)).contains("重复评审");

        when(service.review(eq(999L), any(SuggestionReviewRequest.class), eq(66L)))
                .thenThrow(new ResourceNotFoundException("专业调整建议不存在：999"));
        assertThat(controller.review(999L, request("采纳", null, 1), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(404);

        when(service.review(eq(12L), any(SuggestionReviewRequest.class), eq(66L)))
                .thenThrow(new IllegalArgumentException("decision 必须为 采纳 或 不采纳（spec.md#REQ-25）"));
        ResponseEntity<?> badDecision = controller.review(12L, request("考虑下", null, 1), 66L, "PROGRAM_DIRECTOR");
        assertThat(badDecision.getStatusCodeValue()).isEqualTo(400);
        assertThat(errorOf(badDecision)).contains("decision");

        when(service.review(eq(12L), any(SuggestionReviewRequest.class), eq(66L)))
                .thenThrow(new IllegalArgumentException("version 必填（防丢失更新，plan.md#2.7）"));
        assertThat(controller.review(12L, request("采纳", null, null), 66L, "PROGRAM_DIRECTOR")
                .getStatusCodeValue()).isEqualTo(400);
    }

    // ================= 角色门（INV-15/16） =================

    @Test
    @DisplayName("[INV-15/16] GET=TEACHER/PROGRAM_DIRECTOR/AUDITOR；review=仅 PROGRAM_DIRECTOR；SYSTEM_ADMIN 403、未登录 401")
    void roleGates_shouldEnforceLoginAndRoleDuties() {
        when(service.listSuggestions(any(), any(), any())).thenReturn(listView());
        when(service.getSuggestion(12L)).thenReturn(sampleView());
        when(service.review(eq(12L), any(SuggestionReviewRequest.class), any())).thenReturn(sampleView());
        SuggestionReviewRequest reviewRequest = request("采纳", null, 1);

        assertThat(controller.list(null, null, null, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.list(null, null, null, 1L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.list(null, null, null, 1L, "AUDITOR").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.list(null, null, null, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.list(null, null, null, null, "TEACHER").getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.detail(12L, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.detail(12L, null, "TEACHER").getStatusCodeValue()).isEqualTo(401);

        assertThat(controller.review(12L, reviewRequest, 2L, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(200);
        assertThat(controller.review(12L, reviewRequest, 2L, "TEACHER").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.review(12L, reviewRequest, 2L, "AUDITOR").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.review(12L, reviewRequest, 2L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.review(12L, reviewRequest, null, "PROGRAM_DIRECTOR").getStatusCodeValue()).isEqualTo(401);
    }

    // ================= 夹具与断言辅助 =================

    private static SuggestionReviewRequest request(String decision, String comment, Integer version) {
        SuggestionReviewRequest request = new SuggestionReviewRequest();
        request.setDecision(decision);
        request.setComment(comment);
        request.setVersion(version);
        return request;
    }

    private static MajorSuggestionListView listView() {
        MajorSuggestionListView listView = new MajorSuggestionListView();
        List<MajorSuggestionView> items = new ArrayList<MajorSuggestionView>();
        items.add(sampleView());
        listView.setItems(items);
        MajorSuggestionListView.ReviewProgress progress = new MajorSuggestionListView.ReviewProgress();
        progress.setPendingUpdate(2);
        progress.setEffective(1);
        progress.setNotAdopted(1);
        listView.setReviewProgress(progress);
        return listView;
    }

    /** 与 contracts/major-suggestion-view.sample.json 同形（值为样例值）。 */
    private static MajorSuggestionView sampleView() {
        MajorSuggestionView view = new MajorSuggestionView();
        view.setId("12");
        view.setSuggestionCode("ADJ-12");
        view.setBatchId("3");
        view.setBatchCode("MSB-3");
        view.setRecommendedType("MAJOR_DIRECTION");
        view.setPriority("HIGH");
        view.setTitle("增设大模型应用专业方向");
        view.setDescription("软数智云企业大模型应用岗位需求快速增长，建议增设大模型应用专业方向。");
        view.setBasisSummary("软数智云企业岗位需求同比增长 32%");
        view.setBasisSource("软数智云企业岗位需求同比增长 32%；Java 与大模型技能需求居前");
        view.setResponsibleUnit("软件工程系");
        view.setTargetGrade("2027");
        view.setAffectedDesc("影响 2027 级 2 个教学班共 80 名学生");
        view.setAiConfidence("87.50");
        view.setSourceImportId("12");
        view.setStatus("PENDING_UPDATE");
        Map<String, Object> snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("jobDemandTotal", 1280);
        List<Map<String, Object>> sourceImportBatches = new ArrayList<Map<String, Object>>();
        Map<String, Object> source = new LinkedHashMap<String, Object>();
        source.put("taskId", "12");
        source.put("taskCode", "IMP-2026-001");
        sourceImportBatches.add(source);
        snapshot.put("sourceImportBatches", sourceImportBatches);
        snapshot.put("dataSufficient", Boolean.TRUE);
        view.setSnapshot(snapshot);
        view.setBasisSufficient(true);
        // changeItems 与 contracts/major-suggestion-view.sample.json 同形（2026-12-12 方案 A）
        List<MajorSuggestionView.ChangeItem> changeItems = new ArrayList<MajorSuggestionView.ChangeItem>();
        MajorSuggestionView.ChangeItem insert = new MajorSuggestionView.ChangeItem();
        insert.setTargetType("COURSE");
        insert.setTargetId(null);
        Map<String, Object> insertPayload = new LinkedHashMap<String, Object>();
        insertPayload.put("curriculumId", "27");
        insertPayload.put("courseName", "Agent 应用开发");
        insertPayload.put("courseCode", "AI-402");
        insertPayload.put("catalog", "专业方向课");
        insertPayload.put("credit", "2.0");
        insertPayload.put("hours", 32);
        insertPayload.put("objective", "具备 Agent 应用设计与开发能力");
        insert.setChangePayload(insertPayload);
        changeItems.add(insert);
        MajorSuggestionView.ChangeItem update = new MajorSuggestionView.ChangeItem();
        update.setTargetType("COURSE");
        update.setTargetId("4");
        Map<String, Object> updatePayload = new LinkedHashMap<String, Object>();
        updatePayload.put("syllabus", "Spring Boot 与微服务基础，含实战项目");
        update.setChangePayload(updatePayload);
        changeItems.add(update);
        view.setChangeItems(changeItems);
        view.setVersion(1);
        view.setCreatedAt("2026-12-04T10:00:00");
        view.setUpdatedAt("2026-12-04T10:00:00");
        return view;
    }

    @SuppressWarnings("unchecked")
    private static String errorOf(ResponseEntity<?> response) {
        Object body = response.getBody();
        return String.valueOf(((Map<String, Object>) body).get("message")); // T406-⑧ ApiError 契约体
    }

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
}
