package com.zhaokx.personalkb.document.domain;

/**
 * 存储键校验与「逻辑键 ↔ 对象键」换算。
 *
 * <p>数据库里的 {@code storage_key} 始终是服务端生成的逻辑键（{@code {uuid}.{ext}}），
 * 对象存储的 {@code STORAGE_S3_PREFIX} 只在物理对象名前面加一段，不进数据库——
 * 这样从本地切到对象存储、或换厂商时历史键完全不变，也无需迁移数据库。
 *
 * <p>校验是安全清理的第一道门：拒绝空键、绝对路径、反斜杠、控制字符与 {@code .}/{@code ..}
 * 路径段，避免拼出存储目录/桶前缀之外的键。
 */
public final class StorageKey {

    private static final int MAX_KEY_LENGTH = 1024;

    private StorageKey() {
    }

    /** 逻辑键是否安全（不含前缀；只允许相对的多段路径）。 */
    public static boolean isSafeKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            return false;
        }
        if (key.startsWith("/") || key.indexOf('\\') >= 0 || key.indexOf('\0') >= 0) {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return false;
            }
        }
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }

    /** 校验并在不合法时抛 {@link StorageException}。 */
    public static String requireValid(String key) {
        if (!isSafeKey(key)) {
            throw new StorageException("存储键不合法");
        }
        return key;
    }

    /** 前缀规整：去首尾斜杠，拒绝空段/点段；空串表示对象直接放在桶根。 */
    public static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return "";
        }
        String normalized = prefix.trim().replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        for (String segment : normalized.split("/")) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new StorageException("存储前缀不合法");
            }
        }
        return normalized;
    }

    /** 逻辑键 → 对象键（前缀 + "/" + 键）。 */
    public static String toObjectKey(String prefix, String key) {
        requireValid(key);
        return prefix == null || prefix.isEmpty() ? key : prefix + "/" + key;
    }

    /** 对象键 → 逻辑键；对象不在配置前缀内时抛 {@link StorageException}（list 时跳过）。 */
    public static String fromObjectKey(String prefix, String objectKey) {
        if (prefix == null || prefix.isEmpty()) {
            return requireValid(objectKey);
        }
        String expected = prefix + "/";
        if (!objectKey.startsWith(expected)) {
            throw new StorageException("对象键不在存储前缀内");
        }
        return requireValid(objectKey.substring(expected.length()));
    }
}
