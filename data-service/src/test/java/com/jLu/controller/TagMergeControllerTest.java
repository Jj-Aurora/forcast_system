package com.jLu.controller;

// Implements: [REQ-19][AC-46][AC-03] tasks.md T121/T122 — 标签合并 API 控制器契约测试（Mockito mock Service，不开 Spring）
// plan.md#3.3：POST /skills/tags/merges（sourceIds、targetId → mergeId、进度状态）；
//   GET /skills/tags/merges/{mergeId}（合并状态、诊断）；POST /skills/tags/merges/{mergeId}/retry
//   （版本 → 202 合并状态；409 版本冲突）；路由 /api/v1 约定；错误体 ApiError 契约体（T406-⑧）。
// 权限（AC-03/INV-15/16）：标签治理=数据分析员职责，合并发起/查询/重试仅限 DATA_ANALYST，
//   SYSTEM_ADMIN→403、未登录 401，服务端校验且不触达 Service。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.TagMergeOrderView;
import com.jLu.dto.TagMergeRequest;
import com.jLu.dto.TagMergeRetryRequest;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.service.TagMergeService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class TagMergeControllerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    @DisplayName("[plan.md#3.3] POST /skills/tags/merges：数据分析员创建合并单，透传 sourceIds/targetId → mergeId、进度状态")
    void create_dataAnalyst_shouldReturnMergeResult() {
        TagMergeService service = Mockito.mock(TagMergeService.class);
        Mockito.when(service.createMerge(any(TagMergeRequest.class), any(Long.class))).thenReturn(mergeView());
        TagMergeController controller = new TagMergeController(service);
        TagMergeRequest request = new TagMergeRequest();
        request.setSourceTagIds(Arrays.asList("21", "22"));
        request.setTargetTagId("23");

        ResponseEntity<?> response = controller.create(request, 66L, "DATA_ANALYST");

        assertThat(response.getStatusCodeValue()).isEqualTo(200);
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.path("mergeId").asText()).isEqualTo("M202612030000000001");
        assertThat(body.path("status").asText()).isEqualTo("SUCCEEDED");
        ArgumentCaptor<TagMergeRequest> captor = ArgumentCaptor.forClass(TagMergeRequest.class);
        Mockito.verify(service).createMerge(captor.capture(), Mockito.eq(66L));
        assertThat(captor.getValue().getSourceTagIds()).containsExactly("21", "22");
        assertThat(captor.getValue().getTargetTagId()).isEqualTo("23");
    }

    @Test
    @DisplayName("[AC-03] 合并 API 仅限数据分析员：未登录 401、SYSTEM_ADMIN/教师 403，且不触达 Service")
    void mergeApis_shouldEnforceDataAnalystOnly_andNotTouchService() {
        TagMergeService service = Mockito.mock(TagMergeService.class);
        TagMergeController controller = new TagMergeController(service);
        TagMergeRequest request = new TagMergeRequest();
        request.setSourceTagIds(Arrays.asList("21"));
        request.setTargetTagId("23");

        assertThat(controller.create(request, null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.create(request, 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.create(request, 1L, "TEACHER").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.get("M1", null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.get("M1", 1L, "SYSTEM_ADMIN").getStatusCodeValue()).isEqualTo(403);
        assertThat(controller.retry("M1", retryRequest(1), null, null).getStatusCodeValue()).isEqualTo(401);
        assertThat(controller.retry("M1", retryRequest(1), 1L, "TEACHER").getStatusCodeValue()).isEqualTo(403);
        Mockito.verifyNoInteractions(service);
    }

    @Test
    @DisplayName("[plan.md#3.3] GET /skills/tags/merges/{mergeId}：进度/失败原因可查；未知 mergeId 404")
    void get_shouldReturnProgress_or404() {
        TagMergeService service = Mockito.mock(TagMergeService.class);
        Mockito.when(service.getMerge("M-UNKNOWN")).thenThrow(new ResourceNotFoundException("合并单不存在"));
        Mockito.when(service.getMerge("M202612030000000001")).thenReturn(mergeView());
        TagMergeController controller = new TagMergeController(service);

        ResponseEntity<?> ok = controller.get("M202612030000000001", 66L, "DATA_ANALYST");
        ResponseEntity<?> missing = controller.get("M-UNKNOWN", 66L, "DATA_ANALYST");

        assertThat(ok.getStatusCodeValue()).isEqualTo(200);
        assertThat(missing.getStatusCodeValue()).isEqualTo(404);
        assertThat(errorBodyOf(missing)).isNotEmpty();
    }

    @Test
    @DisplayName("[plan.md#3.3] POST .../retry：202 合并状态；版本不匹配 409（错误体 {\"error\":msg}）")
    void retry_shouldReturn202_and409OnVersionConflict() {
        TagMergeService service = Mockito.mock(TagMergeService.class);
        Mockito.when(service.retryMerge(Mockito.eq("M202612030000000001"), Mockito.eq(1), Mockito.eq(66L)))
                .thenReturn(mergeView());
        Mockito.when(service.retryMerge(Mockito.eq("M202612030000000001"), Mockito.eq(99), Mockito.eq(66L)))
                .thenThrow(new StateConflictException("合并单版本不匹配"));
        TagMergeController controller = new TagMergeController(service);

        ResponseEntity<?> accepted = controller.retry("M202612030000000001", retryRequest(1), 66L, "DATA_ANALYST");
        ResponseEntity<?> conflict = controller.retry("M202612030000000001", retryRequest(99), 66L, "DATA_ANALYST");

        assertThat(accepted.getStatusCodeValue()).isEqualTo(202);
        assertThat(OBJECT_MAPPER.valueToTree(accepted.getBody()).path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(conflict.getStatusCodeValue()).isEqualTo(409);
        assertThat(errorBodyOf(conflict)).contains("版本");
    }

    // ================= 夹具与断言工具 =================

    private static TagMergeOrderView mergeView() {
        TagMergeOrderView view = new TagMergeOrderView();
        view.setMergeId("M202612030000000001");
        view.setSourceTagIds(Arrays.asList("21", "22"));
        view.setTargetTagId("23");
        view.setStatus("SUCCEEDED");
        view.setCourseStep("SUCCEEDED");
        view.setLocalStep("SUCCEEDED");
        view.setVersion(1);
        view.setCreatedAt("2026-12-03T10:00:00");
        view.setUpdatedAt("2026-12-03T10:00:05");
        return view;
    }

    private static TagMergeRetryRequest retryRequest(Integer version) {
        TagMergeRetryRequest request = new TagMergeRetryRequest();
        request.setVersion(version);
        return request;
    }

    private static String errorBodyOf(ResponseEntity<?> response) {
        JsonNode body = OBJECT_MAPPER.valueToTree(response.getBody());
        assertThat(body.has("message")).as("错误体必须为 ApiError 契约体（T406-⑧）").isTrue();
        return body.path("message").asText();
    }
}
