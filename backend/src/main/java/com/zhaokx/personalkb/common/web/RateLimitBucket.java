package com.zhaokx.personalkb.common.web;

/**
 * 限流桶分类（12.4）：对话最紧、入库次之、其余用默认值。
 */
public enum RateLimitBucket {
    DEFAULT, CHAT, INGEST;

    public static RateLimitBucket classify(String uri, String method) {
        if (uri.startsWith("/api/v1/chat")) {
            return CHAT;
        }
        boolean isIngest = uri.equals("/api/v1/documents") && "POST".equals(method);
        boolean isWeb = uri.startsWith("/api/v1/web-pages");
        if (isIngest || isWeb) {
            return INGEST;
        }
        return DEFAULT;
    }
}
