package com.zhaokx.personalkb.document.infrastructure.storage;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 测试用的最小 S3 兼容服务（仅 path-style /bucket/key + ListObjectsV2）。
 * 记录请求头供断言；requireAuth=true 时匿名请求返回 403，用于私有桶探测。
 */
final class FakeS3Server implements AutoCloseable {

    private static final String BUCKET = "test-bucket";

    private final HttpServer server;
    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private final Map<String, Instant> modified = new ConcurrentHashMap<>();
    private final Set<String> authorizationHeaders = new CopyOnWriteArraySet<>();
    private volatile boolean requireAuth = true;
    private volatile int pageSize = 1000;
    private volatile int failOnceStatus;

    FakeS3Server() throws IOException {
        this(Integer.getInteger("test.http.port", 0));
    }

    /** 固定端口供服务级联调使用；0 表示由系统分配。 */
    FakeS3Server(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    String endpoint() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    Set<String> authorizationHeaders() {
        return authorizationHeaders;
    }

    void requireAuth(boolean value) {
        this.requireAuth = value;
    }

    void pageSize(int value) {
        this.pageSize = value;
    }

    /** 下一次请求返回给定状态码（只一次），用于重试测试。 */
    void failOnce(int status) {
        this.failOnceStatus = status;
    }

    void put(String objectKey, byte[] content) {
        objects.put(objectKey, content.clone());
        modified.put(objectKey, Instant.now());
    }

    byte[] get(String objectKey) {
        byte[] content = objects.get(objectKey);
        return content == null ? null : content.clone();
    }

    boolean contains(String objectKey) {
        return objects.containsKey(objectKey);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            if (maybeFail(exchange)) {
                return;
            }
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            if (authorization != null) {
                authorizationHeaders.add(authorization);
            }
            if (requireAuth && authorization == null) {
                send(exchange, 403, "<Error><Code>AccessDenied</Code></Error>");
                return;
            }
            URI uri = exchange.getRequestURI();
            String rawPath = uri.getRawPath();
            String key = rawPath.startsWith("/" + BUCKET)
                    ? rawPath.substring(("/" + BUCKET).length()) : "";
            key = key.startsWith("/") ? key.substring(1) : key;
            if (key.isEmpty()) {
                handleBucket(exchange, uri, authorization != null);
            } else {
                handleObject(exchange, key);
            }
        } finally {
            exchange.close();
        }
    }

    private boolean maybeFail(HttpExchange exchange) throws IOException {
        int status = failOnceStatus;
        if (status == 0) {
            return false;
        }
        failOnceStatus = 0;
        send(exchange, status, "<Error><Code>SlowDown</Code></Error>");
        return true;
    }

    private void handleObject(HttpExchange exchange, String key) throws IOException {
        String method = exchange.getRequestMethod();
        switch (method) {
            case "PUT" -> {
                if (exchange.getRequestHeaders().getFirst("x-amz-content-sha256") == null) {
                    send(exchange, 400, "<Error><Code>MissingContentSha</Code></Error>");
                    return;
                }
                put(key, exchange.getRequestBody().readAllBytes());
                send(exchange, 200, "");
            }
            case "GET" -> {
                byte[] content = get(key);
                if (content == null) {
                    send(exchange, 404, "<Error><Code>NoSuchKey</Code></Error>");
                } else {
                    sendBytes(exchange, 200, content);
                }
            }
            case "HEAD" -> send(exchange, contains(key) ? 200 : 404, "");
            case "DELETE" -> {
                objects.remove(key);
                modified.remove(key);
                send(exchange, 204, "");
            }
            default -> send(exchange, 405, "<Error><Code>MethodNotAllowed</Code></Error>");
        }
    }

    private void handleBucket(HttpExchange exchange, URI uri, boolean authenticated)
            throws IOException {
        String method = exchange.getRequestMethod();
        if ("HEAD".equals(method)) {
            send(exchange, 200, "");
            return;
        }
        if (!"GET".equals(method)) {
            send(exchange, 405, "<Error><Code>MethodNotAllowed</Code></Error>");
            return;
        }
        if (!authenticated && requireAuth) {
            send(exchange, 403, "<Error><Code>AccessDenied</Code></Error>");
            return;
        }
        Map<String, String> query = query(uri.getRawQuery());
        String prefix = query.getOrDefault("prefix", "");
        int maxKeys = parseInt(query.get("max-keys"), pageSize);
        int limit = Math.max(1, Math.min(maxKeys, pageSize));
        List<String> keys = new ArrayList<>(objects.keySet());
        keys.sort(Comparator.naturalOrder());
        List<String> filtered = keys.stream().filter(key -> key.startsWith(prefix)).toList();
        int start = parseInt(query.get("continuation-token"), 0);
        int end = Math.min(filtered.size(), start + limit);
        List<String> page = filtered.subList(Math.min(start, filtered.size()), end);
        String next = end < filtered.size() ? String.valueOf(end) : null;
        send(exchange, 200, listXml(page, next));
    }

    private String listXml(List<String> keys, String nextToken) {
        StringBuilder xml = new StringBuilder(256);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><ListBucketResult>");
        xml.append("<Name>").append(BUCKET).append("</Name>");
        xml.append("<IsTruncated>").append(nextToken != null).append("</IsTruncated>");
        if (nextToken != null) {
            xml.append("<NextContinuationToken>").append(nextToken)
                    .append("</NextContinuationToken>");
        }
        for (String key : keys) {
            byte[] content = objects.get(key);
            xml.append("<Contents><Key>").append(escapeXml(key)).append("</Key>")
                    .append("<LastModified>").append(modified.get(key)).append("</LastModified>")
                    .append("<Size>").append(content == null ? 0 : content.length).append("</Size>")
                    .append("</Contents>");
        }
        return xml.append("</ListBucketResult>").toString();
    }

    private static Map<String, String> query(String rawQuery) {
        Map<String, String> values = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return values;
        }
        for (String pair : rawQuery.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                values.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
            }
        }
        return values;
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        sendBytes(exchange, status, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange exchange, int status, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/xml");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }
        }
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
