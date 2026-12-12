package com.jLu.controller;

// Implements: [REQ-20][AC-24][AC-26] tasks.md T085 — plan.md#3.4 岗位分类提示词契约、AI 协同岗位判定提示词契约、软数智云企业判定提示词契约
// spec.md#AC-26（Given 岗位标题和 JD 包含可识别内容 / When 执行异步岗位和企业分析 / Then 岗位归入软件研发、数据与 AI、测试运维或其他岗位，
//                前三类并集为软件相关岗位，其他岗位仅进入全岗位统计；AI 协同和软数智云标记按规则生成）
// spec.md#AC-24（Given AI 已形成 AI 协同岗位或软数智云企业标记 / When 保存打标结果 / Then 标记自动生效，且系统不提供人工修正入口）
// 端点：POST /internal/ai/job-classifications（plan.md#3.3 内部 API：岗位族、AI协同、软数智云标记）
// 契约样例：contracts/internal-ai-job-classifications.sample.json
// 词表翻译（plan.md#3.4）：jobFamily ∈ {软件研发, 数据与 AI, 测试运维, 其他岗位}（越界=结构校验失败）；
// aiCollaborativeFlag/aiFlag 为数字 0/1（字符串型=结构校验失败）；未判定 NULL=落库侧保持，网络失败不得默认其他岗位/0（plan.md#1.5）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobClassificationAiControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ModelProviderAdapter adapter;
    private JobClassificationAiController controller;

    private static AiJobInput job(String id, String jobName, String jd, List<String> skills) {
        AiJobInput job = new AiJobInput();
        job.setId(id);
        job.setJobName(jobName);
        job.setJd(jd);
        job.setSkills(skills);
        return job;
    }

    private static CompanyInput company(String id, String companyName) {
        CompanyInput company = new CompanyInput();
        company.setId(id);
        company.setCompanyName(companyName);
        return company;
    }

    /** 岗位分类/标记输入（plan.md#3.4：元素 {id, jobName, jd, skills}；企业 {id, companyName}）。 */
    private JobClassificationRequest request() {
        JobClassificationRequest request = new JobClassificationRequest();
        request.setJobs(Arrays.asList(
                job("J001", "java高级开发工程师", "熟悉 springboot、mysql，负责分库分表与性能调优。", Arrays.asList("java")),
                job("J002", "算法工程师", "负责大模型应用与智能体开发。", Arrays.asList("大模型应用开发")),
                job("J003", "测试工程师", "使用 selenium 做自动化测试。", Arrays.asList("自动化测试")),
                job("J004", "行政专员", "负责日常行政事务。", new ArrayList<String>())));
        request.setCompanies(Arrays.asList(
                company("C001", "微步在线"),
                company("C002", "某餐饮公司")));
        return request;
    }

    /** 岗位族归类合法响应：四类岗位族词表各一条（plan.md#3.4 岗位分类提示词契约）。 */
    private static String validClassificationResponse() {
        return "[" + familyItem("J001", "java高级开发工程师", "软件研发")
                + "," + familyItem("J002", "算法工程师", "数据与 AI")
                + "," + familyItem("J003", "测试工程师", "测试运维")
                + "," + familyItem("J004", "行政专员", "其他岗位") + "]";
    }

    /** AI 协同判定合法响应：数字型 aiCollaborativeFlag 0/1（plan.md#3.4 AI 协同岗位判定提示词契约）。 */
    private static String validCollaborationResponse() {
        return "[" + flagItem("J001", "java高级开发工程师", "aiCollaborativeFlag", 1)
                + "," + flagItem("J002", "算法工程师", "aiCollaborativeFlag", 1)
                + "," + flagItem("J003", "测试工程师", "aiCollaborativeFlag", 0)
                + "," + flagItem("J004", "行政专员", "aiCollaborativeFlag", 0) + "]";
    }

    /** 软数智云企业判定合法响应：数字型 aiFlag 0/1（plan.md#3.4 软数智云企业判定提示词契约）。 */
    private static String validEnterpriseMarkingResponse() {
        return "[" + companyFlagItem("C001", "微步在线", 1)
                + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]";
    }

    private static String familyItem(String id, String jobName, String jobFamily) {
        return "{\"id\":\"" + id + "\",\"jobName\":\"" + jobName + "\",\"jobFamily\":\"" + jobFamily + "\"}";
    }

    private static String flagItem(String id, String jobName, String flagField, int flag) {
        return "{\"id\":\"" + id + "\",\"jobName\":\"" + jobName + "\",\"" + flagField + "\":" + flag + "}";
    }

    private static String companyFlagItem(String id, String companyName, int aiFlag) {
        return "{\"id\":\"" + id + "\",\"companyName\":\"" + companyName + "\",\"aiFlag\":" + aiFlag + "}";
    }

    @BeforeEach
    void setup() {
        adapter = mock(ModelProviderAdapter.class);
        controller = new JobClassificationAiController(adapter, SyntheticAiPrompts.properties());
        when(adapter.complete(contains("你是岗位职责分类助手"))).thenReturn(validClassificationResponse());
        when(adapter.complete(contains("你是岗位语义识别助手"))).thenReturn(validCollaborationResponse());
        when(adapter.complete(contains("你是行业分类识别助手"))).thenReturn(validEnterpriseMarkingResponse());
    }

    // ================= Happy Path：四类岗位族词表 + 数字型标记按 index 合并（AC-26） =================

    @Test
    @DisplayName("[REQ-20][AC-26] 岗位归入四类岗位族词表，AI 协同/软数智云标记为数字 0/1，按输入顺序合并（plan.md#3.4）")
    void validResponses_shouldMergeByIndex_withFamilyVocabAndNumericFlags() {
        JobClassificationResult result = controller.classifyJobs(request());

        assertThat(result.getJobs()).hasSize(4);
        assertThat(result.getJobs()).extracting(ClassifiedJob::getId).containsExactly("J001", "J002", "J003", "J004");
        assertThat(result.getJobs()).extracting(ClassifiedJob::getJobName)
                .containsExactly("java高级开发工程师", "算法工程师", "测试工程师", "行政专员");
        // 四类岗位族词表：软件研发 / 数据与 AI / 测试运维 / 其他岗位（其他岗位仅进入全岗位统计，spec.md#AC-26）
        assertThat(result.getJobs()).extracting(ClassifiedJob::getJobFamily)
                .containsExactly("软件研发", "数据与 AI", "测试运维", "其他岗位");
        assertThat(result.getJobs()).extracting(ClassifiedJob::getAiCollaborativeFlag)
                .containsExactly(1, 1, 0, 0);
        assertThat(result.getCompanies()).hasSize(2);
        assertThat(result.getCompanies()).extracting(MarkedCompany::getId).containsExactly("C001", "C002");
        assertThat(result.getCompanies()).extracting(MarkedCompany::getCompanyName)
                .containsExactly("微步在线", "某餐饮公司");
        assertThat(result.getCompanies()).extracting(MarkedCompany::getAiFlag).containsExactly(1, 0);
    }

    @Test
    @DisplayName("[REQ-20] 三次模型调用按契约组装 {dynamicJson}：岗位族/AI 协同（id, jobName, jd, skills）、软数智云（id, companyName）")
    void prompts_shouldAssembleDynamicJsonPerCapability() {
        controller.classifyJobs(request());

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(adapter, times(3)).complete(promptCaptor.capture());
        List<String> prompts = promptCaptor.getAllValues();

        String familyPrompt = find(prompts, "你是岗位职责分类助手");
        assertThat(familyPrompt).doesNotContain("{dynamicJson}");
        assertThat(familyPrompt).contains("\"jd\"");
        assertThat(familyPrompt).contains("\"skills\"");
        assertThat(familyPrompt).contains("负责大模型应用与智能体开发。");

        String collaborationPrompt = find(prompts, "你是岗位语义识别助手");
        assertThat(collaborationPrompt).doesNotContain("{dynamicJson}");
        assertThat(collaborationPrompt).contains("\"skills\"");
        assertThat(collaborationPrompt).contains("熟悉 springboot、mysql，负责分库分表与性能调优。");

        String markingPrompt = find(prompts, "你是行业分类识别助手");
        assertThat(markingPrompt).doesNotContain("{dynamicJson}");
        assertThat(markingPrompt).contains("\"companyName\"");
        assertThat(markingPrompt).contains("微步在线");
        assertThat(markingPrompt).doesNotContain("\"jd\"");
    }

    @Test
    @DisplayName("[REQ-20] 响应对象键与共享样例 contracts/internal-ai-job-classifications.sample.json 同形，标记为数字型")
    void responseShape_shouldMatchSharedSample_withNumericFlags() throws Exception {
        JobClassificationResult result = controller.classifyJobs(request());

        Path samplePath = Paths.get("..", "contracts", "internal-ai-job-classifications.sample.json");
        if (!Files.exists(samplePath)) {
            samplePath = Paths.get("contracts", "internal-ai-job-classifications.sample.json");
        }
        JsonNode sample = MAPPER.readTree(Files.readAllBytes(samplePath));
        assertThat(keysOf(sample.get("jobs").get(0))).isEqualTo(keysOf(MAPPER.valueToTree(result.getJobs().get(0))));
        assertThat(keysOf(sample.get("companies").get(0))).isEqualTo(keysOf(MAPPER.valueToTree(result.getCompanies().get(0))));
        // aiCollaborativeFlag/aiFlag 类型为数字（0/1），不要字符串（plan.md#3.4 输出硬性要求）
        assertThat(MAPPER.valueToTree(result.getJobs().get(0)).get("aiCollaborativeFlag").isIntegralNumber()).isTrue();
        assertThat(MAPPER.valueToTree(result.getCompanies().get(0)).get("aiFlag").isIntegralNumber()).isTrue();
    }

    // ================= Unhappy Path：越界/字符串 flag/缺字段=结构校验失败（AC-26） =================

    static Stream<Arguments> illegalResponses() {
        String familyTarget = "岗位族";
        String collaborationTarget = "AI 协同";
        String markingTarget = "软数智云";
        return Stream.of(
                // 岗位族归类（plan.md#3.4 岗位分类提示词契约输出契约）
                Arguments.of("jobFamily 越界词表", familyTarget,
                        "[" + familyItem("J001", "java高级开发工程师", "软件研发")
                                + "," + familyItem("J002", "算法工程师", "算法岗")
                                + "," + familyItem("J003", "测试工程师", "测试运维")
                                + "," + familyItem("J004", "行政专员", "其他岗位") + "]", "第2条"),
                Arguments.of("jobFamily 非字符串（数值型）", familyTarget,
                        "[" + familyItem("J001", "java高级开发工程师", "软件研发")
                                + ",{\"id\":\"J002\",\"jobName\":\"算法工程师\",\"jobFamily\":1}"
                                + "," + familyItem("J003", "测试工程师", "测试运维")
                                + "," + familyItem("J004", "行政专员", "其他岗位") + "]", "第2条"),
                Arguments.of("缺字段（少 jobFamily）", familyTarget,
                        "[" + familyItem("J001", "java高级开发工程师", "软件研发")
                                + ",{\"id\":\"J002\",\"jobName\":\"算法工程师\"}"
                                + "," + familyItem("J003", "测试工程师", "测试运维")
                                + "," + familyItem("J004", "行政专员", "其他岗位") + "]", "第2条"),
                Arguments.of("多余字段（违反三字段固定结构）", familyTarget,
                        "[{\"id\":\"J001\",\"jobName\":\"java高级开发工程师\",\"jobFamily\":\"软件研发\",\"note\":\"x\"}"
                                + "," + familyItem("J002", "算法工程师", "数据与 AI")
                                + "," + familyItem("J003", "测试工程师", "测试运维")
                                + "," + familyItem("J004", "行政专员", "其他岗位") + "]", "第1条"),
                Arguments.of("岗位族条数不匹配（少一条）", familyTarget,
                        "[" + familyItem("J001", "java高级开发工程师", "软件研发")
                                + "," + familyItem("J002", "算法工程师", "数据与 AI")
                                + "," + familyItem("J003", "测试工程师", "测试运维") + "]", "每岗位一条"),
                Arguments.of("岗位族 id 与输入不一致", familyTarget,
                        "[" + familyItem("J001", "java高级开发工程师", "软件研发")
                                + "," + familyItem("J999", "算法工程师", "数据与 AI")
                                + "," + familyItem("J003", "测试工程师", "测试运维")
                                + "," + familyItem("J004", "行政专员", "其他岗位") + "]", "第2条"),
                Arguments.of("岗位族非严格 JSON（markdown 与解释文字）", familyTarget,
                        "```json\n" + validClassificationResponse() + "\n```\n以上为分类结果", "AI 响应结构校验失败"),
                // AI 协同判定（plan.md#3.4 AI 协同岗位判定提示词契约输出契约）
                Arguments.of("aiCollaborativeFlag 字符串型", collaborationTarget,
                        "[{\"id\":\"J001\",\"jobName\":\"java高级开发工程师\",\"aiCollaborativeFlag\":\"1\"}"
                                + "," + flagItem("J002", "算法工程师", "aiCollaborativeFlag", 1)
                                + "," + flagItem("J003", "测试工程师", "aiCollaborativeFlag", 0)
                                + "," + flagItem("J004", "行政专员", "aiCollaborativeFlag", 0) + "]", "第1条"),
                Arguments.of("aiCollaborativeFlag 越界（2）", collaborationTarget,
                        "[" + flagItem("J001", "java高级开发工程师", "aiCollaborativeFlag", 2)
                                + "," + flagItem("J002", "算法工程师", "aiCollaborativeFlag", 1)
                                + "," + flagItem("J003", "测试工程师", "aiCollaborativeFlag", 0)
                                + "," + flagItem("J004", "行政专员", "aiCollaborativeFlag", 0) + "]", "第1条"),
                Arguments.of("缺字段（少 aiCollaborativeFlag）", collaborationTarget,
                        "[{\"id\":\"J001\",\"jobName\":\"java高级开发工程师\"}"
                                + "," + flagItem("J002", "算法工程师", "aiCollaborativeFlag", 1)
                                + "," + flagItem("J003", "测试工程师", "aiCollaborativeFlag", 0)
                                + "," + flagItem("J004", "行政专员", "aiCollaborativeFlag", 0) + "]", "第1条"),
                Arguments.of("AI 协同 jobName 被改写", collaborationTarget,
                        "[" + flagItem("J001", "Java开发", "aiCollaborativeFlag", 1)
                                + "," + flagItem("J002", "算法工程师", "aiCollaborativeFlag", 1)
                                + "," + flagItem("J003", "测试工程师", "aiCollaborativeFlag", 0)
                                + "," + flagItem("J004", "行政专员", "aiCollaborativeFlag", 0) + "]", "第1条"),
                // 软数智云企业判定（plan.md#3.4 软数智云企业判定提示词契约输出契约）
                Arguments.of("aiFlag 字符串型", markingTarget,
                        "[{\"id\":\"C001\",\"companyName\":\"微步在线\",\"aiFlag\":\"1\"}"
                                + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("aiFlag 越界（3）", markingTarget,
                        "[" + companyFlagItem("C001", "微步在线", 3)
                                + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("缺字段（少 aiFlag）", markingTarget,
                        "[{\"id\":\"C001\",\"companyName\":\"微步在线\"}"
                                + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("软数智云 companyName 被改写", markingTarget,
                        "[" + companyFlagItem("C001", "微步在线科技", 1)
                                + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("软数智云条数不匹配（少一条）", markingTarget,
                        "[" + companyFlagItem("C001", "微步在线", 1) + "]", "每企业一条")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalResponses")
    @DisplayName("[REQ-20][AC-26] 非法 AI 响应结构校验失败，显式报错不返回默认岗位族/标记（plan.md#1.5）")
    void illegalResponse_shouldFailExplicitly_withDiagnosis(String caseName, String target, String raw,
                                                            String expectedFragment) {
        when(adapter.complete(contains("你是岗位职责分类助手")))
                .thenReturn("岗位族".equals(target) ? raw : validClassificationResponse());
        when(adapter.complete(contains("你是岗位语义识别助手")))
                .thenReturn("AI 协同".equals(target) ? raw : validCollaborationResponse());
        when(adapter.complete(contains("你是行业分类识别助手")))
                .thenReturn("软数智云".equals(target) ? raw : validEnterpriseMarkingResponse());

        assertThatThrownBy(() -> controller.classifyJobs(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    // ================= 失败显式与 Fail-Fast =================

    @Test
    @DisplayName("[REQ-20][AC-26] 模型供应商不可用显式失败，不默认其他岗位/不默认 0（plan.md#1.5 网络失败不得默认其他岗位）")
    void providerFailure_shouldPropagateExplicitly_withoutDefaultFamilyOrZeroFlag() {
        when(adapter.complete(contains("你是岗位职责分类助手")))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.classifyJobs(request()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");

        when(adapter.complete(contains("你是岗位职责分类助手"))).thenReturn(validClassificationResponse());
        when(adapter.complete(contains("你是岗位语义识别助手"))).thenReturn(validCollaborationResponse());
        when(adapter.complete(contains("你是行业分类识别助手")))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.classifyJobs(request()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
    }

    @Test
    @DisplayName("[REQ-20] 请求缺必填项显式拒绝（Fail-Fast，plan.md#3.6 400 语义）：jobs 为必填")
    void invalidRequest_shouldBeRejected() {
        assertThatThrownBy(() -> controller.classifyJobs(null))
                .isInstanceOf(IllegalArgumentException.class);
        JobClassificationRequest noJobs = new JobClassificationRequest();
        noJobs.setCompanies(request().getCompanies());
        assertThatThrownBy(() -> controller.classifyJobs(noJobs))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("[REQ-20][AC-26] 仅岗位无企业（companies 为空）：跳过软数智云模型调用，返回空 companies（plan.md#2.7 打标环节独立领取重试，实现口径 2026-12-08）")
    void jobsWithoutCompanies_shouldSkipEnterpriseMarking_andReturnEmptyCompanies() {
        JobClassificationRequest jobsOnly = new JobClassificationRequest();
        jobsOnly.setJobs(request().getJobs());

        JobClassificationResult result = controller.classifyJobs(jobsOnly);

        assertThat(result.getJobs()).hasSize(4);
        assertThat(result.getJobs()).extracting(ClassifiedJob::getJobFamily)
                .containsExactly("软件研发", "数据与 AI", "测试运维", "其他岗位");
        assertThat(result.getCompanies()).isEmpty();
        verify(adapter, times(2)).complete(anyString());
        verify(adapter, never()).complete(contains("你是行业分类识别助手"));
    }

    private static String find(List<String> prompts, String head) {
        for (String prompt : prompts) {
            if (prompt.contains(head)) {
                return prompt;
            }
        }
        throw new AssertionError("未找到提示词：" + head);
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
