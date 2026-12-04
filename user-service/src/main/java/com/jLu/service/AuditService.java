package com.jLu.service;

// Implements: [REQ-29][REQ-30][AC-39] tasks.md T058/T059 — 审计汇总查询与导出
// spec.md#REQ-29（审计范围授权查询、日志不可用显式提示不得伪造空审计）、
// spec.md#REQ-30/AC-39（导出含查询字段/筛选条件/导出时间，与查询范围一致）
// plan.md#2.6（三分片合并；任一分片失败显式失败，不以空分片冒充完整审计）
import com.jLu.client.AuditShardClient;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.mapper.SysAuditRecordMapper;
import com.jLu.service.support.AuditExporter;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 审计汇总：合并用户/数据/课程三分片并分页或导出。 */
public class AuditService {

    /** 审计查询字段清单（plan.md#3.3 /audit/logs 参数：操作者、动作、对象、时间）。 */
    static final String QUERY_FIELDS = "operator, action, targetType, from, to";

    private static final String SOURCE_USER = "user";
    private static final String SOURCE_DATA = "data";
    private static final String SOURCE_COURSE = "course";

    private final SysAuditRecordMapper localMapper;
    private final AuditShardClient dataShard;
    private final AuditShardClient courseShard;
    private final AuditExporter exporter;

    public AuditService(SysAuditRecordMapper localMapper, AuditShardClient dataShard,
                        AuditShardClient courseShard, AuditExporter exporter) {
        this.localMapper = localMapper;
        this.dataShard = dataShard;
        this.courseShard = courseShard;
        this.exporter = exporter;
    }

    /** 合并审计记录页：按时间倒序分页，total 为合并总量。 */
    public Map<String, Object> queryLogs(Query query) {
        List<Map<String, Object>> merged = mergedViews(query);
        long total = merged.size();
        int from = (query.page - 1) * query.size;
        List<Map<String, Object>> items = from >= merged.size()
            ? Collections.<Map<String, Object>>emptyList()
            : new ArrayList<Map<String, Object>>(
                merged.subList(from, Math.min(from + query.size, merged.size())));
        Map<String, Object> page = new LinkedHashMap<String, Object>();
        page.put("items", items);
        page.put("total", Long.valueOf(total));
        page.put("page", Integer.valueOf(query.page));
        page.put("size", Integer.valueOf(query.size));
        return page;
    }

    /** 导出与查询范围一致的审计报表（分页仅作用于查询，导出为筛选全量）。 */
    public byte[] exportLogs(Query query) {
        return exporter.export(mergedViews(query), query.filterSummary(), QUERY_FIELDS);
    }

    /** 三分片合并并按时间倒序（plan.md#2.6；任一分片失败显式失败）。 */
    private List<Map<String, Object>> mergedViews(Query query) {
        List<Map<String, Object>> merged = new ArrayList<Map<String, Object>>();
        try {
            List<Map<String, Object>> rows = localMapper.selectFiltered(
                query.operator, query.action, query.targetType, query.fromTime, query.toTime);
            if (rows == null) {
                throw new IllegalStateException("本地审计分片返回空结果集");
            }
            for (Map<String, Object> row : rows) {
                merged.add(viewOf(row, SOURCE_USER));
            }
        } catch (RuntimeException e) {
            throw shardUnavailable("user-service", e);
        }
        collectShard(dataShard, "data-service", SOURCE_DATA, query, merged);
        collectShard(courseShard, "course-service", SOURCE_COURSE, query, merged);
        // ISO 时间字符串字典序即时间序（createdAt 统一格式化）
        Collections.sort(merged, (a, b) ->
            ((String) b.get("createdAt")).compareTo((String) a.get("createdAt")));
        return merged;
    }

    private static void collectShard(AuditShardClient shard, String serviceName, String source,
                                     Query query, List<Map<String, Object>> merged) {
        List<Map<String, Object>> rows;
        try {
            // from/to 传递原始字符串，避免 LocalDateTime 往返丢零秒失真
            rows = shard.queryLogs(query.operator, query.action, query.targetType, query.from, query.to);
        } catch (RuntimeException e) {
            throw shardUnavailable(serviceName, e);
        }
        if (rows == null) {
            throw shardUnavailable(serviceName, new IllegalStateException("分片返回空结果集"));
        }
        for (Map<String, Object> row : rows) {
            merged.add(viewOf(row, source));
        }
    }

