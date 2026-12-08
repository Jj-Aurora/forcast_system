package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T008 — ai-service 启动入口（plan.md#2.4）
// Implements: [ARCH-ADR-01] tasks.md T150 — AI 提示词绑定 Nacos 配置中心（plan.md#3.4 提示词存储）
import com.jLu.config.AiPromptProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AiPromptProperties.class)
public class AiServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiServiceApplication.class, args);
    }
}
