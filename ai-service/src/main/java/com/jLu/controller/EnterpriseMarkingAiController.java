package com.jLu.controller;

// Implements: [REQ-10][INV-04] tasks.md T088 — plan.md#3.4 软数智云企业判定提示词契约
// 端点：POST /internal/ai/enterprise-markings（plan.md 未定路径，实现口径自裁，tasks.md T088 备注）
// 目标企业软数智云判定：{dynamicJson} 以元素 {id, companyName} 数组替换，使用共用企业判定提示词
// （ai.prompts.enterpriseMarking，唯一来源=Nacos 配置中心，与导入打标共用，tasks.md T150、plan.md#3.4 提示词存储）。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）；判定失败保持未判定（NULL）并显式诊断（plan.md#1.5），
// 响应层无修正入口（spec.md#INV-04）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.config.AiPromptProperties;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.EnterpriseMarkingRequest;
import com.jLu.dto.MarkedCompany;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelCallRetry;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.List;

@RestController
public class EnterpriseMarkingAiController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final AiPromptProperties prompts;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public EnterpriseMarkingAiController(ModelProviderAdapter adapter, AiPromptProperties prompts) {
        this.adapter = adapter;
        this.prompts = prompts;
    }

    /** 目标企业软数智云判定：组装 {dynamicJson} 调用模型并校验数字型 aiFlag（plan.md#3.4）。 */
    @PostMapping("/internal/ai/enterprise-markings")
    public List<MarkedCompany> markEnterprises(@Valid @RequestBody EnterpriseMarkingRequest request) {
        if (request == null || request.getCompanies() == null || request.getCompanies().isEmpty()) {
            throw new IllegalArgumentException("companies 为必填（plan.md#3.4 软数智云企业判定提示词契约）");
        }
        for (CompanyInput company : request.getCompanies()) {
            if (company == null || company.getId() == null || company.getCompanyName() == null) {
                throw new IllegalArgumentException("企业 id/companyName 为必填（plan.md#3.4 软数智云企业判定提示词契约）");
            }
        }
        String prompt = prompts.getEnterpriseMarking().replace("{dynamicJson}", writeJson(request.getCompanies()));
        return ModelCallRetry.callWithRetry(adapter, prompt, "enterprise-markings",
                rawResponse -> validator.validateAiFlags(rawResponse, request.getCompanies()));
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("dynamicJson 序列化失败", ex);
        }
    }
}
