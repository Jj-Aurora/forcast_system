package com.jLu;

// Implements: [ARCH-ADR-02] tasks.md T011 — plan.md#2.5 Clock（统一时间来源，支持固定时钟测试）、
// plan.md#4.2 时间（Asia/Shanghai；pendingAt/90 天/期间测试用固定时钟）
import com.jLu.config.ClockConfig;
import com.jLu.support.FixedClock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class ClockConfigTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-01-01T00:00:00Z");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ClockConfig.class);

    @Test
    void clockBean_shouldUseAsiaShanghaiAsUnifiedTimeSource() {
        runner.run(context -> {
            Clock clock = context.getBean(Clock.class);
            assertThat(clock.getZone())
                    .as("各服务注入的 Clock 必须统一 Asia/Shanghai 时间口径（plan.md#4.2 时间）")
                    .isEqualTo(ZoneId.of("Asia/Shanghai"));
        });
    }

    @Test
    void fixedClock_shouldBeInjectable_andFrozen_forPendingAtAndRetentionPeriodTests() {
        new ApplicationContextRunner()
                .withUserConfiguration(ClockConfig.class, FixedClockConfiguration.class)
                .run(context -> {
                    Clock clock = context.getBean(Clock.class);
                    assertThat(clock.getZone())
                            .as("固定时钟必须保持 Asia/Shanghai 业务时区（plan.md#1.1 假设）")
                            .isEqualTo(ZoneId.of("Asia/Shanghai"));
                    assertThat(clock.instant())
                            .as("固定时钟可注入且时间冻结（plan.md#2.5：支持固定时钟测试）")
                            .isEqualTo(FIXED_INSTANT);
                    assertThat(clock.instant())
                            .as("pendingAt/90 天/期间测试依赖时间不漂移")
                            .isEqualTo(FIXED_INSTANT);
                });
    }

    @Configuration
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedClock() {
            return FixedClock.at(FIXED_INSTANT);
        }
    }
}
