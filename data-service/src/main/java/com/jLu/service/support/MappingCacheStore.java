package com.jLu.service.support;

// Implements: [REQ-05][AC-07][AC-44] tasks.md T068 — 字段映射 Redis 缓存
// plan.md#2.7、plan.md#3.4、plan.md#4.2 四类键前缀
// 键前缀：data:mapping:{fingerprint}
// 不建 import_mapping_cache 表，无 ImportMappingCacheMapper（任务明确禁止）

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 字段映射 Redis 缓存。
 * <p>
 * 缓存命中 → 直接用，不调 AI。缓存未命中 → 上层走 AI 预映射路径（T071-T072）。
 * <p>
 * 条件写入（乐观锁）：put(entry, expectedVersion) ——
 *   expectedVersion=null（首次写）→ 仅当键不存在时写入；
 *   expectedVersion=N → 仅当当前版本=N 时写入；
 *   版本冲突 → 抛 VersionConflictException，让上层决定重试或放弃。
 */
@Component
public final class MappingCacheStore {

    static final String KEY_PREFIX = "data:mapping:";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);
    private static final ObjectMapper MAPPER = new ObjectMapper()
        .setVisibility(PropertyAccessor.FIELD, com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY);

    private final StringRedisTemplate template;
    private final Duration ttl;

    @Autowired
    public MappingCacheStore(StringRedisTemplate template) {
        this(template, DEFAULT_TTL);
    }

    public MappingCacheStore(StringRedisTemplate template, Duration ttl) {
        this.template = template;
        this.ttl = ttl;
    }

    // ---------- DTO ----------

    /** 映射条目（不可变）。 */
    public static final class MappingEntry {
        private final String fingerprint;
        private final Map<String, MappingField> fields;
        private final int version;

        @JsonCreator
        public MappingEntry(
            @JsonProperty("fingerprint") String fingerprint,
            @JsonProperty("fields") Map<String, MappingField> fields,
            @JsonProperty("version") int version) {
            this.fingerprint = fingerprint;
            this.fields = (fields != null) ? new LinkedHashMap<>(fields) : new LinkedHashMap<>();
            this.version = version;
        }

        public String fingerprint()       { return fingerprint; }
        public Map<String, MappingField> fields() { return fields; }
        public int version()              { return version; }
    }

    /** 单字段映射。枚举 matchMode + 处理状态（plan.md§3.4）。 */
    public static final class MappingField {
        private final String systemFieldKey;
        private final String matchMode;   // complete | dictionary | ai_semantic | manual
        private final String level;       // "95%" | "待确认" | "-"
        private final String displayValue;
        private final String sourceLabel;

        @JsonCreator
        public MappingField(
            @JsonProperty("systemFieldKey") String systemFieldKey,
            @JsonProperty("matchMode") String matchMode,
            @JsonProperty("level") String level,
            @JsonProperty("displayValue") String displayValue,
            @JsonProperty("sourceLabel") String sourceLabel) {
            this.systemFieldKey = systemFieldKey;
            this.matchMode = matchMode;
            this.level = level;
            this.displayValue = displayValue;
            this.sourceLabel = sourceLabel;
        }

        public static MappingField complete(String key) {
            return new MappingField(key, "complete", "100%", key, "ai");
        }
        public static MappingField dictionary(String key) {
            return new MappingField(key, "dictionary", "100%", key, "dict");
        }
        public static MappingField aiSemantic(String key, String level) {
            return new MappingField(key, "ai_semantic", level, key, "ai");
        }
        public static MappingField manual(String key) {
            return new MappingField(key, "manual", "-", key, "user");
        }
        public static MappingField unresolved() {
            return new MappingField(null, "unresolved", "待确认", null, null);
        }

        public String systemFieldKey() { return systemFieldKey; }
        public String matchMode()       { return matchMode; }
        public String level()           { return level; }
        public String displayValue()    { return displayValue; }
        public String sourceLabel()     { return sourceLabel; }
    }

    /** 版本冲突（并发写入保护）。 */
    public static final class VersionConflictException extends RuntimeException {
        public VersionConflictException(String msg) { super(msg); }
    }

    // ---------- API ----------

    /**
     * 读缓存。
     *
     * @return 命中 → MappingEntry；未命中 → null
     * @throws IllegalArgumentException fingerprint 为 null
     */
    public MappingEntry get(String fingerprint) {
        if (fingerprint == null) throw new IllegalArgumentException("fingerprint must not be null");
        String key = KEY_PREFIX + fingerprint;
        try {
            String raw = template.opsForValue().get(key);
            if (raw == null) return null;
            return deserialize(raw);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to deserialize mapping cache for " + fingerprint, e);
        }
    }

    /**
     * 条件写入。乐观锁：expectedVersion 匹配当前版本才写入。
     *
     * @param entry          待写条目（entry.version 是新版本号）
     * @param expectedVersion 期望当前版本；null → 仅当键不存在时写入
     * @throws VersionConflictException 版本冲突
     */
    public void put(MappingEntry entry, Integer expectedVersion) {
        if (entry == null) throw new IllegalArgumentException("entry must not be null");
        if (entry.fingerprint() == null) throw new IllegalArgumentException("fingerprint must not be null");

        String key = KEY_PREFIX + entry.fingerprint();
        String payload;
        try {
            payload = serialize(entry);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize mapping cache for " + entry.fingerprint(), e);
        }

        if (expectedVersion == null) {
            // 首次写：SETNX 语义
            Boolean wasAbsent = template.opsForValue().setIfAbsent(key, payload, ttl);
            if (!Boolean.TRUE.equals(wasAbsent)) {
                throw new VersionConflictException(
                    "Mapping cache key already exists for fingerprint=" + entry.fingerprint());
            }
        } else {
            // 条件写：GET → 比对版本 → 写入
            String existing = template.opsForValue().get(key);
            if (existing == null) {
                // 已有 expectedVersion 但键不存在（过期了）→ 允许写
                template.opsForValue().set(key, payload, ttl);
                return;
            }
            try {
                MappingEntry current = deserialize(existing);
                if (current.version() != expectedVersion) {
                    throw new VersionConflictException(
                        "Mapping cache version mismatch for fingerprint=" + entry.fingerprint()
                        + ": expected " + expectedVersion + " but found " + current.version());
                }
                template.opsForValue().set(key, payload, ttl);
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to deserialize existing cache", e);
            }
        }
    }

    // ---------- 序列化 ----------

    private static String serialize(MappingEntry entry) throws JsonProcessingException {
        return MAPPER.writeValueAsString(entry);
    }

    private static MappingEntry deserialize(String raw) throws JsonProcessingException {
        return MAPPER.readValue(raw, MappingEntry.class);
    }
}
