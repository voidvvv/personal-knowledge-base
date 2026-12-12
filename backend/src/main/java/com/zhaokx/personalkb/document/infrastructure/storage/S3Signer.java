package com.zhaokx.personalkb.document.infrastructure.storage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * AWS Signature V4 的纯函数部分：URI/查询串编码、SHA-256 与 HMAC。
 * 只被 S3RequestSigner 与 S3FileStorage 调用，不持有任何凭据。
 */
final class S3Signer {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private S3Signer() {
    }

    /** RFC 3986 编码（unreserved 之外的字节全转 %XX，空格是 %20 不是 +）。 */
    static String encode(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length * 3);
        for (byte raw : bytes) {
            int c = raw & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                encoded.append((char) c);
            } else {
                encoded.append('%').append(HEX[c >>> 4]).append(HEX[c & 0x0F]);
            }
        }
        return encoded.toString();
    }

    /** 路径编码：保留 / 作为分隔符，逐段编码。 */
    static String encodePath(String path) {
        String[] segments = path.split("/", -1);
        StringBuilder encoded = new StringBuilder(path.length());
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                encoded.append('/');
            }
            encoded.append(encode(segments[i]));
        }
        return encoded.toString();
    }

    /** 规范化查询串：按编码后的名字、值排序，输出 name=value&...。 */
    static String canonicalQuery(Map<String, String> query) {
        if (query == null || query.isEmpty()) {
            return "";
        }
        List<String[]> pairs = new ArrayList<>(query.size());
        for (Map.Entry<String, String> entry : query.entrySet()) {
            pairs.add(new String[] {encode(entry.getKey()), encode(entry.getValue())});
        }
        pairs.sort(Comparator.<String[], String>comparing(pair -> pair[0])
                .thenComparing(pair -> pair[1]));
        return pairs.stream()
                .map(pair -> pair[0] + "=" + pair[1])
                .collect(Collectors.joining("&"));
    }

    static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }

    static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("JVM 缺少 HMAC-SHA256", ex);
        }
    }

    static String hmacSha256Hex(byte[] key, String data) {
        return HexFormat.of().formatHex(hmacSha256(key, data));
    }
}
