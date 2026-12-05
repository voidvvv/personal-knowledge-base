package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 切片配置（10.2 CHUNK_*）。
 */
@ConfigurationProperties(prefix = "app.chunk")
public record ChunkProperties(
        int targetChars,
        int maxChars,
        int overlapChars) {

    public ChunkProperties {
        if (targetChars < 50 || targetChars > maxChars) {
            throw new IllegalArgumentException("CHUNK_TARGET_CHARS 必须在 50 与 CHUNK_MAX_CHARS 之间");
        }
        if (overlapChars < 0 || overlapChars >= maxChars) {
            throw new IllegalArgumentException("CHUNK_OVERLAP_CHARS 必须为非负且小于 CHUNK_MAX_CHARS");
        }
    }
}
