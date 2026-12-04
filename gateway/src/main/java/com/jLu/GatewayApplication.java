package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T008 — 网关启动入口（plan.md#2.4 gateway 仅路由/过滤/配置）
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
