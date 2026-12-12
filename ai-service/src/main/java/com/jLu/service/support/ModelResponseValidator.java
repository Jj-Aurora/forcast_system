package com.jLu.service.support;

// Implements: [REQ-05][REQ-08][AC-44] tasks.md T082 — plan.md#3.4 字段映射提示词契约（结构化响应校验）
// 纯业务组件：不依赖 Spring/数据库/Feign（project_memory）。
// 非法 AI 内容 → 显式抛出（plan.md#4.1），不落库不返回默认映射；诊断含条目位置与字段（plan.md#3.6）。
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.FieldMappingItem;
import com.jLu.dto.MarkedCompany;
import com.jLu.dto.RawTagInput;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.TagMappingItem;
import com.jLu.exception.DownstreamServiceException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class ModelResponseValidator {

    // AI 响应词表（plan.md#3.4 AI 响应 DTO 词表与落库翻译规则，仅在 AI 响应契约中使用）
    public static final String MATCH_TYPE_EXACT = "完全匹配";
    public static final String MATCH_TYPE_AI_SEMANTIC = "AI 语义匹配";
    public static final String MATCH_TYPE_PENDING = "待确认";
    public static final String STATUS_MAPPED = "已映射";
    public static final String STATUS_UNMAPPED = "待映射";
    public static final String LEVEL_NO_MATCH = "-";
    // 岗位族四类词表（plan.md#3.4 岗位分类提示词契约；前三类并集为软件相关岗位，其他岗位仅进入全岗位统计，spec.md#AC-26）
    public static final String JOB_FAMILY_SOFTWARE_DEV = "软件研发";
    public static final String JOB_FAMILY_DATA_AI = "数据与 AI";
    public static final String JOB_FAMILY_TEST_OPS = "测试运维";
    public static final String JOB_FAMILY_OTHER = "其他岗位";

    private static final String SERVICE_ID = "ai-model";
    private static final String FAIL_PREFIX = "AI 响应结构校验失败：";
    private static final Pattern LEVEL_PERCENT = Pattern.compile("\\d{1,3}%");
    private static final Set<String> FIELD_MAPPING_KEYS = new HashSet<String>();
    static {
        FIELD_MAPPING_KEYS.add("mappingField");
        FIELD_MAPPING_KEYS.add("databseFieldKey");
        FIELD_MAPPING_KEYS.add("databseFieldValue");
        FIELD_MAPPING_KEYS.add("matchType");
        FIELD_MAPPING_KEYS.add("level");
        FIELD_MAPPING_KEYS.add("status");
    }

    // 技能抽取输出契约三字段固定结构（plan.md#3.4 技能抽取提示词契约）
    private static final Set<String> SKILL_EXTRACTION_KEYS = new HashSet<String>();
    static {
        SKILL_EXTRACTION_KEYS.add("id");
        SKILL_EXTRACTION_KEYS.add("jobName");
        SKILL_EXTRACTION_KEYS.add("tags");
    }

    // 标签映射输出契约七字段固定结构（plan.md#3.4 标签映射提示词契约）
    private static final Set<String> TAG_MAPPING_KEYS = new HashSet<String>();
    static {
        TAG_MAPPING_KEYS.add("rawTagId");
        TAG_MAPPING_KEYS.add("rawTagText");
        TAG_MAPPING_KEYS.add("standardTagKey");
        TAG_MAPPING_KEYS.add("standardTagValue");
        TAG_MAPPING_KEYS.add("matchType");
        TAG_MAPPING_KEYS.add("level");
        TAG_MAPPING_KEYS.add("status");
    }

    // 岗位族归类输出契约三字段固定结构（plan.md#3.4 岗位分类提示词契约）
    private static final Set<String> JOB_FAMILY_KEYS = new HashSet<String>();
    static {
        JOB_FAMILY_KEYS.add("id");
        JOB_FAMILY_KEYS.add("jobName");
        JOB_FAMILY_KEYS.add("jobFamily");
    }

    // AI 协同判定输出契约三字段固定结构（plan.md#3.4 AI 协同岗位判定提示词契约）
    private static final Set<String> AI_COLLABORATIVE_KEYS = new HashSet<String>();
    static {
        AI_COLLABORATIVE_KEYS.add("id");
        AI_COLLABORATIVE_KEYS.add("jobName");
        AI_COLLABORATIVE_KEYS.add("aiCollaborativeFlag");
    }

    // 软数智云企业判定输出契约三字段固定结构（plan.md#3.4 软数智云企业判定提示词契约）
    private static final Set<String> AI_FLAG_KEYS = new HashSet<String>();
    static {
        AI_FLAG_KEYS.add("id");
        AI_FLAG_KEYS.add("companyName");
        AI_FLAG_KEYS.add("aiFlag");
    }

    private static final Set<String> JOB_FAMILY_VOCAB = new HashSet<String>();
    static {
        JOB_FAMILY_VOCAB.add(JOB_FAMILY_SOFTWARE_DEV);
        JOB_FAMILY_VOCAB.add(JOB_FAMILY_DATA_AI);
        JOB_FAMILY_VOCAB.add(JOB_FAMILY_TEST_OPS);
        JOB_FAMILY_VOCAB.add(JOB_FAMILY_OTHER);
    }

    // 专业调整建议 AI 词表（plan.md#3.4 专业调整建议生成提示词契约：三类建议范围 + 高/中/低优先级）
    public static final String RECOMMENDED_TYPE_MAJOR_DIRECTION = "专业方向";
    public static final String RECOMMENDED_TYPE_COURSE_CONTENT = "课程内容";
    public static final String RECOMMENDED_TYPE_SKILL_POINT = "知识技能点";
    public static final String LEVEL_HIGH = "高优先级";
    public static final String LEVEL_MEDIUM = "中优先级";
    public static final String LEVEL_LOW = "低优先级";

    /** 落库枚举翻译表（plan.md#3.4 建议生成提示词契约-落库衔接）：专业方向/课程内容/知识技能点 → recommended_type 枚举。 */
    public static final Map<String, String> RECOMMENDED_TYPE_TO_DB_CODE;
    /** 落库枚举翻译表（plan.md#3.4）：高优先级/中优先级/低优先级 → priority 枚举 HIGH/MEDIUM/LOW。 */
    public static final Map<String, String> LEVEL_TO_DB_CODE;
    static {
        Map<String, String> typeCodes = new LinkedHashMap<String, String>();
        typeCodes.put(RECOMMENDED_TYPE_MAJOR_DIRECTION, "MAJOR_DIRECTION");
        typeCodes.put(RECOMMENDED_TYPE_COURSE_CONTENT, "COURSE_CONTENT");
        typeCodes.put(RECOMMENDED_TYPE_SKILL_POINT, "SKILL_POINT");
        RECOMMENDED_TYPE_TO_DB_CODE = Collections.unmodifiableMap(typeCodes);
        Map<String, String> levelCodes = new LinkedHashMap<String, String>();
        levelCodes.put(LEVEL_HIGH, "HIGH");
        levelCodes.put(LEVEL_MEDIUM, "MEDIUM");
        levelCodes.put(LEVEL_LOW, "LOW");
        LEVEL_TO_DB_CODE = Collections.unmodifiableMap(levelCodes);
    }

    // 专业调整建议输出契约六字段固定结构（plan.md#3.4 专业调整建议生成提示词契约，2026-12-12 修订：changeItems AI 直出）
    private static final Set<String> ADJUSTMENT_SUGGESTION_KEYS = new HashSet<String>();
    static {
        ADJUSTMENT_SUGGESTION_KEYS.add("recommendedType");
        ADJUSTMENT_SUGGESTION_KEYS.add("level");
        ADJUSTMENT_SUGGESTION_KEYS.add("title");
        ADJUSTMENT_SUGGESTION_KEYS.add("desc");
        ADJUSTMENT_SUGGESTION_KEYS.add("accordingTo");
        ADJUSTMENT_SUGGESTION_KEYS.add("changeItems");
    }

    // 变更明细元素固定三字段（plan.md#3.4 changeItems 规则 1）
    private static final Set<String> CHANGE_ITEM_KEYS = new HashSet<String>();
    static {
        CHANGE_ITEM_KEYS.add("targetType");
        CHANGE_ITEM_KEYS.add("targetId");
        CHANGE_ITEM_KEYS.add("changePayload");
    }

    /** 变更对象类型词表（plan.md#3.4 changeItems 规则 2，落 major_suggestion_item.target_type）。 */
    public static final String TARGET_CURRICULUM = "CURRICULUM";
    public static final String TARGET_COURSE = "COURSE";
    public static final String TARGET_MODULE = "COURSE_MODULE";
    public static final String TARGET_KNOWLEDGE_POINT = "SKILL_KNOWLEDGE_POINT";
    private static final Set<String> TARGET_TYPE_VOCAB = new HashSet<String>();
    static {
        TARGET_TYPE_VOCAB.add(TARGET_CURRICULUM);
        TARGET_TYPE_VOCAB.add(TARGET_COURSE);
        TARGET_TYPE_VOCAB.add(TARGET_MODULE);
        TARGET_TYPE_VOCAB.add(TARGET_KNOWLEDGE_POINT);
    }

    /** INSERT 载荷必填字段（plan.md#3.4 changeItems 规则 4，与采纳回放 SuggestionReviewService.validateItems 对齐）。 */
    private static final Map<String, String[]> INSERT_REQUIRED_FIELDS;
    static {
        Map<String, String[]> required = new LinkedHashMap<String, String[]>();
        required.put(TARGET_CURRICULUM, new String[]{"majorName", "academicYear", "versionNo"});
        required.put(TARGET_COURSE, new String[]{"curriculumId", "courseName", "courseCode"});
        required.put(TARGET_MODULE, new String[]{"courseId", "moduleName"});
        required.put(TARGET_KNOWLEDGE_POINT, new String[]{"moduleId", "skillPointCode", "name", "abilityGoal"});
        INSERT_REQUIRED_FIELDS = Collections.unmodifiableMap(required);
    }

    /**
     * changePayload 键白名单（plan.md#3.4 行字段名，与采纳侧 SuggestionReviewService 白名单一致，2026-12-12 用户裁决 A）：
     * 上下文词汇（outline/positioning/spName/goal/skills 等）是输入侧描述字段，不得落行字段键，
     * 违规显式失败触发重试，禁止混入契约外字段流到采纳侧。
     */
    private static final Map<String, List<String>> PAYLOAD_ALLOWED_KEYS;
    static {
        Map<String, List<String>> allowed = new LinkedHashMap<String, List<String>>();
        allowed.put(TARGET_CURRICULUM, Arrays.asList("majorName", "academicYear", "versionNo", "remark"));
        allowed.put(TARGET_COURSE, Arrays.asList("curriculumId", "courseName", "courseCode", "catalog", "semester",
                "credit", "hours", "ownerUserId", "objective", "syllabus"));
        allowed.put(TARGET_MODULE, Arrays.asList("courseId", "moduleName", "sortNo"));
        allowed.put(TARGET_KNOWLEDGE_POINT, Arrays.asList("moduleId", "skillPointCode", "name", "abilityGoal", "tagIds"));
        PAYLOAD_ALLOWED_KEYS = Collections.unmodifiableMap(allowed);
    }

    /** 专业调整建议每次产出条数下限/上限（用户裁决 2026-11-27：10~14 条，不足或超范围显式暴露，不静默裁剪或补齐）。 */
    private static final int SUGGESTION_MIN_COUNT = 10;
    private static final int SUGGESTION_MAX_COUNT = 14;

    /** 严格解析：必须为 JSON 数组，禁止解释/备注/markdown/尾随文字（plan.md#3.4 输出强制要求）。 */
    private static final ObjectMapper STRICT = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** 字段映射响应结构校验：六字段固定结构、每表头一条保序、databseFieldKey/Value 成对禁止编造。 */
    public List<FieldMappingItem> validateFieldMappings(String rawResponse, Map<String, String> databaseFields,
                                                        List<String> headers) {
        JsonNode array = parseArray(rawResponse);
        if (array.size() != headers.size()) {
            fail("每表头一条，期望 " + headers.size() + " 条，实际 " + array.size() + " 条");
        }
        List<FieldMappingItem> items = new ArrayList<FieldMappingItem>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(FIELD_MAPPING_KEYS)) {
                fail(where + "：必须为六字段固定结构 mappingField/databseFieldKey/databseFieldValue/matchType/level/status");
            }
            String mappingField = textual(node, "mappingField", where);
            String key = textual(node, "databseFieldKey", where);
            String value = textual(node, "databseFieldValue", where);
            String matchType = textual(node, "matchType", where);
            String level = textual(node, "level", where);
            String status = textual(node, "status", where);

            // 每表头一条、顺序保持 headers 顺序（plan.md#3.4）
            if (!headers.get(i).equals(mappingField)) {
                fail(where + "：mappingField 与表头顺序不一致，期望 \"" + headers.get(i) + "\"");
            }
            if (!MATCH_TYPE_EXACT.equals(matchType) && !MATCH_TYPE_AI_SEMANTIC.equals(matchType)
                    && !MATCH_TYPE_PENDING.equals(matchType)) {
                fail(where + "：matchType 越界词表 \"" + matchType + "\"");
            }
            if (!STATUS_MAPPED.equals(status) && !STATUS_UNMAPPED.equals(status)) {
                fail(where + "：status 越界词表 \"" + status + "\"");
            }
            if (MATCH_TYPE_PENDING.equals(matchType)) {
                // 无匹配：level 固定 "-"、status 待映射、标准字段成对留空（禁止编造，plan.md#3.4）
                if (!LEVEL_NO_MATCH.equals(level) || !STATUS_UNMAPPED.equals(status)) {
                    fail(where + "：待确认必须 level=\"-\"、status=\"待映射\"");
                }
                if (!key.isEmpty() || !value.isEmpty()) {
                    fail(where + "：待确认不得携带编造的 databseFieldKey/databseFieldValue");
                }
            } else {
                if (!STATUS_MAPPED.equals(status)) {
                    fail(where + "：" + matchType + " 必须 status=\"已映射\"");
                }
                if (MATCH_TYPE_EXACT.equals(matchType)) {
                    if (!"100%".equals(level)) {
                        fail(where + "：完全匹配必须 level=\"100%\"");
                    }
                } else {
                    if (!LEVEL_PERCENT.matcher(level).matches() || Integer.parseInt(level.substring(0, level.length() - 1)) > 100) {
                        fail(where + "：level 必须为 0~100% 的字符串百分比，实际 \"" + level + "\"");
                    }
                }
                // 成对来自 databaseFields，不能自行构造（plan.md#3.4 强制约束）
                if (key.isEmpty() || !value.equals(databaseFields.get(key))) {
                    fail(where + "：databseFieldKey/databseFieldValue 必须成对来自 databaseFields，禁止编造");
                }
            }
            FieldMappingItem item = new FieldMappingItem();
            item.setMappingField(mappingField);
            item.setDatabseFieldKey(key);
            item.setDatabseFieldValue(value);
            item.setMatchType(matchType);
            item.setLevel(level);
            item.setStatus(status);
            items.add(item);
        }
        return items;
    }

    /** 技能抽取响应结构校验：三字段固定结构、每岗一条保序、tags 字符串数组允许空、同岗同写法唯一、标签为原文表达（INV-03）。 */
    public List<SkillExtractionItem> validateSkillExtractions(String rawResponse, List<AiJobInput> jobs) {
        JsonNode array = parseArray(rawResponse);
        if (array.size() != jobs.size()) {
            fail("每岗位一条，期望 " + jobs.size() + " 条，实际 " + array.size() + " 条");
        }
        List<SkillExtractionItem> items = new ArrayList<SkillExtractionItem>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(SKILL_EXTRACTION_KEYS)) {
                fail(where + "：必须为三字段固定结构 id/jobName/tags");
            }
            String id = textual(node, "id", where);
            String jobName = textual(node, "jobName", where);
            // 保留原 id、jobName，顺序保持输入顺序（plan.md#3.4）
            if (!jobs.get(i).getId().equals(id)) {
                fail(where + "：id 与输入岗位不一致，期望 \"" + jobs.get(i).getId() + "\"");
            }
            if (!jobs.get(i).getJobName().equals(jobName)) {
                fail(where + "：jobName 与输入岗位不一致，期望 \"" + jobs.get(i).getJobName() + "\"");
            }
            JsonNode tagsNode = node.get("tags");
            if (tagsNode == null || !tagsNode.isArray()) {
                fail(where + "：tags 必须为字符串数组");
            }
            // 原文拼接（岗位名称 + 岗位详情）：岗位名称里带的技能同样抽取（plan.md#3.4 任务规则 4）
            String original = jobName + "\n" + jobs.get(i).getJd();
            List<String> tags = new ArrayList<String>();
            Set<String> seen = new HashSet<String>();
            for (int t = 0; t < tagsNode.size(); t++) {
                JsonNode tagNode = tagsNode.get(t);
                if (tagNode == null || !tagNode.isTextual()) {
                    fail(where + "：tags 元素必须为字符串");
                }
                String tag = tagNode.asText();
                if (tag.isEmpty()) {
                    fail(where + "：tags 元素不得为空字符串");
                }
                // 同一条岗位里同一个写法反复出现的只留一条（plan.md#3.4 任务规则 3）
                if (!seen.add(tag)) {
                    fail(where + "：同岗位相同写法标签重复 \"" + tag + "\"");
                }
                // 标签保留原文写法（INV-03）：必须是岗位原文里的那个词，禁止改写/翻译/编造
                if (!original.contains(tag)) {
                    fail(where + "：标签 \"" + tag + "\" 须为岗位原文表达（原文保留，INV-03）");
                }
                tags.add(tag);
            }
            SkillExtractionItem item = new SkillExtractionItem();
            item.setId(id);
            item.setJobName(jobName);
            item.setTags(tags);
            items.add(item);
        }
        return items;
    }

    /** 标签映射响应结构校验：七字段固定结构、每原始标签一条保序、standardTagKey/Value 成对禁止编造、待确认成对留空。 */
    public List<TagMappingItem> validateTagMappings(String rawResponse, Map<String, String> standardTags,
                                                    List<RawTagInput> rawTags) {
        JsonNode array = parseArray(rawResponse);
        if (array.size() != rawTags.size()) {
            fail("每原始标签一条，期望 " + rawTags.size() + " 条，实际 " + array.size() + " 条");
        }
        List<TagMappingItem> items = new ArrayList<TagMappingItem>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(TAG_MAPPING_KEYS)) {
                fail(where + "：必须为七字段固定结构 rawTagId/rawTagText/standardTagKey/standardTagValue/matchType/level/status");
            }
            String rawTagId = textual(node, "rawTagId", where);
            String rawTagText = textual(node, "rawTagText", where);
            String key = textual(node, "standardTagKey", where);
            String value = textual(node, "standardTagValue", where);
            String matchType = textual(node, "matchType", where);
            String level = textual(node, "level", where);
            String status = textual(node, "status", where);

            // 每原始标签一条、顺序跟输入保持一致、rawTagText 保留原文写法（INV-03）
            if (!rawTags.get(i).getId().equals(rawTagId)) {
                fail(where + "：rawTagId 与输入顺序不一致，期望 \"" + rawTags.get(i).getId() + "\"");
            }
            if (!rawTags.get(i).getTagText().equals(rawTagText)) {
                fail(where + "：rawTagText 必须保留原始写法，期望 \"" + rawTags.get(i).getTagText() + "\"");
            }
            if (!MATCH_TYPE_EXACT.equals(matchType) && !MATCH_TYPE_AI_SEMANTIC.equals(matchType)
                    && !MATCH_TYPE_PENDING.equals(matchType)) {
                fail(where + "：matchType 越界词表 \"" + matchType + "\"");
            }
            if (!STATUS_MAPPED.equals(status) && !STATUS_UNMAPPED.equals(status)) {
                fail(where + "：status 越界词表 \"" + status + "\"");
            }
            if (MATCH_TYPE_PENDING.equals(matchType)) {
                // 找不到说得过去的标准标签：level 固定 "-"、status 待映射、标准标签成对留空（宁缺毋滥，禁止编造，plan.md#3.4）
                if (!LEVEL_NO_MATCH.equals(level) || !STATUS_UNMAPPED.equals(status)) {
                    fail(where + "：待确认必须 level=\"-\"、status=\"待映射\"");
                }
                if (!key.isEmpty() || !value.isEmpty()) {
                    fail(where + "：待确认不得携带编造的 standardTagKey/standardTagValue");
                }
            } else {
                if (!STATUS_MAPPED.equals(status)) {
                    fail(where + "：" + matchType + " 必须 status=\"已映射\"");
                }
                if (MATCH_TYPE_EXACT.equals(matchType)) {
                    if (!"100%".equals(level)) {
                        fail(where + "：完全匹配必须 level=\"100%\"");
                    }
                } else {
                    if (!LEVEL_PERCENT.matcher(level).matches() || Integer.parseInt(level.substring(0, level.length() - 1)) > 100) {
                        fail(where + "：level 必须为 0~100% 的字符串百分比，实际 \"" + level + "\"");
                    }
                }
                // 成对来自 standardTags，不能自行构造（plan.md#3.4 强制约束）
                if (key.isEmpty() || !value.equals(standardTags.get(key))) {
                    fail(where + "：standardTagKey/standardTagValue 必须成对来自 standardTags，禁止编造");
                }
            }
            TagMappingItem item = new TagMappingItem();
            item.setRawTagId(rawTagId);
            item.setRawTagText(rawTagText);
            item.setStandardTagKey(key);
            item.setStandardTagValue(value);
            item.setMatchType(matchType);
            item.setLevel(level);
            item.setStatus(status);
            items.add(item);
        }
        return items;
    }

    /** 岗位族归类响应结构校验：三字段固定结构、每岗一条保序、jobFamily 四类岗位族词表（plan.md#3.4 岗位分类提示词契约）。 */
    public List<String> validateJobFamilies(String rawResponse, List<AiJobInput> jobs) {
        JsonNode array = parseArray(rawResponse);
        if (array.size() != jobs.size()) {
            fail("每岗位一条，期望 " + jobs.size() + " 条，实际 " + array.size() + " 条");
        }
        List<String> families = new ArrayList<String>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(JOB_FAMILY_KEYS)) {
                fail(where + "：必须为三字段固定结构 id/jobName/jobFamily");
            }
            checkJobIdentity(node, jobs.get(i), where);
            String jobFamily = textual(node, "jobFamily", where);
            if (!JOB_FAMILY_VOCAB.contains(jobFamily)) {
                fail(where + "：jobFamily 越界词表 \"" + jobFamily + "\"（四类：软件研发/数据与 AI/测试运维/其他岗位）");
            }
            families.add(jobFamily);
        }
        return families;
    }

    /** AI 协同判定响应结构校验：aiCollaborativeFlag 为数字 0/1（plan.md#3.4 AI 协同岗位判定提示词契约）。 */
    public List<Integer> validateAiCollaborativeFlags(String rawResponse, List<AiJobInput> jobs) {
        JsonNode array = parseArray(rawResponse);
        if (array.size() != jobs.size()) {
            fail("每岗位一条，期望 " + jobs.size() + " 条，实际 " + array.size() + " 条");
        }
        List<Integer> flags = new ArrayList<Integer>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(AI_COLLABORATIVE_KEYS)) {
                fail(where + "：必须为三字段固定结构 id/jobName/aiCollaborativeFlag");
            }
            checkJobIdentity(node, jobs.get(i), where);
            flags.add(Integer.valueOf(numericFlag(node, "aiCollaborativeFlag", where)));
        }
        return flags;
    }

    /** 软数智云企业判定响应结构校验：aiFlag 为数字 0/1、保留原 id/companyName（plan.md#3.4 软数智云企业判定提示词契约）。 */
    public List<MarkedCompany> validateAiFlags(String rawResponse, List<CompanyInput> companies) {
        JsonNode array = parseArray(rawResponse);
        if (array.size() != companies.size()) {
            fail("每企业一条，期望 " + companies.size() + " 条，实际 " + array.size() + " 条");
        }
        List<MarkedCompany> marked = new ArrayList<MarkedCompany>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(AI_FLAG_KEYS)) {
                fail(where + "：必须为三字段固定结构 id/companyName/aiFlag");
            }
            String id = textual(node, "id", where);
            String companyName = textual(node, "companyName", where);
            if (!companies.get(i).getId().equals(id)) {
                fail(where + "：id 与输入企业不一致，期望 \"" + companies.get(i).getId() + "\"");
            }
            if (!companies.get(i).getCompanyName().equals(companyName)) {
                fail(where + "：companyName 与输入企业不一致，期望 \"" + companies.get(i).getCompanyName() + "\"");
            }
            MarkedCompany item = new MarkedCompany();
            item.setId(id);
            item.setCompanyName(companyName);
            item.setAiFlag(Integer.valueOf(numericFlag(node, "aiFlag", where)));
            marked.add(item);
        }
        return marked;
    }

    /**
     * 专业调整建议响应结构校验与落库衔接翻译（plan.md#3.4 专业调整建议生成提示词契约，2026-12-12 修订）：
     * 六字段固定结构、recommendedType 必带（三类之一，缺失即结构校验失败）、level 为高/中/低优先级；
     * 每次产出 10~14 条，不足或超范围（recommendedType 超出三类/不在勾选范围）显式失败，不静默裁剪（AC-30）；
     * accordingTo 为非空依据数组（INV-11 依据可追溯）；译文按落库翻译表输出 recommendedTypeCode/level；
     * changeItems 变更明细（2026-12-12 裁决方案 A）：固定三字段、targetType 四类词表、targetId 非空必须
     * 取自输入清单且与 targetType 匹配（禁止编造，同 databseFieldKey 校验先例）、INSERT 载荷必填字段齐全、
     * tagIds 取自输入标准技能标签 ID；允许空数组=无自动落地变更（采纳仅记录决策）。
     */
    public List<AdjustmentSuggestionItem> validateAdjustmentSuggestions(String rawResponse,
                                                                        AdjustmentSuggestionRequest request) {
        List<String> requestedTypes = request == null ? null : request.getRecommendedTypes();
        ChangeInventory inventory = ChangeInventory.of(request);
        JsonNode array = parseArray(rawResponse);
        if (array.size() < SUGGESTION_MIN_COUNT || array.size() > SUGGESTION_MAX_COUNT) {
            fail("每次生成 10~14 条建议，实际 " + array.size() + " 条（不足或超范围显式暴露，不静默裁剪或补齐）");
        }
        List<AdjustmentSuggestionItem> items = new ArrayList<AdjustmentSuggestionItem>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            String where = "第" + (i + 1) + "条";
            Set<String> keys = fieldNames(node, where);
            if (!keys.equals(ADJUSTMENT_SUGGESTION_KEYS)) {
                fail(where + "：必须为六字段固定结构 recommendedType/level/title/desc/accordingTo/changeItems");
            }
            // recommendedType 必带（三类之一）：缺失即结构校验失败（plan.md#3.4 落库衔接表）
            String recommendedType = textual(node, "recommendedType", where);
            if (!RECOMMENDED_TYPE_TO_DB_CODE.containsKey(recommendedType)) {
                fail(where + "：recommendedType 越界词表 \"" + recommendedType
                        + "\"（三类：专业方向/课程内容/知识技能点）");
            }
            if (requestedTypes == null || !requestedTypes.contains(recommendedType)) {
                fail(where + "：recommendedType \"" + recommendedType + "\" 不在勾选范围（建议范围）内，显式失败不静默裁剪");
            }
            String level = textual(node, "level", where);
            if (!LEVEL_TO_DB_CODE.containsKey(level)) {
                fail(where + "：level 越界词表 \"" + level + "\"（高优先级/中优先级/低优先级）");
            }
            String title = textual(node, "title", where);
            String desc = textual(node, "desc", where);
            JsonNode basisNode = node.get("accordingTo");
            if (basisNode == null || !basisNode.isArray() || basisNode.size() == 0) {
                fail(where + "：accordingTo 必须为非空依据数组（分析依据必含项，INV-11）");
            }
            List<String> accordingTo = new ArrayList<String>();
            for (int b = 0; b < basisNode.size(); b++) {
                JsonNode basis = basisNode.get(b);
                if (basis == null || !basis.isTextual() || basis.asText().isEmpty()) {
                    fail(where + "：accordingTo 元素必须为非空字符串");
                }
                accordingTo.add(basis.asText());
            }
            AdjustmentSuggestionItem item = new AdjustmentSuggestionItem();
            item.setRecommendedType(recommendedType);
            item.setRecommendedTypeCode(RECOMMENDED_TYPE_TO_DB_CODE.get(recommendedType));
            item.setLevel(LEVEL_TO_DB_CODE.get(level));
            item.setTitle(title);
            item.setDesc(desc);
            item.setAccordingTo(accordingTo);
            item.setChangeItems(validateChangeItems(node.get("changeItems"), inventory, where));
            items.add(item);
        }
        return items;
    }

    /** changeItems 校验（plan.md#3.4 changeItems 规则，2026-12-12 裁决方案 A）；允许空数组=无自动落地变更。 */
    private static List<AdjustmentSuggestionItem.ChangeItem> validateChangeItems(JsonNode changeItemsNode,
                                                                                 ChangeInventory inventory,
                                                                                 String where) {
        if (changeItemsNode == null || !changeItemsNode.isArray()) {
            fail(where + "：changeItems 必须为变更明细数组（允许空数组=无自动落地变更）");
        }
        List<AdjustmentSuggestionItem.ChangeItem> changeItems = new ArrayList<AdjustmentSuggestionItem.ChangeItem>();
        for (int c = 0; c < changeItemsNode.size(); c++) {
            JsonNode changeNode = changeItemsNode.get(c);
            String changeWhere = where + " changeItems第" + (c + 1) + "项";
            Set<String> changeKeys = fieldNames(changeNode, changeWhere);
            if (!changeKeys.equals(CHANGE_ITEM_KEYS)) {
                fail(changeWhere + "：必须为固定三字段 targetType/targetId/changePayload");
            }
            String targetType = textual(changeNode, "targetType", changeWhere);
            if (!TARGET_TYPE_VOCAB.contains(targetType)) {
                fail(changeWhere + "：targetType 越界词表 \"" + targetType
                        + "\"（CURRICULUM/COURSE/COURSE_MODULE/SKILL_KNOWLEDGE_POINT）");
            }
            String targetId = textual(changeNode, "targetId", changeWhere);
            JsonNode payloadNode = changeNode.get("changePayload");
            if (payloadNode == null || !payloadNode.isObject()) {
                fail(changeWhere + "：changePayload 必须为行字段对象");
            }
            // changePayload 键白名单（plan.md#3.4 行字段名）：上下文词汇（outline/positioning 等）不得落行字段键
            List<String> allowedKeys = PAYLOAD_ALLOWED_KEYS.get(targetType);
            List<String> illegalKeys = new ArrayList<String>();
            for (String payloadKey : fieldNames(payloadNode, changeWhere)) {
                if (!allowedKeys.contains(payloadKey)) {
                    illegalKeys.add(payloadKey);
                }
            }
            if (!illegalKeys.isEmpty()) {
                fail(changeWhere + "：changePayload 含契约外字段：" + String.join("、", illegalKeys)
                        + "（plan.md#3.4 " + targetType + " 允许字段：" + String.join("/", allowedKeys)
                        + "；上下文字段名如 outline/positioning/spName/goal 不得作为行字段键）");
            }
            if (!targetId.isEmpty()) {
                // 修改现有对象：targetId 必须取自输入清单且与 targetType 匹配（禁止编造，plan.md#3.4 规则 3）
                if (!inventory.containsTarget(targetType, targetId)) {
                    if (inventory.containsAnyTarget(targetId)) {
                        fail(changeWhere + "：targetId \"" + targetId + "\" 与 targetType " + targetType
                                + " 不匹配（必须取该类型对应的输入清单 ID）");
                    }
                    fail(changeWhere + "：targetId \"" + targetId + "\" 不在输入清单中（类型 " + targetType
                            + " 对应 ID），禁止编造");
                }
            } else {
                // 新增对象：INSERT 载荷必填字段（plan.md#3.4 规则 4，与采纳回放对齐）
                for (String required : INSERT_REQUIRED_FIELDS.get(targetType)) {
                    JsonNode value = payloadNode.get(required);
                    if (value == null || (value.isTextual() && value.asText().trim().isEmpty())) {
                        fail(changeWhere + "：新增" + targetType + " 缺少必填字段 " + required + "（INSERT 载荷必填）");
                    }
                }
            }
            if (TARGET_KNOWLEDGE_POINT.equals(targetType)) {
                validateTagIds(payloadNode.get("tagIds"), targetId.isEmpty(), inventory, changeWhere);
            }
            AdjustmentSuggestionItem.ChangeItem changeItem = new AdjustmentSuggestionItem.ChangeItem();
            changeItem.setTargetType(targetType);
            changeItem.setTargetId(targetId);
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = STRICT.convertValue(payloadNode, Map.class);
            changeItem.setChangePayload(payload);
            changeItems.add(changeItem);
        }
        return changeItems;
    }

    /** 技能点 tagIds：新增必带非空数组；给出时元素必须取自输入标准技能标签 ID（禁止编造，REL-18 采纳侧再校验存在性）。 */
    private static void validateTagIds(JsonNode tagIdsNode, boolean insert, ChangeInventory inventory, String where) {
        if (tagIdsNode == null || !tagIdsNode.isArray() || tagIdsNode.size() == 0) {
            if (insert) {
                fail(where + "：新增技能点 tagIds 必须为非空数组（AC-27/REL-18）");
            }
            return;
        }
        for (int t = 0; t < tagIdsNode.size(); t++) {
            JsonNode tagNode = tagIdsNode.get(t);
            if (tagNode == null || !tagNode.isTextual() || tagNode.asText().trim().isEmpty()) {
                fail(where + "：tagIds 元素必须为非空字符串");
            }
            if (!inventory.tagIds.contains(tagNode.asText().trim())) {
                fail(where + "：tagIds \"" + tagNode.asText().trim() + "\" 不在输入标准技能标签 ID 中，禁止编造");
            }
        }
    }

    /** 输入清单（changeItems 的 targetId/tagIds 取值域，plan.md#3.4 规则 3/4；同 databseFieldKey「禁止编造」先例）。 */
    private static final class ChangeInventory {
        final Set<String> curriculumIds = new HashSet<String>();
        final Set<String> courseIds = new HashSet<String>();
        final Set<String> moduleIds = new HashSet<String>();
        final Set<String> skillPointIds = new HashSet<String>();
        final Set<String> tagIds = new HashSet<String>();

        static ChangeInventory of(AdjustmentSuggestionRequest request) {
            ChangeInventory inventory = new ChangeInventory();
            if (request == null) {
                return inventory;
            }
            if (request.getTagVocabulary() != null) {
                for (AdjustmentSuggestionRequest.TagVocabulary tag : request.getTagVocabulary()) {
                    addTrimmed(inventory.tagIds, tag == null ? null : tag.getTagId());
                }
            }
            if (request.getJobs() != null) {
                for (AdjustmentSuggestionRequest.Job job : request.getJobs()) {
                    if (job != null && job.getSkills() != null) {
                        for (String tagId : job.getSkills()) {
                            addTrimmed(inventory.tagIds, tagId);
                        }
                    }
                }
            }
            AdjustmentSuggestionRequest.CourseSystem courseSystem = request.getCourseSystem();
            if (courseSystem == null) {
                return inventory;
            }
            addTrimmed(inventory.curriculumIds, courseSystem.getCourseSystemId());
            if (courseSystem.getCourses() == null) {
                return inventory;
            }
            for (AdjustmentSuggestionRequest.Course course : courseSystem.getCourses()) {
                if (course == null) {
                    continue;
                }
                addTrimmed(inventory.courseIds, course.getCourseId());
                if (course.getModules() != null) {
                    for (AdjustmentSuggestionRequest.Module module : course.getModules()) {
                        addTrimmed(inventory.moduleIds, module == null ? null : module.getModuleId());
                    }
                }
                if (course.getSkillPoints() != null) {
                    for (AdjustmentSuggestionRequest.SkillPoint skillPoint : course.getSkillPoints()) {
                        if (skillPoint == null) {
                            continue;
                        }
                        addTrimmed(inventory.skillPointIds, skillPoint.getSpId());
                        addTrimmed(inventory.moduleIds, skillPoint.getModuleId());
                        if (skillPoint.getSkills() != null) {
                            for (String tagId : skillPoint.getSkills()) {
                                addTrimmed(inventory.tagIds, tagId);
                            }
                        }
                    }
                }
            }
            return inventory;
        }

        boolean containsTarget(String targetType, String targetId) {
            String id = targetId.trim();
            if (TARGET_CURRICULUM.equals(targetType)) {
                return curriculumIds.contains(id);
            }
            if (TARGET_COURSE.equals(targetType)) {
                return courseIds.contains(id);
            }
            if (TARGET_MODULE.equals(targetType)) {
                return moduleIds.contains(id);
            }
            return skillPointIds.contains(id);
        }

        boolean containsAnyTarget(String targetId) {
            String id = targetId.trim();
            return curriculumIds.contains(id) || courseIds.contains(id)
                    || moduleIds.contains(id) || skillPointIds.contains(id);
        }

        private static void addTrimmed(Set<String> target, String value) {
            if (value != null && !value.trim().isEmpty()) {
                target.add(value.trim());
            }
        }
    }

    private static void checkJobIdentity(JsonNode node, AiJobInput job, String where) {
        String id = textual(node, "id", where);
        String jobName = textual(node, "jobName", where);
        if (!job.getId().equals(id)) {
            fail(where + "：id 与输入岗位不一致，期望 \"" + job.getId() + "\"");
        }
        if (!job.getJobName().equals(jobName)) {
            fail(where + "：jobName 与输入岗位不一致，期望 \"" + job.getJobName() + "\"");
        }
    }

    /** 数字型标记（0/1）：字符串型或越界取值视为结构校验失败（plan.md#3.4 输出硬性要求）。 */
    private static int numericFlag(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber()) {
            fail(where + "：" + field + " 必须为数字（0/1），不要字符串");
        }
        int flag = value.asInt();
        if (flag != 0 && flag != 1) {
            fail(where + "：" + field + " 必须为 0 或 1，实际 " + flag);
        }
        return flag;
    }

    private static JsonNode parseArray(String rawResponse) {
        JsonNode node;
        try {
            node = STRICT.readTree(rawResponse == null ? "" : rawResponse);
        } catch (Exception ex) {
            fail("必须为严格 JSON 数组，禁止解释/备注/markdown/额外文字");
            throw new IllegalStateException("unreachable");
        }
        if (node == null || !node.isArray()) {
            fail("必须为严格 JSON 数组");
        }
        return node;
    }

    private static Set<String> fieldNames(JsonNode node, String where) {
        if (!node.isObject()) {
            fail(where + "：必须为 JSON 对象");
        }
        Set<String> keys = new HashSet<String>();
        Iterator<String> it = node.fieldNames();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        return keys;
    }

    private static String textual(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            fail(where + "：字段 " + field + " 缺失或不是字符串");
        }
        return value.asText();
    }

    private static void fail(String detail) {
        throw new DownstreamServiceException(SERVICE_ID, FAIL_PREFIX + detail);
    }
}
