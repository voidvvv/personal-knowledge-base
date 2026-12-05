package com.zhaokx.personalkb.common.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 网页采集配置（10.2 WEB_INGEST_*）。
 */
@ConfigurationProperties(prefix = "app.web-ingest")
public record WebIngestProperties(
        boolean enabled,
        int maxRedirects,
        int connectTimeoutSeconds,
        int responseTimeoutSeconds,
        long maxContentBytes,
        List<String> extraBlockedHosts) {

    public WebIngestProperties {
        if (maxRedirects < 0) {
            throw new IllegalArgumentException("WEB_INGEST_MAX_REDIRECTS 必须非负");
        }
        extraBlockedHosts = extraBlockedHosts == null ? List.of() : List.copyOf(extraBlockedHosts);
    }
}
