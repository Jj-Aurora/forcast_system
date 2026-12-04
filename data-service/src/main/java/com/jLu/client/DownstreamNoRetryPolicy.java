package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 "非幂等 POST 不自动盲目重试"
// Retryer=NO_RETRY 的显式等价物：任何远程失败（连接失败/读取超时）立即抛出类型化异常，
// 绝不自动重试，避免重复导入或重复审批；幂等 GET 同样不自动重试，如需重试由调用方显式发起。
import feign.RetryableException;
import feign.Retryer;

public class DownstreamNoRetryPolicy implements Retryer {

    @Override
    public void continueOrPropagate(RetryableException e) {
        throw FeignFailureTranslator.transportError(e);
    }

    @Override
    public Retryer clone() {
        return this;
    }
}
