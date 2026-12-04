package com.jLu.entity;

// Implements: [REQ-13][REQ-03] tasks.md T047 — 系统参数实体
// db-design.md#ENTITY-04 sys_system_config（version 列：用户裁决 2026-11-30 乐观锁）
import com.jLu.exception.StateConflictException;

/**
 * 系统参数实体（sys_system_config）。
 * <p>
 * 学校所在城市等全校统一参数（REQ-13、外部约束 8），不按个人账户分别设置。
 * <p>
 * 版本号防并发覆盖（T046 口径）：更新必须携带读取时的版本号，
 * 不匹配抛 {@link StateConflictException}（409）。
 */
public final class SystemConfig {

    /** 学校所在城市——全校统一参数键（不按个人账户）。 */
    public static final String KEY_SCHOOL_CITY = "school-city";

    private final String configKey;
    private String configValue;      // NULL/空白 = 未配置（不得猜测）
    private final String description;
    private Long updatedBy;          // 更新人（逻辑引用 sys_user.id）
    private long version;            // 乐观锁，初始 1

    public SystemConfig(String configKey, String configValue,
                        String description, Long updatedBy, long version) {
        if (configKey == null || configKey.trim().isEmpty()) {
            throw new IllegalArgumentException("configKey must not be blank");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
        this.configKey = configKey.trim();
        this.configValue = configValue;
        this.description = description;
        this.updatedBy = updatedBy;
        this.version = version;
    }

    /** 新建参数：未配置态，版本 1。 */
    public static SystemConfig create(String configKey, String description) {
        return new SystemConfig(configKey, null, description, null, 1L);
    }

    /** 学校所在城市（全校统一参数，不按个人账户）。 */
    public static SystemConfig schoolCity() {
        return create(KEY_SCHOOL_CITY, "学校所在城市（全校统一参数）");
    }

    /**
     * 版本号防并发覆盖更新：expectedVersion 与当前版本不一致时抛
     * {@link StateConflictException}（409），不覆盖；成功后版本递增。
     */
    public SystemConfig update(String newValue, Long updatedBy, long expectedVersion) {
        if (expectedVersion != this.version) {
            throw new StateConflictException(
                "系统参数版本冲突：" + configKey + " 期望 " + expectedVersion + " 实际 " + this.version);
        }
        this.configValue = newValue;
        this.updatedBy = updatedBy;
        this.version++;
        return this;
    }

    /** 未配置（NULL/空白）不得猜测本地城市（REQ-13）。 */
    public boolean isConfigured() {
        return configValue != null && !configValue.trim().isEmpty();
    }

    public String configKey()   { return configKey; }
    public String configValue() { return configValue; }
    public String description() { return description; }
    public Long updatedBy()     { return updatedBy; }
    public long version()       { return version; }
}
