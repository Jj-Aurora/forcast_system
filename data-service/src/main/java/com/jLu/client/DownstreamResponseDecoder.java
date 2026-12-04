package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 非法响应显式转换
// 响应结构不符（解析失败/类型不符）→ DownstreamServiceException（含服务名与 requestId），
// 不吞错、不以默认值掩盖（plan.md#3.6）。
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.Response;
import feign.Util;
import feign.codec.Decoder;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.io.IOException;
import java.lang.reflect.Type;

public class DownstreamResponseDecoder implements Decoder {

    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();

    @Override
    public Object decode(Response response, Type type) throws IOException {
        if (response.body() == null) {
            return null;
        }
        byte[] bytes = Util.toByteArray(response.body().asInputStream());
        if (bytes.length == 0) {
            return null;
        }
        try {
            return mapper.readValue(bytes, mapper.constructType(type));
        } catch (IOException e) {
            throw FeignFailureTranslator.decodeError(response, e);
        }
    }
}
