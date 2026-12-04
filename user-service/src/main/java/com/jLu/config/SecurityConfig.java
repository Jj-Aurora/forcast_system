package com.jLu.config;

import com.jLu.service.support.BCryptPasswordHasher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * SecurityConfig — 用户服务安全配置
 * Implements: [REQ-01] [AC-01] — tasks.md T048
 * 核心契约：
 * - BCryptPasswordHasher 注册 @Bean（work factor 10，安全基线）
 * - 放行白名单：/api/v1/auth/** 公开（登录/注册）
 * - CSRF 禁用（REST API，无浏览器表单提交）
 * - SessionCreationPolicy = STATELESS（令牌由 TokenStore 管理，Spring Security 不建 Session）
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** BCrypt 密码哈希器（默认 work factor 10，生产安全基线） */
    @Bean
    public BCryptPasswordHasher bCryptPasswordHasher() {
        return new BCryptPasswordHasher(10);
    }

    /** 安全过滤器链：放行登录/注册，其他路由保留后续 JWT Filter 拦截 */
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            // CSRF 禁用（令牌式鉴权，无浏览器表单提交；网关已处理跨域）
            .csrf(csrf -> csrf.disable())
            // 无状态（令牌由 TokenStore 管理）
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // 放行白名单（AuthFilter 也会二次放行；两者共同作用）
            .authorizeHttpRequests(auth -> auth
                    .antMatchers("/api/v1/auth/**").permitAll()
                    .antMatchers("/actuator/**").permitAll()
                    .antMatchers("/internal/**").permitAll()
                    // 其他路径：由 AuthFilter Servlet Filter 全权处理（Bearer token 验证）
                    .anyRequest().permitAll()
            );
        return http.build();
    }
}
