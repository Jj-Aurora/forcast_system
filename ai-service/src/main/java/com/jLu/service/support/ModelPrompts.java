package com.jLu.service.support;

// Implements: [REQ-10][REQ-20] tasks.md T088 — plan.md#3.4 软数智云企业判定提示词契约
// 软数智云企业判定提示词为导入打标（enterprise_track）与目标企业归属（is_soft_data_intel_cloud）共用的固定判定提示词（plan.md#3.4），
// 单一事实来源，禁止在控制器内复制副本导致契约漂移。
public final class ModelPrompts {

    /** plan.md#3.4 软数智云企业判定提示词契约原文。 */
    public static final String ENTERPRISE_MARKING_PROMPT =
            "你是行业分类识别助手。\n"
            + "输入JSON数组：{dynamicJson}\n"
            + "字段说明：\n"
            + "- id：公司编码\n"
            + "- companyName：公司名称\n"
            + "\n"
            + "任务规则：\n"
            + "判断每家公司是否属于【企业软件、数据服务、人工智能、云计算】相关企业：符合则 aiFlag = 1，不符合则 aiFlag = 0。\n"
            + "\n"
            + "输出硬性要求：\n"
            + "1. 只返回标准JSON，不要额外解释、不要markdown、不要注释；\n"
            + "2. 返回数组内每个对象必须保留原 id、companyName，追加 aiFlag 字段；\n"
            + "3. aiFlag 类型为数字（0/1），不要字符串；\n"
            + "4. 严格JSON格式，不能有多余逗号。";

    private ModelPrompts() {
    }
}
