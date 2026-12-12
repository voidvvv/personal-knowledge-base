package com.zhaokx.personalkb.storage.migration;

import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.infrastructure.storage.S3FileStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 存储迁移命令行（离线可跑，不启动 Spring、不连数据库之外的任何服务）：
 *
 * <pre>
 * 导出生产引用（只读）：
 *   --mode export-references --out references.txt
 * 预演（不写）：
 *   --mode dry-run --source-type local --source-local-dir &lt;目录&gt;
 *   --target-type s3 --target-endpoint &lt;url&gt; --target-bucket &lt;桶&gt;
 *   --reference-file references.txt
 * 迁移（幂等；目标已有不同内容不覆盖）：
 *   --mode copy ...（同上，去掉 dry-run 语义）
 * 增量复核：
 *   --mode verify ...
 * 回滚（只删清单里已复制且内容未变的键）：
 *   --mode rollback --manifest &lt;清单&gt; --target-type s3 ...
 * 反向同步（对象存储新增文件回写本地）：
 *   --mode reverse-sync --source-type s3 ... --target-type local ...
 * 桶连通性/私有性校验：
 *   --mode verify-bucket --target-type s3 ...
 * </pre>
 *
 * 凭据只从环境变量注入：MIGRATION_SOURCE_S3_* / MIGRATION_TARGET_S3_*，回退 STORAGE_S3_*；
 * 命令行不接受密钥。所有报告只写键、SHA256 与安全标签。
 */
public final class StorageMigrationCli {

    private StorageMigrationCli() {
    }

    public static void main(String[] args) {
        try {
            int code = run(args);
            System.exit(code);
        } catch (RuntimeException ex) {
            System.err.println("迁移命令失败: " + ex.getMessage());
            System.exit(1);
        }
    }

    static int run(String[] args) {
        Map<String, String> options = parse(args);
        if (options.isEmpty() || options.containsKey("help")) {
            printUsage();
            return 0;
        }
        String mode = options.get("mode");
        if (mode == null || mode.isBlank()) {
            throw new IllegalArgumentException("缺少 --mode");
        }
        if (!StorageLocationFactory.supportedModes().contains(mode)) {
            throw new IllegalArgumentException("未知 --mode: " + mode);
        }
        return switch (mode) {
            case "export-references" -> exportReferences(options);
            case "reconcile-references" -> reconcileReferences(options);
            case "verify-bucket" -> verifyBucket(options);
            case "rollback" -> rollback(options);
            default -> migrate(mode, options);
        };
    }

    private static int exportReferences(Map<String, String> options) {
        Path out = Path.of(firstNonBlank(options.get("out"),
                "storage-references-" + timestamp() + ".txt"));
        if (flag(options, "integrity")) {
            Path details = Path.of(firstNonBlank(options.get("details"), out + ".details.tsv"));
            var references = ReferenceExporter.exportDetails(out, details);
            System.out.println("已只读导出数据库引用与完整性明细: count=" + references.size()
                    + " keys=" + out + " details=" + details);
            return 0;
        }
        Set<String> references = ReferenceExporter.export(out);
        System.out.println("已只读导出数据库引用: count=" + references.size() + " file=" + out);
        return 0;
    }

    private static int reconcileReferences(Map<String, String> options) {
        Path detailsPath = Path.of(required(options, "reference-details"));
        FileStorage source = StorageLocationFactory.build("source", options);
        var details = ReferenceReconciler.readDetails(detailsPath);
        Path out = Path.of(firstNonBlank(options.get("out"),
                "storage-reference-reconcile-" + timestamp() + ".tsv"));
        ReferenceReconciler.Report report = ReferenceReconciler.reconcile(source, details, out);
        System.out.println(report.summary());
        System.out.println("核对报告: " + out + "（同目录 .json 为机器可读报告）");
        if (report.hasFailures()) {
            report.items().stream()
                    .filter(item -> item.status() != ReferenceReconciler.Status.OK)
                    .forEach(item -> System.out.println(item.status() + " " + item.key()
                            + " expected=" + item.expectedSize() + " actual=" + item.actualSize()));
            return 2;
        }
        return 0;
    }

    private static int verifyBucket(Map<String, String> options) {
        FileStorage target = StorageLocationFactory.build("target", options);
        if (!(target instanceof S3FileStorage s3)) {
            throw new IllegalArgumentException("verify-bucket 需要 --target-type s3");
        }
        boolean requirePrivate = !"false".equalsIgnoreCase(
                firstNonBlank(options.get("require-private"), "true"));
        s3.verifyAccess(requirePrivate);
        System.out.println("桶校验通过: " + StorageLocationFactory.label("target", options)
                + " private=" + requirePrivate + " backend=" + target.backendName());
        return 0;
    }

