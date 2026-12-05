package com.zhaokx.personalkb.document.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 6.3 kb_chunk 行的领域模型（不含向量数值；向量按需单独加载）。
 */
public record Chunk(
        UUID id,
        UUID documentId,
        UUID categoryId,
        int chunkIndex,
        String headingPath,
        String content,
        int charCount,
        String embeddingModel,
        Integer embeddingDimensions,
        Instant createdAt) {
}
