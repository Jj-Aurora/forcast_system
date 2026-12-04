package com.jLu.logging;

// Implements: [ARCH-ADR-04] tasks.md T005 — plan.md#4.3 请求 ID 写入 MDC、
// 密码/令牌/密钥不落日志、完整 JD 不整段落盘。
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.jLu.config.LoggingConfig;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLoggingTest {

    private static final String HEADER = "X-Request-Id";

    // ---------- plan.md#4.3：密码/令牌/密钥不落日志 ----------

    @Test
    void passwordTokenSecret_shouldBeMasked_inLoggedMessage() {
        String logged = convert("登录成功 password=hunter2 token=abc-123 apiKey=k-9 secret=S3CR3T");

        assertThat(logged)
                .doesNotContain("hunter2", "abc-123", "k-9", "S3CR3T")
                .contains("password=***", "token=***", "apiKey=***", "secret=***");
    }

    @Test
    void jsonStyleSecret_shouldBeMasked_inLoggedMessage() {
        String logged = convert("{\"password\":\"hunter2\",\"companyName\":\"微步在线\"}");

        assertThat(logged)
                .doesNotContain("hunter2")
                .contains("微步在线")
                .contains("password");
    }

    @Test
    void bearerToken_shouldBeMasked_inLoggedMessage() {
        String logged = convert("authorization: Bearer eyJhbGciOi.secret");

        assertThat(logged).doesNotContain("eyJhbGciOi.secret").contains("***");
    }

    // ---------- plan.md#4.3：完整 JD 不落日志（超长文本截断） ----------

    @Test
    void fullJd_shouldNotAppearInLog_whenMessageTooLong() {
        StringBuilder jd = new StringBuilder("岗位职责：参与项目开发。");
        while (jd.length() < 4000) {
            jd.append("负责系统设计、编码与测试。");
        }
        String tailMarker = "JD结尾标记";
        jd.append(tailMarker);

        String logged = convert(jd.toString());

        assertThat(logged)
                .as("完整 JD 不得整段落日志（plan.md#4.3）")
                .doesNotContain(tailMarker)
                .contains("truncated");
    }

    @Test
    void normalMessage_shouldNotBeModified() {
        String message = "导入任务 taskCode=T001 状态变更";
        assertThat(convert(message)).isEqualTo(message);
    }

    // ---------- plan.md#4.3：requestId 写入 MDC 并随响应透传 ----------

    @Test
    void requestId_shouldBeWrittenToMdcAndResponse_thenCleared() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.addHeader(HEADER, "test-req-0011");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(javax.servlet.ServletRequest req, javax.servlet.ServletResponse res)
                    throws IOException, javax.servlet.ServletException {
                assertThat(MDC.get("requestId")).as("请求处理期间 MDC 必须携带 requestId").isEqualTo("test-req-0011");
                super.doFilter(req, res);
            }
        };

        new LoggingConfig.RequestIdMdcFilter().doFilter(request, response, chain);

        assertThat(response.getHeader(HEADER)).isEqualTo("test-req-0011");
        assertThat(MDC.get("requestId")).as("请求结束后 MDC 必须清理").isNull();
    }

    @Test
    void requestId_shouldBeGenerated_whenHeaderMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        new LoggingConfig.RequestIdMdcFilter().doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(HEADER))
                .as("缺失请求头时必须生成可追踪 requestId").isNotBlank();
    }

    // ---------- 日志配置接线契约：logback-spring.xml 使用 %maskedMsg 与 %X{requestId} ----------

    @Test
    void logbackPattern_shouldUseMaskedMessageConverterAndRequestIdMdc() throws Exception {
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

    private static String convert(String message) {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(RequestLoggingTest.class);
        LoggingEvent event = new LoggingEvent(
                RequestLoggingTest.class.getName(), logger, Level.INFO, message, null, null);
        return new LoggingConfig.MaskingMessageConverter().convert(event);
    }
}
