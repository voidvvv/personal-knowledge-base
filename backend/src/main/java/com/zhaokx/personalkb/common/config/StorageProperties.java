package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 本地文件存储配置（10.2 STORAGE_LOCAL_DIR，默认 ./data/uploads）。
 */
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(String localDir) {
}
