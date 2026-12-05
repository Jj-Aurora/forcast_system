package com.jLu.logging;

// Implements: [ARCH-ADR-04] tasks.md T408 — 日志与敏感信息检查（gateway 同构落地）
// plan.md#4.3：密码、令牌、密钥、完整 JD 不进入日志；网关生成/透传 X-Request-Id，错误响应携带同一 ID。
// gateway 无 LoggingConfig/%maskedMsg 脱敏管道（既有实现以"敏感值根本不进日志"满足规范），
// 同构检查以行为断言落地：捕获真实日志输出逐项断言敏感值不落日志 + 关键日志含服务标识、下游与请求 ID。
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import com.jLu.filter.GatewayErrorWebExceptionHandler;
import com.jLu.filter.RequestIdFilter;
import com.jLu.filter.TokenValidationFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SensitiveLogTest {

    private static final String SECRET_TOKEN = "opaque-secret-token-408";
    private static final String REQUEST_ID = "req-t408-gw-01";

    // ---------- plan.md#4.3：令牌不落网关日志（真实错误路径捕获输出断言） ----------

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：令牌不落网关日志（令牌存储不可用错误路径捕获输出断言）")
    void token_shouldNotAppearInGatewayLogOutput_onTokenStoreUnavailable() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ReactiveValueOperations<String, String> valueOps = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(Mono.error(new IllegalStateException("redis down")));
        TokenValidationFilter filter = new TokenValidationFilter(redis);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/audit/logs")
                        .header("Authorization", "Bearer " + SECRET_TOKEN)
                        .build());

        List<String> lines = capture(TokenValidationFilter.class,
                () -> filter.filter(exchange, ex -> Mono.empty()).block());

        String output = join(lines);
        assertThat(output)
                .as("令牌值不得出现在网关日志输出中（plan.md#4.3）")
                .doesNotContain(SECRET_TOKEN, "Bearer");
        assertThat(output).as("必须真实捕获到错误路径日志").contains("令牌存储不可用");
        assertThat(exchange.getResponse().getStatusCode())
                .as("令牌存储不可用显式 503，不匿名放行（plan.md#2.6）")
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    // ---------- plan.md#4.3：密码/完整 JD 不落网关日志（登录放行路径捕获输出断言） ----------

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：登录口令与完整 JD 不落网关日志（登录放行路径捕获输出断言）")
    void passwordAndFullJd_shouldNotAppearInGatewayLogOutput_onLoginPassThrough() {
        String jdTail = "JD结尾标记";
        StringBuilder jd = new StringBuilder();
        while (jd.length() < 2000) {
            jd.append("岗位职责：系统设计与开发。");
        }
        jd.append(jdTail);
        TokenValidationFilter filter = new TokenValidationFilter(mock(ReactiveStringRedisTemplate.class));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/auth/login")
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .body("username=auditor1&password=hunter2&jd=" + jd));

        List<String> lines = new ArrayList<String>();
        lines.addAll(capture(TokenValidationFilter.class,
                () -> filter.filter(exchange, ex -> Mono.empty()).block()));
        lines.addAll(capture(RequestIdFilter.class,
                () -> new RequestIdFilter().filter(exchange, ex -> Mono.empty()).block()));

        assertThat(join(lines))
                .as("登录口令与完整 JD 不得出现在网关日志输出中（plan.md#4.3）")
                .doesNotContain("hunter2", jdTail);
    }

    // ---------- plan.md#4.3：关键日志含服务标识、下游与请求 ID ----------

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：关键日志含服务标识、下游与请求 ID（网关下游失败日志）")
    void keyLog_shouldCarryServiceIdentityDownstreamAndRequestId() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/audit/logs").build());
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR,
                Route.async().id("audit").uri("lb://data-service").predicate(e -> true).build());
        exchange.getResponse().getHeaders().set("X-Request-Id", REQUEST_ID);

        List<String> lines = capture(GatewayErrorWebExceptionHandler.class,
                () -> new GatewayErrorWebExceptionHandler()
                        .handle(exchange, new ConnectException("Connection refused")).block());

        String output = join(lines);
        assertThat(output)
                .as("关键日志必须含服务标识与下游服务（plan.md#4.3）")
                .contains("service=data-service")
                .contains("下游转发失败");
        assertThat(output)
                .as("关键日志必须含请求 ID 以关联链路（plan.md#4.3）")
                .contains(REQUEST_ID);
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Request-Id"))
                .as("错误响应携带同一请求 ID（plan.md#4.3）").isEqualTo(REQUEST_ID);
    }

    // ================= helpers =================

    /** 捕获真实日志输出（消息 + 异常堆栈，落盘形态），plan.md#4.3 断言对象。 */
    private static List<String> capture(Class<?> loggerType, Runnable logging) {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger logger = context.getLogger(loggerType);
        List<String> lines = new ArrayList<String>();
        ListAppender appender = new ListAppender(lines);
        appender.setContext(context);
        appender.start();
        logger.addAppender(appender);
        // 捕获期间关闭向祖先 appender 传播，避免测试输出回显敏感样例
        boolean additive = logger.isAdditive();
        logger.setAdditive(false);
        try {
            logging.run();
        } finally {
            logger.setAdditive(additive);
            logger.detachAppender(appender);
        }
        return lines;
    }

    /** 内存日志捕获器。 */
    private static final class ListAppender extends AppenderBase<ILoggingEvent> {

        private final List<String> lines;

        private ListAppender(List<String> lines) {
            this.lines = lines;
        }

        @Override
        protected void append(ILoggingEvent event) {
            StringBuilder line = new StringBuilder(event.getFormattedMessage());
            if (event.getThrowableProxy() != null) {
                line.append(System.lineSeparator())
                        .append(ThrowableProxyUtil.asString(event.getThrowableProxy()));
            }
            lines.add(line.toString());
        }
    }

    private static String join(List<String> lines) {
        StringBuilder output = new StringBuilder();
        for (String line : lines) {
            output.append(line);
        }
        return output.toString();
    }
}
