package com.agenthub.portal.config;

import com.agenthub.portal.admin.AdminAuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 本地开发跨域 + 后台登录拦截。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final PortalProperties properties;
    private final AdminAuthInterceptor adminAuthInterceptor;

    public WebConfig(PortalProperties properties, AdminAuthInterceptor adminAuthInterceptor) {
        this.properties = properties;
        this.adminAuthInterceptor = adminAuthInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (properties.cors().allowedOrigins().isEmpty()) {
            return;
        }
        registry.addMapping("/portal/v1/**")
                .allowedOriginPatterns(properties.cors().allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuthInterceptor)
                .addPathPatterns("/portal/v1/admin/**")
                .excludePathPatterns("/portal/v1/admin/auth/**");
    }
}
