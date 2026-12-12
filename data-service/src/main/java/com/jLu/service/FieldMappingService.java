package com.jLu.service;

// Implements: [REQ-05][AC-07][AC-44] tasks.md T067/T068 — 字段映射服务
// plan.md#2.7：同格式优先查 Redis 映射缓存（data:mapping:），缓存未命中才调 AI 预映射（同步）；
// 缓存条件写入更新（确认成功后）防并发覆盖；缓存丢失/失效自动回退 AI 预映射（AC-07/44 路径不变）
// plan.md#3.4：AI 响应词表按翻译表落库，两套词表不得混用
import com.jLu.client.AiFieldMappingClient;
import com.jLu.dto.AiFieldMappingItem;
import com.jLu.dto.FieldMappingRequest;
import com.jLu.dto.ImportMappingItem;
import com.jLu.mapper.ImportFieldMappingMapper;
import com.jLu.mapper.ImportTaskMapper;
import com.jLu.service.support.ImportRecordProjector;
import com.jLu.service.support.MappingCacheStore;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class FieldMappingService {

    // AI 响应词表（plan.md#3.4 原文取值，不得改写）
    private static final String AI_MATCH_EXACT = "完全匹配";
    private static final String AI_MATCH_SEMANTIC = "AI 语义匹配";
    private static final String AI_MATCH_UNRESOLVED = "待确认";
    private static final String AI_STATUS_MAPPED = "已映射";
    private static final String AI_STATUS_UNMAPPED = "待映射";

    // 库内词表（db-design ENTITY-11 ENUM）；与 DTO 词表按 plan.md#3.4 翻译表换算
    private static final String DB_MATCH_DICT = "DICT";
    private static final String DB_STATUS_PENDING = "PENDING";
    private static final String DB_STATUS_CONFIRMED = "CONFIRMED";
    private static final String DB_STATUS_UNMAPPED = "UNMAPPED";

    private final ImportFieldMappingMapper mappingMapper;
    private final AiFieldMappingClient aiClient;
    private final MappingCacheStore cacheStore;
    private final ImportTaskMapper importTaskMapper;

    public FieldMappingService(ImportFieldMappingMapper mappingMapper, AiFieldMappingClient aiClient,
                               MappingCacheStore cacheStore, ImportTaskMapper importTaskMapper) {
        this.mappingMapper = mappingMapper;
        this.aiClient = aiClient;
        this.cacheStore = cacheStore;
        this.importTaskMapper = importTaskMapper;
    }

    /**
     * 预映射（同步）：缓存优先；未命中/失效回退 AI 预映射。
     * AI 失败或响应结构校验失败 → 保存诊断、全部未映射（允许人工全量映射，AC-44），任务保持待处理。
     * 多列映射到同一系统字段（重复映射）→ 仅冲突行转人工（UNMAPPED+行级诊断），其余行匹配保留，任务不判死（2026-12-10 用户裁决）。
     */
    public PreMapResult preMap(Long taskId, List<String> sourceHeaders) {
        String fingerprint = fingerprint(sourceHeaders);
        MappingCacheStore.MappingEntry entry = cacheStore.get(fingerprint);
        if (entry != null && !entry.fields().isEmpty()) {
            List<MappingRow> rows = demoteDuplicateTargets(fromCache(sourceHeaders, entry));
            persistMappingRows(taskId, rows);
            return new PreMapResult(toItems(rows), null, true);
        }

        List<MappingRow> rows;
        String diagnostic = null;
        try {
            // plan.md#3.4 请求契约：{databaseFields（标准系统字段词表）, headers}
            FieldMappingRequest request = new FieldMappingRequest(
                    ImportRecordProjector.SYSTEM_FIELD_DICTIONARY, sourceHeaders);
            rows = demoteDuplicateTargets(translate(sourceHeaders, aiClient.preMapFieldMappings(request)));
        } catch (Exception e) {
            diagnostic = "AI 预映射失败：" + e.getMessage();
            rows = allUnmapped(sourceHeaders);
            importTaskMapper.updateDiagnostic(taskId, diagnostic);
        }
        persistMappingRows(taskId, rows);
        return new PreMapResult(toItems(rows), diagnostic, false);
    }

    /**
     * 确认成功后的映射保存与缓存条件写入（plan.md#2.7）：
     * 映射行按库内词表落库（确认流程调用）；缓存条件写入防并发覆盖，
     * expectedCacheVersion 与当前版本不符时抛 VersionConflictException 显式暴露。
     */
    public void saveConfirmedMappings(Long taskId, List<String> sourceHeaders,
                                      List<ImportMappingItem> confirmedItems, Integer expectedCacheVersion) {
        List<MappingRow> rows = new ArrayList<>();
        for (ImportMappingItem item : confirmedItems) {
            rows.add(new MappingRow(item.getSourceHeader(), item.getSystemField(),
                    item.getMatchMethod(), null, item.getStatus(), null));
        }
        // plan.md#2.7 保存映射：最终映射整体替换该任务预映射行（UNIQUE(task_id, source_field)）
        mappingMapper.deleteByTask(taskId);
        persistMappingRows(taskId, rows);
        Map<String, MappingCacheStore.MappingField> fields = new LinkedHashMap<>();
        for (MappingRow row : rows) {
            fields.put(row.sourceHeader, toCacheField(row));
        }
        int newVersion = expectedCacheVersion == null ? 1 : expectedCacheVersion + 1;
        cacheStore.put(new MappingCacheStore.MappingEntry(
                fingerprint(sourceHeaders), fields, newVersion), expectedCacheVersion);
    }

    // ================= 确认端点支撑（tasks.md T406-⑤） =================

    /** 该任务预映射落库的来源表头（ImportFieldMappingMapper ORDER BY id=文件表头顺序） */
    public List<String> resolveSourceHeaders(Long taskId) {
        List<String> headers = new ArrayList<>();
        for (Map<String, Object> row : mappingMapper.findByTaskId(taskId)) {
            headers.add((String) row.get("source_field"));
        }
        return headers;
    }

    /**
     * 映射缓存当前版本（T406-⑤：确认端点内部解析 expectedCacheVersion）。
     * 无缓存 → null（首写 SETNX 路径）；有缓存 → 当前版本（防"同格式二次确认 SETNX 冲突"假失败）。
     */
    public Integer currentCacheVersion(List<String> sourceHeaders) {
        MappingCacheStore.MappingEntry entry = cacheStore.get(fingerprint(sourceHeaders));
        return entry == null ? null : Integer.valueOf(entry.version());
    }

    // ================= 词表翻译（plan.md#3.4；两套词表不混用） =================

    /** AI 响应 matchType → DTO 匹配方式（五种枚举之一；待确认=无匹配→null） */
    static ImportMappingItem.MatchMethod toMatchMethod(String aiMatchType) {
        if (AI_MATCH_EXACT.equals(aiMatchType)) {
            return ImportMappingItem.MatchMethod.EXACT;
        }
        if (AI_MATCH_SEMANTIC.equals(aiMatchType)) {
            return ImportMappingItem.MatchMethod.AI_SEMANTIC;
        }
        if (AI_MATCH_UNRESOLVED.equals(aiMatchType)) {
            return null;
        }
        throw new IllegalStateException("AI 响应结构校验失败：matchType 词表外取值 " + aiMatchType);
    }

    /** DTO 匹配方式 → 库内 match_type（DICTIONARY→DICT，db-design ENTITY-11） */
    static String toDbMatchType(ImportMappingItem.MatchMethod method) {
        if (method == null) {
            return null;
        }
        return ImportMappingItem.MatchMethod.DICTIONARY == method
                ? DB_MATCH_DICT : method.name();
    }

    /** DTO 处理状态 → 库内 status（PENDING_CONFIRMATION→PENDING） */
    static String toDbStatus(ImportMappingItem.Status status) {
        return ImportMappingItem.Status.PENDING_CONFIRMATION == status
                ? DB_STATUS_PENDING : status.name();
    }

    // ================= 内部转换 =================

    private List<MappingRow> translate(List<String> sourceHeaders, List<AiFieldMappingItem> response) {
        if (response == null || response.size() != sourceHeaders.size()) {
            throw new IllegalStateException("AI 响应结构校验失败：条数与表头不一致");
        }
        List<MappingRow> rows = new ArrayList<>();
        for (int i = 0; i < sourceHeaders.size(); i++) {
            AiFieldMappingItem ai = response.get(i);
            String header = sourceHeaders.get(i);
            if (ai == null || ai.getMatchType() == null || ai.getStatus() == null) {
                throw new IllegalStateException("AI 响应结构校验失败：缺字段");
            }
            ImportMappingItem.MatchMethod method = toMatchMethod(ai.getMatchType());
            boolean unmapped = method == null || AI_STATUS_UNMAPPED.equals(ai.getStatus());
            if (unmapped) {
                rows.add(new MappingRow(header, null, null, null, ImportMappingItem.Status.UNMAPPED, null));
                continue;
            }
            if (!AI_STATUS_MAPPED.equals(ai.getStatus())) {
                throw new IllegalStateException("AI 响应结构校验失败：status 词表外取值 " + ai.getStatus());
            }
            // 翻译表（plan.md#3.4）：完全匹配→EXACT、AI 语义匹配→AI_SEMANTIC（confidence=level）、已映射→PENDING
            BigDecimal confidence = ImportMappingItem.MatchMethod.AI_SEMANTIC == method
                    ? parseLevel(ai.getLevel()) : null;
            rows.add(new MappingRow(header, ai.getDatabseFieldKey(), method, confidence,
                    ImportMappingItem.Status.PENDING_CONFIRMATION, null));
        }
        return rows;
    }

    private List<MappingRow> fromCache(List<String> sourceHeaders, MappingCacheStore.MappingEntry entry) {
        List<MappingRow> rows = new ArrayList<>();
        for (String header : sourceHeaders) {
            MappingCacheStore.MappingField field = entry.fields().get(header);
            if (field == null || field.systemFieldKey() == null) {
                rows.add(new MappingRow(header, null, null, null, ImportMappingItem.Status.UNMAPPED, null));
            } else {
                // 命中即缓存匹配（AC-07 五种之一），系统字段映射与 AI 预映射一致
                rows.add(new MappingRow(header, field.systemFieldKey(),
                        ImportMappingItem.MatchMethod.CACHE, null,
                        ImportMappingItem.Status.PENDING_CONFIRMATION, null));
            }
        }
        return rows;
    }

    private List<MappingRow> allUnmapped(List<String> sourceHeaders) {
        List<MappingRow> rows = new ArrayList<>();
        for (String header : sourceHeaders) {
            rows.add(new MappingRow(header, null, null, null, ImportMappingItem.Status.UNMAPPED, null));
        }
        return rows;
    }

    /**
     * 重复映射降级（2026-12-10 用户裁决「仅冲突行转人工」）：
     * 多行映射到同一系统字段时，撞车各行全部置 UNMAPPED 并带行级诊断（非仅保留一行），
     * 其余行匹配保留；建列侧（ColumnPlan.from）不再触发重复映射拒绝，任务不判死。
     *
     * @param rows 预映射行（就地替换冲突行）
     * @return 降级后的映射行（同一列表）
     */
    private static List<MappingRow> demoteDuplicateTargets(List<MappingRow> rows) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (MappingRow row : rows) {
            if (row.systemField != null) {
                counts.merge(row.systemField, 1, Integer::sum);
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            MappingRow row = rows.get(i);
            if (row.systemField != null && counts.get(row.systemField) > 1) {
                rows.set(i, new MappingRow(row.sourceHeader, null, null, null,
                        ImportMappingItem.Status.UNMAPPED,
                        "系统字段重复映射：" + row.systemField + "，请人工指定唯一来源字段"));
            }
        }
        return rows;
    }

    /**
     * 映射行原子落库（2026-12-12 竞态修复）：单条批量 INSERT 一次写入全部行，
     * 并发读者只能看到 0 行或全量行；禁止逐条自动提交——部分行中间态曾被前端轮询当作
     * “映射行落库=结果就绪”提前停轮，导致映射步少显示表头。
     */
    private void persistMappingRows(Long taskId, List<MappingRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        List<Map<String, Object>> params = new ArrayList<>(rows.size());
        for (MappingRow row : rows) {
            Map<String, Object> param = new LinkedHashMap<>();
            param.put("sourceField", row.sourceHeader);
            param.put("targetField", row.systemField);
            param.put("matchType", toDbMatchType(row.method));
            param.put("confidence", row.confidence);
            param.put("status", toDbStatus(row.status));
            param.put("diagnostic", row.diagnostic);
            params.add(param);
        }
        mappingMapper.insertRows(taskId, params);
    }

    private static List<ImportMappingItem> toItems(List<MappingRow> rows) {
        List<ImportMappingItem> items = new ArrayList<>();
        for (MappingRow row : rows) {
            ImportMappingItem item = new ImportMappingItem();
            item.setSourceHeader(row.sourceHeader);
            item.setSystemField(row.systemField);
            item.setMatchMethod(row.method);
            item.setStatus(row.status);
            item.setDiagnostic(row.diagnostic);
            items.add(item);
        }
        return items;
    }

    private static MappingCacheStore.MappingField toCacheField(MappingRow row) {
        String key = row.systemField;
        if (row.method == null) {
            return MappingCacheStore.MappingField.unresolved();
        }
        switch (row.method) {
            case EXACT:
                return MappingCacheStore.MappingField.complete(key);
            case DICTIONARY:
                return MappingCacheStore.MappingField.dictionary(key);
            case AI_SEMANTIC:
                return MappingCacheStore.MappingField.aiSemantic(key, levelString(row.confidence));
            case CACHE:
            case MANUAL:
            default:
                return MappingCacheStore.MappingField.manual(key);
        }
    }

    /** 表头指纹：trim+lower 后按行连接取 SHA-256（MappingCacheStoreTest 约定） */
    public static String fingerprint(List<String> sourceHeaders) {
        StringBuilder sb = new StringBuilder();
        for (String header : sourceHeaders) {
            sb.append(header == null ? "" : header.trim().toLowerCase()).append('\n');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 置信度词表换算："95%" → 95.00；"-" / 无 → null（plan.md#3.4 confidence=level） */
    private static BigDecimal parseLevel(String level) {
        if (level == null || level.trim().isEmpty() || "-".equals(level.trim())) {
            return null;
        }
        try {
            return new BigDecimal(level.trim().replace("%", ""))
                    .setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String levelString(BigDecimal confidence) {
        return confidence == null ? "-" : confidence.stripTrailingZeros().toPlainString() + "%";
    }

    /** 映射行（含置信度等库内字段；DTO 词表见 plan.md#3.5 ImportMappingItem） */
    private static final class MappingRow {

        final String sourceHeader;
        final String systemField;
        final ImportMappingItem.MatchMethod method;
        final BigDecimal confidence;
        final ImportMappingItem.Status status;
        final String diagnostic;

        MappingRow(String sourceHeader, String systemField, ImportMappingItem.MatchMethod method,
                   BigDecimal confidence, ImportMappingItem.Status status, String diagnostic) {
            this.sourceHeader = sourceHeader;
            this.systemField = systemField;
            this.method = method;
            this.confidence = confidence;
            this.status = status;
            this.diagnostic = diagnostic;
        }
    }

    /** 预映射结果：映射项（含未映射项，AC-07 不静默忽略）、失败诊断、是否缓存命中 */
    public static final class PreMapResult {

        private final List<ImportMappingItem> items;
        private final String diagnostic;
        private final boolean cacheHit;

        PreMapResult(List<ImportMappingItem> items, String diagnostic, boolean cacheHit) {
            this.items = items;
            this.diagnostic = diagnostic;
            this.cacheHit = cacheHit;
        }

        public List<ImportMappingItem> getItems() { return items; }
        public String getDiagnostic() { return diagnostic; }
        public boolean isCacheHit() { return cacheHit; }
    }
}
