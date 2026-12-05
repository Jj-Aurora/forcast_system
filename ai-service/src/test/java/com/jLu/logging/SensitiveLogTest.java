package com.jLu.logging;

// Implements: [ARCH-ADR-04] tasks.md T408 — 日志与敏感信息检查（ai-service 同构副本，主测试在 user-service）
// plan.md#4.3：关键日志包含服务名、任务/对象 ID、操作者、下游服务和耗时；
//              密码、令牌、密钥、完整 JD 不进入日志；所有服务写入 MDC requestId。
// 落地：捕获日志输出（经生产 LoggingConfig.MaskingMessageConverter 渲染的日志行）逐项断言脱敏。
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.jLu.config.LoggingConfig;
import com.jLu.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveLogTest {

    /** 与 application.yml spring.application.name 同值（plan.md#3.5 service）。 */
    private static final String SERVICE = "ai-service";

    @AfterEach
    void clearMdc() {
        MDC.remove(LoggingConfig.REQUEST_ID_MDC_KEY);
    }

    // ---------- plan.md#4.3：密码/令牌/密钥不落日志（捕获日志输出逐项断言脱敏） ----------

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：密码/令牌/密钥/API Key 逐项不落日志（捕获输出断言脱敏）")
    void passwordTokenSecretAndApiKey_eachItemMasked_notInCapturedLogOutput() {
        List<String> lines = capture(SensitiveLogTest.class, () ->
            LoggerFactory.getLogger(SensitiveLogTest.class)
                .info("登录成功 password=hunter2 token=abc-123 secret=S3CR3T apiKey=k-9"));

        String output = join(lines);
        assertThat(output)
                .as("密码/令牌/密钥值逐项不得出现在日志输出中（plan.md#4.3）")
                .doesNotContain("hunter2", "abc-123", "S3CR3T", "k-9")
                .contains("password=***", "token=***", "secret=***", "apiKey=***");
    }

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：Bearer 令牌与 JSON 风格密码不落日志")
    void bearerTokenAndJsonPassword_masked_notInCapturedLogOutput() {
        List<String> lines = capture(SensitiveLogTest.class, () ->
            LoggerFactory.getLogger(SensitiveLogTest.class)
                .info("{\"password\":\"hunter2\",\"token\":\"tok-9\"} authorization: Bearer eyJhbGciOi.fake"));

        String output = join(lines);
        assertThat(output)
                .doesNotContain("hunter2", "tok-9", "eyJhbGciOi.fake")
                .contains("***");
    }

    // ---------- plan.md#4.3：完整 JD 不落日志（超长文本截断） ----------

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：完整 JD 不整段落日志（截断，尾部不落盘）")
    void fullJd_shouldNotLandInCapturedLogOutput_truncated() {
        StringBuilder jd = new StringBuilder("岗位职责：参与项目开发。");
        while (jd.length() < 4000) {
            jd.append("负责系统设计、编码与测试。");
        }
        String tailMarker = "JD结尾标记";
        jd.append(tailMarker);

        List<String> lines = capture(SensitiveLogTest.class, () ->
            LoggerFactory.getLogger(SensitiveLogTest.class).info(jd.toString()));

        assertThat(join(lines))
                .as("完整 JD 不得整段落日志（plan.md#4.3）")
                .doesNotContain(tailMarker)
                .contains("truncated");
    }

    // ---------- plan.md#4.3：关键日志含服务名、对象 ID、操作者、下游与耗时 ----------

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：关键日志含服务名、对象 ID、操作者、下游与耗时，脱敏不破坏诊断字段")
    void keyLog_shouldCarryServiceObjectIdOperatorDownstreamAndDuration() {
        MDC.put(LoggingConfig.REQUEST_ID_MDC_KEY, "req-t408-001");
        List<String> lines = capture(SensitiveLogTest.class, () ->
            LoggerFactory.getLogger(SensitiveLogTest.class)
                .info("审计汇总完成 service=" + SERVICE
                        + " objectId=10086 operator=auditor1 downstream=data-service costMs=35"));

        String output = join(lines);
        assertThat(output)
                .as("关键日志五要素必须完整保留（plan.md#4.3）")
                .contains("service=" + SERVICE)
                .contains("objectId=10086")
                .contains("operator=auditor1")
                .contains("downstream=data-service")
                .contains("costMs=35");
        assertThat(output)
                .as("关键日志必须携带请求 ID 以关联链路（plan.md#4.3）")
                .contains("[req-t408-001]");
    }

    @Test
    @DisplayName("[ARCH-ADR-04] plan.md#4.3：生产关键日志携带服务标识与请求 ID（GlobalExceptionHandler 失败诊断日志）")
    void productionKeyLog_shouldCarryServiceNameAndRequestId() {
        MDC.put(LoggingConfig.REQUEST_ID_MDC_KEY, "req-t408-002");
        GlobalExceptionHandler handler = new GlobalExceptionHandler(SERVICE);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/ai/skill-extractions");

        List<String> lines = capture(GlobalExceptionHandler.class,
            () -> handler.handleUnexpected(new IllegalStateException("boom"), request));

        String output = join(lines);
        assertThat(output)
                .as("生产关键日志必须含服务标识（plan.md#4.3）")
                .contains("service=" + SERVICE)
                .contains("path=/internal/ai/skill-extractions");
        assertThat(output)
                .as("生产关键日志必须含请求 ID（plan.md#4.3）")
                .contains("req-t408-002");
    }

    // ---------- 日志配置接线契约：logback-spring.xml 使用 %maskedMsg 与 %X{requestId} ----------

    @Test
    @DisplayName("[ARCH-ADR-04] logback-spring.xml 必须以 %maskedMsg 脱敏并输出 %X{requestId}")
    void logbackPattern_shouldUseMaskedMessageConverterAndRequestIdMdc() throws IOException {
        String logbackConfig;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("logback-spring.xml")) {
            assertThat(in).as("logback-spring.xml 必须存在于服务资源目录（tasks.md T006）").isNotNull();
            logbackConfig = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A").next();
        }

        assertThat(logbackConfig)
                .contains("conversionWord=\"maskedMsg\"")
                .contains("com.jLu.config.LoggingConfig$MaskingMessageConverter")
                .contains("%maskedMsg")
                .contains("%X{requestId}");
    }

    // ================= helpers =================

    /**
     * 捕获日志输出：以生产脱敏转换器（%maskedMsg）与 requestId 模式渲染真实日志事件，
     * 返回落盘形态的日志行（plan.md#4.3 断言对象）。
     */
    private static List<String> capture(Class<?> loggerType, Runnable logging) {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger logger = context.getLogger(loggerType);
        List<String> lines = new ArrayList<String>();
        PatternLayout layout = new PatternLayout();
        layout.setContext(context);
        layout.getInstanceConverterMap().put(LoggingConfig.MASKED_MESSAGE_PATTERN_WORD,
                LoggingConfig.MaskingMessageConverter.class.getName());
        layout.setPattern("%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%X{requestId}] %maskedMsg%n");
        layout.start();
        ListAppender appender = new ListAppender(lines, layout);
        appender.setContext(context);
        appender.start();
        logger.addAppender(appender);
        // 捕获期间关闭向祖先 appender 传播：测试 JVM 默认控制台无脱敏管道，敏感样例不得回显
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

    /** 内存日志捕获器（渲染为落盘形态日志行）。 */
    private static final class ListAppender extends AppenderBase<ILoggingEvent> {

        private final List<String> lines;
        private final PatternLayout layout;

        private ListAppender(List<String> lines, PatternLayout layout) {
            this.lines = lines;
            this.layout = layout;
        }

        @Override
        protected void append(ILoggingEvent event) {
            lines.add(layout.doLayout(event));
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
