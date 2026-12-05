package com.zhaokx.personalkb.common.web;

import com.zhaokx.personalkb.common.config.CorsProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import jakarta.servlet.Filter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 过滤器注册与顺序：请求 ID → 安全响应头 → 限流 → 跨站写校验。
 * 限流与跨站校验只挂在 /api/*；CORS 默认关闭，配置了允许来源才开启。
 */
@Configuration
public class WebFilterConfig {

    public static final int ORDER_REQUEST_ID = Ordered.HIGHEST_PRECEDENCE;
    public static final int ORDER_SECURITY_HEADERS = Ordered.HIGHEST_PRECEDENCE + 100;
    public static final int ORDER_RATE_LIMIT = Ordered.HIGHEST_PRECEDENCE + 200;
    public static final int ORDER_CROSS_SITE = Ordered.HIGHEST_PRECEDENCE + 300;

    @Bean
    public FilterRegistrationBean<Filter> requestIdFilter() {
        FilterRegistrationBean<Filter> reg = new FilterRegistrationBean<>(new RequestIdFilter());
        reg.setOrder(ORDER_REQUEST_ID);
        return reg;
    }

    @Bean
    public FilterRegistrationBean<Filter> securityHeaderFilter() {
        FilterRegistrationBean<Filter> reg = new FilterRegistrationBean<>(new SecurityHeaderFilter());
        reg.setOrder(ORDER_SECURITY_HEADERS);
        return reg;
    }

    @Bean
    public FilterRegistrationBean<Filter> rateLimitFilter(RateLimitBuckets buckets) {
        FilterRegistrationBean<Filter> reg = new FilterRegistrationBean<>(new RateLimitFilter(buckets));
        reg.setOrder(ORDER_RATE_LIMIT);
        reg.addUrlPatterns("/api/*");
        return reg;
    }

    @Bean
    public FilterRegistrationBean<Filter> crossSiteWriteFilter(CorsProperties corsProperties, JsonMapper jsonMapper) {
        FilterRegistrationBean<Filter> reg = new FilterRegistrationBean<>(new CrossSiteWriteFilter(corsProperties, jsonMapper));
        reg.setOrder(ORDER_CROSS_SITE);
        reg.addUrlPatterns("/api/*");
        return reg;
    }

    /** CORS 默认关闭；CORS_ALLOWED_ORIGINS 配置了来源才开启。 */
    @Bean
    public WebMvcConfigurer corsConfigurer(CorsProperties corsProperties) {
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                if (corsProperties.allowedOrigins().isEmpty()) {
                    return;
                }
                registry.addMapping("/api/**")
                        .allowedOrigins(corsProperties.allowedOrigins().toArray(String[]::new))
                        .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                        .maxAge(3600);
            }
        };
    }
}
