package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文档入库配置（10.2 INGEST_*）。巡检间隔 20.8/D94：默认 15 分钟，
 * 上传后的处理触发不依赖巡检，中断恢复靠启动巡检兜底。
 */
@ConfigurationProperties(prefix = "app.ingest")
public record IngestProperties(
        int maxFileSizeMb,
        int maxFilesPerRequest,
        int workerThreads,
        long inspectionIntervalMs) {

    public IngestProperties {
        if (maxFileSizeMb < 1 || maxFilesPerRequest < 1 || workerThreads < 1 || inspectionIntervalMs < 1) {
            throw new IllegalArgumentException("INGEST_* 必须为正数（含 INGEST_INSPECTION_INTERVAL_MS）");
        }
    }
}
