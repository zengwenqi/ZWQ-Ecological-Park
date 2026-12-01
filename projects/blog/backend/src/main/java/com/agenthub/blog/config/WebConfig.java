package com.agenthub.blog.config;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 开发期跨域：静态站跑在 4321 端口，通过 allowedOriginPatterns 匹配本机地址。
 * 生产环境由 Nginx 同源反向代理，无需放开跨域。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;
    private final UserAuthInterceptor userAuthInterceptor;

    public WebConfig(@Value("${blog.cors.allowed-origins:http://localhost:*,http://127.0.0.1:*}") String origins,
                     UserAuthInterceptor userAuthInterceptor) {
        this.allowedOrigins = Arrays.stream(origins.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toArray(String[]::new);
        this.userAuthInterceptor = userAuthInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/blog/**")
                .allowedOriginPatterns(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(userAuthInterceptor)
                .addPathPatterns("/blog/v1/**")
                .excludePathPatterns(
                        "/blog/v1/health",
                        "/blog/v1/media/**",
                        "/blog/v1/internal/**",
                        "/blog/v1/barrage/ws");
    }
}
