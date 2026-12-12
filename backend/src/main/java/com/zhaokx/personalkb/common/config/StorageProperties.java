package com.zhaokx.personalkb.common.config;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文件存储配置（10.2 STORAGE_LOCAL_DIR 的扩展）。
 *
 * <p>两种实现共用同一套 {@code FileStorage} 抽象与同一批存储键（DB 里的
 * {@code storage_key} 始终是 {@code {uuid}.{ext}}，不含前缀）：
 * <ul>
 *   <li>{@code type=local}：沿用本地目录（{@code STORAGE_LOCAL_DIR}，默认 ./data/uploads）；</li>
 *   <li>{@code type=s3}：通用 S3 兼容对象存储。Cloudflare R2、MinIO、AWS S3 及其他兼容
 *       厂商只改下面这些环境变量，不改代码。R2 的 endpoint 形如
 *       {@code https://<account>.r2.cloudflarestorage.com}，region 用 {@code auto}。</li>
 * </ul>
 *
 * <p>凭据只从环境注入（{@code STORAGE_S3_ACCESS_KEY} / {@code STORAGE_S3_SECRET_KEY}），
 * 本记录的 {@code toString()} 对密钥做了脱敏，任何日志都不会打印密钥值。
 */
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(String type, String localDir, S3 s3) {

    public static final String TYPE_LOCAL = "local";
    public static final String TYPE_S3 = "s3";

    public StorageProperties {
        type = normalizeType(type);
        localDir = localDir == null || localDir.isBlank() ? "./data/uploads" : localDir.trim();
        s3 = s3 == null ? S3.defaults() : s3;
    }

    public boolean isS3() {
        return TYPE_S3.equals(type);
    }

    private static String normalizeType(String value) {
        if (value == null || value.isBlank()) {
            return TYPE_LOCAL;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!TYPE_LOCAL.equals(normalized) && !TYPE_S3.equals(normalized)) {
            throw new IllegalArgumentException("STORAGE_TYPE 只能是 local 或 s3");
        }
        return normalized;
    }

    /**
     * 通用 S3 兼容存储配置。{@code pathStyle=true} 走 /bucket/key（MinIO、自建网关常用），
     * false 走 bucket.host/key（AWS 与 R2 也支持）；前缀只影响对象键的物理位置，不回写数据库。
     */
    @SuppressWarnings("checkstyle:ParameterNumber")
    public record S3(
            String endpoint,
            String region,
            String bucket,
            String prefix,
            boolean pathStyle,
            String accessKey,
            String secretKey,
            String sessionToken,
            int connectTimeoutSeconds,
            int requestTimeoutSeconds,
            int maxRetries,
            boolean verifyOnStartup,
            boolean requirePrivate) {

        public S3 {
            endpoint = trimToEmpty(endpoint);
            region = blankToDefault(region, "auto");
            bucket = trimToEmpty(bucket);
            prefix = normalizePrefix(prefix);
            accessKey = trimToEmpty(accessKey);
            secretKey = trimToEmpty(secretKey);
            sessionToken = trimToEmpty(sessionToken);
            if (connectTimeoutSeconds <= 0) {
                throw new IllegalArgumentException("STORAGE_S3_CONNECT_TIMEOUT_SECONDS 必须大于 0");
            }
            if (requestTimeoutSeconds <= 0) {
                throw new IllegalArgumentException("STORAGE_S3_REQUEST_TIMEOUT_SECONDS 必须大于 0");
            }
            if (maxRetries < 0 || maxRetries > 10) {
                throw new IllegalArgumentException("STORAGE_S3_MAX_RETRIES 必须在 0 到 10 之间");
            }
        }

        public static S3 defaults() {
            return new S3("", "auto", "", "", true, "", "", "", 5, 30, 3, false, true);
        }

        /** 配置是否齐全（不含连通性检查；连通性由 verifyOnStartup 或迁移校验命令负责）。 */
        public boolean configured() {
            return !endpoint.isBlank() && !bucket.isBlank() && !region.isBlank()
                    && !accessKey.isBlank() && !secretKey.isBlank();
        }

        /** 去掉末尾斜杠的 endpoint，供拼接对象 URL。 */
        public String normalizedEndpoint() {
            String value = endpoint.trim();
            while (value.endsWith("/")) {
                value = value.substring(0, value.length() - 1);
            }
            return value;
        }

        @Override
        public String toString() {
            return "S3[endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket
                    + ", prefix=" + prefix + ", pathStyle=" + pathStyle
                    + ", accessKey=" + mask(accessKey) + ", secretKey=" + mask(secretKey)
                    + ", sessionToken=" + mask(sessionToken) + ", connectTimeoutSeconds="
                    + connectTimeoutSeconds + ", requestTimeoutSeconds=" + requestTimeoutSeconds
                    + ", maxRetries=" + maxRetries + ", verifyOnStartup=" + verifyOnStartup
                    + ", requirePrivate=" + requirePrivate + "]";
        }

        private static String mask(String value) {
            return value == null || value.isBlank() ? "" : "***";
        }

        private static String trimToEmpty(String value) {
            return value == null ? "" : value.trim();
        }

        private static String blankToDefault(String value, String fallback) {
            return value == null || value.isBlank() ? fallback : value.trim();
        }

        private static String normalizePrefix(String value) {
            if (value == null || value.isBlank()) {
                return "";
            }
            String prefix = value.trim().replace('\\', '/');
            while (prefix.startsWith("/")) {
                prefix = prefix.substring(1);
            }
            while (prefix.endsWith("/")) {
                prefix = prefix.substring(0, prefix.length() - 1);
            }
            for (String segment : prefix.split("/")) {
                if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                    throw new IllegalArgumentException("STORAGE_S3_PREFIX 不合法");
                }
            }
            return prefix;
        }
    }
}
