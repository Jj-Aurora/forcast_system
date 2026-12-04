package com.jLu.exception;

// Implements: [REQ-01][AC-02] tasks.md T003 — plan.md#3.5 核心 DTO 契约、plan.md#3.6 状态码与异常响应、plan.md#4.1 防御性策略
// 覆盖 plan.md#3.6 状态码矩阵：400/401/403/404/409/422/413/415/502/503/500 逐项断言；
// 断言 ApiError（code/message/requestId/service/details）结构、无堆栈泄露、X-Request-Id 透传。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.ApiError;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private static final String SERVICE = "user-service";
    private static final ObjectMapper JSON = new ObjectMapper();

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new ExceptionProbeController())
                .setControllerAdvice(new GlobalExceptionHandler(SERVICE))
                .build();
    }

    // ---------- plan.md#3.6：参数格式错误 → 400 ----------

    @Test
    void AC02_status400_whenRequiredParamMissing_shouldReturnStableCodeAndFieldDetails() throws Exception {
        mockMvc.perform(get("/probe/missing-param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.service").value(SERVICE))
                .andExpect(jsonPath("$.details[0].field").value("required"))
                .andExpect(jsonPath("$.details[0].reason").isNotEmpty());
    }

    @Test
    void AC02_status400_whenPathParamTypeMismatch_shouldReturnFieldDetails() throws Exception {
        mockMvc.perform(get("/probe/type-mismatch/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details[0].field").value("id"));
    }

    @Test
    void AC02_status400_whenBodyUnreadable_shouldReturnStableCode() throws Exception {
        mockMvc.perform(post("/probe/unreadable-body")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
    }

    // ---------- plan.md#3.6：未登录/令牌失效 → 401；越权 → 403 ----------

    @Test
    void AC02_status401_whenUnauthenticated_shouldRejectWithoutBusinessData() throws Exception {
        mockMvc.perform(get("/probe/unauthenticated"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.service").value(SERVICE))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void AC02_status403_whenForbidden_shouldNotDowngradeToEmptyResult() throws Exception {
        mockMvc.perform(get("/probe/forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    // ---------- plan.md#3.6：对象不存在 → 404；状态冲突 → 409 ----------

    @Test
    void AC02_status404_whenResourceNotFound_shouldReturnNotFound() throws Exception {
        mockMvc.perform(get("/probe/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void AC02_status404_whenNoHandlerFound_shouldReturnNotFound() throws Exception {
        mockMvc.perform(get("/probe/no-handler-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void AC02_status409_whenStateConflict_shouldReturnConflictReason() throws Exception {
        mockMvc.perform(get("/probe/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("状态迁移冲突"));
    }

    // ---------- plan.md#3.6：业务字段校验失败 → 422 ----------

    @Test
    void AC02_status422_whenBusinessValidationFails_shouldReturnFieldRowReasonDetails() throws Exception {
        mockMvc.perform(post("/probe/validation"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("UNPROCESSABLE"))
                .andExpect(jsonPath("$.details[0].field").value("salaryLowerBound"))
                .andExpect(jsonPath("$.details[1].field").value("row3.publishDate"))
                .andExpect(jsonPath("$.details[1].reason").value("发布时间格式错误"));
    }

    // ---------- plan.md#3.6：文件超限 → 413；类型不支持 → 415 ----------

    @Test
    void AC02_status413_whenFileExceedsLimit_shouldRejectExplicitly() throws Exception {
        mockMvc.perform(get("/probe/payload-too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
    }

    @Test
    void AC02_status415_whenMediaTypeUnsupported_shouldReturnUnsupportedMediaType() throws Exception {
        mockMvc.perform(post("/probe/json-only")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("plain"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    // ---------- plan.md#3.6：AI 上游同步调用失败 → 502；下游服务不可用 → 503 ----------

    @Test
    void AC02_status502_whenAiUpstreamCallFails_shouldReturnBadGateway() throws Exception {
        mockMvc.perform(get("/probe/downstream-failure"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("BAD_GATEWAY"))
                .andExpect(jsonPath("$.message").value("AI 上游同步调用失败"));
    }

    @Test
    void AC02_status503_whenRemoteServiceUnavailable_shouldCarryServiceAndRequestId() throws Exception {
        mockMvc.perform(get("/probe/service-unavailable"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.service").value(SERVICE));
    }

    // ---------- plan.md#3.6：本地故障 → 500，响应不暴露堆栈、密钥或内部连接信息 ----------

    @Test
    void AC02_status500_whenInternalError_shouldNotLeakStackSecretsOrInternalAddress() throws Exception {
        String body = mockMvc.perform(get("/probe/internal-error"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("服务器内部错误"))
                .andExpect(jsonPath("$.details").doesNotExist())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body)
                .as("错误响应不得包含堆栈、密钥或内部地址（plan.md#3.6/4.1）")
                .doesNotContain("boom", "Exception", "at com.", "java.lang", "secret-key", "10.0.0.8", "3306");
    }

    // ---------- X-Request-Id 透传（plan.md#4.3） ----------

    @Test
    void AC02_errorResponse_shouldCarrySameRequestIdAsRequestHeader() throws Exception {
        mockMvc.perform(get("/probe/unauthenticated").header("X-Request-Id", "test-req-0001"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.requestId").value("test-req-0001"))
                .andExpect(header().string("X-Request-Id", "test-req-0001"));
    }

    @Test
    void AC02_errorResponse_whenRequestIdAbsent_shouldStillCarryTraceableRequestId() throws Exception {
        MvcResult result = mockMvc.perform(get("/probe/unauthenticated"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.requestId").isNotEmpty())
                .andReturn();
        String bodyId = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get("requestId").asText();
        assertThat(result.getResponse().getHeader("X-Request-Id")).isEqualTo(bodyId);
    }

    // ---------- 契约样例固定 ApiError 结构（plan.md#3.5、tasks.md §1.4） ----------

    @Test
    void apiErrorSerialization_shouldMatchContractSampleStructure() throws Exception {
        JsonNode sample = JSON.readTree(readContractSample());

        Set<String> sampleKeys = fieldNames(sample);
        assertThat(sampleKeys)
                .as("契约样例顶层字段固定为 code/message/requestId/service/details（plan.md#3.5）")
                .containsExactly("code", "message", "requestId", "service", "details");
        assertThat(fieldNames(sample.get("details").get(0)))
                .as("details 元素固定为 field/reason（plan.md#3.5）")
                .containsExactly("field", "reason");

        String actual = mockMvc.perform(post("/probe/validation"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode actualNode = JSON.readTree(actual);
        assertThat(fieldNames(actualNode)).as("实际错误响应结构必须与契约样例一致").isEqualTo(sampleKeys);
        assertThat(fieldNames(actualNode.get("details").get(0)))
                .isEqualTo(fieldNames(sample.get("details").get(0)));
    }

    @Test
    void apiError_defaultShape_shouldExposeCodeMessageRequestIdService() throws Exception {
        ApiError error = new ApiError("CONFLICT", "状态迁移冲突", "req-1", SERVICE);
        assertThat(error.getCode()).isEqualTo("CONFLICT");
        assertThat(error.getMessage()).isEqualTo("状态迁移冲突");
        assertThat(error.getRequestId()).isEqualTo("req-1");
        assertThat(error.getService()).isEqualTo(SERVICE);
        assertThat(error.getDetails()).isEmpty();
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        java.util.Iterator<String> it = node.fieldNames();
        while (it.hasNext()) {
            names.add(it.next());
        }
        return names;
    }

    private static String readContractSample() throws IOException {
        Path direct = Paths.get("contracts", "api-error.sample.json");
        Path parent = Paths.get("..", "contracts", "api-error.sample.json");
        Path sample = Files.isRegularFile(direct) ? direct : parent;
        assertThat(sample).as("契约样例 contracts/api-error.sample.json 必须存在（tasks.md §1.4）").exists();
        return new String(Files.readAllBytes(sample), StandardCharsets.UTF_8);
    }

    /** 探针控制器：仅触发 plan.md#3.6 矩阵各类异常，不承载业务。 */
    @RestController
    @RequestMapping("/probe")
    static class ExceptionProbeController {

        @GetMapping("/missing-param")
        String missingParam(@RequestParam("required") String required) {
            return required;
        }

        @GetMapping("/type-mismatch/{id}")
        String typeMismatch(@PathVariable("id") long id) {
            return String.valueOf(id);
        }

        @PostMapping("/unreadable-body")
        String unreadableBody(@RequestBody Map<String, String> body) {
            return String.valueOf(body);
        }

        @GetMapping("/unauthenticated")
        String unauthenticated() {
            throw new UnauthenticatedException("未登录或令牌失效");
        }

        @GetMapping("/forbidden")
        String forbidden() {
            throw new ForbiddenOperationException("无权执行该操作");
        }

        @GetMapping("/not-found")
        String notFound() {
            throw new ResourceNotFoundException("对象不存在或不可见");
        }

        @GetMapping("/no-handler-found")
        String noHandlerFound() throws Exception {
            throw new NoHandlerFoundException("GET", "/probe/unknown", new HttpHeaders());
        }

        @GetMapping("/conflict")
        String conflict() {
            throw new StateConflictException("状态迁移冲突");
        }

        @PostMapping("/validation")
        String validation() {
            throw new BusinessValidationException("业务字段校验失败")
                    .addDetail("salaryLowerBound", "薪资下限不得高于上限")
                    .addDetail("row3.publishDate", "发布时间格式错误");
        }

        @GetMapping("/payload-too-large")
        String payloadTooLarge() {
            throw new MaxUploadSizeExceededException(3L * 1024 * 1024 * 1024);
        }

        @PostMapping(value = "/json-only", consumes = MediaType.APPLICATION_JSON_VALUE)
        String jsonOnly(@RequestBody Map<String, String> body) {
            return String.valueOf(body);
        }

        @GetMapping("/downstream-failure")
        String downstreamFailure() {
            throw new DownstreamServiceException("ai-service", "AI 上游同步调用失败");
        }

        @GetMapping("/service-unavailable")
        String serviceUnavailable() {
            throw new RemoteServiceUnavailableException("data-service", "下游服务不可用");
        }

        @GetMapping("/internal-error")
        String internalError() {
            throw new IllegalStateException("boom at 10.0.0.8:3306 secret-key");
        }
    }
}
