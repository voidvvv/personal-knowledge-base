package com.zhaokx.personalkb.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 检索与对话配置（10.2 RAG_* / CHAT_*）。
 */
@ConfigurationProperties(prefix = "app.rag")
public record RagProperties(
        boolean queryRewriteEnabled,
        int candidateLimit,
        int topK,
        double minSimilarity) {

    public RagProperties {
        if (candidateLimit < 1 || topK < 1 || topK > candidateLimit) {
            throw new IllegalArgumentException("RAG_TOP_K 必须为正且不大于 RAG_CANDIDATE_LIMIT");
        }
        if (minSimilarity < 0 || minSimilarity > 1) {
            throw new IllegalArgumentException("RAG_MIN_SIMILARITY 必须在 0 与 1 之间");
        }
    }
}
