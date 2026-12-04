package com.jLu.controller;

// Implements: [REQ-18][REQ-19] tasks.md T084 — plan.md#3.4 技能抽取提示词契约、标签映射提示词契约
// 端点：POST /internal/ai/skill-extractions（技能抽取）、POST /internal/ai/tag-mappings（标准标签映射）
// 提示词原文按 plan.md#3.4 契约固定：技能抽取 {dynamicJson} 以元素 {id, jobName, jd} 数组替换；
// 标签映射 {dynamicJson} 以 {standardTags 标准标签字典, rawTags 原始标签数组} 替换。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）；网络失败不得默认其他标签（plan.md#1.5）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.RawTagInput;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class SkillTagAiController {

    /** plan.md#3.4 技能抽取提示词契约原文。 */
    private static final String SKILL_EXTRACTION_PROMPT =
            "你是岗位标签抽取助手。\n"
            + "输入JSON数组：{dynamicJson}\n"
            + "字段说明：\n"
            + "- id：岗位编码\n"
            + "- jobName：岗位名称\n"
            + "- jd：岗位详情\n"
            + "\n"
            + "任务规则：\n"
            + "从每条岗位里把跟技能有关的表达抽出来当原始标签，就三类东西：具体技能、用到的工具或框架、还有工程能力（像\"分库分表\"\"性能调优\"这种也算）。\n"
            + "1. 标签保留 jD 里的原始写法。jD 写的 \"springboot\" 就存 \"springboot\"，别改写、别翻译、别统一大小写，原文长什么样就存什么样；\n"
            + "2. 只抽技能相关的。学历、年龄、性别、薪资、福利、公司介绍这些一概不要；\n"
            + "3. 同一条岗位里同一个写法反复出现的只留一条；写法不一样但其实是一个东西的，都按原文留着就行，合并归一是后面标准映射的活，这里不用管；\n"
            + "4. 岗位名称里带的技能也要抽（比如 \"java高级开发工程师\" 里的 java），jD 里没写同样算数；\n"
            + "5. 一条岗位里确实没有任何技能相关的内容，就返回空数组，别硬凑。\n"
            + "\n"
            + "输出硬性要求：\n"
            + "1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；\n"
            + "2. 返回数组内每个对象必须保留原 id、jobName，追加 tags 字段，tags 是字符串数组；\n"
            + "3. 每条标签就是原文里的那个词，尽量短，别把整句职责抄进来；\n"
            + "4. 严格JSON格式，不能有多余逗号。";

    /** plan.md#3.4 标签映射提示词契约原文。 */
    private static final String TAG_MAPPING_PROMPT =
            "你是标签映射专家。\n"
            + "输入：{dynamicJson}\n"
            + "说明：\n"
            + "1. standardTags：系统标准技能标签字典，key 是标签编码，value 是标签名称。\n"
            + "2. rawTags：原始技能标签数组，id 是原始标签编码，tagText 是从岗位文本里抽出来的原始写法。\n"
            + "\n"
            + "匹配规则：\n"
            + "1. 原始标签和标准标签说法一致（忽略大小写和首尾空格）：\n"
            + "   - matchType=\"完全匹配\"，level=\"100%\"，status=\"已映射\"\n"
            + "2. 说法不同但指的是同一个东西（\"springboot\" 对 \"Spring Boot\"、\"k8s\" 对 \"Kubernetes\" 这种）：\n"
            + "   - 【强制约束】只能从 standardTags 现有的 key 里挑，禁止编造不存在的标签编码；\n"
            + "   - 一个原始标签只映射一个标准标签，别整一对多；\n"
            + "   - 挑语义上最接近的那个：matchType=\"AI 语义匹配\"，level 输出 0~100% 之间你觉得靠谱的置信度，status=\"已映射\"\n"
            + "3. 硬是找不到说得过去的标准标签：\n"
            + "   - matchType=\"待确认\"，level=\"-\"，status=\"待映射\"。宁可空着等人工新增标签，也不要拿一个不相干的凑数。\n"
            + "\n"
            + "输出强制要求：\n"
            + "- 只返回标准JSON数组，禁止任何解释、备注、markdown、额外文字；\n"
            + "- rawTags 里每个标签必须单独一条，顺序跟输入保持一致，固定结构：\n"
            + "{\n"
            + "    \"rawTagId\": \"原始标签编码\",\n"
            + "    \"rawTagText\": \"原始标签文本\",\n"
            + "    \"standardTagKey\": \"匹配到的标准标签编码\",\n"
            + "    \"standardTagValue\": \"匹配编码对应的标签名称\",\n"
            + "    \"matchType\": \"\",\n"
            + "    \"level\": \"\",\n"
            + "    \"status\": \"\"\n"
            + "}\n"
            + "- level 是字符串类型，带百分号；没匹配上固定写 \"-\"；\n"
            + "- standardTagKey、standardTagValue 必须成对来自 standardTags，不能自行构造。";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public SkillTagAiController(ModelProviderAdapter adapter) {
        this.adapter = adapter;
    }

    /** 技能抽取：组装 {dynamicJson}（元素 {id, jobName, jd}）调用模型并做结构化响应校验（plan.md#3.4）。 */
    @PostMapping("/internal/ai/skill-extractions")
    public List<SkillExtractionItem> extractSkills(@Valid @RequestBody SkillExtractionRequest request) {
        if (request == null || request.getJobs() == null || request.getJobs().isEmpty()) {
            throw new IllegalArgumentException("jobs 为必填（plan.md#3.4 技能抽取提示词契约）");
        }
        List<Map<String, Object>> dynamicJobs = new ArrayList<Map<String, Object>>();
        for (AiJobInput job : request.getJobs()) {
            if (job == null || job.getId() == null || job.getJobName() == null || job.getJd() == null) {
                throw new IllegalArgumentException("岗位 id/jobName/jd 为必填（plan.md#3.4 技能抽取提示词契约）");
            }
            Map<String, Object> element = new LinkedHashMap<String, Object>();
            element.put("id", job.getId());
            element.put("jobName", job.getJobName());
            element.put("jd", job.getJd());
            dynamicJobs.add(element);
        }
        String prompt = SKILL_EXTRACTION_PROMPT.replace("{dynamicJson}", writeJson(dynamicJobs));
        String rawResponse = adapter.complete(prompt);
        return validator.validateSkillExtractions(rawResponse, request.getJobs());
    }

    /** 标准标签映射：组装 {dynamicJson}（standardTags 字典 + rawTags 数组）调用模型并做结构化响应校验（plan.md#3.4）。 */
    @PostMapping("/internal/ai/tag-mappings")
    public List<TagMappingItem> mapTags(@Valid @RequestBody TagMappingRequest request) {
        if (request == null || request.getStandardTags() == null || request.getRawTags() == null
                || request.getRawTags().isEmpty()) {
            throw new IllegalArgumentException("standardTags 与 rawTags 为必填（plan.md#3.4 标签映射提示词契约）");
        }
        List<Map<String, Object>> dynamicRawTags = new ArrayList<Map<String, Object>>();
        for (RawTagInput rawTag : request.getRawTags()) {
            if (rawTag == null || rawTag.getId() == null || rawTag.getTagText() == null) {
                throw new IllegalArgumentException("原始标签 id/tagText 为必填（plan.md#3.4 标签映射提示词契约）");
            }
            Map<String, Object> element = new LinkedHashMap<String, Object>();
            element.put("id", rawTag.getId());
            element.put("tagText", rawTag.getTagText());
            dynamicRawTags.add(element);
        }
        Map<String, Object> dynamicJson = new LinkedHashMap<String, Object>();
        dynamicJson.put("standardTags", request.getStandardTags());
        dynamicJson.put("rawTags", dynamicRawTags);
        String prompt = TAG_MAPPING_PROMPT.replace("{dynamicJson}", writeJson(dynamicJson));
        String rawResponse = adapter.complete(prompt);
        return validator.validateTagMappings(rawResponse, request.getStandardTags(), request.getRawTags());
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("dynamicJson 序列化失败", ex);
        }
    }
}
