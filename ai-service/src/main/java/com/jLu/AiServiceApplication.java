package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T008 — ai-service 启动入口（plan.md#2.4）
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AiServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiServiceApplication.class, args);
    }
}