    private static RemoteServiceUnavailableException shardUnavailable(String serviceName, RuntimeException cause) {
        return new RemoteServiceUnavailableException(
            serviceName, "审计分片不可用：" + serviceName + "（" + cause.getMessage() + "）");
    }

    /** 分片行（snake_case）→ 审计记录公共视图。 */
    private static Map<String, Object> viewOf(Map<String, Object> row, String source) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", row.get("id"));
        view.put("userId", row.get("user_id"));
        view.put("username", row.get("username"));
        view.put("auditType", row.get("audit_type"));
        view.put("action", row.get("action"));
        view.put("targetType", row.get("target_type"));
        view.put("targetId", row.get("target_id"));
        view.put("detail", row.get("detail"));
        view.put("createdAt", DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(toTime(row.get("created_at"))));
        view.put("source", source);
        return view;
    }

    private static LocalDateTime toTime(Object raw) {
        if (raw instanceof LocalDateTime) {
            return (LocalDateTime) raw;
        }
        if (raw instanceof Timestamp) {
            return ((Timestamp) raw).toLocalDateTime();
        }
        if (raw instanceof Date) {
            return new Timestamp(((Date) raw).getTime()).toLocalDateTime();
        }
        if (raw instanceof String) {
            try {
                return LocalDateTime.parse((String) raw);
            } catch (DateTimeParseException e) {
                throw new IllegalStateException("审计记录 created_at 无法解析：" + raw, e);
            }
        }
        throw new IllegalStateException("审计记录缺少可用的 created_at：" + raw);
    }

    /** 查询条件（原始字符串保留给分片透传，本地分片用解析后的时间）。 */
    public static final class Query {

        private static final int MAX_SIZE = 200;

        private final String operator;
        private final String action;
        private final String targetType;
        private final String from;
        private final String to;
        private final LocalDateTime fromTime;
        private final LocalDateTime toTime;
        private final int page;
        private final int size;

        private Query(String operator, String action, String targetType,
                      String from, String to, LocalDateTime fromTime, LocalDateTime toTime,
                      int page, int size) {
            this.operator = operator;
            this.action = action;
            this.targetType = targetType;
            this.from = from;
            this.to = to;
            this.fromTime = fromTime;
            this.toTime = toTime;
            this.page = page;
            this.size = size;
        }

        // Implements: [REQ-29] FAIL-FAST：非法分页/时间格式显式拒绝（400 语义）
        public static Query of(String operator, String action, String targetType,
                               String from, String to, int page, int size) {
            if (page < 1) {
                throw new BusinessValidationException("page 必须 ≥ 1：" + page).addDetail("page", "必须 ≥ 1");
            }
            if (size < 1 || size > MAX_SIZE) {
                throw new BusinessValidationException("size 必须在 1~" + MAX_SIZE + "：" + size)
                    .addDetail("size", "超出 1~" + MAX_SIZE + " 范围");
            }
            return new Query(operator, action, targetType, from, to,
                parseTime(from, "from"), parseTime(to, "to"), page, size);
        }

        private static LocalDateTime parseTime(String raw, String field) {
            if (raw == null) {
                return null;
            }
            try {
                return LocalDateTime.parse(raw);
            } catch (DateTimeParseException e) {
                throw new BusinessValidationException(field + " 不是合法的时间格式：" + raw)
                    .addDetail(field, "不是合法的时间格式");
            }
        }

        /** 筛选条件摘要（AC-39 报表元数据）。 */
        String filterSummary() {
            StringBuilder summary = new StringBuilder();
            append(summary, "operator", operator);
            append(summary, "action", action);
            append(summary, "targetType", targetType);
            append(summary, "from", from);
            append(summary, "to", to);
            return summary.length() == 0 ? "无" : summary.toString();
        }

        private static void append(StringBuilder summary, String field, String value) {
            if (value == null) {
                return;
            }
            if (summary.length() > 0) {
                summary.append("；");
            }
            summary.append(field).append('=').append(value);
        }
    }
}
