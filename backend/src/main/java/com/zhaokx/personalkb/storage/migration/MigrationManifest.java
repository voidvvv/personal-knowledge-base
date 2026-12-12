package com.zhaokx.personalkb.storage.migration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 迁移清单（TSV）：逐项记录 key / sha256 / size / action / detail，另含模式、源、目标等
 * 注释行。回滚只读这份清单，不推测、不扫桶；清单本身不含任何凭据。
 */
public final class MigrationManifest {

    private static final String VERSION_LINE = "# storage-migration v1";

    private MigrationManifest() {
    }

    public record Entry(String key, String sha256, long size, MigrationReport.Action action,
            String detail) {
    }

    public static void write(Path path, MigrationReport report) {
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, toText(report), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入迁移清单失败: " + path, ex);
        }
    }

    static String toText(MigrationReport report) {
        StringBuilder text = new StringBuilder(1024);
        text.append(VERSION_LINE).append('\n');
        text.append("# mode=").append(singleLine(report.mode())).append('\n');
        text.append("# source=").append(singleLine(report.source())).append('\n');
        text.append("# target=").append(singleLine(report.target())).append('\n');
        text.append("# summary=").append(singleLine(report.summary())).append('\n');
        text.append("#key\tsha256\tsize\taction\tdetail\n");
        for (MigrationReport.Item item : report.items()) {
            text.append(singleLine(item.key())).append('\t')
                    .append(singleLine(item.sha256())).append('\t')
                    .append(item.size()).append('\t')
                    .append(item.action().name()).append('\t')
                    .append(singleLine(item.detail())).append('\n');
        }
        return text.toString();
    }

    public static List<Entry> read(Path path) {
        List<String> lines;
        try {
            lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("读取迁移清单失败: " + path, ex);
        }
        List<Entry> entries = new ArrayList<>();
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            if (columns.length < 4) {
                throw new IllegalStateException("迁移清单行列数不足: " + path);
            }
            entries.add(new Entry(columns[0], columns[1], parseSize(columns[2]),
                    parseAction(columns[3]), columns.length > 4 ? columns[4] : ""));
        }
        return entries;
    }

    private static MigrationReport.Action parseAction(String value) {
        try {
            return MigrationReport.Action.valueOf(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("迁移清单动作未知: " + value, ex);
        }
    }

    private static long parseSize(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new IllegalStateException("迁移清单大小不合法: " + value, ex);
        }
    }

    /** 清单按行组织，字段内的换行/制表符替换掉，避免破坏 TSV 结构。 */
    private static String singleLine(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
