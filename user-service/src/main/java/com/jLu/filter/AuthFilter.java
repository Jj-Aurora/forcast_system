package com.jLu.filter;

import com.jLu.service.support.TokenStore;
import com.jLu.service.support.TokenStore.Session;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;

/**
 * AuthFilter — TokenStore 不透明令牌验证过滤器
 * Implements: [REQ-01/AC-01] — tasks.md T048
 * 核心契约：
 * - Bearer token 解析 → TokenStore.verify() → 无效/过期返回 401
 * - 放行白名单：/api/v1/auth/**（登录/注册）、/actuator/**、/internal/**
 * - 通过后把 Session 塞入 request attributes（userId / roles）
 */
@Component
public class AuthFilter extends OncePerRequestFilter {

    private final TokenStore tokenStore;

    /** 放行白名单（ant pattern） */
    private static final Set<String> PUBLIC_PATTERNS;
    static {
        Set<String> s = new java.util.HashSet<>();
        s.add("/api/v1/auth/**");
        s.add("/actuator/**");
        s.add("/internal/**");
        PUBLIC_PATTERNS = java.util.Collections.unmodifiableSet(s);
    }

    public AuthFilter(TokenStore tokenStore) {
        this.tokenStore = tokenStore;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String requestURI = request.getRequestURI();

        // 放行白名单
        if (isPublic(requestURI)) {
            filterChain.doFilter(request, response);
            return;
        }

        // 解析 Authorization header
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"未登录或登录已过期\"}");
            return;
        }
        String token = authHeader.substring(7).trim();

        // TokenStore 验证
        Session session = tokenStore.verify(token);
        if (session == null) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"令牌无效或已过期\"}");
            return;
        }

        // 塞入 request attributes（供后续 Controller 消费）
        request.setAttribute("currentUserId", Long.parseLong(session.userId()));
        request.setAttribute("currentUserRoles", session.roles());

        filterChain.doFilter(request, response);
    }

    private boolean isPublic(String uri) {
        for (String pattern : PUBLIC_PATTERNS) {
            if (match(pattern, uri)) return true;
        }
        return false;
    }

    /** 极简 ant 风格 /** 匹配 */
    private boolean match(String pattern, String uri) {
        String normalizedPattern = pattern.endsWith("/**") ? pattern.substring(0, pattern.length() - 3) : pattern;
        if (pattern.endsWith("/**")) {
            return uri.equals(normalizedPattern) || uri.startsWith(normalizedPattern + "/");
        }
        return uri.equals(pattern);
    }
}
