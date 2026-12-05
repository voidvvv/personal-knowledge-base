package com.zhaokx.personalkb.chat.domain;

import java.util.UUID;

/**
 * 6.3 chat_citation 行的领域模型（引用快照，与切片无外键）。
 * similarity 为检索时的余弦相似度。
 */
public record ChatCitation(
        UUID messageId,
        int rank,
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        int chunkIndex,
        String content,
        float similarity) {
}
