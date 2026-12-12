package com.jLu.service.support;

// Implements: [REQ-04][REQ-07][AC-08][AC-41] tasks.md T065/T071 — 建列投影与校验标记
// 来源字段映射规范（db-design）：仅映射列建列、未映射列显式 null；判重键派生（cleaned_*，REQ-06 仅基础清洗）；
// 发布时间填写但格式不正确→废弃（2026-12-01 用户裁决）；salary_min/max 由校验解析（2026-12-03 用户裁决：k/K/千=千位读数）；
// AC-41 校验标记：公司/岗位缺失、格式错误、薪资为负或下限>上限→废弃；薪资/发布时间缺失→missing_fields 领域词汇标记。
import com.jLu.dto.ImportMappingItem;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 原始招聘记录建列投影器（纯组件）。
 * <p>
 * 两步用法（tasks.md T065/T071）：
 * <ol>
 *   <li>{@link ColumnPlan#from} + {@link ColumnPlan#buildRow}：按映射把源行列投影为记录行（暂存与确认重建共用）</li>
 *   <li>{@link #applyValidation}：确认重建时叠加 AC-41 校验标记（废弃/缺失/薪资解析值）</li>
 * </ol>
 */
public final class ImportRecordProjector {

    /** 缺失字段标记词表（2026-12-03 用户裁决：spec 领域词汇，多值逗号分隔） */
    public static final String MISSING_SALARY = "薪资";
    public static final String MISSING_PUBLISH_TIME = "发布时间";

    /** 来源字段映射规范（db-design）中可直接建列的系统字段（cleaned_* 由判重键派生、salary_min/max 由校验解析） */
    static final Set<String> DIRECT_COLUMNS = new HashSet<>(Arrays.asList(
            "company_name", "company_intro", "company_size", "company_address", "industry",
            "related_company_name", "city", "work_region", "position_name", "jd_text",
            "recruitment_req", "job_status", "department", "salary_text", "welfare",
            "subordinate_count", "experience", "age_requirement", "language_requirement",
            "job_type", "education", "major_requirement", "gender_requirement", "publish_time"));

    /**
     * 标准系统字段词表（db-design 来源字段映射规范）：key=可建列系统字段码（=DIRECT_COLUMNS）、value=规范中文名。
     * plan.md#3.4 字段映射请求 databaseFields 的取值域（映射目标仅限可建列字段，派生列不参与映射）。
     */
    public static final Map<String, String> SYSTEM_FIELD_DICTIONARY = buildSystemFieldDictionary();

    private static Map<String, String> buildSystemFieldDictionary() {
        Map<String, String> dictionary = new LinkedHashMap<>();
        dictionary.put("company_name", "公司名称");
        dictionary.put("company_intro", "公司简介");
        dictionary.put("company_size", "公司规模");
        dictionary.put("company_address", "公司地址");
        dictionary.put("industry", "行业");
        dictionary.put("related_company_name", "关联公司名称");
        dictionary.put("city", "工作地点");
        dictionary.put("work_region", "工作地点所在区域");
        dictionary.put("position_name", "岗位");
        dictionary.put("jd_text", "职位描述");
        dictionary.put("recruitment_req", "招聘需求");
        dictionary.put("job_status", "职位状态");
        dictionary.put("department", "所属部门");
        dictionary.put("salary_text", "待遇");
        dictionary.put("welfare", "福利");
        dictionary.put("subordinate_count", "下属人数");
        dictionary.put("experience", "工作年限");
        dictionary.put("age_requirement", "年龄要求");
        dictionary.put("language_requirement", "语言要求");
        dictionary.put("job_type", "职位类型");
        dictionary.put("education", "学历要求");
        dictionary.put("major_requirement", "专业要求");
        dictionary.put("gender_requirement", "性别要求");
        dictionary.put("publish_time", "发布日期");
        return Collections.unmodifiableMap(dictionary);
    }

    /** 发布时间可解析格式（spec.md#REQ-07：填写时须格式正确；不可解析按 2026-12-01 裁决建列即废弃）。
     *  2026-12-10 补 Excel 美式短日期（M/d/yy、M/d/yyyy）：POI DataFormatter 对内置日期格式 14 的渲染结果，
     *  此前因仅接受 4 位年份导致合法 Excel 日期整行废弃（用户实证 16 行全废弃）。 */
    private static final DateTimeFormatter[] PUBLISH_TIME_FORMATS = {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm"),
            DateTimeFormatter.ofPattern("yyyy/M/d"),
            DateTimeFormatter.ofPattern("M/d/yy"),
            DateTimeFormatter.ofPattern("M/d/yyyy"),
    };

    private ImportRecordProjector() {
    }

    /** 建列计划：映射结果 → 记录行投影（仅映射列建列，未映射列显式 null） */
    public static final class ColumnPlan {

        private final Map<String, Integer> sourceIndexByColumn = new LinkedHashMap<>();

        /**
         * @param header 文件表头
         * @param items  与表头逐位对齐的映射项（systemField=null 表示未映射）
         */
        public static ColumnPlan from(List<String> header, List<ImportMappingItem> items) {
            if (items == null || items.size() != header.size()) {
                throw new IllegalStateException("映射结果与表头条数不一致：header=" + header.size());
            }
            ColumnPlan plan = new ColumnPlan();
            for (int i = 0; i < items.size(); i++) {
                String target = items.get(i).getSystemField();
                if (target == null) {
                    continue;   // 未映射：映射侧已显式记录 UNMAPPED（AC-07 不静默忽略），不建列
                }
                if (!DIRECT_COLUMNS.contains(target)) {
                    throw new IllegalArgumentException("系统字段超出来源字段映射规范词表：" + target);
                }
                if (plan.sourceIndexByColumn.put(target, i) != null) {
                    throw new IllegalArgumentException("系统字段重复映射：" + target);
                }
            }
            return plan;
        }

        public Map<String, Object> buildRow(long taskId, int rowNo, List<String> cells, LocalDateTime now) {
            Map<String, Object> row = new HashMap<>();
            row.put("task_id", taskId);
            row.put("row_no", rowNo);
            for (String column : DIRECT_COLUMNS) {
                row.put(column, null);
            }
            for (Map.Entry<String, Integer> entry : sourceIndexByColumn.entrySet()) {
                String value = cells.size() > entry.getValue() ? cells.get(entry.getValue()) : null;
                row.put(entry.getKey(), value);
            }
            // 判重键清洗值派生（REQ-06：仅基础清洗，不作同义合并）；名称列 NOT NULL → 空值投影为 ""
            row.put("company_name", orEmpty((String) row.get("company_name")));
            row.put("position_name", orEmpty((String) row.get("position_name")));
            row.put("cleaned_company_name", BasicNameCleaner.clean((String) row.get("company_name")));
            row.put("cleaned_position_name", BasicNameCleaner.clean((String) row.get("position_name")));

            // 校验标记列默认值（AC-41）：确认重建时由 applyValidation 覆盖
            row.put("salary_min", null);
            row.put("salary_max", null);
            row.put("missing_fields", null);
            row.put("is_duplicate", 0);
            row.put("is_discarded", 0);
            row.put("discarded_at", null);
            row.put("is_formal", 0);

            // 发布时间：空值=缺失（null 不废弃）；填写但格式不正确→建列即废弃标记（2026-12-01 用户裁决）
            String publishRaw = (String) row.get("publish_time");
            if (publishRaw == null || publishRaw.trim().isEmpty()) {
                row.put("publish_time", null);   // 空值=缺失（spec#REQ-07 可缺失，不废弃）
            } else {
                LocalDateTime parsed = parsePublishTime(publishRaw.trim());
                row.put("publish_time", parsed);
                if (parsed == null) {
                    row.put("is_discarded", 1);
                    row.put("discarded_at", now);
                }
            }
            return row;
        }

        private static String orEmpty(String value) {
            return value == null ? "" : value;
        }

        private static LocalDateTime parsePublishTime(String raw) {
            for (DateTimeFormatter format : PUBLISH_TIME_FORMATS) {
                try {
                    return LocalDateTime.parse(raw, format);
                } catch (DateTimeParseException ignored) {
                    // 继续尝试下一格式
                }
                try {
                    return LocalDate.parse(raw, format).atStartOfDay();
                } catch (DateTimeParseException ignored) {
                    // 继续尝试下一格式
                }
            }
            return null;
        }
    }

    /**
     * AC-41 校验标记（确认重建时叠加于建列行）：
     * <ul>
     *   <li>已废弃行（发布时间格式错误）不再叠加</li>
     *   <li>公司/岗位缺失、薪资格式错误、薪资为负或下限&gt;上限 → 废弃（is_discarded=1 + discarded_at）</li>
     *   <li>薪资/发布时间缺失但其余通过 → missing_fields 领域词汇标记（"薪资"、"发布时间"，逗号分隔）</li>
     *   <li>薪资解析值落 salary_min/salary_max（k/K/千=千位读数，2026-12-03 用户裁决）</li>
     * </ul>
     *
     * @param row {@link ColumnPlan#buildRow} 产出的记录行（就地修改）
     * @param now 废弃时间（90 天清理依据）
     */
    public static void applyValidation(Map<String, Object> row, LocalDateTime now) {
        if ((Integer) row.get("is_discarded") == 1) {
            return;   // 建列期已废弃（发布时间格式错误），保留原标记
        }
        SalaryParser.Result salary = SalaryParser.parse((String) row.get("salary_text"));
        if (salary.status() == SalaryParser.Status.FORMAT_ERROR) {
            // AC-41：已填字段格式错误 → 废弃
            markDiscarded(row, now);
            return;
        }
        LocalDateTime publish = (LocalDateTime) row.get("publish_time");
        RecordValidator.Result result = RecordValidator.validate(new RecordValidator.RecordInput(
                (String) row.get("company_name"),
                (String) row.get("position_name"),
                salary.salaryMin(), salary.salaryMax(),
                publish == null ? null : publish.toLocalDate()));
        if (result.status() == RecordValidator.Result.Status.DISCARDED) {
            // AC-41：公司/岗位缺失、薪资为负或下限>上限 → 废弃
            markDiscarded(row, now);
            return;
        }
        row.put("salary_min", salary.salaryMin());
        row.put("salary_max", salary.salaryMax());
        // AC-41：薪资/发布时间缺失 → 标记缺失并等待异步分析
        StringBuilder missing = new StringBuilder();
        if (result.missingSalary()) {
            missing.append(MISSING_SALARY);
        }
        if (result.missingPublishDate()) {
            if (missing.length() > 0) {
                missing.append(',');
            }
            missing.append(MISSING_PUBLISH_TIME);
        }
        row.put("missing_fields", missing.length() == 0 ? null : missing.toString());
    }

    private static void markDiscarded(Map<String, Object> row, LocalDateTime now) {
        row.put("is_discarded", 1);
        row.put("discarded_at", now);
        row.put("salary_min", null);
        row.put("salary_max", null);
        row.put("missing_fields", null);
    }
}
