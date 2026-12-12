package com.zhaokx.personalkb.document.infrastructure.storage;

import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.domain.StorageException;
import com.zhaokx.personalkb.document.domain.StorageKey;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 通用 S3 兼容对象存储实现：签名用 SigV4，R2 只需 endpoint + region=auto + bucket +
 * 凭据即可；MinIO/其他兼容厂商改 endpoint 与 path-style。对象键 = 配置前缀 + 逻辑键，
 * 数据库里的历史 storage_key 不变。
 *
 * <p>安全与稳定性：写对象默认不带公开 ACL（桶应保持私有，{@code verifyAccess} 会做匿名
 * 读探测）；列表按 ListObjectsV2 分页拉全量；限流/5xx/网络错误按指数退避重试；
 * 连接与请求超时可配；所有键先过 {@link StorageKey} 校验，拒绝越界路径。
 */
public class S3FileStorage implements FileStorage {

    private static final byte[] EMPTY = new byte[0];
    private static final int LIST_PAGE_SIZE = 1000;
    private static final int MAX_LISTED_OBJECTS = 1_000_000;

    private final StorageProperties.S3 config;
    private final S3RequestSigner signer;
    private final HttpClient http;
    private final URI endpointUri;
    private final String accessKeyHint;

    public S3FileStorage(StorageProperties.S3 config) {
        if (config == null) {
            throw new StorageException("STORAGE_TYPE=s3 但缺少 S3 配置");
        }
        requireConfigured(config);
        this.config = config;
        this.signer = new S3RequestSigner(config);
        this.endpointUri = parseEndpoint(config.normalizedEndpoint());
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(config.connectTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.accessKeyHint = mask(config.accessKey());
        if (config.verifyOnStartup()) {
            verifyAccess(config.requirePrivate());
        }
    }

    @Override
    public long store(String key, byte[] content) {
        StorageKey.requireValid(key);
        Map<String, String> query = Map.of();
        String path = buildPath(rawObjectPath(key));
        HttpResponse<byte[]> response = execute("PUT", key,
                request("PUT", uri(path, query), path, query, content));
        requireStatus(response, "写入", key, 200, 201, 204);
        return content.length;
    }

    @Override
    public byte[] read(String key) {
        StorageKey.requireValid(key);
        Map<String, String> query = Map.of();
        String path = buildPath(rawObjectPath(key));
        HttpResponse<byte[]> response = execute("GET", key,
                request("GET", uri(path, query), path, query, EMPTY));
        if (response.statusCode() == 404) {
            throw new StorageException("S3 对象不存在: " + key);
        }
        requireStatus(response, "读取", key, 200);
        return response.body();
    }

    @Override
    public void delete(String key) {
        StorageKey.requireValid(key);
        Map<String, String> query = Map.of();
        String path = buildPath(rawObjectPath(key));
        HttpResponse<byte[]> response = execute("DELETE", key,
                request("DELETE", uri(path, query), path, query, EMPTY));
        requireStatus(response, "删除", key, 200, 204, 404);
    }

    @Override
    public boolean exists(String key) {
        StorageKey.requireValid(key);
        Map<String, String> query = Map.of();
        String path = buildPath(rawObjectPath(key));
        HttpResponse<byte[]> response = execute("HEAD", key,
                request("HEAD", uri(path, query), path, query, EMPTY));
        if (response.statusCode() == 404) {
            return false;
        }
        requireStatus(response, "探测", key, 200, 204);
        return true;
    }

    @Override
    public List<StoredObject> list() {
        List<StoredObject> objects = new ArrayList<>();
        String token = null;
        Set<String> seenTokens = new HashSet<>();
        do {
            token = fetchPage(objects, token, seenTokens);
        } while (token != null);
        objects.sort(Comparator.comparing(StoredObject::key));
        return objects;
    }

    @Override
    public String backendName() {
        return "s3";
    }

    /** 访问键（脱敏）只用于排障提示，不参与签名。 */
    public String accessKeyHint() {
        return accessKeyHint;
    }

    /**
     * 校验凭据与桶可访问，并按需做匿名探测确认桶是私有的。
     * 建议在切换前单独运行（迁移脚本 verify 模式），而不是每次启动都联网。
     */
    public void verifyAccess(boolean requirePrivate) {
        String path = buildPath(rawBucketPath());
        Map<String, String> query = Map.of();
        HttpResponse<byte[]> response = execute("HEAD-BUCKET", null,
                request("HEAD", uri(path, query), path, query, EMPTY));
        if (response.statusCode() == 404) {
            throw new StorageException("S3 桶不存在或不可访问: " + config.bucket());
        }
        requireStatus(response, "探测桶", null, 200, 204);
        if (requirePrivate) {
            verifyPrivateBucket();
        }
    }

    private void verifyPrivateBucket() {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("list-type", "2");
        query.put("max-keys", "1");
        String listPath = buildPath(rawBucketPath());
        HttpResponse<byte[]> anonymousList = sendAnonymous(uri(listPath, query));
        if (anonymousList.statusCode() == 200) {
            throw new StorageException("S3 桶允许匿名列出，要求私有桶");
        }
        String probePath = buildPath(rawObjectPath("verify-private-probe-" + Instant.now().toEpochMilli()));
        HttpResponse<byte[]> anonymousGet = sendAnonymous(uri(probePath, Map.of()));
        if (anonymousGet.statusCode() == 200 || anonymousGet.statusCode() == 404) {
            throw new StorageException("S3 桶疑似允许匿名读取（匿名探测返回 "
                    + anonymousGet.statusCode() + "），请确认桶策略为私有");
        }
    }

    private String fetchPage(List<StoredObject> objects, String token, Set<String> seenTokens) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("list-type", "2");
        query.put("max-keys", String.valueOf(LIST_PAGE_SIZE));
        if (!config.prefix().isEmpty()) {
            query.put("prefix", config.prefix() + "/");
        }
        if (token != null) {
            query.put("continuation-token", token);
        }
        String path = buildPath(rawBucketPath());
        HttpResponse<byte[]> response = execute("LIST", null,
                request("GET", uri(path, query), path, query, EMPTY));
        requireStatus(response, "列表", null, 200);
        S3ListParser.Page page = S3ListParser.parse(response.body(), config.prefix());
        objects.addAll(page.objects());
        if (objects.size() > MAX_LISTED_OBJECTS) {
            throw new StorageException("S3 列表对象数超过上限 " + MAX_LISTED_OBJECTS);
        }
        if (!page.truncated()) {
            return null;
        }
        String next = page.nextToken();
        if (next == null || next.isBlank()) {
            throw new StorageException("S3 列表响应缺少分页令牌");
        }
        if (!seenTokens.add(next)) {
            throw new StorageException("S3 列表分页令牌重复");
        }
        return next;
    }

