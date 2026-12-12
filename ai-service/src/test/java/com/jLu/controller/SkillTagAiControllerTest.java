package com.jLu.controller;

// Implements: [REQ-18][REQ-19][AC-23][AC-25] tasks.md T083 — plan.md#3.4 技能抽取提示词契约、标签映射提示词契约
// spec.md#AC-23（Given AI 从岗位文本抽取原始标签 / When 返回抽取结果 / Then 原始标签保留原文写法，不改写不翻译）
// spec.md#AC-25（Given 原始标签需映射标准技能标签 / When AI 返回映射 / Then 一原始标签一映射、standardTagKey/Value 成对来自 standardTags，非法响应显式失败）
// 端点：POST /internal/ai/skill-extractions、POST /internal/ai/tag-mappings
// 契约样例：contracts/internal-ai-skill-extractions.sample.json（标签映射七字段结构按 plan.md#3.4 标签映射提示词契约输出契约断言）
// AI 响应词表（plan.md#3.4 词表翻译规则）：matchType ∈ {完全匹配, AI 语义匹配, 待确认}、status ∈ {已映射, 待映射}、level 字符串带百分号/无匹配 "-"。
// 结构校验（plan.md#3.4）：技能抽取三字段固定结构、每岗一条保序、tags 字符串数组允许空、同岗同写法唯一、标签为原文表达（INV-03 原文保留）；
// 标签映射七字段固定结构、每原始标签一条保序、standardTagKey/Value 成对禁止编造、待确认成对留空。
// 非法 AI 内容 → 结构校验失败显式报错（502 上游失败语义，plan.md#3.6/4.1），不落库不返回默认标签。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.RawTagInput;
import com.jLu.dto.SkillExtractionItem;
import com.jLu.dto.SkillExtractionRequest;
import com.jLu.dto.TagMappingItem;
import com.jLu.dto.TagMappingRequest;
import com.jLu.exception.DownstreamServiceException;
import com.jLu.exception.RemoteServiceUnavailableException;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.support.SyntheticAiPrompts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

class SkillTagAiControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ModelProviderAdapter adapter;
    private SkillTagAiController controller;

    private static AiJobInput job(String id, String jobName, String jd) {
        AiJobInput job = new AiJobInput();
        job.setId(id);
        job.setJobName(jobName);
        job.setJd(jd);
        return job;
    }

    private static RawTagInput rawTag(String id, String tagText) {
        RawTagInput tag = new RawTagInput();
        tag.setId(id);
        tag.setTagText(tagText);
        return tag;
    }

    /** 技能抽取输入（plan.md#3.4：元素 {id, jobName, jd}；J002 无技能内容→允许空数组）。 */
    private SkillExtractionRequest extractionRequest() {
        SkillExtractionRequest request = new SkillExtractionRequest();
        request.setJobs(Arrays.asList(
                job("J001", "java高级开发工程师", "熟悉 springboot、mysql，负责分库分表与性能调优。"),
                job("J002", "前端开发工程师", "负责页面开发。"),
                job("J003", "测试工程师", "使用 selenium 做自动化测试。")));
        return request;
    }

    /** 标签映射输入（plan.md#3.4：standardTags 标准标签字典 + rawTags 原始标签数组）。 */
    private TagMappingRequest tagMappingRequest() {
        TagMappingRequest request = new TagMappingRequest();
        Map<String, String> standardTags = new LinkedHashMap<String, String>();
        standardTags.put("spring_boot", "Spring Boot");
        standardTags.put("mysql", "MySQL");
        standardTags.put("k8s", "Kubernetes");
        request.setStandardTags(standardTags);
        request.setRawTags(Arrays.asList(
                rawTag("R1", "springboot"),
                rawTag("R2", "mysql"),
                rawTag("R3", "分库分表")));
        return request;
    }

    private static String extractionItem(String id, String jobName, List<String> tags) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id);
        m.put("jobName", jobName);
        m.put("tags", tags);
        return MAPPER.writeValueAsString(m);
    }

    /** 三档合法技能抽取响应：岗位名称带技能抽取 / 无技能内容空数组 / JD 原文标签。 */
    private static String validExtractionResponse() throws Exception {
        return "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java", "springboot", "mysql", "分库分表", "性能调优"))
                + "," + extractionItem("J002", "前端开发工程师", Collections.<String>emptyList())
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium", "自动化测试")) + "]";
    }

    private static String tagItem(String rawTagId, String rawTagText, String key, String value,
                                  String matchType, String level, String status) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("rawTagId", rawTagId);
        m.put("rawTagText", rawTagText);
        m.put("standardTagKey", key);
        m.put("standardTagValue", value);
        m.put("matchType", matchType);
        m.put("level", level);
        m.put("status", status);
        return MAPPER.writeValueAsString(m);
    }

    /** 三档匹配词表的合法标签映射响应：AI 语义匹配 / 完全匹配 / 待确认。 */
    private static String validTagMappingResponse() throws Exception {
        return "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
    }

    @BeforeEach
    void setup() {
        adapter = mock(ModelProviderAdapter.class);
        controller = new SkillTagAiController(adapter, SyntheticAiPrompts.properties());
    }

    // ================= 技能抽取 Happy Path（AC-23 原文保留、每岗一条保序、允许空数组） =================

    @Test
    @DisplayName("[REQ-18][AC-23] 技能抽取每岗一条保序，tags 保留原文写法，无技能内容返回空数组（plan.md#3.4 技能抽取提示词契约）")
    void validExtractionResponse_shouldPassValidation_inJobOrder_keepingOriginalWording() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validExtractionResponse());

        List<SkillExtractionItem> items = controller.extractSkills(extractionRequest());

        assertThat(items).hasSize(3);
        // 每岗一条、保留原 id、jobName、顺序保持输入顺序
        assertThat(items).extracting(SkillExtractionItem::getId).containsExactly("J001", "J002", "J003");
        assertThat(items).extracting(SkillExtractionItem::getJobName)
                .containsExactly("java高级开发工程师", "前端开发工程师", "测试工程师");
        // 标签保留原文写法（不改写、不翻译、不统一大小写，INV-03）：岗位名称里的技能同样抽取
        assertThat(items.get(0).getTags()).containsExactly("java", "springboot", "mysql", "分库分表", "性能调优");
        // 无技能内容返回空数组，不硬凑
        assertThat(items.get(1).getTags()).isEmpty();
        assertThat(items.get(2).getTags()).containsExactly("selenium", "自动化测试");
    }

    @Test
    @DisplayName("[REQ-18] {dynamicJson} 按契约组装：元素仅 {id, jobName, jd}（技能抽取不含 skills）替换占位符")
    void extractionPrompt_shouldAssembleDynamicJsonFromJobs() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validExtractionResponse());

        controller.extractSkills(extractionRequest());

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(adapter).complete(promptCaptor.capture());
        String prompt = promptCaptor.getValue();
        assertThat(prompt).contains("你是岗位标签抽取助手");
        assertThat(prompt).doesNotContain("{dynamicJson}");
        assertThat(prompt).contains("\"id\"");
        assertThat(prompt).contains("\"jobName\"");
        assertThat(prompt).contains("\"jd\"");
        assertThat(prompt).contains("熟悉 springboot、mysql，负责分库分表与性能调优。");
        assertThat(prompt).doesNotContain("\"skills\"");
    }

    @Test
    @DisplayName("[REQ-18] 响应对象键与共享样例 contracts/internal-ai-skill-extractions.sample.json 同形")
    void extractionShape_shouldMatchSharedSample() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validExtractionResponse());

        List<SkillExtractionItem> items = controller.extractSkills(extractionRequest());
        assertThat(items).isNotEmpty();

        Path samplePath = Paths.get("..", "contracts", "internal-ai-skill-extractions.sample.json");
        if (!Files.exists(samplePath)) {
            samplePath = Paths.get("contracts", "internal-ai-skill-extractions.sample.json");
        }
        JsonNode sample = MAPPER.readTree(Files.readAllBytes(samplePath));
        assertThat(keysOf(sample.get(0))).isEqualTo(keysOf(MAPPER.valueToTree(items.get(0))));
    }

    // ================= 标签映射 Happy Path（AC-25 一原始标签一映射、保序、成对禁编造） =================

    @Test
    @DisplayName("[REQ-19][AC-25] 标签映射每原始标签一条保序，完全匹配/AI 语义匹配成对来自 standardTags（plan.md#3.4 标签映射提示词契约）")
    void validTagMappingResponse_shouldPassValidation_inRawTagOrder() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validTagMappingResponse());

        List<TagMappingItem> items = controller.mapTags(tagMappingRequest());

        assertThat(items).hasSize(3);
        // 每原始标签一条、顺序跟输入保持一致、一原始标签一映射
        assertThat(items).extracting(TagMappingItem::getRawTagId).containsExactly("R1", "R2", "R3");
        assertThat(items).extracting(TagMappingItem::getRawTagText)
                .containsExactly("springboot", "mysql", "分库分表");
        // AI 语义匹配 → 0~100% 置信度、已映射、成对来自 standardTags
        assertThat(items.get(0).getMatchType()).isEqualTo("AI 语义匹配");
        assertThat(items.get(0).getLevel()).isEqualTo("90%");
        assertThat(items.get(0).getStatus()).isEqualTo("已映射");
        assertThat(items.get(0).getStandardTagKey()).isEqualTo("spring_boot");
        assertThat(items.get(0).getStandardTagValue()).isEqualTo("Spring Boot");
        // 完全匹配 → 100%、已映射
        assertThat(items.get(1).getMatchType()).isEqualTo("完全匹配");
        assertThat(items.get(1).getLevel()).isEqualTo("100%");
        assertThat(items.get(1).getStatus()).isEqualTo("已映射");
        assertThat(items.get(1).getStandardTagKey()).isEqualTo("mysql");
        assertThat(items.get(1).getStandardTagValue()).isEqualTo("MySQL");
        // 待确认 → level="-"、status="待映射"、standardTagKey/Value 成对留空（宁缺毋滥不凑数，禁止编造）
        assertThat(items.get(2).getMatchType()).isEqualTo("待确认");
        assertThat(items.get(2).getLevel()).isEqualTo("-");
        assertThat(items.get(2).getStatus()).isEqualTo("待映射");
        assertThat(items.get(2).getStandardTagKey()).isEmpty();
        assertThat(items.get(2).getStandardTagValue()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-19] {dynamicJson} 按契约组装：standardTags 标准标签字典 + rawTags（id, tagText）替换占位符")
    void tagMappingPrompt_shouldAssembleDynamicJsonFromStandardTagsAndRawTags() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validTagMappingResponse());

        controller.mapTags(tagMappingRequest());

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(adapter).complete(promptCaptor.capture());
        String prompt = promptCaptor.getValue();
        assertThat(prompt).contains("你是标签映射专家");
        assertThat(prompt).doesNotContain("{dynamicJson}");
        assertThat(prompt).contains("\"standardTags\"");
        assertThat(prompt).contains("\"rawTags\"");
        assertThat(prompt).contains("\"tagText\"");
        assertThat(prompt).contains("springboot");
        assertThat(prompt).contains("Kubernetes");
    }

    @Test
    @DisplayName("[REQ-19] 标签映射响应对象键与 plan.md#3.4 输出契约七字段固定结构一致")
    void tagMappingShape_shouldFollowContractSevenFields() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validTagMappingResponse());

        List<TagMappingItem> items = controller.mapTags(tagMappingRequest());

        // plan.md#3.4 标签映射提示词契约输出契约：固定七字段
        Set<String> contractKeys = new HashSet<String>(Arrays.asList(
                "rawTagId", "rawTagText", "standardTagKey", "standardTagValue", "matchType", "level", "status"));
        assertThat(keysOf(MAPPER.valueToTree(items.get(0)))).isEqualTo(contractKeys);
    }

    // ================= Unhappy Path：非法响应结构校验失败即显式报错（AC-23/AC-25） =================

    static Stream<Arguments> illegalExtractionResponses() throws Exception {
        String baseline = validExtractionResponse();
        // 缺字段（第3条少 tags）
        String missingField = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + "," + extractionItem("J002", "前端开发工程师", Collections.<String>emptyList())
                + ",{\"id\":\"J003\",\"jobName\":\"测试工程师\"}]";
        // 多余字段（违反三字段固定结构）
        String extraField = "[{\"id\":\"J001\",\"jobName\":\"java高级开发工程师\",\"tags\":[\"java\"],\"note\":\"x\"}"
                + "," + extractionItem("J002", "前端开发工程师", Collections.<String>emptyList())
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";
        // 非严格 JSON：markdown 包裹 + 解释文字
        String withExplanation = "```json\n" + baseline + "\n```\n以上为抽取结果";
        // 非 JSON 数组
        String notArray = "{\"result\":\"ok\"}";
        // 空响应
        String empty = "";
        // 条数不匹配（少一条）
        String tooFew = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + "," + extractionItem("J002", "前端开发工程师", Collections.<String>emptyList()) + "]";
        // id 与输入岗位不一致（第2条篡改 id）
        String idMismatch = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + "," + extractionItem("J999", "前端开发工程师", Collections.<String>emptyList())
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";
        // jobName 被改写（第2条非原岗位名称）
        String jobNameRewritten = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + "," + extractionItem("J002", "Web前端开发", Collections.<String>emptyList())
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";
        // tags 非数组（字符串）
        String tagsNotArray = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + ",{\"id\":\"J002\",\"jobName\":\"前端开发工程师\",\"tags\":\"java\"}"
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";
        // tags 含非字符串元素（数值）
        String tagsBadElement = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + ",{\"id\":\"J002\",\"jobName\":\"前端开发工程师\",\"tags\":[1,2]}"
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";
        // 同岗同写法重复（第1条 java 重复，只应留一条）
        String duplicatedTag = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java", "java"))
                + "," + extractionItem("J002", "前端开发工程师", Collections.<String>emptyList())
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";
        // 标签非原文表达（第2条改写/编造，原文保留 INV-03）
        String tagNotOriginal = "[" + extractionItem("J001", "java高级开发工程师", Arrays.asList("java"))
                + "," + extractionItem("J002", "前端开发工程师", Arrays.asList("vue3"))
                + "," + extractionItem("J003", "测试工程师", Arrays.asList("selenium")) + "]";

        return Stream.of(
                Arguments.of("缺字段（少 tags）", missingField, "第3条"),
                Arguments.of("多余字段（违反三字段固定结构）", extraField, "第1条"),
                Arguments.of("非严格 JSON（markdown 与解释文字）", withExplanation, "AI 响应结构校验失败"),
                Arguments.of("非 JSON 数组", notArray, "AI 响应结构校验失败"),
                Arguments.of("空响应", empty, "AI 响应结构校验失败"),
                Arguments.of("条数不匹配（少一条）", tooFew, "每岗位一条"),
                Arguments.of("id 与输入岗位不一致", idMismatch, "第2条"),
                Arguments.of("jobName 被改写", jobNameRewritten, "第2条"),
                Arguments.of("tags 非数组（字符串）", tagsNotArray, "第2条"),
                Arguments.of("tags 含非字符串元素", tagsBadElement, "第2条"),
                Arguments.of("同岗同写法重复", duplicatedTag, "第1条"),
                Arguments.of("标签非原文表达（改写/编造）", tagNotOriginal, "第2条")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalExtractionResponses")
    @DisplayName("[REQ-18][AC-23] 非法技能抽取响应结构校验失败，显式报错不返回默认标签（plan.md#1.5）")
    void illegalExtractionResponse_shouldFailExplicitly_withDiagnosis(String caseName, String raw, String expectedFragment) {
        when(adapter.complete(anyString())).thenReturn(raw);

        assertThatThrownBy(() -> controller.extractSkills(extractionRequest()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    static Stream<Arguments> illegalTagMappingResponses() throws Exception {
        String baseline = validTagMappingResponse();
        // 缺字段（第3条少 status）
        String missingField = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + ",{\"rawTagId\":\"R3\",\"rawTagText\":\"分库分表\",\"standardTagKey\":\"\",\"standardTagValue\":\"\",\"matchType\":\"待确认\",\"level\":\"-\"}]";
        // 多余字段（违反七字段固定结构）
        String extraField = "[{\"rawTagId\":\"R1\",\"rawTagText\":\"springboot\",\"standardTagKey\":\"spring_boot\",\"standardTagValue\":\"Spring Boot\",\"matchType\":\"AI 语义匹配\",\"level\":\"90%\",\"status\":\"已映射\",\"note\":\"x\"}"
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // 非严格 JSON：markdown 包裹 + 解释文字
        String withExplanation = "```json\n" + baseline + "\n```\n以上为映射结果";
        // 非 JSON 数组
        String notArray = "{\"result\":\"ok\"}";
        // 空响应
        String empty = "";
        // 条数不匹配（少一条）
        String tooFew = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射") + "]";
        // 顺序与输入不一致（第2/3条互换 rawTagId）
        String wrongOrder = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射") + "]";
        // rawTagText 被改写（非原文写法，INV-03）
        String rawTextRewritten = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "MySQL数据库", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // standardTagKey 编造（不在 standardTags）
        String fabricatedKey = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql_fake", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // standardTagKey/Value 不成对（key 存在但 value 不是其对应名称）
        String pairMismatch = "[" + tagItem("R1", "springboot", "spring_boot", "Kubernetes", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // matchType 越界词表
        String badMatchType = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "模糊匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // status 越界词表（"已生效"属落库词表不得混用）
        String badStatus = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已生效")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // level 非字符串（数值型 90）
        String numericLevel = "[{\"rawTagId\":\"R1\",\"rawTagText\":\"springboot\",\"standardTagKey\":\"spring_boot\",\"standardTagValue\":\"Spring Boot\",\"matchType\":\"AI 语义匹配\",\"level\":90,\"status\":\"已映射\"}"
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // level 缺百分号
        String levelNoPercent = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // level 越界（>100%）
        String levelOutOfRange = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "150%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // 完全匹配但 level 非 100%
        String exactButLevelWrong = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "90%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "-", "待映射") + "]";
        // 待确认但 level 非 "-"
        String pendingButLevelWrong = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "", "", "待确认", "50%", "待映射") + "]";
        // 待确认却携带标准字段（视为编造，禁止构造不存在的 standardTagKey）
        String pendingWithKey = "[" + tagItem("R1", "springboot", "spring_boot", "Spring Boot", "AI 语义匹配", "90%", "已映射")
                + "," + tagItem("R2", "mysql", "mysql", "MySQL", "完全匹配", "100%", "已映射")
                + "," + tagItem("R3", "分库分表", "mysql", "MySQL", "待确认", "-", "待映射") + "]";

        return Stream.of(
                Arguments.of("缺字段（少 status）", missingField, "第3条"),
                Arguments.of("多余字段（违反七字段固定结构）", extraField, "第1条"),
                Arguments.of("非严格 JSON（markdown 与解释文字）", withExplanation, "AI 响应结构校验失败"),
                Arguments.of("非 JSON 数组", notArray, "AI 响应结构校验失败"),
                Arguments.of("空响应", empty, "AI 响应结构校验失败"),
                Arguments.of("条数不匹配（少一条）", tooFew, "每原始标签一条"),
                Arguments.of("顺序与输入不一致", wrongOrder, "第2条"),
                Arguments.of("rawTagText 被改写（非原文）", rawTextRewritten, "第2条"),
                Arguments.of("standardTagKey 编造（不在 standardTags）", fabricatedKey, "第2条"),
                Arguments.of("standardTagKey/Value 不成对", pairMismatch, "第1条"),
                Arguments.of("matchType 越界词表", badMatchType, "第1条"),
                Arguments.of("status 越界词表（落库词表混用）", badStatus, "第1条"),
                Arguments.of("level 非字符串（数值型）", numericLevel, "第1条"),
                Arguments.of("level 缺百分号", levelNoPercent, "第1条"),
                Arguments.of("level 越界（>100%）", levelOutOfRange, "第1条"),
                Arguments.of("完全匹配但 level 非 100%", exactButLevelWrong, "第2条"),
                Arguments.of("待确认但 level 非 -", pendingButLevelWrong, "第3条"),
                Arguments.of("待确认却携带标准字段（编造）", pendingWithKey, "第3条")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalTagMappingResponses")
    @DisplayName("[REQ-19][AC-25] 非法标签映射响应结构校验失败，显式报错不返回默认映射（plan.md#1.5）")
    void illegalTagMappingResponse_shouldFailExplicitly_withDiagnosis(String caseName, String raw, String expectedFragment) {
        when(adapter.complete(anyString())).thenReturn(raw);

        assertThatThrownBy(() -> controller.mapTags(tagMappingRequest()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    // ================= 模型输出非确定性有界重试（实现口径 2026-12-09） =================
    // mimo-v2.6-pro 推理模型在 temperature=0 下仍概率性输出非严格 JSON（实测约 27%）；
    // 单次模型调用+结构校验失败时有界重试，失败如实记日志，穷尽后显式失败（plan.md#4.1、constitution.md#6）。

    @Test
    @DisplayName("[REQ-19] 模型概率性输出非严格 JSON 时单次调用内有界重试，后续合法响应即收敛（实现口径 2026-12-09）")
    void tagMapping_shouldRetryTransientIllegalModelOutput_thenConverge() throws Exception {
        when(adapter.complete(anyString())).thenReturn("这不是 JSON", validTagMappingResponse());

        List<TagMappingItem> items = controller.mapTags(tagMappingRequest());

        assertThat(items).hasSize(3);
        org.mockito.Mockito.verify(adapter, times(2)).complete(anyString());
    }

    @Test
    @DisplayName("[REQ-18] 技能抽取同样享受有界重试：首次非法响应、重试后收敛（实现口径 2026-12-09）")
    void extraction_shouldRetryTransientIllegalModelOutput_thenConverge() throws Exception {
        when(adapter.complete(anyString())).thenReturn("```json\n[]\n```", validExtractionResponse());

        List<SkillExtractionItem> items = controller.extractSkills(extractionRequest());

        assertThat(items).hasSize(3);
        org.mockito.Mockito.verify(adapter, times(2)).complete(anyString());
    }

    @Test
    @DisplayName("[REQ-08] 重试穷尽后显式抛出结构校验失败，不吞错不返回默认映射（plan.md#4.1、plan.md#1.5）")
    void tagMapping_shouldFailExplicitly_afterRetryExhausted() {
        when(adapter.complete(anyString())).thenReturn("```json\n[]\n```");

        assertThatThrownBy(() -> controller.mapTags(tagMappingRequest()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败");
        org.mockito.Mockito.verify(adapter, times(5)).complete(anyString());
    }

    @Test
    @DisplayName("[REQ-08] 供应商 503/超时不在调用内重试，单次按失败处理交由任务级重试（ADR-04/AC-50）")
    void providerUnavailable_shouldNotRetryInsideSingleCall() {
        when(adapter.complete(anyString()))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.mapTags(tagMappingRequest()))
                .isInstanceOf(RemoteServiceUnavailableException.class);
        org.mockito.Mockito.verify(adapter, times(1)).complete(anyString());
    }

    // ================= 失败显式与 Fail-Fast =================

    @Test
    @DisplayName("[REQ-08][AC-23] 模型供应商不可用显式失败（plan.md#3.6 503 语义），不返回默认标签（plan.md#1.5 网络失败不得默认）")
    void providerFailure_shouldPropagateExplicitly_withoutDefaultTag() {
        when(adapter.complete(anyString()))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.extractSkills(extractionRequest()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
        assertThatThrownBy(() -> controller.mapTags(tagMappingRequest()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
    }

    @Test
    @DisplayName("[REQ-18][REQ-19] 请求缺必填项显式拒绝（Fail-Fast，plan.md#3.6 400 语义）")
    void invalidRequest_shouldBeRejected() {
        assertThatThrownBy(() -> controller.extractSkills(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.extractSkills(new SkillExtractionRequest()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.extractSkills(jobMissingJd()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.mapTags(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.mapTags(new TagMappingRequest()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private SkillExtractionRequest jobMissingJd() {
        SkillExtractionRequest request = new SkillExtractionRequest();
        request.setJobs(Collections.singletonList(job("J001", "java高级开发工程师", null)));
        return request;
    }

    private static Set<String> keysOf(JsonNode node) {
        Set<String> keys = new HashSet<String>();
        Iterator<String> it = node.fieldNames();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        return keys;
    }
}
