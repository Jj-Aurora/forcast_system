package com.jLu.support;

// Implements: [ARCH-ADR-02] tasks.md T012 — plan.md#2.5 Clock 支持固定时钟测试，
// plan.md#4.2 时间（pendingAt/2 小时/90 天/期间测试使用固定时钟）
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

/** 固定时钟工具：业务时区 Asia/Shanghai，供 pendingAt/90 天/期间测试冻结时间。 */
public final class FixedClock {

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private FixedClock() {
    }

    /** 返回冻结在给定时刻、业务时区 Asia/Shanghai 的 Clock。 */
    public static Clock at(Instant instant) {
        return Clock.fixed(instant, ZONE);
    }
}
