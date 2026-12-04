package com.jLu.config;

// Implements: [ARCH-ADR-02] tasks.md T012 — plan.md#2.5 Clock（各业务服务统一时间来源，支持固定时钟测试）、
// plan.md#4.2 时间（业务时区 Asia/Shanghai）
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/** 统一时间来源：业务服务注入 Clock，业务时区固定 Asia/Shanghai（plan.md#4.2 时间）。 */
@Configuration
public class ClockConfig {

    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    @Bean
    public Clock clock() {
        return Clock.system(BUSINESS_ZONE);
    }
}
