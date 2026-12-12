package com.zhaokx.personalkb.document.infrastructure.storage;

import com.zhaokx.personalkb.common.config.StorageProperties;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 通用 S3 兼容请求的 SigV4 签名（AWS S3、Cloudflare R2、MinIO 等同一套算法）。
 */
final class S3RequestSigner {

    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String SERVICE = "s3";
    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final String accessKey;
    private final String secretKey;
    private final String sessionToken;
    private final String region;

    S3RequestSigner(StorageProperties.S3 config) {
        this.accessKey = config.accessKey();
        this.secretKey = config.secretKey();
        this.sessionToken = config.sessionToken();
        this.region = config.region();
    }

    /**
     * 计算需要附加到请求上的头（含 Authorization）。返回的 host 只参与签名，
     * 调用方不应再设置 Host（JDK HttpClient 会按 URI 自动设置）。
     */
    Map<String, String> sign(String method, URI uri, String encodedPath, String encodedQuery,
            byte[] payload) {
        Instant now = Instant.now();
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String payloadHash = S3Signer.sha256Hex(payload);
        Map<String, String> headers = new TreeMap<>();
        headers.put("host", uri.getRawAuthority().toLowerCase(Locale.ROOT));
        headers.put("x-amz-content-sha256", payloadHash);
        headers.put("x-amz-date", amzDate);
        if (!sessionToken.isEmpty()) {
            headers.put("x-amz-security-token", sessionToken);
        }
        String signedHeaders = String.join(";", headers.keySet());
        String canonicalHeaders = headers.entrySet().stream()
                .map(entry -> entry.getKey() + ":" + entry.getValue().trim())
                .reduce("", (left, right) -> left + right + "\n");
        String canonicalRequest = method + "\n" + encodedPath + "\n" + encodedQuery + "\n"
                + canonicalHeaders + "\n" + signedHeaders + "\n" + payloadHash;
        String scope = dateStamp + "/" + region + "/" + SERVICE + "/aws4_request";
        String stringToSign = ALGORITHM + "\n" + amzDate + "\n" + scope + "\n"
                + S3Signer.sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        String signature = S3Signer.hmacSha256Hex(signingKey(dateStamp), stringToSign);
        headers.put("Authorization", ALGORITHM + " Credential=" + accessKey + "/" + scope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature);
        return headers;
    }

    private byte[] signingKey(String dateStamp) {
        byte[] dateKey = S3Signer.hmacSha256(
                ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        byte[] regionKey = S3Signer.hmacSha256(dateKey, region);
        byte[] serviceKey = S3Signer.hmacSha256(regionKey, SERVICE);
        return S3Signer.hmacSha256(serviceKey, "aws4_request");
    }
}
