package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 智谱向量模型配置（10.2）。密钥优先读 ZAI_API_KEY，回退 ZHIPU_API_KEY
 * （在 application.yml 里用嵌套默认值实现）。
 */
@ConfigurationProperties(prefix = "app.zhipu")
public record ZhipuProperties(
        String baseUrl,
        String apiKey,
        String embeddingModel,
        int embeddingDimensions,
        int timeoutSeconds,
        int concurrency) {
}
