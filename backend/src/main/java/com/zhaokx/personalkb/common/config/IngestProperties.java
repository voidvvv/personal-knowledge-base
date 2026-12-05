package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文档入库配置（10.2 INGEST_*）。
 */
@ConfigurationProperties(prefix = "app.ingest")
public record IngestProperties(
        int maxFileSizeMb,
        int maxFilesPerRequest,
        int workerThreads) {

    public IngestProperties {
        if (maxFileSizeMb < 1 || maxFilesPerRequest < 1 || workerThreads < 1) {
            throw new IllegalArgumentException("INGEST_* 必须为正整数");
        }
    }
}
