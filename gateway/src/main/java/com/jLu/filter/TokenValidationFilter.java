package com.jLu.filter;

// Implements: [REQ-02] tasks.md T013/T014 — plan.md#2.6 身份上下文契约（剥离外部身份头、
// 注入验证后的用户/角色/范围）、plan.md#ADR-03 网关直读 Redis 令牌（键 user:token:<sha256hex>，
// 值 JSON，仅存摘要）；令牌无效 401 / Redis 不可用 503 明确策略（plan.md#3.6 稳定错误码），
// 不匿名放行、无每请求 introspection（plan.md#4.4 认证安全）。
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jLu.config.RedisConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** 令牌校验过滤器：直读 Redis 校验不透明令牌，重建可信身份上下文后放行（plan.md#2.6）。 */
@Component
public class TokenValidationFilter implements GlobalFilter, Ordered {

    /** 登录路径无需令牌（plan.md#3.3 /auth/login）；OPTIONS 预检不携带 Authorization，放行以支撑 CORS 白名单（plan.md#4.4）。 */
    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String BEARER_PREFIX = "Bearer ";
    static final String USER_ID_HEADER = "X-User-Id";
    static final String USER_ROLES_HEADER = "X-User-Roles";
    static final String USER_SCOPE_HEADER = "X-User-Scope";
    /** 令牌存储读取固定超时（plan.md#4.1 远程调用故障：令牌校验（Redis）设置连接/读取超时）。 */
    private static final Duration REDIS_READ_TIMEOUT = Duration.ofSeconds(2);

    private static final Logger log = LoggerFactory.getLogger(TokenValidationFilter.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ReactiveStringRedisTemplate redis;

    public TokenValidationFilter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        // plan.md#2.6：外部传入的身份头一律剥离，仅注入网关验证后的用户/角色/范围
        ServerWebExchange sanitized = exchange.mutate()
                .request(exchange.getRequest().mutate()
                        .headers(headers -> {
                            headers.remove(USER_ID_HEADER);
                            headers.remove(USER_ROLES_HEADER);
                            headers.remove(USER_SCOPE_HEADER);
                        })
                        .build())
                .build();
        if (isPublicRequest(sanitized)) {
            return chain.filter(sanitized);
        }
        String token = resolveToken(sanitized.getRequest());
        if (token == null) {
            return reject(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "未登录或令牌失效");
        }
        return verify(token)
                .flatMap(identity -> chain.filter(withIdentity(sanitized, identity)))
                .onErrorResume(TokenVerificationException.class,
                        e -> reject(exchange, e.status, e.code, e.getMessage()));
    }

    /** 直读 Redis 令牌存储校验（plan.md#ADR-03）：无会话=令牌失效 401；存储不可用=503 明确策略，不回退调用用户服务。 */
    private Mono<Identity> verify(String token) {
        return redis.opsForValue().get(RedisConfig.TOKEN_KEY_PREFIX + sha256Hex(token))
                .timeout(REDIS_READ_TIMEOUT)
                .switchIfEmpty(Mono.error(new TokenVerificationException(
                        HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "未登录或令牌失效")))
                .map(json -> {
                    try {
                        return Identity.parse(json);
                    } catch (IllegalArgumentException e) {
                        // 会话数据不可解析=校验失败，显式拒绝，不得匿名放行（INV-05、plan.md#4.4 认证安全）
                        throw new TokenVerificationException(
                                HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "未登录或令牌失效", e);
                    }
                })
                .onErrorResume(e -> {
                    if (e instanceof TokenVerificationException) {
                        return Mono.error(e);
                    }
                    log.warn("令牌存储不可用，显式拒绝请求（plan.md#2.6）：{}", e.toString());
                    return Mono.error(new TokenVerificationException(
                            HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "令牌存储不可用", e));
                });
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        return ApiErrors.write(exchange, status, code, message);
    }

    private static ServerWebExchange withIdentity(ServerWebExchange exchange, Identity identity) {
        return exchange.mutate()
                .request(exchange.getRequest().mutate()
                        .headers(headers -> {
                            headers.set(USER_ID_HEADER, identity.userId);
                            headers.set(USER_ROLES_HEADER, identity.roles);
                            headers.set(USER_SCOPE_HEADER, identity.scope);
                        })
                        .build())
                .build();
    }

    private static boolean isPublicRequest(ServerWebExchange exchange) {
        return "OPTIONS".equals(exchange.getRequest().getMethodValue())
                || LOGIN_PATH.equals(exchange.getRequest().getPath().value());
    }

    private static String resolveToken(ServerHttpRequest request) {
        String authorization = request.getHeaders().getFirst("Authorization");
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    /** plan.md#2.6 身份上下文契约：摘要 = 令牌原文 UTF-8 字节的 SHA-256 十六进制小写。 */
    private static String sha256Hex(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest(token.getBytes(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("令牌摘要计算失败", e);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 3;
    }

    /** plan.md#2.6 身份上下文契约：Redis 值 JSON {"userId":…,"roles":[…],"scope":"…"}。 */
    private static final class Identity {

        private final String userId;
        private final String roles;
        private final String scope;

        private Identity(String userId, String roles, String scope) {
            this.userId = userId;
            this.roles = roles;
            this.scope = scope;
        }

        private static Identity parse(String json) {
            JsonNode node;
            try {
                node = JSON.readTree(json);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("会话 JSON 解析失败", e);
            }
            if (!node.path("userId").isIntegralNumber()
                    || !node.path("roles").isArray()
                    || !node.path("scope").isTextual()) {
                throw new IllegalArgumentException("会话 JSON 不符合 plan.md#2.6 身份上下文契约");
            }
            List<String> roles = new ArrayList<>();
            for (JsonNode role : node.get("roles")) {
                if (!role.isTextual()) {
                    throw new IllegalArgumentException("会话 JSON roles 元素必须为字符串");
                }
                roles.add(role.asText());
            }
            return new Identity(node.get("userId").asText(), String.join(",", roles), node.get("scope").asText());
        }
    }

    /** 令牌校验失败的显式载体：携带目标状态码与稳定错误码（plan.md#3.6）。 */
    private static final class TokenVerificationException extends RuntimeException {

        private final HttpStatus status;
        private final String code;

        private TokenVerificationException(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        private TokenVerificationException(HttpStatus status, String code, String message, Throwable cause) {
            super(message, cause);
            this.status = status;
            this.code = code;
        }
    }
}
