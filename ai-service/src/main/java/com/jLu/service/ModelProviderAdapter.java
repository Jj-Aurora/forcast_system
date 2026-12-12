package com.jLu.service;

// Implements: [REQ-05][REQ-08] tasks.md T082 — plan.md#2.5 ModelProviderAdapter（AI 服务适配一个已配置供应商）
// 仅持有供应商 URL/Key/模型名/超时（plan.md#4.2 AI）；不保存业务数据、不做多供应商动态路由（plan.md#2.1）。
// 请求封套采样参数 temperature=0（实现口径，tasks.md T086）：保证输出稳定遵循提示词的"原文保留"约束（INV-03）。
// 供应商错误转换（plan.md#2.1）：超时/网络不可达 → 503 语义、供应商失败/非法封套 → 502 语义，均显式抛出（plan.md#3.6）。
// 错误消息不含内部地址/密钥（plan.md#3.6），详细诊断仅落日志。
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class ModelProviderAdapter {

    private static final Logger log = LoggerFactory.getLogger(ModelProviderAdapter.class);
    private static final String SERVICE_ID = "ai-model";
    private static final ObjectMapper STRICT = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final String url;
    private final String apiKey;
    private final String modelName;
    private final RestTemplate rest;

    public ModelProviderAdapter(@Value("${ai.model.url}") String url,
                                @Value("${ai.model.api-key}") String apiKey,
                                @Value("${ai.model.name}") String modelName,
                                @Value("${ai.model.timeout-ms}") long timeoutMs) {
        this.url = url;
        this.apiKey = apiKey;
        this.modelName = modelName;
        int timeout = (int) Math.min(Math.max(timeoutMs, 1L), Integer.MAX_VALUE);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.rest = new RestTemplate(factory);
    }

    /** 调用模型供应商获取文本响应（OpenAI chat 封套：{model, temperature, messages} → choices[0].message.content）；失败显式抛出（plan.md#1.6、plan.md#4.1）。 */
    public String complete(String prompt) {
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("role", "user");
        message.put("content", prompt);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("model", modelName);
        body.put("temperature", 0);
        body.put("messages", Collections.singletonList(message));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (apiKey != null && !apiKey.isEmpty()) {
            headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }
        ResponseEntity<String> response;
        try {
            response = rest.exchange(url, HttpMethod.POST, new HttpEntity<Map<String, Object>>(body, headers), String.class);
        } catch (ResourceAccessException ex) {
            log.warn("模型供应商不可用 service={} cause={}", SERVICE_ID, rootCause(ex), ex);
            throw new RemoteServiceUnavailableException(SERVICE_ID,
                    "模型供应商不可用（" + rootCause(ex) + "，单次调用超时或网络不可达）");
        } catch (RestClientException ex) {
            log.warn("模型供应商调用失败 service={} cause={}", SERVICE_ID, rootCause(ex), ex);
            throw new DownstreamServiceException(SERVICE_ID, "模型供应商调用失败（" + rootCause(ex) + "）");
        }
        JsonNode node;
        try {
            node = STRICT.readTree(response.getBody() == null ? "" : response.getBody());
        } catch (Exception ex) {
            log.warn("模型供应商响应无法解析 service={}", SERVICE_ID, ex);
            throw new DownstreamServiceException(SERVICE_ID, "模型供应商响应无法解析（非严格 JSON 封套）");
        }
        JsonNode choices = node == null ? null : node.get("choices");
        JsonNode content = null;
        if (choices != null && choices.isArray() && choices.size() > 0) {
            JsonNode messageNode = choices.get(0).get("message");
            content = messageNode == null ? null : messageNode.get("content");
        }
        if (content == null || !content.isTextual()) {
            throw new DownstreamServiceException(SERVICE_ID, "模型供应商响应封套非法（缺 content 文本字段）");
        }
        return content.asText();
    }

    private static String rootCause(Exception ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName();
    }
}
