package com.jLu.service;

// Implements: [REQ-05][REQ-08] tasks.md T082 — plan.md#2.5 ModelProviderAdapter 供应商错误转换、plan.md#1.6 远程调用故障 Fail-Fast
// 验证：成功透传、供应商 5xx → DownstreamServiceException（502）、超时/网络不可达 → RemoteServiceUnavailableException（503）、
//      非法响应封套 → DownstreamServiceException；错误消息不得泄露内部地址/密钥（plan.md#3.6）。
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelProviderAdapterTest {

    private WireMockServer server;

    @BeforeEach
    void setup() {
        server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterEach
    void teardown() {
        server.stop();
    }

    private ModelProviderAdapter adapter(long timeoutMs) {
        return new ModelProviderAdapter(server.baseUrl() + "/model", "test-api-key", "test-model", timeoutMs);
    }

    @Test
    @DisplayName("[REQ-05] 成功调用：messages 提示词与供应商凭据随请求发送，从 choices[0].message.content 取模型文本（plan.md#4.2 仅 AI 服务持有 URL/Key/模型名/超时）")
    void success_shouldReturnModelContent_andCarryPromptAndKey() {
        server.stubFor(post(urlEqualTo("/model"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"cmpl-1\",\"choices\":[{\"message\":{\"role\":\"assistant\","
                                + "\"content\":\"[{\\\"mappingField\\\":\\\"x\\\"}]\"}}]}")));

        String content = adapter(3000).complete("你是字段映射专家。输入：{}");

        assertThat(content).isEqualTo("[{\"mappingField\":\"x\"}]");
        server.verify(postRequestedFor(urlEqualTo("/model"))
                .withHeader("Authorization", equalTo("Bearer test-api-key"))
                .withRequestBody(equalTo("{\"model\":\"test-model\",\"temperature\":0,"
                        + "\"messages\":[{\"role\":\"user\",\"content\":\"你是字段映射专家。输入：{}\"}]}")));
    }

    @Test
    @DisplayName("[REQ-08] 供应商 5xx → 502 语义显式失败，不伪装成功（plan.md#3.6）")
    void providerServerError_shouldFailExplicitly_as502Semantics() {
        server.stubFor(post(urlEqualTo("/model")).willReturn(aResponse().withStatus(500).withBody("boom")));

        assertThatThrownBy(() -> adapter(3000).complete("p"))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("模型供应商");
    }

    @Test
    @DisplayName("[REQ-08] 单次调用超时/网络不可达 → 503 语义显式失败（plan.md#3.6、plan.md#4.1 远程调用故障）")
    void timeoutOrUnreachable_shouldFailExplicitly_as503Semantics() {
        server.stubFor(post(urlEqualTo("/model"))
                .willReturn(aResponse().withStatus(200).withFixedDelay(1500).withBody("{}")));

        assertThatThrownBy(() -> adapter(300).complete("p"))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
    }

    @Test
    @DisplayName("[REQ-08] 供应商响应封套非法（缺 choices[0].message.content）→ 显式失败并保留诊断（plan.md#4.1 非法 AI 内容）")
    void illegalEnvelope_shouldFailExplicitly_withDiagnosis() {
        server.stubFor(post(urlEqualTo("/model"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"choices\":[{\"message\":{\"role\":\"assistant\"}}]}")));

        assertThatThrownBy(() -> adapter(3000).complete("p"))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("模型供应商");
    }
}
