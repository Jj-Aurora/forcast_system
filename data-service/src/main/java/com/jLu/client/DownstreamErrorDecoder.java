package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 远程调用故障显式转换
// 下游非 2xx 响应 → DownstreamServiceException/RemoteServiceUnavailableException（含服务名与 requestId），
// 不吞错、不返回语义不明的 null（plan.md#3.6 状态码与异常响应）。
import feign.Response;
import feign.codec.ErrorDecoder;

public class DownstreamErrorDecoder implements ErrorDecoder {

    @Override
    public Exception decode(String methodKey, Response response) {
        return FeignFailureTranslator.httpError(methodKey, response);
    }
}
