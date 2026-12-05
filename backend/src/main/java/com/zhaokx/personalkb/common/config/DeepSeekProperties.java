package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DeepSeek 对话模型配置（10.2 DEEPSEEK_*）。
 */
@ConfigurationProperties(prefix = "app.deepseek")
public record DeepSeekProperties(
        String baseUrl,
        String apiKey,
        String chatModel,
        int timeoutSeconds,
        int maxOutputTokens,
        double temperature) {
}
