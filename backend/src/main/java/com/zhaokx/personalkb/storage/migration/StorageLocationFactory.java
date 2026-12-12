package com.zhaokx.personalkb.storage.migration;

import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.infrastructure.storage.LocalFileStorage;
import com.zhaokx.personalkb.document.infrastructure.storage.S3FileStorage;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * 从命令行选项 + 环境变量构造迁移源/目标存储。凭据只从环境变量取，
 * 绝不接受命令行显式传密钥（避免进入 shell 历史与进程列表）。
 */
final class StorageLocationFactory {

    private static final String ENV_PREFIX = "STORAGE_S3_";

    private StorageLocationFactory() {
    }

    static FileStorage build(String side, Map<String, String> args) {
        String type = firstNonBlank(args.get(side + "-type"), "local");
        if ("local".equalsIgnoreCase(type)) {
            String dir = firstNonBlank(args.get(side + "-local-dir"),
                    System.getenv("STORAGE_LOCAL_DIR"), "./data/uploads");
            return new LocalFileStorage(Path.of(dir).toAbsolutePath().normalize());
        }
        if (!"s3".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException(side + "-type 只能是 local 或 s3");
        }
        StorageProperties.S3 config = new StorageProperties.S3(
                firstNonBlank(args.get(side + "-endpoint"), env(side, "ENDPOINT"),
                        System.getenv(ENV_PREFIX + "ENDPOINT")),
                firstNonBlank(args.get(side + "-region"), env(side, "REGION"),
                        System.getenv(ENV_PREFIX + "REGION"), "auto"),
                firstNonBlank(args.get(side + "-bucket"), env(side, "BUCKET"),
                        System.getenv(ENV_PREFIX + "BUCKET")),
                firstNonBlank(args.get(side + "-prefix"), env(side, "PREFIX"),
                        System.getenv(ENV_PREFIX + "PREFIX"), ""),
                parseBoolean(firstNonBlank(args.get(side + "-path-style"), env(side, "PATH_STYLE"),
                        System.getenv(ENV_PREFIX + "PATH_STYLE"), "true")),
                firstNonBlank(env(side, "ACCESS_KEY"), System.getenv(ENV_PREFIX + "ACCESS_KEY")),
                firstNonBlank(env(side, "SECRET_KEY"), System.getenv(ENV_PREFIX + "SECRET_KEY")),
                firstNonBlank(env(side, "SESSION_TOKEN"),
                        System.getenv(ENV_PREFIX + "SESSION_TOKEN")),
                parseInt(firstNonBlank(env(side, "CONNECT_TIMEOUT_SECONDS"),
                        System.getenv(ENV_PREFIX + "CONNECT_TIMEOUT_SECONDS"), "5")),
                parseInt(firstNonBlank(env(side, "REQUEST_TIMEOUT_SECONDS"),
                        System.getenv(ENV_PREFIX + "REQUEST_TIMEOUT_SECONDS"), "30")),
                parseInt(firstNonBlank(env(side, "MAX_RETRIES"),
                        System.getenv(ENV_PREFIX + "MAX_RETRIES"), "3")),
                parseBoolean(firstNonBlank(env(side, "VERIFY_ON_STARTUP"),
                        System.getenv(ENV_PREFIX + "VERIFY_ON_STARTUP"), "false")),
                parseBoolean(firstNonBlank(env(side, "REQUIRE_PRIVATE"),
                        System.getenv(ENV_PREFIX + "REQUIRE_PRIVATE"), "true")));
        return new S3FileStorage(config);
    }

    /** 报告里用的安全标签：不含凭据。 */
    static String label(String side, Map<String, String> args) {
        String type = firstNonBlank(args.get(side + "-type"), "local");
        if ("local".equalsIgnoreCase(type)) {
            String dir = firstNonBlank(args.get(side + "-local-dir"),
                    System.getenv("STORAGE_LOCAL_DIR"), "./data/uploads");
            return "local:" + Path.of(dir).toAbsolutePath().normalize();
        }
        String endpoint = firstNonBlank(args.get(side + "-endpoint"), env(side, "ENDPOINT"),
                System.getenv(ENV_PREFIX + "ENDPOINT"), "?");
        String bucket = firstNonBlank(args.get(side + "-bucket"), env(side, "BUCKET"),
                System.getenv(ENV_PREFIX + "BUCKET"), "?");
        String prefix = firstNonBlank(args.get(side + "-prefix"), env(side, "PREFIX"),
                System.getenv(ENV_PREFIX + "PREFIX"), "");
        return "s3:" + bucket + (prefix.isEmpty() ? "" : "/" + prefix) + "@" + endpoint;
    }

    static Set<String> supportedModes() {
        return Set.of("dry-run", "copy", "verify", "rollback", "reverse-sync",
                "export-references", "reconcile-references", "verify-bucket");
    }

    private static String env(String side, String suffix) {
        return System.getenv("MIGRATION_" + side.toUpperCase(java.util.Locale.ROOT)
                + "_S3_" + suffix);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static boolean parseBoolean(String value) {
        return "true".equalsIgnoreCase(value.trim()) || "1".equals(value.trim());
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("数值配置不合法: " + value);
        }
    }
}
