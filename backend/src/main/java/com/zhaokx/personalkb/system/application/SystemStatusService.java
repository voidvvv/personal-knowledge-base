package com.zhaokx.personalkb.system.application;

import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.common.config.ZhipuProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;

/**
 * 组装 7.8 状态数据。密钥只报是否已配置，永不返回值。
 */
@Service
public class SystemStatusService {

    private final DeepSeekProperties deepseek;
    private final ZhipuProperties zhipu;
    private final StorageProperties storage;
    private final BuildProperties buildProperties;

    public SystemStatusService(DeepSeekProperties deepseek, ZhipuProperties zhipu,
                               StorageProperties storage, BuildProperties buildProperties) {
        this.deepseek = deepseek;
        this.zhipu = zhipu;
        this.storage = storage;
        this.buildProperties = buildProperties;
    }

    public SystemStatusResponse getStatus() {
        return new SystemStatusResponse(
                buildProperties.getVersion(),
                deepseek.chatModel(),
                zhipu.embeddingModel(),
                zhipu.embeddingDimensions(),
                isConfigured(deepseek.apiKey()),
                isConfigured(zhipu.apiKey()),
                Files.isWritable(Path.of(storage.localDir())));
    }

    private static boolean isConfigured(String value) {
        return value != null && !value.isBlank();
    }
}
