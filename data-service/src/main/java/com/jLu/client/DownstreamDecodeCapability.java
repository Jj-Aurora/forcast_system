package com.jLu.client;

// Implements: [ARCH-ADR-04] [AC-10] tasks.md T146 — plan.md#4.1 非法响应显式转换
// feign 编解码层会把解码异常统一包成 feign.codec.DecodeException（其 cause 为类型化异常）；
// 本能力在调用边界还原 DownstreamServiceException/RemoteServiceUnavailableException 语义，
// 保证调用方拿到的异常类型与服务名/requestId 诊断上下文完整（plan.md#4.1/4.3），不吞错不降级。
import feign.Capability;
import feign.InvocationHandlerFactory;
import feign.Target;
import feign.codec.DecodeException;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.Map;

public class DownstreamDecodeCapability implements Capability {

    @Override
    public InvocationHandlerFactory enrich(InvocationHandlerFactory invocationHandlerFactory) {
        return new InvocationHandlerFactory() {
            @Override
            public InvocationHandler create(Target target, Map<Method, MethodHandler> dispatch) {
                final InvocationHandler delegate = invocationHandlerFactory.create(target, dispatch);
                return new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        try {
                            return delegate.invoke(proxy, method, args);
                        } catch (DecodeException e) {
                            // 解码失败的类型化语义（DownstreamServiceException）优先暴露，不吞掉原始诊断
                            if (e.getCause() instanceof RuntimeException) {
                                throw (RuntimeException) e.getCause();
                            }
                            throw e;
                        }
                    }
                };
            }
        };
    }
}
