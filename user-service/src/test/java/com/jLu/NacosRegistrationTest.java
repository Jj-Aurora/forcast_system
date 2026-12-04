package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T007 — plan.md#1.1 服务发现是唯一入口、plan.md#4.2 Nacos Discovery 默认值
// 五服务注册 Nacos、固定端口（网关 8080、用户/数据/AI/课程 8081/8082/8083/8084）；
// Nacos 不可用时启动显式失败且不回退固定地址直连（失败显式原则）。
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class NacosRegistrationTest {

    private static final String NACOS_SERVER_ADDR_VALUE = "${NACOS_SERVER_ADDR:http://127.0.0.1:8848/nacos}";

    /** plan.md#4.2：应用名与固定端口（网关 8080、用户/数据/AI/课程 8081/8082/8083/8084）。 */
    private static final Map<String, Integer> EXPECTED_SERVICE_PORTS = expectedServicePorts();

    @Test
    void allFiveServices_shouldRegisterToNacos_withFixedPortsAndEnvOverride() throws IOException {
        for (Map.Entry<String, Integer> entry : EXPECTED_SERVICE_PORTS.entrySet()) {
            String module = entry.getKey();
            Path yml = moduleYml(module);
            assertThat(yml).as("%s 的 application.yml 必须存在（tasks.md T008）", module).exists();

            Map<String, Object> config = load(yml);
            assertThat(value(config, "spring", "application", "name"))
                    .as("%s 应用名必须与服务名一致（plan.md#4.2）", module)
                    .isEqualTo(module);
            assertThat(value(config, "server", "port"))
                    .as("%s 固定端口必须与 plan.md#4.2 一致", module)
                    .isEqualTo(entry.getValue());
            assertThat(value(config, "spring", "cloud", "nacos", "discovery", "server-addr"))
                    .as("%s Nacos server-addr 必须可用环境变量覆盖（plan.md#4.2）", module)
                    .isEqualTo(NACOS_SERVER_ADDR_VALUE);
            assertThat(value(config, "spring", "cloud", "nacos", "discovery", "fail-fast"))
                    .as("%s Nacos 不可用时必须显式失败（失败显式原则）", module)
                    .isEqualTo(Boolean.TRUE);
            assertThat(value(config, "spring", "cloud", "nacos", "config"))
                    .as("配置不用 Nacos 配置中心（tasks.md T008）")
                    .isNull();
        }
    }

    @Test
    void startup_shouldFailExplicitly_whenNacosUnavailable() {
        Throwable thrown = catchThrowable(() -> new SpringApplicationBuilder(com.jLu.UserServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.port=0",
                        "--spring.cloud.nacos.discovery.server-addr=http://127.0.0.1:1",
                        "--spring.cloud.nacos.discovery.fail-fast=true"));

        assertThat(thrown)
                .as("Nacos 不可用时启动必须显式失败，不得回退固定地址直连（plan.md#1.1）")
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

    private static Map<String, Integer> expectedServicePorts() {
        Map<String, Integer> ports = new LinkedHashMap<>();
        ports.put("gateway", 8080);
        ports.put("user-service", 8081);
        ports.put("data-service", 8082);
        ports.put("ai-service", 8083);
        ports.put("course-service", 8084);
        return ports;
    }

    private static Path moduleYml(String module) {
        return Paths.get("..", module, "src", "main", "resources", "application.yml");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> load(Path yml) throws IOException {
        try (InputStream in = Files.newInputStream(yml)) {
            return new Yaml().load(in);
        }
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
