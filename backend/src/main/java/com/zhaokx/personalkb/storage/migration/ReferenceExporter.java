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
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 只读导出生产库里被引用的存储键（kb_document.storage_key ∪ kb_memo_image.storage_key）。
 *
 * <p>只做 SELECT：连接设为只读、事务显式 READ ONLY，结束 rollback，绝不执行写/DDL。
 * 连接信息全部来自环境变量，异常只报 SQLState，不打印连接串或密码。
 */
public final class ReferenceExporter {

    private static final String SQL = """
            SELECT storage_key FROM kb_document WHERE storage_key IS NOT NULL
            UNION
            SELECT storage_key FROM kb_memo_image WHERE storage_key IS NOT NULL
            ORDER BY storage_key
            """;

    private ReferenceExporter() {
    }

    /** 导出引用键到 out 文件，并返回集合。 */
    public static Set<String> export(Path out) {
        JdbcTarget target = resolveTarget();
        Set<String> keys = new LinkedHashSet<>();
        try (Connection connection = DriverManager.getConnection(
                target.url(), target.user(), target.password())) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET TRANSACTION READ ONLY");
                try (ResultSet resultSet = statement.executeQuery(SQL)) {
                    while (resultSet.next()) {
                        String key = resultSet.getString(1);
                        if (key != null && !key.isBlank()) {
                            keys.add(key.trim());
                        }
                    }
                }
            }
            connection.rollback();
        } catch (SQLException ex) {
            throw new IllegalStateException("读取生产库引用失败（SQLState="
                    + ex.getSQLState() + "），未做任何写入；请确认只读查询授权与网络", ex);
        }
        write(out, keys);
        return keys;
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

    private static void write(Path out, Set<String> keys) {
        try {
            Path parent = out.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(out, keys, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("写入引用清单失败: " + out, ex);
        }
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
