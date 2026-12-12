package com.jLu.config;

// Implements: [REQ-02][AC-03] plan.md#2.6/4.3 — 网关唯一公共入口：认证=网关令牌校验（TokenValidationFilter
// 注入 X-User-* 身份头），授权=Controller 角色门（INV-15/16）。服务端不得启用 HTTP Basic/Session，
// 否则 Spring Security 默认链对所有请求 401（WWW-Authenticate: Basic），切断网关转发（2026-12-08 联调修复）。
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** 安全配置：全部放行（认证由网关令牌校验、授权由 Controller 角色门承担）。 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())   // REST API，无浏览器表单提交（跨域由网关 CORS 白名单处理）
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
