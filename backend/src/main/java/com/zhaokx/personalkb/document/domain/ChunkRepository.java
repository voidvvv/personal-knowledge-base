package com.zhaokx.personalkb.document.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 切片仓储（含向量写入与向量检索，检索 SQL 按 6.5）。
 */
public interface ChunkRepository {

    void deleteByDocument(UUID documentId);

    /** 批量写入切片与向量（同一事务内与 markReady 一起执行）。 */
    void insertAll(List<ChunkInsert> chunks);

    Optional<Chunk> findById(UUID id);

    long countByDocument(UUID documentId, String contentPattern);

    List<Chunk> findByDocument(UUID documentId, String contentPattern, int offset, int limit);

    /** 向量全量数值；切片不存在返回 empty。 */
    Optional<double[]> loadVector(UUID chunkId);

    /** 6.5 向量检索：同一知识库内最相似切片，排除给定的切片自身（可为 null）。 */
    List<SimilarChunk> searchSimilar(UUID categoryId, double[] queryVector, UUID excludeChunkId, int limit);

    /** 结果行：切片 + 余弦相似度。 */
    record SimilarChunk(Chunk chunk, double similarity) {
    }
}
