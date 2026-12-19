package com.zhaokx.personalkb.storage.migration;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 只读导出生产库里被引用的存储键及其完整性信息
 * （kb_document.storage_key/file_size/content_sha256 ∪ kb_memo_image.storage_key/byte_size）。
 *
 * <p>只做 SELECT：连接设为只读、事务显式 READ ONLY，结束 rollback，绝不执行写/DDL。
 * 连接信息全部来自环境变量，异常只报 SQLState，不打印连接串或密码；导出文件只有键、
 * 类型、大小与 SHA256，不含正文。
 */
public final class ReferenceExporter {

    private static final String DETAIL_SQL = """
            SELECT storage_key, 'DOCUMENT' AS kind, file_size, content_sha256
            FROM kb_document WHERE storage_key IS NOT NULL
            UNION ALL
            SELECT r.storage_key, 'DOCUMENT', r.file_size, r.content_sha256
            FROM kb_file_revision r JOIN kb_document d ON d.id = r.document_id
            WHERE r.storage_key IS NOT NULL AND r.revision <> d.current_revision
            UNION ALL
            SELECT storage_key, 'MEMO_IMAGE' AS kind, byte_size, NULL::text
            FROM kb_memo_image WHERE storage_key IS NOT NULL
            ORDER BY storage_key
            """;

    private ReferenceExporter() {
    }

    /** 一条数据库引用：逻辑键、来源类型、数据库记录的大小与 SHA256（图片无 SHA256）。 */
    public record Reference(String key, String kind, Long size, String sha256) {
    }

    /** 只导出引用键（兼容旧用法）。 */
    public static Set<String> export(Path out) {
        List<Reference> references = query();
        Set<String> keys = dedupe(references);
        writeKeys(out, keys);
        return keys;
    }

    /** 导出引用键 + 完整性明细（key/kind/size/sha256），供迁移核对。 */
    public static List<Reference> exportDetails(Path keysOut, Path detailsOut) {
        List<Reference> references = query();
        writeKeys(keysOut, dedupe(references));
        writeDetails(detailsOut, references);
        return references;
    }

    private static List<Reference> query() {
        JdbcTarget target = resolveTarget();
        List<Reference> references = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(
                target.url(), target.user(), target.password())) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET TRANSACTION READ ONLY");
                try (ResultSet resultSet = statement.executeQuery(DETAIL_SQL)) {
                    while (resultSet.next()) {
                        String key = resultSet.getString(1);
                        if (key == null || key.isBlank()) {
                            continue;
                        }
                        Long size = resultSet.getObject(3) == null ? null : resultSet.getLong(3);
                        String sha = resultSet.getString(4);
                        references.add(new Reference(key.trim(), resultSet.getString(2), size,
                                sha == null || sha.isBlank() ? null : sha.trim().toLowerCase(Locale.ROOT)));
                    }
                }
            }
            connection.rollback();
        } catch (SQLException ex) {
            throw new IllegalStateException("读取生产库引用失败（SQLState="
                    + ex.getSQLState() + "），未做任何写入；请确认只读查询授权与网络", ex);
        }
        return references;
    }

    private static Set<String> dedupe(List<Reference> references) {
        Set<String> keys = new LinkedHashSet<>();
        for (Reference reference : references) {
            keys.add(reference.key());
        }
        return keys;
    }

    private static void writeKeys(Path out, Set<String> keys) {
        try {
            createParent(out);
            Files.write(out, keys, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入引用清单失败: " + out, ex);
        }
    }

    private static void writeDetails(Path out, List<Reference> references) {
        StringBuilder text = new StringBuilder(1024);
        text.append("# storage-reference-details v1\n");
        text.append("# generated-at=").append(Instant.now()).append('\n');
        text.append("#key\tkind\tsize\tsha256\n");
        for (Reference reference : references) {
            text.append(reference.key()).append('\t')
                    .append(reference.kind()).append('\t')
                    .append(reference.size() == null ? "" : reference.size()).append('\t')
                    .append(reference.sha256() == null ? "" : reference.sha256()).append('\n');
        }
        try {
            createParent(out);
            Files.writeString(out, text.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入引用明细失败: " + out, ex);
        }
    }

    private static void createParent(Path out) throws IOException {
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }

    static JdbcTarget resolveTarget() {
        String uri = System.getenv("DB_URI");
        if (uri != null && !uri.isBlank()) {
            return fromUri(uri.trim());
        }
        String host = required("DB_HOST");
        String port = valueOrDefault(System.getenv("DB_PORT"), "5432");
        String name = required("DB_NAME");
        String user = required("DB_USER");
        String password = required("DB_PASSWORD");
        String prefix = name.trim();
        if (prefix.startsWith("/")) {
            prefix = prefix.substring(1);
        }
        return new JdbcTarget("jdbc:postgresql://" + host.trim() + ":" + port + "/" + prefix,
                user, password);
    }

    private static JdbcTarget fromUri(String raw) {
        String normalized = raw.replaceFirst("^postgres(ql)?://", "jdbc:postgresql://");
        URI uri = URI.create(normalized.substring("jdbc:".length()));
        StringBuilder url = new StringBuilder("jdbc:postgresql://")
                .append(uri.getHost());
        if (uri.getPort() > 0) {
            url.append(':').append(uri.getPort());
        }
        url.append(uri.getRawPath() == null ? "/" : uri.getRawPath());
        if (uri.getRawQuery() != null && !uri.getRawQuery().isBlank()) {
            // Neon 给的 libpq 参数名 channel_binding 与 JDBC 的 channelBinding 不一致，转一下；
            // 其余（sslmode 等）JDBC 直接识别。
            url.append('?').append(uri.getRawQuery().replace("channel_binding=", "channelBinding="));
        }
        String user = System.getenv("DB_USER");
        String password = System.getenv("DB_PASSWORD");
        if (user == null || user.isBlank() || password == null || password.isBlank()) {
            String userInfo = uri.getUserInfo();
            if (userInfo != null && userInfo.contains(":")) {
                String[] parts = userInfo.split(":", 2);
                user = user == null || user.isBlank() ? parts[0] : user;
                password = password == null || password.isBlank() ? parts[1] : password;
            }
        }
        return new JdbcTarget(url.toString(), requiredValue(user, "DB_USER"),
                requiredValue(password, "DB_PASSWORD"));
    }

    private static String required(String name) {
        return requiredValue(System.getenv(name), name);
    }

    private static String requiredValue(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " 未配置，无法只读导出生产库引用");
        }
        return value;
    }

    private static String valueOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    record JdbcTarget(String url, String user, String password) {
    }
}