    private static int rollback(Map<String, String> options) {
        Path manifest = Path.of(required(options, "manifest"));
        FileStorage target = StorageLocationFactory.build("target", options);
        MigrationReport report = new StorageMigrationService().rollback(target, manifest,
                StorageLocationFactory.label("target", options));
        Path out = Path.of(firstNonBlank(options.get("out"), manifest + ".rollback.tsv"));
        writeReport(out, report);
        printReport(out, report);
        return report.hasFailures() ? 2 : 0;
    }

    private static int migrate(String mode, Map<String, String> options) {
        FileStorage source = StorageLocationFactory.build("source", options);
        FileStorage target = StorageLocationFactory.build("target", options);
        Set<String> references = resolveReferences(options);
        boolean dryRun = "dry-run".equals(mode);
        Path manifest = Path.of(firstNonBlank(options.get("manifest"),
                "storage-migration-" + mode + "-" + timestamp() + ".tsv"));
        MigrationOptions migration = new MigrationOptions(dryRun,
                flag(options, "include-unreferenced"), flag(options, "fail-on-conflict"),
                references, manifest,
                StorageLocationFactory.label("source", options),
                StorageLocationFactory.label("target", options));
        StorageMigrationService service = new StorageMigrationService();
        MigrationReport report = switch (mode) {
            case "dry-run" -> service.dryRun(source, target, migration);
            case "copy" -> service.copy(source, target, migration);
            case "verify" -> service.verify(source, target, migration);
            case "reverse-sync" -> service.reverseSync(source, target, migration);
            default -> throw new IllegalArgumentException("不支持的迁移模式: " + mode);
        };
        writeReport(manifest, report);
        printReport(manifest, report);
        if (report.hasFailures()) {
            return 2;
        }
        return migration.failOnConflict() && report.hasConflicts() ? 2 : 0;
    }

    private static Set<String> resolveReferences(Map<String, String> options) {
        if (options.containsKey("reference-file")) {
            Path path = Path.of(required(options, "reference-file"));
            try {
                Set<String> keys = new LinkedHashSet<>();
                for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    String key = line.trim();
                    if (!key.isEmpty() && !key.startsWith("#")) {
                        keys.add(key);
                    }
                }
                return keys;
            } catch (IOException ex) {
                throw new IllegalStateException("读取引用清单失败: " + path, ex);
            }
        }
        if (flag(options, "db-references")) {
            Path out = Path.of(firstNonBlank(options.get("out"),
                    "storage-references-" + timestamp() + ".txt"));
            return ReferenceExporter.export(out);
        }
        return null;
    }

    private static void writeReport(Path manifest, MigrationReport report) {
        MigrationManifest.write(manifest, report);
        Path jsonPath = Path.of(manifest + ".json");
        try {
            Files.writeString(jsonPath, report.toJson(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入 JSON 报告失败: " + jsonPath, ex);
        }
    }

    private static void printReport(Path manifest, MigrationReport report) {
        System.out.println(report.summary());
        System.out.println("清单: " + manifest + "（同目录 .json 为机器可读报告）");
        if (report.hasFailures()) {
            System.out.println("失败键: " + String.join(", ", report.failureKeys()));
        }
        if (report.hasConflicts()) {
            System.out.println("冲突键（未覆盖，请人工核对）: "
                    + report.items().stream()
                            .filter(item -> item.action() == MigrationReport.Action.CONFLICT)
                            .map(MigrationReport.Item::key)
                            .toList());
        }
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("未知参数: " + arg);
            }
            String body = arg.substring(2);
            int equals = body.indexOf('=');
            if (equals >= 0) {
                options.put(body.substring(0, equals), body.substring(equals + 1));
            } else if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                options.put(body, args[++i]);
            } else {
                options.put(body, "true");
            }
        }
        return options;
    }

    private static boolean flag(Map<String, String> options, String name) {
        String value = options.get(name);
        return value != null && !"false".equalsIgnoreCase(value) && !"0".equals(value);
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少 --" + name);
        }
        return value;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String timestamp() {
        return String.valueOf(Instant.now().toEpochMilli());
    }

    private static void printUsage() {
        System.out.println("""
                用法: StorageMigrationCli --mode
                      <dry-run|copy|verify|rollback|reverse-sync|export-references|reconcile-references|verify-bucket>
                      [选项]
                源/目标: --source-type local|s3 --source-local-dir <目录> --target-type local|s3
                         --source-endpoint/--source-region/--source-bucket/--source-prefix/--source-path-style
                         --target-endpoint/--target-region/--target-bucket/--target-prefix/--target-path-style
                引用:   --reference-file <键清单> | --db-references（只读 SELECT 生产库引用）
                        --integrity（导出时附带 size/sha256 明细） --reference-details <明细文件>
                其它:   --manifest <清单路径> --out <输出路径> --details <明细路径>
                        --include-unreferenced --fail-on-conflict
                凭据:   只从 MIGRATION_SOURCE_S3_* / MIGRATION_TARGET_S3_* 或 STORAGE_S3_* 环境变量读取
                """);
    }
}
