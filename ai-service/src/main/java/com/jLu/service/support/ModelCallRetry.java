package com.jLu.service.support;

// 实现口径（2026-12-09）：模型输出非确定性——mimo-v2.6-pro 推理模型在 temperature=0 下仍概率性输出非严格 JSON
// （实测约 27%），单靠任务级重试无法收敛（一次 run 需连续百余次合法输出）。
// complete + 结构校验视为一次模型调用：校验失败（DownstreamServiceException，含供应商 502 与结构校验失败）有界重试，
// 每次失败显式记 WARN 日志（AI 环节失败如实记录不掩盖，用户裁决）；重试穷尽后抛出最后一次异常，不吞错不返回默认值
// （plan.md#4.1、plan.md#1.5、constitution.md#6）。
// 供应商 503/超时（RemoteServiceUnavailableException）不在调用内重试：单次超时按失败处理并允许任务级重试（ADR-04/AC-50）。
import com.jLu.exception.DownstreamServiceException;
import com.jLu.service.ModelProviderAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Function;

public final class ModelCallRetry {

    private static final Logger log = LoggerFactory.getLogger(ModelCallRetry.class);

    /** 单次模型调用（含结构校验）最大尝试次数；穷尽后显式失败，交由任务级重试（ADR-04/AC-50）。 */
    static final int MAX_ATTEMPTS = 5;

    private ModelCallRetry() {
    }

    /** complete + 校验作为一次调用执行：结构校验/供应商 502 失败有界重试，成功即返回，穷尽后抛最后一次异常。 */
    public static <T> T callWithRetry(ModelProviderAdapter adapter, String prompt, String operation,
                                      Function<String, T> validate) {
        DownstreamServiceException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return validate.apply(adapter.complete(prompt));
            } catch (DownstreamServiceException ex) {
                last = ex;
                log.warn("模型调用结果非法，有界重试 operation={} attempt={}/{} cause={}",
                        operation, attempt, MAX_ATTEMPTS, ex.getMessage());
            }
        }
        log.error("模型调用重试穷尽仍失败 operation={} attempts={}", operation, MAX_ATTEMPTS);
        throw last;
    }
}
