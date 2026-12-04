package com.jLu;

// Implements: [ARCH-ADR-01][ARCH-ADR-02] tasks.md T007 — plan.md#3.2 网关路由（服务名 lb:// 路由，网关只负责路由/鉴权/限流/审计）；
// plan.md#1.1 服务发现是唯一入口：路由不得回退固定地址直连；固定端口 8080；Nacos 不可用时启动显式失败。
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class StartupCompatibilityTest {

    @Test
    void gateway_shouldListenOn8080_andRouteOnlyViaServiceDiscovery() throws IOException {
        Map<String, Object> config;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("application.yml")) {
            assertThat(in).as("gateway application.yml 必须存在（tasks.md T008）").isNotNull();
            config = new Yaml().load(in);
        }

        assertThat(value(config, "server", "port"))
                .as("网关固定端口必须为 8080（plan.md#4.2）").isEqualTo(8080);

        Object routes = value(config, "spring", "cloud", "gateway", "routes");
        assertThat(routes).as("网关必须配置路由（plan.md#3.2）").isInstanceOf(List.class);
        assertThat((List<?>) routes).isNotEmpty();
        for (Object route : (List<?>) routes) {
            @SuppressWarnings("unchecked")
            Object uri = ((Map<String, Object>) route).get("uri");
            assertThat(uri)
                    .as("路由必须经服务发现 lb:// 转发，不得回退固定地址直连（plan.md#1.1）")
                    .isInstanceOf(String.class)
                    .asString().startsWith("lb://");
        }

        assertThat(value(config, "spring", "cloud", "nacos", "discovery", "fail-fast"))
                .as("Nacos 不可用时启动必须显式失败（失败显式原则）")
                .isEqualTo(Boolean.TRUE);
        assertThat(String.valueOf(config))
                .as("路由中不得出现固定 http(s) 地址直连（plan.md#1.1）")
                .doesNotContain("uri=http");
    }

    @Test
    void startup_shouldFailExplicitly_whenNacosUnavailable() {
        Throwable thrown = catchThrowable(() -> new SpringApplicationBuilder(com.jLu.GatewayApplication.class)
                .web(WebApplicationType.REACTIVE)
                .run("--server.port=0",
                        "--spring.cloud.nacos.discovery.server-addr=http://127.0.0.1:1",
                        "--spring.cloud.nacos.discovery.fail-fast=true"));

        assertThat(thrown)
                .as("Nacos 不可用时网关启动必须显式失败（plan.md#1.1）")
                .isNotNull();
        assertThat(chainMentionsNacos(thrown))
                .as("失败原因必须指向 Nacos 注册，而非其他静默降级")
                .isTrue();
    }

    private static boolean chainMentionsNacos(Throwable thrown) {
        Throwable current = thrown;
        while (current != null) {
            String identity = current.getClass().getName() + " " + current.getMessage();
            if (identity.toLowerCase().contains("nacos")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Object value(Map<String, Object> config, String... path) {
        Object current = config;
        for (String segment : path) {
            if (!(current instanceof Map)) {
                return null;
            }
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }
}
