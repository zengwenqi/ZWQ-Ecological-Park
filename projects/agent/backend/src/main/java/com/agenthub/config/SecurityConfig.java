package com.agenthub.config;

import com.agenthub.auth.security.JwtAuthFilter;
import com.agenthub.auth.security.RestAccessDeniedHandler;
import com.agenthub.auth.security.RestAuthenticationEntryPoint;
import com.agenthub.common.idempotency.IdempotencyFilter;
import com.agenthub.common.idempotency.IdempotencyService;
import com.agenthub.common.ratelimit.RateLimitFilter;
import com.agenthub.common.ratelimit.RateLimitService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * 无状态安全配置：JWT 过滤器负责认证，异常出口统一为契约响应。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthFilter jwtAuthFilter,
            RestAuthenticationEntryPoint authenticationEntryPoint,
            RestAccessDeniedHandler accessDeniedHandler,
            RateLimitService rateLimitService,
            IdempotencyService idempotencyService,
            AppProperties properties,
            ObjectMapper objectMapper) throws Exception {
        // 以实例方式加入安全链：Bean 形式的 Filter 会被 Servlet 容器重复注册
        RateLimitFilter rateLimitFilter = new RateLimitFilter(rateLimitService, properties, objectMapper);
        IdempotencyFilter idempotencyFilter = new IdempotencyFilter(idempotencyService, objectMapper);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(registry -> registry
                        // SSE 等异步请求在完成时会二次派发，此时 SecurityContext 已清理，放行 ASYNC/ERROR 避免误判越权
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/auth/login", "/auth/login/verify", "/auth/refresh", "/auth/register",
                                "/auth/forgot-password", "/auth/reset-password",
                                "/auth/public-key").permitAll()
                        // 统一身份登录：授权跳转、回调与 ticket 换票都发生在未登录状态
                        .requestMatchers("/auth/oidc/**").permitAll()
                        .requestMatchers("/system/health", "/system/config").permitAll()
                        .requestMatchers("/shared/**").permitAll()
                        // 头像读取对外公开，用于在线预览
                        .requestMatchers("/files/avatars/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        // 智能面回调的内部接口自行校验 X-Internal-Token
                        .requestMatchers("/internal/**").permitAll()
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(rateLimitFilter, JwtAuthFilter.class)
                .addFilterAfter(idempotencyFilter, RateLimitFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(AppProperties properties) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(properties.cors().allowedOriginPatterns());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("X-Trace-Id", "X-RateLimit-Limit",
                "X-RateLimit-Remaining", "X-RateLimit-Reset", "Retry-After", "X-Idempotent-Replay"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
