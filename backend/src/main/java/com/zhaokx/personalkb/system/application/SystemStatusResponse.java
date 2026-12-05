package com.zhaokx.personalkb.system.application;

/**
 * 7.8 状态响应：版本、模型名与维度、各配置项是否齐全（布尔值，绝不含密钥值）。
 */
public record SystemStatusResponse(
        String version,
        String chatModel,
        String embeddingModel,
        int embeddingDimensions,
        boolean deepseekApiKeyConfigured,
        boolean zhipuApiKeyConfigured,
        boolean storageDirConfigured) {
}