    private HttpResponse<byte[]> execute(String operation, String key, HttpRequest request) {
        StorageException lastFailure = null;
        for (int attempt = 0; attempt <= config.maxRetries(); attempt++) {
            try {
                HttpResponse<byte[]> response =
                        http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                if (isRetryable(response.statusCode()) && attempt < config.maxRetries()) {
                    sleepBackoff(attempt);
                    continue;
                }
                return response;
            } catch (IOException ex) {
                lastFailure = new StorageException(operation + " 网络失败" + keySuffix(key), ex);
                if (attempt >= config.maxRetries()) {
                    throw lastFailure;
                }
                sleepBackoff(attempt);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new StorageException(operation + " 被中断" + keySuffix(key), ex);
            }
        }
        throw lastFailure == null ? new StorageException(operation + " 失败") : lastFailure;
    }

    private HttpResponse<byte[]> sendAnonymous(URI uri) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(config.requestTimeoutSeconds()))
                    .GET()
                    .build();
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException ex) {
            throw new StorageException("S3 匿名探测网络失败", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new StorageException("S3 匿名探测被中断", ex);
        }
    }

    private HttpRequest request(String method, URI uri, String encodedPath,
            Map<String, String> query, byte[] payload) {
        Map<String, String> headers = signer.sign(method, uri, encodedPath,
                S3Signer.canonicalQuery(query), payload);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(config.requestTimeoutSeconds()));
        for (Map.Entry<String, String> header : headers.entrySet()) {
            if (!"host".equals(header.getKey())) {
                builder.header(header.getKey(), header.getValue());
            }
        }
        if ("PUT".equals(method)) {
            builder.PUT(HttpRequest.BodyPublishers.ofByteArray(payload));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return builder.build();
    }

    private URI uri(String encodedPath, Map<String, String> query) {
        String scheme = endpointUri.getScheme();
        String authority = config.pathStyle()
                ? endpointUri.getRawAuthority()
                : config.bucket() + "." + endpointUri.getRawAuthority();
        String queryString = S3Signer.canonicalQuery(query);
        String url = scheme + "://" + authority + encodedPath
                + (queryString.isEmpty() ? "" : "?" + queryString);
        return URI.create(url);
    }

    private String rawObjectPath(String key) {
        String objectKey = StorageKey.toObjectKey(config.prefix(), key);
        return config.pathStyle()
                ? "/" + config.bucket() + "/" + objectKey
                : "/" + objectKey;
    }

    private String rawBucketPath() {
        return config.pathStyle() ? "/" + config.bucket() : "/";
    }

    private String buildPath(String rawPath) {
        String base = endpointUri.getRawPath();
        if (base == null || base.isBlank() || "/".equals(base)) {
            return S3Signer.encodePath(rawPath);
        }
        return S3Signer.encodePath(base + rawPath);
    }

    private void requireStatus(HttpResponse<byte[]> response, String operation, String key,
            int... accepted) {
        for (int status : accepted) {
            if (response.statusCode() == status) {
                return;
            }
        }
        throw failure(operation, key, response);
    }

    private static StorageException failure(String operation, String key,
            HttpResponse<byte[]> response) {
        String code = extractCode(response.body());
        String detail = "S3 " + operation + " 失败: HTTP " + response.statusCode()
                + (code.isEmpty() ? "" : " (" + code + ")") + keySuffix(key);
        return new StorageException(detail);
    }

    private static String keySuffix(String key) {
        return key == null ? "" : " key=" + key;
    }

    /** 从错误 XML 里粗取 Code 字段；不追求完整 XML 解析，错误体很小。 */
    private static String extractCode(byte[] body) {
        if (body == null || body.length == 0) {
            return "";
        }
        String text = new String(body, StandardCharsets.UTF_8);
        int start = text.indexOf("<Code>");
        int end = text.indexOf("</Code>");
        if (start < 0 || end <= start) {
            return "";
        }
        String code = text.substring(start + "<Code>".length(), end).trim();
        return code.length() > 64 ? "" : code;
    }

    private static boolean isRetryable(int status) {
        return status == 408 || status == 429 || status == 500 || status == 502
                || status == 503 || status == 504;
    }

    private static void sleepBackoff(int attempt) {
        long delay = Math.min(2000L, 100L << Math.min(attempt, 5));
        try {
            Thread.sleep(delay);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new StorageException("S3 重试等待被中断", ex);
        }
    }

    private static void requireConfigured(StorageProperties.S3 config) {
        List<String> missing = new ArrayList<>();
        if (config.endpoint().isBlank()) {
            missing.add("STORAGE_S3_ENDPOINT");
        }
        if (config.bucket().isBlank()) {
            missing.add("STORAGE_S3_BUCKET");
        }
        if (config.region().isBlank()) {
            missing.add("STORAGE_S3_REGION");
        }
        if (config.accessKey().isBlank()) {
            missing.add("STORAGE_S3_ACCESS_KEY");
        }
        if (config.secretKey().isBlank()) {
            missing.add("STORAGE_S3_SECRET_KEY");
        }
        if (!missing.isEmpty()) {
            throw new StorageException("S3 存储配置不完整：" + String.join(", ", missing));
        }
    }

    private static URI parseEndpoint(String endpoint) {
        try {
            URI uri = URI.create(endpoint);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException("缺少 scheme/host");
            }
            if (!"http".equalsIgnoreCase(uri.getScheme())
                    && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new IllegalArgumentException("只支持 http/https");
            }
            return uri;
        } catch (RuntimeException ex) {
            throw new StorageException("STORAGE_S3_ENDPOINT 不合法", ex);
        }
    }

    private static String mask(String value) {
        return value == null || value.isBlank() ? "" : "***";
    }
}
