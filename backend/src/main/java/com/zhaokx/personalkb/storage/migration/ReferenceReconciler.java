package com.zhaokx.personalkb.storage.migration;

import com.zhaokx.personalkb.document.domain.FileStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 生产引用与本地实际文件的完整性核对（只读）：逐项比较数据库记录的大小与 SHA256
 * 和存储里的实际字节。对象存储切换前用它确认“数据库引用 = 本地原件”完全匹配。
 *
 * <p>只读源存储，不写入、不删除、不输出正文；报告只含键、类型、大小、SHA256 与结论。
 */
public final class ReferenceReconciler {

    public enum Status {
        OK,
        SIZE_MISMATCH,
        SHA_MISMATCH,
        MISSING,
        FAILED
    }

    /** 数据库里的一条引用明细。 */
    public record Detail(String key, String kind, Long size, String sha256) {
    }

    /** 单项核对结果。 */
    public record Item(String key, String kind, Long expectedSize, Long actualSize,
            String expectedSha256, String actualSha256, Status status, String detail) {
    }

    /** 核对报告。 */
    public record Report(String source, List<Item> items) {

        public Report {
            items = List.copyOf(items);
        }

        public long count(Status status) {
            return items.stream().filter(item -> item.status() == status).count();
        }

        public boolean hasFailures() {
            return items.stream().anyMatch(item -> item.status() != Status.OK);
        }

        public long expectedBytes() {
            return items.stream().filter(item -> item.expectedSize() != null)
                    .mapToLong(Item::expectedSize).sum();
        }

        public long actualBytes() {
            return items.stream().filter(item -> item.actualSize() != null)
                    .mapToLong(Item::actualSize).sum();
        }

        public String summary() {
            return "items=" + items.size()
                    + " ok=" + count(Status.OK)
                    + " sizeMismatch=" + count(Status.SIZE_MISMATCH)
                    + " shaMismatch=" + count(Status.SHA_MISMATCH)
                    + " missing=" + count(Status.MISSING)
                    + " failed=" + count(Status.FAILED)
                    + " expectedBytes=" + expectedBytes()
                    + " actualBytes=" + actualBytes();
        }

        public String toJson() {
            StringBuilder json = new StringBuilder(512);
            json.append("{\"source\":\"").append(escape(source))
                    .append("\",\"summary\":\"").append(escape(summary()))
                    .append("\",\"items\":[");
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    json.append(',');
                }
                Item item = items.get(i);
                json.append("{\"key\":\"").append(escape(item.key()))
                        .append("\",\"kind\":\"").append(escape(item.kind()))
                        .append("\",\"expectedSize\":").append(item.expectedSize() == null
                                ? "null" : item.expectedSize())
                        .append(",\"actualSize\":").append(item.actualSize() == null
                                ? "null" : item.actualSize())
                        .append(",\"expectedSha256\":\"").append(escape(item.expectedSha256()))
                        .append("\",\"actualSha256\":\"").append(escape(item.actualSha256()))
                        .append("\",\"status\":\"").append(item.status())
                        .append("\",\"detail\":\"").append(escape(item.detail()))
                        .append("\"}");
            }
            return json.append("]}").toString();
        }
    }

    private ReferenceReconciler() {
    }

    public static List<Detail> readDetails(Path path) {
        List<String> lines;
        try {
            lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("读取引用明细失败: " + path, ex);
        }
        Map<String, Detail> details = new LinkedHashMap<>();
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            if (columns.length < 4) {
                throw new IllegalStateException("引用明细行列数不足: " + path);
            }
            String key = columns[0].trim();
            if (key.isEmpty()) {
                continue;
            }
            details.put(key, new Detail(key, columns[1].trim(), parseSize(columns[2]),
                    blankToNull(columns[3])));
        }
        return new ArrayList<>(details.values());
    }

    /** 逐项核对并写 TSV/JSON 报告；返回报告。只读 source。 */
    public static Report reconcile(FileStorage source, List<Detail> details, Path out) {
        List<Item> items = new ArrayList<>();
        for (Detail detail : details) {
            items.add(reconcileOne(source, detail));
        }
        Report report = new Report(source.backendName(), items);
        write(out, report);
        return report;
    }

    private static Item reconcileOne(FileStorage source, Detail detail) {
        byte[] content;
        try {
            if (!source.exists(detail.key())) {
                return new Item(detail.key(), detail.kind(), detail.size(), null, detail.sha256(),
                        null, Status.MISSING, "源存储里没有该文件");
            }
            content = source.read(detail.key());
        } catch (RuntimeException ex) {
            return new Item(detail.key(), detail.kind(), detail.size(), null, detail.sha256(), null,
                    Status.FAILED, "读取源存储失败（" + ex.getClass().getSimpleName() + "）");
        }
        String actualSha = MigrationDigest.sha256Hex(content);
        long actualSize = content.length;
        if (detail.size() != null && detail.size() != actualSize) {
            return new Item(detail.key(), detail.kind(), detail.size(), actualSize, detail.sha256(),
                    actualSha, Status.SIZE_MISMATCH, "数据库记录大小与本地文件不一致");
        }
        if (detail.sha256() != null
                && !detail.sha256().equalsIgnoreCase(actualSha)) {
            return new Item(detail.key(), detail.kind(), detail.size(), actualSize, detail.sha256(),
                    actualSha, Status.SHA_MISMATCH, "数据库记录 SHA256 与本地文件不一致");
        }
        return new Item(detail.key(), detail.kind(), detail.size(), actualSize, detail.sha256(),
                actualSha, Status.OK, "大小与 SHA256 一致");
    }

    private static void write(Path out, Report report) {
        StringBuilder text = new StringBuilder(2048);
        text.append("# storage-reference-reconcile v1\n");
        text.append("# generated-at=").append(Instant.now()).append('\n');
        text.append("# source=").append(report.source()).append('\n');
        text.append("# summary=").append(report.summary()).append('\n');
        text.append("#key\tkind\texpectedSize\tactualSize\texpectedSha256\tactualSha256\tstatus\tdetail\n");
        for (Item item : report.items()) {
            text.append(item.key()).append('\t').append(item.kind()).append('\t')
                    .append(item.expectedSize() == null ? "" : item.expectedSize()).append('\t')
                    .append(item.actualSize() == null ? "" : item.actualSize()).append('\t')
                    .append(item.expectedSha256() == null ? "" : item.expectedSha256()).append('\t')
                    .append(item.actualSha256() == null ? "" : item.actualSha256()).append('\t')
                    .append(item.status()).append('\t').append(item.detail()).append('\n');
        }
        try {
            Path parent = out.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(out, text.toString(), StandardCharsets.UTF_8);
            Files.writeString(Path.of(out + ".json"), report.toJson(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入核对报告失败: " + out, ex);
        }
    }

    private static Long parseSize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalStateException("引用明细大小不合法: " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
