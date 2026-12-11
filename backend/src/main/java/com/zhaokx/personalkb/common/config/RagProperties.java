package com.zhaokx.personalkb.common.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 检索与对话配置（10.2 RAG_* / CHAT_*）。备忘门槛/限额与时间解析四项为 17.11 新增。
 */
@ConfigurationProperties(prefix = "app.rag")
public record RagProperties(
        boolean queryRewriteEnabled,
        int candidateLimit,
        int topK,
        double minSimilarity,
        double memoMinSimilarity,
        int memoMaxInContext,
        boolean timeParseEnabled,
        List<String> timeKeywords) {

    public RagProperties {
        if (candidateLimit < 1 || topK < 1 || topK > candidateLimit) {
            throw new IllegalArgumentException("RAG_TOP_K 必须为正且不大于 RAG_CANDIDATE_LIMIT");
        }
        if (minSimilarity < 0 || minSimilarity > 1) {
            throw bad("RAG_MIN_SIMILARITY");
        }
        if (memoMinSimilarity < 0 || memoMinSimilarity > 1) {
            throw bad("RAG_MEMO_MIN_SIMILARITY");
        }
        if (memoMaxInContext < 0) {
            throw new IllegalArgumentException("RAG_MEMO_MAX_IN_CONTEXT 必须为 0 或正整数");
        }
        if (timeKeywords == null || timeKeywords.isEmpty()) {
            throw new IllegalArgumentException("RAG_TIME_KEYWORDS 不能为空");
        }
    }

    private static IllegalArgumentException bad(String name) {
        return new IllegalArgumentException(name + " 必须在 0 与 1 之间");
    }
}
