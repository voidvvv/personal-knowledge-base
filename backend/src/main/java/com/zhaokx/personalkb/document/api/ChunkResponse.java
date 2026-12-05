package com.zhaokx.personalkb.document.api;

import com.zhaokx.personalkb.document.domain.Chunk;
import java.util.UUID;

/**
 * 7.5 切片列表项（不含向量数值，向量单独取）。
 */
public record ChunkResponse(
        UUID id,
        UUID documentId,
        int chunkIndex,
        String headingPath,
        String content,
        int charCount,
        String embeddingModel,
        Integer embeddingDimensions) {

    public static ChunkResponse from(Chunk chunk) {
        return new ChunkResponse(chunk.id(), chunk.documentId(), chunk.chunkIndex(), chunk.headingPath(),
                chunk.content(), chunk.charCount(), chunk.embeddingModel(), chunk.embeddingDimensions());
    }
}
