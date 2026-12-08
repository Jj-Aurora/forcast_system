package com.jLu.controller;

// Implements: [REQ-10][INV-04] tasks.md T087 — plan.md#3.4 软数智云企业判定提示词契约
// spec.md#INV-04（目标企业软数智云归属 AI 自动判定、自动生效、不可人工修正）
// spec.md#REQ-10（目标企业清单内企业的软数智云归属由 AI 自动判定，未判定不置值）
// 端点：POST /internal/ai/enterprise-markings（plan.md 未定路径，实现口径自裁，tasks.md T088 备注）
// 契约（plan.md#3.4 软数智云企业判定提示词契约输出契约）：严格 JSON 数组，元素保留原 id、companyName 并追加数字型 aiFlag（0/1）；
// 判定失败保持未判定（NULL=未判定，不以 0 冒充）并显式诊断（plan.md#1.5）；响应层无修正入口（INV-04）。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.EnterpriseMarkingRequest;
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

import java.lang.reflect.Field;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EnterpriseMarkingAiControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ModelProviderAdapter adapter;
    private EnterpriseMarkingAiController controller;

    private static CompanyInput company(String id, String companyName) {
        CompanyInput company = new CompanyInput();
        company.setId(id);
        company.setCompanyName(companyName);
        return company;
    }

    /** 目标企业软数智云判定输入（plan.md#3.4：元素 {id: 公司编码, companyName: 公司名称}）。 */
    private EnterpriseMarkingRequest request() {
        EnterpriseMarkingRequest request = new EnterpriseMarkingRequest();
        request.setCompanies(Arrays.asList(
                company("C001", "微步在线"),
                company("C002", "某餐饮公司")));
        return request;
    }

    private static String companyFlagItem(String id, String companyName, int aiFlag) {
        return "{\"id\":\"" + id + "\",\"companyName\":\"" + companyName + "\",\"aiFlag\":" + aiFlag + "}";
    }

    /** 软数智云是/否判定合法响应：数字型 aiFlag 1/0（plan.md#3.4 软数智云企业判定提示词契约）。 */
    private static String validResponse() {
        return "[" + companyFlagItem("C001", "微步在线", 1)
                + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]";
    }

    @BeforeEach
    void setup() {
        adapter = mock(ModelProviderAdapter.class);
        controller = new EnterpriseMarkingAiController(adapter, SyntheticAiPrompts.properties());
    }

    // ================= Happy Path：是/否判定 + 数字型 aiFlag（AC-24/INV-04） =================

    @Test
    @DisplayName("[REQ-10][AC-24] 软数智云是/否判定保留原 id、companyName，aiFlag 为数字 0/1（plan.md#3.4 契约）")
    void validResponse_shouldKeepOriginalIdentity_withNumericAiFlag() {
        when(adapter.complete(anyString())).thenReturn(validResponse());

        List<MarkedCompany> marked = controller.markEnterprises(request());

        assertThat(marked).hasSize(2);
        assertThat(marked).extracting(MarkedCompany::getId).containsExactly("C001", "C002");
        assertThat(marked).extracting(MarkedCompany::getCompanyName).containsExactly("微步在线", "某餐饮公司");
        assertThat(marked).extracting(MarkedCompany::getAiFlag).containsExactly(1, 0);
    }

    @Test
    @DisplayName("[REQ-10] {dynamicJson} 按契约组装：元素 {id, companyName} 数组替换占位符")
    void prompt_shouldAssembleDynamicJsonFromCompanies() {
        when(adapter.complete(anyString())).thenReturn(validResponse());

        controller.markEnterprises(request());

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(adapter).complete(promptCaptor.capture());
        String prompt = promptCaptor.getValue();
        assertThat(prompt).contains("你是行业分类识别助手");
        assertThat(prompt).doesNotContain("{dynamicJson}");
        assertThat(prompt).contains("\"companyName\"");
        assertThat(prompt).contains("微步在线");
        assertThat(prompt).doesNotContain("\"jd\"");
    }

    @Test
    @DisplayName("[REQ-10] 响应对象键与 plan.md#3.4 输出契约一致（id/companyName/aiFlag），aiFlag 为数字型")
    void responseShape_shouldFollowContract_withNumericAiFlag() {
        when(adapter.complete(anyString())).thenReturn(validResponse());

        List<MarkedCompany> marked = controller.markEnterprises(request());

        JsonNode first = MAPPER.valueToTree(marked.get(0));
        Set<String> keys = new HashSet<String>();
        Iterator<String> it = first.fieldNames();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        assertThat(keys).isEqualTo(new HashSet<String>(Arrays.asList("id", "companyName", "aiFlag")));
        assertThat(first.get("aiFlag").isIntegralNumber()).isTrue();
    }

    // ================= Unhappy Path：结构校验失败显式报错（AC-24） =================

    static Stream<Arguments> illegalResponses() {
        return Stream.of(
                Arguments.of("aiFlag 字符串型", "[{\"id\":\"C001\",\"companyName\":\"微步在线\",\"aiFlag\":\"1\"}"
                        + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("aiFlag 越界（3）", "[" + companyFlagItem("C001", "微步在线", 3)
                        + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("缺字段（少 aiFlag）", "[{\"id\":\"C001\",\"companyName\":\"微步在线\"}"
                        + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("多余字段（违反三字段固定结构）", "[{\"id\":\"C001\",\"companyName\":\"微步在线\",\"aiFlag\":1,\"note\":\"x\"}"
                        + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("companyName 被改写（非原企业名称）", "[" + companyFlagItem("C001", "微步在线科技", 1)
                        + "," + companyFlagItem("C002", "某餐饮公司", 0) + "]", "第1条"),
                Arguments.of("id 与输入企业不一致", "[" + companyFlagItem("C001", "微步在线", 1)
                        + "," + companyFlagItem("C999", "某餐饮公司", 0) + "]", "第2条"),
                Arguments.of("条数不匹配（少一条）", "[" + companyFlagItem("C001", "微步在线", 1) + "]", "每企业一条"),
                Arguments.of("非严格 JSON（markdown 与解释文字）",
                        "```json\n" + validResponse() + "\n```\n以上为判定结果", "AI 响应结构校验失败"),
                Arguments.of("空响应", "", "AI 响应结构校验失败")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalResponses")
    @DisplayName("[REQ-10][AC-24] 非法 AI 响应结构校验失败显式报错，不以 0 冒充未判定（plan.md#1.5）")
    void illegalResponse_shouldFailExplicitly_withoutDefaultZero(String caseName, String raw, String expectedFragment) {
        when(adapter.complete(anyString())).thenReturn(raw);

        assertThatThrownBy(() -> controller.markEnterprises(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    // ================= 失败显式、无修正入口与 Fail-Fast =================

    @Test
    @DisplayName("[REQ-10][INV-04] 判定失败显式诊断并保持未判定（不以 0 冒充），可重试（plan.md#1.5 目标企业软数智云 AI 判定失败）")
    void providerFailure_shouldPropagateExplicitly_keepingUndetermined() {
        when(adapter.complete(anyString()))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.markEnterprises(request()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
    }

    @Test
    @DisplayName("[INV-04] 请求结构无软数智云归属修正入口（AI 自动判定、自动生效、不可人工修正）")
    void requestShape_shouldOfferNoManualOverrideEntry() {
        Set<String> requestFields = new HashSet<String>();
        for (Field field : EnterpriseMarkingRequest.class.getDeclaredFields()) {
            requestFields.add(field.getName());
        }
        assertThat(requestFields).containsExactly("companies");
        Set<String> companyFields = new HashSet<String>();
        for (Field field : CompanyInput.class.getDeclaredFields()) {
            companyFields.add(field.getName());
        }
        assertThat(companyFields).containsOnly("id", "companyName");
    }

    @Test
    @DisplayName("[REQ-10] 请求缺必填项显式拒绝（Fail-Fast，plan.md#3.6 400 语义）")
    void invalidRequest_shouldBeRejected() {
        assertThatThrownBy(() -> controller.markEnterprises(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.markEnterprises(new EnterpriseMarkingRequest()))
                .isInstanceOf(IllegalArgumentException.class);
        EnterpriseMarkingRequest missingName = new EnterpriseMarkingRequest();
        List<CompanyInput> companies = new ArrayList<CompanyInput>();
        companies.add(company("C001", null));
        missingName.setCompanies(companies);
        assertThatThrownBy(() -> controller.markEnterprises(missingName))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
