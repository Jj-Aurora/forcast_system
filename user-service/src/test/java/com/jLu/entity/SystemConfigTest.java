package com.jLu.entity;

// Implements: [REQ-13][REQ-03] tasks.md T046 — 系统参数模型测试
// db-design.md#ENTITY-04 sys_system_config、spec.md#REQ-13/外部约束8
import com.jLu.exception.StateConflictException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 系统参数（sys_system_config）模型测试。
 *
 * 口径：学校所在城市为全校统一参数（不按个人账户）；
 * 参数带版本号防并发覆盖（T046，用户裁决 2026-11-30 乐观锁列）；
 * 未配置不得猜测（REQ-13 异常场景）。
 */
class SystemConfigTest {

    @Test
    @DisplayName("REQ-13：学校所在城市为全校统一参数（不按个人账户）")
    void schoolCityIsGlobalParameterNotPerAccount() {
        SystemConfig a = SystemConfig.schoolCity();
        SystemConfig b = SystemConfig.schoolCity();

        // 全校唯一参数键，不按个人账户分别设置
        assertThat(a.configKey()).isEqualTo("school-city");
        assertThat(b.configKey()).isEqualTo(a.configKey());
    }

    @Test
    @DisplayName("REQ-13 异常场景：未配置不得猜测（本地标记语义）")
    void unconfiguredMustNotBeGuessed() {
        SystemConfig c = SystemConfig.schoolCity();

        // 新建即未配置：不得猜测城市
        assertThat(c.isConfigured()).isFalse();
        assertThat(c.configValue()).isNull();

        // 配置后为已配置
        c.update("上海", 1L, 1L);
        assertThat(c.isConfigured()).isTrue();
        assertThat(c.configValue()).isEqualTo("上海");

        // 清除配置回到未配置态，仍不得猜测
        c.update(null, 1L, 2L);
        assertThat(c.isConfigured()).isFalse();
    }

    @Test
    @DisplayName("T046：参数带版本号防并发覆盖")
    void versionPreventsConcurrentOverwrite() {
        SystemConfig c = SystemConfig.schoolCity();
        assertThat(c.version()).isEqualTo(1L);

        // 版本号匹配 → 更新成功并递增版本
        c.update("上海", 1L, 1L);
        assertThat(c.version()).isEqualTo(2L);
        assertThat(c.configValue()).isEqualTo("上海");

        // 过期版本号 → 版本冲突 409，不覆盖
        assertThatThrownBy(() -> c.update("南京", 2L, 1L))
            .isInstanceOf(StateConflictException.class);

        // 冲突后值与版本均不变
        assertThat(c.configValue()).isEqualTo("上海");
        assertThat(c.version()).isEqualTo(2L);

        // 以最新版本号更新成功
        c.update("南京", 2L, 2L);
        assertThat(c.configValue()).isEqualTo("南京");
        assertThat(c.version()).isEqualTo(3L);
    }

    @Test
    @DisplayName("FAIL-FAST：configKey 不可为空、version 必须 ≥ 1")
    void failFastValidation() {
        assertThatThrownBy(() -> SystemConfig.create("", "说明"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SystemConfig.create(null, "说明"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SystemConfig("school-city", null, null, null, 0L))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("更新记录更新人 updatedBy")
    void updateRecordsUpdatedBy() {
        SystemConfig c = SystemConfig.schoolCity();
        assertThat(c.updatedBy()).isNull();

        c.update("上海", 42L, 1L);
        assertThat(c.updatedBy()).isEqualTo(42L);
    }
}
