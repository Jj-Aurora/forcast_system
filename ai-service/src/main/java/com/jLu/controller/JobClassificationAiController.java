package com.jLu.controller;

// Implements: [REQ-20] tasks.md T086 — plan.md#3.4 岗位分类提示词契约、AI 协同岗位判定提示词契约、软数智云企业判定提示词契约
// 端点：POST /internal/ai/job-classifications（plan.md#3.3 内部 API：岗位族、AI协同、软数智云标记）
// 三次模型调用分别使用三份固定提示词，{dynamicJson} 按契约装配：岗位族/AI 协同=元素 {id, jobName, jd, skills} 数组，
// 软数智云=元素 {id, companyName} 数组；结果按 index 合并（实现口径，tasks.md T086 备注）。
// AI 服务不保存业务数据、不提供默认标签（plan.md#2.1）；网络失败不得默认其他岗位/不默认 0（plan.md#1.5）。
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.dto.AiJobInput;
import com.jLu.dto.ClassifiedJob;
import com.jLu.dto.CompanyInput;
import com.jLu.dto.JobClassificationRequest;
import com.jLu.dto.JobClassificationResult;
import com.jLu.dto.MarkedCompany;
import com.jLu.service.ModelProviderAdapter;
import com.jLu.service.support.ModelPrompts;
import com.jLu.service.support.ModelResponseValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.ArrayList;
import java.util.List;

@RestController
public class JobClassificationAiController {

    /** plan.md#3.4 岗位分类提示词契约原文。 */
    private static final String JOB_CLASSIFICATION_PROMPT =
            "你是岗位职责分类助手。\n"
            + "输入JSON数组：{dynamicJson}\n"
            + "字段说明：\n"
            + "- id：岗位编码\n"
            + "- jobName：岗位名称\n"
            + "- jd：岗位详情\n"
            + "- skills：岗位已经映射的标准技能标签，仅供参考\n"
            + "\n"
            + "任务规则：\n"
            + "把每条岗位归入四类岗位族之一，取值只能是：软件研发、数据与 AI、测试运维、其他岗位。\n"
            + "1. 软件研发：后端、前端、移动端等开发类岗位；\n"
            + "2. 数据与 AI：算法、大模型、数据开发、数据分析、AI应用开发等岗位；\n"
            + "3. 测试运维：测试、DevOps、运维、服务器或云运维等岗位；\n"
            + "4. 其他岗位：不属于前三类的岗位。以岗位主要职责为准，确实归不进前三类才归其他岗位。\n"
            + "\n"
            + "输出硬性要求：\n"
            + "1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；\n"
            + "2. 返回数组内每个对象必须保留原 id、jobName，追加 jobFamily 字段；\n"
            + "3. jobFamily 类型为字符串，取值只能是：软件研发、数据与 AI、测试运维、其他岗位；\n"
            + "4. 严格JSON格式，不能有多余逗号。";

    /** plan.md#3.4 AI 协同岗位判定提示词契约原文。 */
    private static final String AI_COLLABORATION_PROMPT =
            "你是岗位语义识别助手。\n"
            + "输入JSON数组：{dynamicJson}\n"
            + "字段说明：\n"
            + "- id：岗位编码\n"
            + "- jobName：岗位名称\n"
            + "- jd：岗位详情\n"
            + "- skills：岗位已经映射的标准技能标签，判断的时候可以拿来做参考\n"
            + "\n"
            + "任务规则：\n"
            + "判断每条岗位算不算【AI 协同岗位】——干活过程中要用到 AI 工具或者 AI 辅助能力的岗位。口径先讲明白：\n"
            + "1. AI 协同岗位不等于 AI 算法研发岗。大模型、算法这类研发岗肯定算，但开发、测试、运维、数据这些岗位一样可能算，关键是工作里到底用不用得上 AI；\n"
            + "2. 算的典型情况：写代码要用 Copilot、Cursor 这类 AI 编程助手；做大模型应用、智能体、RAG 相关开发；用 AI 生成测试用例、做数据分析、写文案这类提效的活；搞提示词工程；\n"
            + "3. 不算的情况：只是公司做的生意跟 AI 沾边，或者 JD 里顺嘴带一句\"了解人工智能\"，但岗位本身干活根本用不到 AI 的；\n"
            + "4. 别看到一两个关键词就下结论，重点看 JD 的主要职责到底在说什么。JD 没写几句话、实在判断不出来的，按 0 算。\n"
            + "\n"
            + "符合 aiCollaborativeFlag = 1，不符合 aiCollaborativeFlag = 0。\n"
            + "\n"
            + "输出硬性要求：\n"
            + "1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；\n"
            + "2. 返回数组内每个对象必须保留原 id、jobName，追加 aiCollaborativeFlag 字段；\n"
            + "3. aiCollaborativeFlag 类型为数字（0/1），不要字符串；\n"
            + "4. 严格JSON格式，不能有多余逗号。";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelProviderAdapter adapter;
    private final ModelResponseValidator validator = new ModelResponseValidator();

    public JobClassificationAiController(ModelProviderAdapter adapter) {
        this.adapter = adapter;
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
                adapter.complete(JOB_CLASSIFICATION_PROMPT.replace("{dynamicJson}", jobsJson)), jobs);
        List<Integer> aiCollaborativeFlags = validator.validateAiCollaborativeFlags(
                adapter.complete(AI_COLLABORATION_PROMPT.replace("{dynamicJson}", jobsJson)), jobs);
        List<MarkedCompany> companies = validator.validateAiFlags(
                adapter.complete(ModelPrompts.ENTERPRISE_MARKING_PROMPT.replace("{dynamicJson}", writeJson(request.getCompanies()))),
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
