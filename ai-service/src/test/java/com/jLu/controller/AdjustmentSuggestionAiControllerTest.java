package com.jLu.controller;

// Implements: [REQ-24][AC-30][INV-11] tasks.md T135 — AI 建议生成内部端点测试
// spec.md#REQ-24（AI 生成专业调整建议：参数=目标课程体系（学年+版本号）+分析依据周期（可多个季度合并）
//                +建议范围（三类可多选）+补充说明，每次生成 10~14 条，分析范围仅限软数智云企业数据）、
// spec.md#AC-30（Given 本轮岗位和课程分析完成 / When AI 生成专业调整建议 / Then 建议集中展示共 10~14 条，
//                每条标注所属范围（专业方向/课程内容/知识技能点之一）与高/中/低优先级，条数不足或超范围显式暴露）、
// spec.md#INV-11（专业调整建议必须能够追溯其产生依据：依据随建议输出）。
// 端点：POST /internal/ai/adjustment-suggestions（plan.md#3.4：基于调用方提供的快照生成建议，
//   请求含 analysis_period（必填，落 major_suggestion_batch.analysis_period）、目标课程体系、建议范围、补充说明；
//   AI 服务不保存建议成果、仅基于调用方快照、不直查业务数据库，plan.md#2.1）。
// 翻译表（plan.md#3.4 建议生成提示词契约-落库衔接，测试逐项断言）：
//   recommendedType 中文三类 → MAJOR_DIRECTION/COURSE_CONTENT/SKILL_POINT；
//   level 中文"高优先级/中优先级/低优先级" → HIGH/MEDIUM/LOW。
// recommendedType 必带（三类之一），缺失即结构校验失败；每次产出 10~14 条，不足或超范围
//   （recommendedType 超出三类/不在勾选范围）→ 显式失败不静默裁剪（AC-30）。
// 契约样例：contracts/internal-ai-adjustment-suggestions.sample.json。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AdjustmentSuggestionItem;
import com.jLu.dto.AdjustmentSuggestionRequest;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdjustmentSuggestionAiControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ModelProviderAdapter adapter;
    private AdjustmentSuggestionAiController controller;

    @BeforeEach
    void setup() {
        adapter = mock(ModelProviderAdapter.class);
        controller = new AdjustmentSuggestionAiController(adapter, SyntheticAiPrompts.properties());
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestions(12, "专业方向", "高优先级"));
    }

    // ================= 夹具（plan.md#3.4 建议生成提示词契约输入/输出结构） =================

    private static AdjustmentSuggestionRequest.Job job(String jobId, String jobName, String jd, List<String> skills) {
        AdjustmentSuggestionRequest.Job job = new AdjustmentSuggestionRequest.Job();
        job.setJobId(jobId);
        job.setJobName(jobName);
        job.setJd(jd);
        job.setSkills(skills);
        return job;
    }

    /** 请求（plan.md#3.4）：analysis_period 必填、目标课程体系（学年+版本号）、建议范围（三类可多选）、补充说明 + 调用方快照。 */
    private AdjustmentSuggestionRequest request() {
        AdjustmentSuggestionRequest request = new AdjustmentSuggestionRequest();
        request.setAnalysisPeriod("2026 Q1-Q2");
        request.setAcademicYear("2026-2027");
        request.setVersionNo("V1");
        request.setRecommendedTypes(Arrays.asList("专业方向", "课程内容", "知识技能点"));
        request.setNotes("重点关注大模型应用方向");
        request.setJobs(Arrays.asList(
                job("J001", "java高级开发工程师", "熟悉 springboot、mysql。", Arrays.asList("java")),
                job("J002", "算法工程师", "负责大模型应用与智能体开发。", Arrays.asList("大模型应用开发"))));

        AdjustmentSuggestionRequest.SkillPoint skillPoint = new AdjustmentSuggestionRequest.SkillPoint();
        skillPoint.setSpId("SP001");
        skillPoint.setSpCode("KP-001");
        skillPoint.setModuleId("M001");
        skillPoint.setSpName("Java 基础");
        skillPoint.setGoal("掌握面向对象编程");
        skillPoint.setSkills(Arrays.asList("1001"));
        AdjustmentSuggestionRequest.Module module = new AdjustmentSuggestionRequest.Module();
        module.setModuleId("M001");
        module.setModuleName("Spring 生态模块");
        AdjustmentSuggestionRequest.Course course = new AdjustmentSuggestionRequest.Course();
        course.setCourseId("C001");
        course.setCourseCode("JW-001");
        course.setCourseName("Java 程序设计");
        course.setOutline("面向对象、集合、IO");
        course.setPositioning("专业核心课");
        course.setModules(Arrays.asList(module));
        course.setSkillPoints(Arrays.asList(skillPoint));
        AdjustmentSuggestionRequest.CourseSystem courseSystem = new AdjustmentSuggestionRequest.CourseSystem();
        courseSystem.setCourseSystemId("CS001");
        courseSystem.setMajorName("软件技术");
        courseSystem.setRemark("现行课程体系");
        courseSystem.setCourses(Arrays.asList(course));
        request.setCourseSystem(courseSystem);
        AdjustmentSuggestionRequest.TagVocabulary tagJava = new AdjustmentSuggestionRequest.TagVocabulary();
        tagJava.setTagId("1001");
        tagJava.setTagName("java");
        AdjustmentSuggestionRequest.TagVocabulary tagLlm = new AdjustmentSuggestionRequest.TagVocabulary();
        tagLlm.setTagId("1002");
        tagLlm.setTagName("大模型应用开发");
        request.setTagVocabulary(Arrays.asList(tagJava, tagLlm));
        return request;
    }

    /** 默认变更明细：修改既有课程 C001（request() 夹具清单内 ID，plan.md#3.4 changeItems 规则）。 */
    private static final String DEFAULT_CHANGE_ITEMS =
            "[{\"targetType\":\"COURSE\",\"targetId\":\"C001\",\"changePayload\":{\"syllabus\":\"更新大纲\"}}]";

    private static String suggestionItem(String recommendedType, String level, String title) {
        return suggestionItem(recommendedType, level, title, DEFAULT_CHANGE_ITEMS);
    }

    private static String suggestionItem(String recommendedType, String level, String title, String changeItemsJson) {
        return "{\"recommendedType\":\"" + recommendedType + "\",\"level\":\"" + level + "\",\"title\":\"" + title
                + "\",\"desc\":\"详细建议描述，写清楚做什么、落地方式\",\"accordingTo\":[\"依据1\",\"依据2\"],\"changeItems\":"
                + changeItemsJson + "}";
    }

    private static String suggestions(int count, String recommendedType, String level) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(suggestionItem(recommendedType, level, "建议" + (i + 1)));
        }
        return json.append(']').toString();
    }

    /** 10 条响应：首条为被测非法项，其余 9 条合法（条数进入 10~14 校验后再做结构校验）。 */
    private static String suggestionsWithFirst(String firstItem) {
        StringBuilder json = new StringBuilder("[").append(firstItem);
        for (int i = 1; i < 10; i++) {
            json.append(',').append(suggestionItem("课程内容", "中优先级", "建议" + (i + 1)));
        }
        return json.append(']').toString();
    }

    // ================= Happy Path：10~14 条、范围三类之一、优先级翻译（AC-30/REQ-24） =================

    @Test
    @DisplayName("[REQ-24][AC-30] 生成 10~14 条建议，每条标注范围三类之一与优先级（level 中文翻译 HIGH/MEDIUM/LOW）")
    void validResponse_shouldProduceSuggestions_withScopeAndTranslatedPriority() {
        when(adapter.complete(contains("你是职业教育课程体系分析师"))).thenReturn("["
                + suggestionItem("专业方向", "高优先级", "新增人工智能应用开发专业方向")
                + "," + suggestionItem("课程内容", "中优先级", "更新 Java 程序设计课程大纲")
                + "," + suggestionItem("知识技能点", "低优先级", "新增 Kubernetes 技能点")
                + "," + suggestionItem("专业方向", "中优先级", "合并大数据专业方向")
                + "," + suggestionItem("课程内容", "低优先级", "删减过时课程")
                + "," + suggestionItem("知识技能点", "高优先级", "修改 Java 基础能力目标")
                + "," + suggestionItem("专业方向", "低优先级", "裁撤过时专业方向")
                + "," + suggestionItem("课程内容", "高优先级", "调整课程定位")
                + "," + suggestionItem("知识技能点", "中优先级", "移除过时技能点")
                + "," + suggestionItem("专业方向", "高优先级", "新增云计算专业方向")
                + "," + suggestionItem("课程内容", "中优先级", "新增实训课程")
                + "," + suggestionItem("知识技能点", "低优先级", "新增 Docker 技能点") + "]");

        List<AdjustmentSuggestionItem> result = controller.generate(request());

        assertThat(result).hasSize(12);
        // recommendedType 必带（三类之一，plan.md#3.4 落库衔接一卡一范围）
        assertThat(result).extracting(AdjustmentSuggestionItem::getRecommendedType)
                .containsExactly("专业方向", "课程内容", "知识技能点", "专业方向", "课程内容", "知识技能点",
                        "专业方向", "课程内容", "知识技能点", "专业方向", "课程内容", "知识技能点");
        assertThat(result).extracting(AdjustmentSuggestionItem::getLevel)
                .containsExactly("HIGH", "MEDIUM", "LOW", "MEDIUM", "LOW", "HIGH",
                        "LOW", "HIGH", "MEDIUM", "HIGH", "MEDIUM", "LOW");
        assertThat(result.get(0).getTitle()).isEqualTo("新增人工智能应用开发专业方向");
        assertThat(result.get(0).getDesc()).contains("详细建议描述");
        assertThat(result.get(0).getAccordingTo()).containsExactly("依据1", "依据2");
    }

    static Stream<Arguments> translationTable() {
        // plan.md#3.4 建议生成提示词契约-落库衔接翻译表逐项：
        // recommendedType：专业方向→MAJOR_DIRECTION、课程内容→COURSE_CONTENT、知识技能点→SKILL_POINT；
        // level：高优先级→HIGH、中优先级→MEDIUM、低优先级→LOW
        return Stream.of(
                Arguments.of("专业方向", "高优先级", "MAJOR_DIRECTION", "HIGH"),
                Arguments.of("课程内容", "中优先级", "COURSE_CONTENT", "MEDIUM"),
                Arguments.of("知识技能点", "低优先级", "SKILL_POINT", "LOW"),
                Arguments.of("专业方向", "中优先级", "MAJOR_DIRECTION", "MEDIUM"),
                Arguments.of("课程内容", "低优先级", "COURSE_CONTENT", "LOW"),
                Arguments.of("知识技能点", "高优先级", "SKILL_POINT", "HIGH"));
    }

    @ParameterizedTest(name = "{0}/{1} → {2}/{3}")
    @MethodSource("translationTable")
    @DisplayName("[plan.md#3.4] 三类建议范围中文取值与落库枚举翻译表逐项断言；level 高/中/低优先级 → HIGH/MEDIUM/LOW")
    void translationTable_shouldMapChineseVocabToDbEnums(String recommendedType, String level,
                                                         String expectedCode, String expectedLevel) {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestions(10, recommendedType, level));

        AdjustmentSuggestionItem item = controller.generate(request()).get(0);

        assertThat(item.getRecommendedType()).isEqualTo(recommendedType);
        assertThat(item.getRecommendedTypeCode()).isEqualTo(expectedCode);
        assertThat(item.getLevel()).isEqualTo(expectedLevel);
    }

    @Test
    @DisplayName("[REQ-24] 提示词按契约组装 {JSON}：recommendedTypes/notes/jobs（jobId）/courseSystem（含 skillPoints）")
    void prompt_shouldAssembleJsonPerContract() {
        controller.generate(request());

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(adapter).complete(promptCaptor.capture());
        String prompt = promptCaptor.getValue();

        assertThat(prompt).doesNotContain("{JSON}");
        assertThat(prompt).contains("\"recommendedTypes\"");
        assertThat(prompt).contains("\"notes\"");
        assertThat(prompt).contains("重点关注大模型应用方向");
        assertThat(prompt).contains("\"jobId\"");
        assertThat(prompt).contains("负责大模型应用与智能体开发。");
        assertThat(prompt).contains("\"courseSystemId\"");
        assertThat(prompt).contains("\"spId\"");
        assertThat(prompt).contains("掌握面向对象编程");
        // 变更明细定位清单（2026-12-12 裁决方案 A）：courseCode/modules/moduleId/spCode/tagVocabulary 随 {JSON} 装配
        assertThat(prompt).contains("\"courseCode\"");
        assertThat(prompt).contains("\"modules\"");
        assertThat(prompt).contains("\"moduleId\"");
        assertThat(prompt).contains("\"spCode\"");
        assertThat(prompt).contains("\"tagVocabulary\"");
    }

    @Test
    @DisplayName("[plan.md#3.4] 响应对象键与共享样例 contracts/internal-ai-adjustment-suggestions.sample.json 同形")
    void responseShape_shouldMatchSharedSample() throws Exception {
        List<AdjustmentSuggestionItem> result = controller.generate(request());

        Path samplePath = Paths.get("..", "contracts", "internal-ai-adjustment-suggestions.sample.json");
        if (!Files.exists(samplePath)) {
            samplePath = Paths.get("contracts", "internal-ai-adjustment-suggestions.sample.json");
        }
        JsonNode sample = MAPPER.readTree(Files.readAllBytes(samplePath));
        assertThat(keysOf(MAPPER.valueToTree(result.get(0)))).isEqualTo(keysOf(sample.get(0)));
    }

    // ================= 产出规模：10~14 条，不足或超范围显式失败（AC-30） =================

    static Stream<Arguments> countBoundaries() {
        return Stream.of(
                Arguments.of(10, true),
                Arguments.of(14, true),
                Arguments.of(9, false),
                Arguments.of(15, false));
    }

    @ParameterizedTest(name = "{0} 条")
    @MethodSource("countBoundaries")
    @DisplayName("[AC-30] 每次产出 10~14 条：条数不足或超范围显式失败，不静默裁剪或补齐")
    void countOutOfRange_shouldFailExplicitly_withoutSilentTrim(int count, boolean valid) {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestions(count, "课程内容", "中优先级"));

        if (valid) {
            assertThat(controller.generate(request())).hasSize(count);
        } else {
            assertThatThrownBy(() -> controller.generate(request()))
                    .isInstanceOf(DownstreamServiceException.class)
                    .hasMessageContaining("AI 响应结构校验失败")
                    .hasMessageContaining("10~14");
        }
    }

    // ================= 结构校验失败：显式报错不落库（AC-30/plan.md#1.5） =================

    static Stream<Arguments> illegalResponses() {
        return Stream.of(
                Arguments.of("recommendedType 缺失（必带字段缺失）",
                        "{\"level\":\"高优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":[\"依据1\"]}",
                        "recommendedType"),
                Arguments.of("recommendedType 越界三类（十类旧词表已废止）",
                        suggestionItem("新增专业方向", "高优先级", "建议1"), "越界"),
                Arguments.of("level 越界词表（非高/中/低优先级）",
                        suggestionItem("专业方向", "高", "建议1"), "level"),
                Arguments.of("level 缺失",
                        "{\"recommendedType\":\"专业方向\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":[\"依据1\"]}",
                        "level"),
                Arguments.of("title 缺失",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"desc\":\"详细建议描述\",\"accordingTo\":[\"依据1\"]}",
                        "title"),
                Arguments.of("desc 缺失",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"title\":\"建议1\",\"accordingTo\":[\"依据1\"]}",
                        "desc"),
                Arguments.of("accordingTo 缺失（依据必带，INV-11）",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\"}",
                        "accordingTo"),
                Arguments.of("accordingTo 非数组",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":\"依据1\"}",
                        "accordingTo"),
                Arguments.of("accordingTo 元素非字符串",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":[1]}",
                        "accordingTo"),
                Arguments.of("accordingTo 为空数组（分析依据必含项，plan.md#3.4）",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":[]}",
                        "accordingTo"),
                Arguments.of("多余字段（违反六字段固定结构）",
                        "{\"recommendedType\":\"专业方向\",\"level\":\"高优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":[\"依据1\"],\"note\":\"x\"}",
                        "六字段"));
    }

    @Test
    @DisplayName("[REQ-24][AC-30] 响应非严格 JSON 数组（markdown/解释文字或 JSON 对象）→ 结构校验失败显式报错")
    void nonStrictOrNonArrayResponse_shouldFailExplicitly() {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn("```json\n" + suggestions(10, "专业方向", "高优先级") + "\n```\n以上为建议结果");
        assertThatThrownBy(() -> controller.generate(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败");

        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestionItem("专业方向", "高优先级", "建议1"));
        assertThatThrownBy(() -> controller.generate(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("必须为严格 JSON 数组");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalResponses")
    @DisplayName("[REQ-24][AC-30] 非法 AI 响应结构校验失败显式报错，不静默裁剪/不返回默认建议（plan.md#1.5）")
    void illegalResponse_shouldFailExplicitly(String caseName, String raw, String expectedFragment) {
        when(adapter.complete(contains("你是职业教育课程体系分析师"))).thenReturn(suggestionsWithFirst(raw));

        assertThatThrownBy(() -> controller.generate(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    @Test
    @DisplayName("[AC-30] recommendedType 不在勾选建议范围 → 显式失败，不静默裁剪")
    void suggestionOutOfSelectedScope_shouldFailExplicitly() {
        AdjustmentSuggestionRequest request = request();
        request.setRecommendedTypes(Arrays.asList("课程内容"));
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestions(10, "课程内容", "中优先级").replaceFirst("课程内容", "专业方向"));

        assertThatThrownBy(() -> controller.generate(request))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("不在勾选范围");
    }

    @Test
    @DisplayName("[AC-30] 建议全部落在勾选范围内时正常产出（范围可多选子集）")
    void suggestionsWithinSelectedScope_shouldPass() {
        AdjustmentSuggestionRequest request = request();
        request.setRecommendedTypes(Arrays.asList("课程内容", "知识技能点"));
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestions(10, "课程内容", "中优先级"));

        assertThat(controller.generate(request)).hasSize(10);
    }

    // ================= changeItems 变更明细（2026-12-12 裁决方案 A：变更载荷 AI 直出，plan.md#3.4） =================

    @Test
    @DisplayName("[plan.md#3.4] changeItems 变更明细透传：targetType/targetId/changePayload 保留（采纳回放载荷，方案 A）")
    void changeItems_shouldPassThroughWithPayload() {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestionsWithFirst(suggestionItem("课程内容", "中优先级", "调整课程大纲",
                        "[{\"targetType\":\"COURSE\",\"targetId\":\"C001\",\"changePayload\":{\"syllabus\":\"新大纲\",\"hours\":48}}]")));

        AdjustmentSuggestionItem.ChangeItem item = controller.generate(request()).get(0).getChangeItems().get(0);

        assertThat(item.getTargetType()).isEqualTo("COURSE");
        assertThat(item.getTargetId()).isEqualTo("C001");
        assertThat(item.getChangePayload()).containsEntry("syllabus", "新大纲").containsEntry("hours", 48);
    }

    @Test
    @DisplayName("[plan.md#3.4] changeItems 允许空数组=无自动落地变更（采纳仅记录决策，前端显式标注，不冒充）")
    void emptyChangeItems_shouldBeAllowed() {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestionsWithFirst(suggestionItem("课程内容", "中优先级", "仅记录决策", "[]")));

        assertThat(controller.generate(request()).get(0).getChangeItems()).isEmpty();
    }

    @Test
    @DisplayName("[plan.md#3.4] 新增对象 targetId 空字符串 + INSERT 必填载荷合法（回放置 is_new=1）")
    void insertChangeItem_emptyTargetId_shouldPass() {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestionsWithFirst(suggestionItem("知识技能点", "低优先级", "新增技能点",
                        "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"\",\"changePayload\":{\"moduleId\":\"M001\","
                                + "\"skillPointCode\":\"KP-100\",\"name\":\"Kubernetes\",\"abilityGoal\":\"具备容器编排能力\",\"tagIds\":[\"1001\"]}}]")));

        AdjustmentSuggestionItem.ChangeItem item = controller.generate(request()).get(0).getChangeItems().get(0);

        assertThat(item.getTargetId()).isEmpty();
        assertThat(item.getChangePayload()).containsEntry("moduleId", "M001").containsEntry("skillPointCode", "KP-100");
    }

    @Test
    @DisplayName("[plan.md#3.4] 修改技能点 tagIds 整体替换载荷合法（tagIds 取自输入标准技能标签 ID）")
    void updateChangeItem_withValidTagIds_shouldPass() {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenReturn(suggestionsWithFirst(suggestionItem("知识技能点", "低优先级", "修改技能点",
                        "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"SP001\",\"changePayload\":{\"abilityGoal\":\"新目标\",\"tagIds\":[\"1001\",\"1002\"]}}]")));

        assertThat(controller.generate(request()).get(0).getChangeItems()).hasSize(1);
    }

    static Stream<Arguments> illegalChangeItems() {
        return Stream.of(
                Arguments.of("changeItems 缺失（六字段固定结构）",
                        "{\"recommendedType\":\"课程内容\",\"level\":\"中优先级\",\"title\":\"建议1\",\"desc\":\"详细建议描述\",\"accordingTo\":[\"依据1\"]}",
                        "六字段"),
                Arguments.of("changeItems 非数组",
                        suggestionItem("课程内容", "中优先级", "建议1", "{\"targetType\":\"COURSE\"}"),
                        "changeItems"),
                Arguments.of("changeItem 缺 targetId（固定三字段）",
                        suggestionItem("课程内容", "中优先级", "建议1",
                                "[{\"targetType\":\"COURSE\",\"changePayload\":{}}]"),
                        "固定三字段"),
                Arguments.of("changeItem 多余字段（固定三字段）",
                        suggestionItem("课程内容", "中优先级", "建议1",
                                "[{\"targetType\":\"COURSE\",\"targetId\":\"C001\",\"changePayload\":{},\"note\":\"x\"}]"),
                        "固定三字段"),
                Arguments.of("targetType 越界词表",
                        suggestionItem("课程内容", "中优先级", "建议1",
                                "[{\"targetType\":\"HOMEWORK\",\"targetId\":\"\",\"changePayload\":{}}]"),
                        "越界"),
                Arguments.of("targetId 编造（不在输入清单，禁止编造）",
                        suggestionItem("课程内容", "中优先级", "建议1",
                                "[{\"targetType\":\"COURSE\",\"targetId\":\"999\",\"changePayload\":{\"syllabus\":\"x\"}}]"),
                        "清单"),
                Arguments.of("targetId 与 targetType 不匹配（技能点不能取课程 ID）",
                        suggestionItem("知识技能点", "低优先级", "建议1",
                                "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"C001\",\"changePayload\":{\"name\":\"x\"}}]"),
                        "不匹配"),
                Arguments.of("新增课程缺 courseCode（INSERT 载荷必填）",
                        suggestionItem("课程内容", "中优先级", "建议1",
                                "[{\"targetType\":\"COURSE\",\"targetId\":\"\",\"changePayload\":{\"curriculumId\":\"CS001\",\"courseName\":\"新课\"}}]"),
                        "courseCode"),
                Arguments.of("新增技能点 tagIds 为空（AC-27/REL-18）",
                        suggestionItem("知识技能点", "低优先级", "建议1",
                                "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"\",\"changePayload\":{\"moduleId\":\"M001\","
                                        + "\"skillPointCode\":\"KP-100\",\"name\":\"K8s\",\"abilityGoal\":\"y\",\"tagIds\":[]}}]"),
                        "tagIds"),
                Arguments.of("新增技能点 tagIds 编造标准标签 ID",
                        suggestionItem("知识技能点", "低优先级", "建议1",
                                "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"\",\"changePayload\":{\"moduleId\":\"M001\","
                                        + "\"skillPointCode\":\"KP-100\",\"name\":\"K8s\",\"abilityGoal\":\"y\",\"tagIds\":[\"9999\"]}}]"),
                        "编造"),
                Arguments.of("修改技能点 tagIds 编造标准标签 ID",
                        suggestionItem("知识技能点", "低优先级", "建议1",
                                "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"SP001\",\"changePayload\":{\"tagIds\":[\"9999\"]}}]"),
                        "编造"),
                Arguments.of("changePayload 含契约外字段（上下文词汇 outline/positioning 不得落行字段，2026-12-12 用户裁决 A）",
                        suggestionItem("课程内容", "中优先级", "建议1",
                                "[{\"targetType\":\"COURSE\",\"targetId\":\"C001\",\"changePayload\":{\"outline\":\"新大纲\",\"positioning\":\"新定位\"}}]"),
                        "契约外字段：outline"),
                Arguments.of("changePayload 含契约外字段（技能点上下文词汇 goal 不得落行字段）",
                        suggestionItem("知识技能点", "低优先级", "建议1",
                                "[{\"targetType\":\"SKILL_KNOWLEDGE_POINT\",\"targetId\":\"SP001\",\"changePayload\":{\"goal\":\"新目标\"}}]"),
                        "契约外字段：goal"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalChangeItems")
    @DisplayName("[plan.md#3.4] changeItems 非法（结构/词表/编造 ID/INSERT 缺必填）→ 结构校验失败显式报错（2026-12-12 裁决方案 A）")
    void illegalChangeItems_shouldFailExplicitly(String caseName, String raw, String expectedFragment) {
        when(adapter.complete(contains("你是职业教育课程体系分析师"))).thenReturn(suggestionsWithFirst(raw));

        assertThatThrownBy(() -> controller.generate(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    // ================= 请求结构校验：analysis_period 必填等（plan.md#3.4） =================

    @Test
    @DisplayName("[REQ-24] analysis_period 缺失 → 请求结构校验失败显式拒绝（必填，落 major_suggestion_batch.analysis_period）")
    void missingAnalysisPeriod_shouldFailRequestValidation() {
        AdjustmentSuggestionRequest request = request();
        request.setAnalysisPeriod(null);

        assertThatThrownBy(() -> controller.generate(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("结构校验失败")
                .hasMessageContaining("analysisPeriod");
    }

    @Test
    @DisplayName("[REQ-24] 目标课程体系（学年+版本号）/建议范围/快照缺失 → 显式拒绝（Fail-Fast）")
    void missingRequiredFields_shouldFailRequestValidation() {
        AdjustmentSuggestionRequest noAcademicYear = request();
        noAcademicYear.setAcademicYear(" ");
        AdjustmentSuggestionRequest noVersionNo = request();
        noVersionNo.setVersionNo(null);
        AdjustmentSuggestionRequest noScope = request();
        noScope.setRecommendedTypes(new ArrayList<String>());
        AdjustmentSuggestionRequest badScope = request();
        badScope.setRecommendedTypes(Arrays.asList("十类建议类型"));
        AdjustmentSuggestionRequest noJobs = request();
        noJobs.setJobs(null);
        AdjustmentSuggestionRequest noCourseSystem = request();
        noCourseSystem.setCourseSystem(null);

        assertThatThrownBy(() -> controller.generate(noAcademicYear))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("academicYear");
        assertThatThrownBy(() -> controller.generate(noVersionNo))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("versionNo");
        assertThatThrownBy(() -> controller.generate(noScope))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("recommendedTypes");
        assertThatThrownBy(() -> controller.generate(badScope))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("recommendedTypes");
        assertThatThrownBy(() -> controller.generate(noJobs))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("jobs");
        assertThatThrownBy(() -> controller.generate(noCourseSystem))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("courseSystem");
    }

    // ================= 失败显式：供应商不可用不生成默认建议（plan.md#1.5/2.1） =================

    @Test
    @DisplayName("[plan.md#1.5] 模型供应商不可用显式失败，不返回默认建议、不保存成果（plan.md#2.1 AI 服务无业务状态）")
    void providerFailure_shouldPropagateExplicitly() {
        when(adapter.complete(contains("你是职业教育课程体系分析师")))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.generate(request()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
    }

    // ================= 工具 =================

    private static Set<String> keysOf(JsonNode node) {
        Set<String> keys = new HashSet<String>();
        Iterator<String> it = node.fieldNames();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        return keys;
    }
}
