package com.jLu.service;

// Implements: [REQ-31] tasks.md T149 — plan.md#4.2 AI（仅 AI 服务持有大模型套餐余量接口 Base URL 与 Token Plan API Key）
// spec.md#外部依赖与约束 9：大模型套餐余量接口（GET /v1/platform/token_plan，Token Plan API Key 鉴权）。
// 不落库、不缓存（spec.md#REQ-31、db-design.md#数据生命周期管理）：每次查询实时透传，无表、无缓存组件。
// 错误转换（plan.md#4.1 远程调用故障、plan.md#2.5 供应商错误转换）：固定连接/读取超时；
//   超时/网络不可达 → RemoteServiceUnavailableException；上游失败/响应结构非法 → DownstreamServiceException；
//   异常含服务标识与 requestId 语义（MDC 日志），错误消息不含内部地址/密钥（plan.md#3.6），详细诊断仅落日志。
//   响应结构非法不伪造数值、不以 0/空值冒充（AC-51）。
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.ModelUsage;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
public class TokenPlanClient {

    private static final Logger log = LoggerFactory.getLogger(TokenPlanClient.class);
    private static final String SERVICE_ID = "token-plan";
    private static final ObjectMapper STRICT = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final String url;
    private final String apiKey;
    private final RestTemplate rest;

    public TokenPlanClient(@Value("${ai.token-plan.url}") String url,
                           @Value("${ai.token-plan.api-key}") String apiKey,
                           @Value("${ai.token-plan.timeout-ms}") long timeoutMs) {
        this.url = url;
        this.apiKey = apiKey;
        int timeout = (int) Math.min(Math.max(timeoutMs, 1L), Integer.MAX_VALUE);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.rest = new RestTemplate(factory);
    }

    /** 查询模型用量（套餐余量实时透传，不落库不缓存）；失败显式抛出（plan.md#4.1）。 */
    public ModelUsage fetchModelUsage() {
        HttpHeaders headers = new HttpHeaders();
        if (apiKey != null && !apiKey.isEmpty()) {
            headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }
        ResponseEntity<String> response;
        try {
            response = rest.exchange(url, HttpMethod.GET, new HttpEntity<Void>(headers), String.class);
        } catch (ResourceAccessException ex) {
            log.warn("套餐余量接口不可用 service={} cause={}", SERVICE_ID, rootCause(ex), ex);
            throw new RemoteServiceUnavailableException(SERVICE_ID,
                    "大模型套餐余量接口不可用（" + rootCause(ex) + "，单次调用超时或网络不可达）");
        } catch (RestClientException ex) {
            log.warn("套餐余量接口调用失败 service={} cause={}", SERVICE_ID, rootCause(ex), ex);
            throw new DownstreamServiceException(SERVICE_ID, "大模型套餐余量接口调用失败（" + rootCause(ex) + "）");
        }
        JsonNode node;
        try {
            node = STRICT.readTree(response.getBody() == null ? "" : response.getBody());
        } catch (Exception ex) {
            log.warn("套餐余量响应无法解析 service={}", SERVICE_ID, ex);
            throw new DownstreamServiceException(SERVICE_ID, "大模型套餐余量响应结构非法（非严格 JSON）");
        }
        return mapModelUsage(node);
    }

    /** 8 字段逐一映射（plan.md#3.5 ModelUsage）；缺字段/类型非法显式失败，不伪造数值（AC-51）。 */
    private static ModelUsage mapModelUsage(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new DownstreamServiceException(SERVICE_ID, "大模型套餐余量响应结构非法（缺 JSON 对象封套）");
        }
        ModelUsage usage = new ModelUsage();
        usage.setPlanCode(requireText(node, "plan_code", ""));
        JsonNode period = requireObject(node, "period");
        usage.setPeriodStart(requireText(period, "start_at", "period."));
        usage.setPeriodEnd(requireText(period, "end_at", "period."));
        JsonNode quota = requireObject(node, "quota");
        usage.setTotalCredits(requireIntegral(quota, "total_credits", "quota."));
        usage.setUsedCredits(requireIntegral(quota, "used_credits", "quota."));
        usage.setRemainingCredits(requireIntegral(quota, "remaining_credits", "quota."));
        usage.setAutoRenew(requireBoolean(node, "auto_renew"));
        usage.setClawEnabled(requireBoolean(node, "claw_enabled"));
        return usage;
    }

    private static JsonNode requireObject(JsonNode parent, String field) {
        JsonNode value = parent == null ? null : parent.get(field);
        if (value == null || !value.isObject()) {
            throw illegalStructure(field + " 缺失或非对象");
        }
        return value;
    }

    private static String requireText(JsonNode parent, String field, String scope) {
        JsonNode value = parent == null ? null : parent.get(field);
        if (value == null || !value.isTextual()) {
            throw illegalStructure(scope + field + " 缺失或非文本");
        }
        return value.asText();
    }

    private static long requireIntegral(JsonNode parent, String field, String scope) {
        JsonNode value = parent == null ? null : parent.get(field);
        if (value == null || !value.isIntegralNumber()) {
            throw illegalStructure(scope + field + " 缺失或非整数");
        }
        return value.asLong();
    }

    private static boolean requireBoolean(JsonNode parent, String field) {
        JsonNode value = parent == null ? null : parent.get(field);
        if (value == null || !value.isBoolean()) {
            throw illegalStructure(field + " 缺失或非布尔");
        }
        return value.asBoolean();
    }

    private static DownstreamServiceException illegalStructure(String reason) {
        return new DownstreamServiceException(SERVICE_ID, "大模型套餐余量响应结构非法（" + reason + "）");
    }

    private static String rootCause(Exception ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName();
    }
}
