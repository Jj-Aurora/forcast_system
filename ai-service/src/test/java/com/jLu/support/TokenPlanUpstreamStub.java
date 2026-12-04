package com.jLu.support;

// Implements: [REQ-31][AC-51] tasks.md T148 — WireMock 模拟大模型套餐余量接口的测试支撑
// spec.md#外部依赖与约束 9（大模型套餐余量接口）。封装 WireMock 细节：其 DSL 位于
// com.github.tomakehurst.wiremock.client，controller 包测试不得直接依赖 ..client..（PackageDependencyTest）。
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

public class TokenPlanUpstreamStub {

    private final WireMockServer server;
    private final String path;

    public TokenPlanUpstreamStub(String path) {
        this.server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        this.path = path;
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop();
    }

    /** 上游完整地址（baseUrl + 路径）。 */
    public String url() {
        return server.baseUrl() + path;
    }

    /** 模拟套餐余量接口 200 JSON 响应。 */
    public void stubJson(String body) {
        server.stubFor(get(urlEqualTo(path))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    /** 模拟套餐余量接口固定延迟响应（触发客户端读取超时）。 */
    public void stubJsonWithDelay(String body, int delayMs) {
        server.stubFor(get(urlEqualTo(path))
                .willReturn(aResponse().withStatus(200)
                        .withFixedDelay(delayMs)
                        .withBody(body)));
    }

    /** 模拟套餐余量接口失败响应（上游错误）。 */
    public void stubFailure(int status, String body) {
        server.stubFor(get(urlEqualTo(path))
                .willReturn(aResponse().withStatus(status).withBody(body)));
    }

    /** 断言对套餐余量接口的实时请求数（无缓存：每次查询各一次）。 */
    public void verifyRequestCount(int count) {
        server.verify(exactly(count), getRequestedFor(urlEqualTo(path)));
    }

    /** 断言请求携带 Token Plan API Key（Bearer 鉴权，仅 AI 服务持有）。 */
    public void verifyAuthorizationBearer(String apiKey) {
        server.verify(getRequestedFor(urlEqualTo(path))
                .withHeader("Authorization", equalTo("Bearer " + apiKey)));
    }
}
