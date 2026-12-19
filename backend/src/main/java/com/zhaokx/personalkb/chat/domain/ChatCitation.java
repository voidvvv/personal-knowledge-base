package com.zhaokx.personalkb.chat.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 6.3 chat_citation 行的领域模型（引用快照，与切片无外键）。
 * similarity 为检索时的余弦相似度；16.11 起 category_name 为检索时所属知识库名称，
 * 存量引用（V5 之前写入）该列为 null，界面不显示库名徽标。
 * 17.2.4：source_type 与 recorded_at 为 V8 起的两个可空列，老引用为 null；
 * 读取侧的界面呈现归第三批。
 */
public record ChatCitation(
        UUID messageId,
        int rank,
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        String categoryName,
        int chunkIndex,
        String content,
        float similarity,
        String sourceType,
        Instant recordedAt,
        String fileState,
        Integer fileRevision,
        UUID fileCategory) {

    @SuppressWarnings("checkstyle:ParameterNumber")
    public ChatCitation(UUID messageId, int rank, UUID chunkId, UUID documentId, String documentTitle,
            String categoryName, int chunkIndex, String content, float similarity, String sourceType, Instant recordedAt) {
        this(messageId, rank, chunkId, documentId, documentTitle, categoryName, chunkIndex, content, similarity,
                sourceType, recordedAt, null, null, null);
    }
}
