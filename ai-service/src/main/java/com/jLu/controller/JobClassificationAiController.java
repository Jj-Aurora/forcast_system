package com.jLu.controller;

// Implements: [REQ-20] tasks.md T086 — plan.md#3.4 岗位分类提示词契约、AI 协同岗位判定提示词契约、软数智云企业判定提示词契约
// 端点：POST /internal/ai/job-classifications（plan.md#3.3 内部 API：岗位族、AI协同、软数智云标记）
// 三次模型调用分别使用三份提示词，{dynamicJson} 按契约装配：岗位族/AI 协同=元素 {id, jobName, jd, skills} 数组，
// 软数智云=元素 {id, companyName} 数组；结果按 index 合并（实现口径，tasks.md T086 备注）。
// 提示词原文见 plan.md#3.4 契约，运行期唯一来源 = Nacos 配置中心（tasks.md T150，plan.md#3.4 提示词存储）：
// ai.prompts.jobClassification / ai.prompts.aiCollaboration / ai.prompts.enterpriseMarking（软数智云判定与目标企业归属共用）。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）；网络失败不得默认其他岗位/不默认 0（plan.md#1.5）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.config.AiPromptProperties;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.ArrayList;
import java.util.List;

@RestController
public class JobClassificationAiController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final AiPromptProperties prompts;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public JobClassificationAiController(ModelProviderAdapter adapter, AiPromptProperties prompts) {
        this.adapter = adapter;
        this.prompts = prompts;
    }

    /** 岗位分类与标记：三次模型调用（岗位族归类/AI 协同判定/软数智云企业判定）并按 index 合并（plan.md#3.4）。 */
    @PostMapping("/internal/ai/job-classifications")
    public JobClassificationResult classifyJobs(@Valid @RequestBody JobClassificationRequest request) {
        if (request == null || request.getJobs() == null || request.getJobs().isEmpty()) {
            throw new IllegalArgumentException("jobs 为必填（plan.md#3.4 岗位分类提示词契约）");
        }
        if (request.getCompanies() == null || request.getCompanies().isEmpty()) {
            throw new IllegalArgumentException("companies 为必填（plan.md#3.4 软数智云企业判定提示词契约）");
        }
        for (AiJobInput job : request.getJobs()) {
            if (job == null || job.getId() == null || job.getJobName() == null || job.getJd() == null) {
                throw new IllegalArgumentException("岗位 id/jobName/jd 为必填（plan.md#3.4 岗位分类提示词契约）");
            }
        }
        for (CompanyInput company : request.getCompanies()) {
            if (company == null || company.getId() == null || company.getCompanyName() == null) {
                throw new IllegalArgumentException("企业 id/companyName 为必填（plan.md#3.4 软数智云企业判定提示词契约）");
            }
        }
        List<AiJobInput> jobs = request.getJobs();
        String jobsJson = writeJson(jobs);
        List<String> jobFamilies = validator.validateJobFamilies(
                adapter.complete(prompts.getJobClassification().replace("{dynamicJson}", jobsJson)), jobs);
        List<Integer> aiCollaborativeFlags = validator.validateAiCollaborativeFlags(
                adapter.complete(prompts.getAiCollaboration().replace("{dynamicJson}", jobsJson)), jobs);
        List<MarkedCompany> companies = validator.validateAiFlags(
                adapter.complete(prompts.getEnterpriseMarking().replace("{dynamicJson}", writeJson(request.getCompanies()))),
                request.getCompanies());

        List<ClassifiedJob> classifiedJobs = new ArrayList<ClassifiedJob>();
        for (int i = 0; i < jobs.size(); i++) {
            ClassifiedJob item = new ClassifiedJob();
            item.setId(jobs.get(i).getId());
            item.setJobName(jobs.get(i).getJobName());
            item.setJobFamily(jobFamilies.get(i));
            item.setAiCollaborativeFlag(aiCollaborativeFlags.get(i));
            classifiedJobs.add(item);
        }
        JobClassificationResult result = new JobClassificationResult();
        result.setJobs(classifiedJobs);
        result.setCompanies(companies);
        return result;
    }

    private static String writeJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("dynamicJson 序列化失败", ex);
        }
    }
}
