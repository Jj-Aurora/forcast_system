package com.jLu.controller;

// Implements: [REQ-05][REQ-08][AC-44] tasks.md T081 — plan.md#3.4 字段映射提示词契约、AI 响应 DTO 词表与落库翻译规则
// spec.md#AC-44（Given 字段映射缓存缺失且调用 AI 预映射 / When AI 返回映射建议 / Then 按词表结构校验，非法响应显式失败并返回明确诊断）
// 端点：POST /internal/ai/field-mappings —— 契约样例：contracts/internal-ai-field-mappings.sample.json
// AI 响应词表（plan.md#3.4 词表翻译规则）：matchType ∈ {完全匹配, AI 语义匹配, 待确认}、status ∈ {已映射, 待映射}、level 字符串带百分号/无匹配 "-"。
// 结构校验（plan.md#3.4 字段映射提示词契约）：六字段固定结构、每表头一条保序、databseFieldKey/databseFieldValue 成对禁止编造。
// 非法 AI 内容 → 结构校验失败显式报错（502 上游失败语义，plan.md#3.6/4.1），不落库不返回默认映射。
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.FieldMappingItem;
import com.jLu.dto.FieldMappingRequest;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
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
import static org.mockito.Mockito.when;

class FieldMappingAiControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ModelProviderAdapter adapter;
    private FieldMappingAiController controller;

    /** 标准系统字段词表样例（key=标准编码、value=中文名称，plan.md#3.4 字段映射提示词契约）。 */
    private Map<String, String> databaseFields() {
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("company_name", "公司名称");
        fields.put("publish_date", "发布时间");
        return fields;
    }

    /** 外部上传文件表头（plan.md#3.4：每个表头必须单独生成一条，顺序保持 headers 顺序）。 */
    private List<String> headers() {
        return Arrays.asList("公司名称", "发布日期", "备注");
    }

    private FieldMappingRequest request() {
        FieldMappingRequest request = new FieldMappingRequest();
        request.setDatabaseFields(databaseFields());
        request.setHeaders(headers());
        return request;
    }

    private static String item(String mappingField, String key, String value,
                               String matchType, String level, String status) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("mappingField", mappingField);
        m.put("databseFieldKey", key);
        m.put("databseFieldValue", value);
        m.put("matchType", matchType);
        m.put("level", level);
        m.put("status", status);
        return MAPPER.writeValueAsString(m);
    }

    /** 三档匹配词表的合法响应：完全匹配 / AI 语义匹配 / 待确认。 */
    private static String validResponse() throws Exception {
        return "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射")
                + "]";
    }

    @BeforeEach
    void setup() {
        adapter = mock(ModelProviderAdapter.class);
        controller = new FieldMappingAiController(adapter, SyntheticAiPrompts.properties());
    }

    // ================= Happy Path：词表结构校验 + 每表头一条保序（AC-44） =================

    @Test
    @DisplayName("[REQ-05][AC-44] 三档匹配词表响应按 headers 保序返回六字段结构（plan.md#3.4 字段映射提示词契约）")
    void validResponse_shouldPassStructureValidation_inHeaderOrder() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validResponse());

        List<FieldMappingItem> items = controller.mapFields(request());

        assertThat(items).hasSize(3);
        // 每表头一条、顺序保持 headers 顺序
        assertThat(items).extracting(FieldMappingItem::getMappingField)
                .containsExactly("公司名称", "发布日期", "备注");
        // 完全匹配 → level=100%、已映射，成对来自 databaseFields
        assertThat(items.get(0).getMatchType()).isEqualTo("完全匹配");
        assertThat(items.get(0).getLevel()).isEqualTo("100%");
        assertThat(items.get(0).getStatus()).isEqualTo("已映射");
        assertThat(items.get(0).getDatabseFieldKey()).isEqualTo("company_name");
        assertThat(items.get(0).getDatabseFieldValue()).isEqualTo("公司名称");
        // AI 语义匹配 → level 0~100% 置信百分比、已映射
        assertThat(items.get(1).getMatchType()).isEqualTo("AI 语义匹配");
        assertThat(items.get(1).getLevel()).isEqualTo("90%");
        assertThat(items.get(1).getStatus()).isEqualTo("已映射");
        // 待确认 → 无匹配 level="-"、status="待映射"、标准字段成对留空（无来源且禁止编造）
        assertThat(items.get(2).getMatchType()).isEqualTo("待确认");
        assertThat(items.get(2).getLevel()).isEqualTo("-");
        assertThat(items.get(2).getStatus()).isEqualTo("待映射");
        assertThat(items.get(2).getDatabseFieldKey()).isEmpty();
        assertThat(items.get(2).getDatabseFieldValue()).isEmpty();
    }

    @Test
    @DisplayName("[REQ-05] {dynamicJson} 按契约组装：databaseFields（字段及注释）+ headers（表头）替换占位符")
    void prompt_shouldAssembleDynamicJsonFromDatabaseFieldsAndHeaders() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validResponse());

        controller.mapFields(request());

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(adapter).complete(promptCaptor.capture());
        String prompt = promptCaptor.getValue();
        assertThat(prompt).contains("你是字段映射专家");
        assertThat(prompt).doesNotContain("{dynamicJson}");
        assertThat(prompt).contains("\"databaseFields\"");
        assertThat(prompt).contains("\"company_name\"");
        assertThat(prompt).contains("公司名称");
        assertThat(prompt).contains("\"headers\"");
        assertThat(prompt).contains("发布日期");
    }

    @Test
    @DisplayName("[REQ-05] 响应对象键与共享样例 contracts/internal-ai-field-mappings.sample.json 同形")
    void responseShape_shouldMatchSharedSample() throws Exception {
        when(adapter.complete(anyString())).thenReturn(validResponse());

        List<FieldMappingItem> items = controller.mapFields(request());
        assertThat(items).isNotEmpty();

        Path samplePath = Paths.get("..", "contracts", "internal-ai-field-mappings.sample.json");
        if (!Files.exists(samplePath)) {
            samplePath = Paths.get("contracts", "internal-ai-field-mappings.sample.json");
        }
        JsonNode sample = MAPPER.readTree(Files.readAllBytes(samplePath));
        Set<String> sampleKeys = new HashSet<String>();
        Iterator<String> it = sample.get(0).fieldNames();
        while (it.hasNext()) {
            sampleKeys.add(it.next());
        }
        JsonNode first = MAPPER.valueToTree(items.get(0));
        Set<String> actualKeys = new HashSet<String>();
        Iterator<String> actualIt = first.fieldNames();
        while (actualIt.hasNext()) {
            actualKeys.add(actualIt.next());
        }
        assertThat(actualKeys).isEqualTo(sampleKeys);
    }

    // ================= Unhappy Path：非法响应结构校验失败即显式报错（AC-44） =================

    static Stream<Arguments> illegalResponses() throws Exception {
        // 缺字段：少 status
        String missingField = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + "{\"mappingField\":\"备注\",\"databseFieldKey\":\"\",\"databseFieldValue\":\"\",\"matchType\":\"待确认\",\"level\":\"-\"}" + "]";
        // 多余字段：违反固定六字段结构
        String extraField = "[" + "{\"mappingField\":\"公司名称\",\"databseFieldKey\":\"company_name\",\"databseFieldValue\":\"公司名称\",\"matchType\":\"完全匹配\",\"level\":\"100%\",\"status\":\"已映射\",\"note\":\"x\"}"
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // 非严格 JSON：markdown 包裹 + 解释文字
        String withExplanation = "```json\n" + validResponse() + "\n```\n以上为映射结果";
        // 非 JSON 数组
        String notArray = "{\"result\":\"ok\"}";
        // 空响应
        String empty = "";
        // 表头数量不匹配（少一条）
        String tooFew = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射") + "]";
        // 顺序与 headers 不一致（第 2/3 条互换 mappingField）
        String wrongOrder = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射") + "]";
        // databseFieldKey 编造（不在 databaseFields）
        String fabricatedKey = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "salary_fake", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // databseFieldKey/Value 不成对（key 存在但 value 不是其对应中文名称）
        String pairMismatch = "[" + item("公司名称", "company_name", "发布时间", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // matchType 越界词表
        String badMatchType = "[" + item("公司名称", "company_name", "公司名称", "模糊匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // status 越界词表（AI 词表只有 已映射/待映射，"已确认"属落库词表不得混用）
        String badStatus = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已确认")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // level 非字符串（数值型 90）
        String numericLevel = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + "{\"mappingField\":\"发布日期\",\"databseFieldKey\":\"publish_date\",\"databseFieldValue\":\"发布时间\",\"matchType\":\"AI 语义匹配\",\"level\":90,\"status\":\"已映射\"}"
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // level 缺百分号
        String levelNoPercent = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // level 越界（>100%）
        String levelOutOfRange = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "150%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // 完全匹配但 level 非 100%
        String exactButLevelWrong = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "90%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "-", "待映射") + "]";
        // 待确认但 level 非 "-"
        String pendingButLevelWrong = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "", "", "待确认", "50%", "待映射") + "]";
        // 待确认却携带标准字段（视为编造，禁止构造不存在的 databseFieldKey）
        String pendingWithKey = "[" + item("公司名称", "company_name", "公司名称", "完全匹配", "100%", "已映射")
                + "," + item("发布日期", "publish_date", "发布时间", "AI 语义匹配", "90%", "已映射")
                + "," + item("备注", "company_name", "公司名称", "待确认", "-", "待映射") + "]";

        return Stream.of(
                Arguments.of("缺字段（少 status）", missingField, "第3条"),
                Arguments.of("多余字段（违反六字段固定结构）", extraField, "第1条"),
                Arguments.of("非严格 JSON（markdown 与解释文字）", withExplanation, "AI 响应结构校验失败"),
                Arguments.of("非 JSON 数组", notArray, "AI 响应结构校验失败"),
                Arguments.of("空响应", empty, "AI 响应结构校验失败"),
                Arguments.of("表头数量不匹配（少一条）", tooFew, "每表头一条"),
                Arguments.of("顺序与 headers 不一致", wrongOrder, "第2条"),
                Arguments.of("databseFieldKey 编造（不在 databaseFields）", fabricatedKey, "第2条"),
                Arguments.of("databseFieldKey/Value 不成对", pairMismatch, "第1条"),
                Arguments.of("matchType 越界词表", badMatchType, "第1条"),
                Arguments.of("status 越界词表（落库词表混用）", badStatus, "第1条"),
                Arguments.of("level 非字符串（数值型）", numericLevel, "第2条"),
                Arguments.of("level 缺百分号", levelNoPercent, "第2条"),
                Arguments.of("level 越界（>100%）", levelOutOfRange, "第2条"),
                Arguments.of("完全匹配但 level 非 100%", exactButLevelWrong, "第1条"),
                Arguments.of("待确认但 level 非 -", pendingButLevelWrong, "第3条"),
                Arguments.of("待确认却携带标准字段（编造）", pendingWithKey, "第3条")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("illegalResponses")
    @DisplayName("[REQ-05][AC-44] 非法 AI 响应结构校验失败，显式报错并返回明确诊断（不落库不默认）")
    void illegalResponse_shouldFailExplicitly_withDiagnosis(String caseName, String raw, String expectedFragment) {
        when(adapter.complete(anyString())).thenReturn(raw);

        assertThatThrownBy(() -> controller.mapFields(request()))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("AI 响应结构校验失败")
                .hasMessageContaining(expectedFragment);
    }

    @Test
    @DisplayName("[REQ-08][AC-44] 模型供应商不可用显式失败（plan.md#3.6 503 语义），不返回默认映射（plan.md#1.5）")
    void providerFailure_shouldPropagateExplicitly_withoutDefaultMapping() {
        when(adapter.complete(anyString()))
                .thenThrow(new RemoteServiceUnavailableException("ai-model", "模型供应商连接超时（timeout=30000ms）"));

        assertThatThrownBy(() -> controller.mapFields(request()))
                .isInstanceOf(RemoteServiceUnavailableException.class)
                .hasMessageContaining("模型供应商");
    }

    @Test
    @DisplayName("[REQ-05] 请求缺 databaseFields/headers 显式拒绝（Fail-Fast，plan.md#3.6 400 语义）")
    void invalidRequest_shouldBeRejected() {
        FieldMappingRequest emptyRequest = new FieldMappingRequest();
        assertThatThrownBy(() -> controller.mapFields(emptyRequest))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.mapFields(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
