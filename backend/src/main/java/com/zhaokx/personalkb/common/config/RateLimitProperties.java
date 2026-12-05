package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 限流配置（10.2 RATE_LIMIT_*）：一般接口、对话、入库三类，按客户端 IP 限流。
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        int defaultPerMinute,
        int chatPerMinute,
        int ingestPerMinute) {

    public RateLimitProperties {
        if (defaultPerMinute < 1 || chatPerMinute < 1 || ingestPerMinute < 1) {
            throw new IllegalArgumentException("RATE_LIMIT_*_PER_MINUTE 必须为正整数");
        }
    }
}
