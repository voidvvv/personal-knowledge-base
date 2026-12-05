package com.zhaokx.personalkb.document.domain;

import java.util.UUID;

/**
 * 切片写入载荷：切片字段 + 向量。id 与索引由调用方给定（顺序即 chunk_index）。
 */
public record ChunkInsert(
        UUID id,
        UUID documentId,
        UUID categoryId,
        int chunkIndex,
        String headingPath,
        String content,
        int charCount,
        String embeddingModel,
        double[] embedding) {
}
