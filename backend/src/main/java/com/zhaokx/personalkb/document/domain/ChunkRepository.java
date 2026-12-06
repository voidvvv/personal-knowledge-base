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

    /**
     * M4/16.11 会话检索（8.3）：在给定的知识库集合内检索——候选 candidateLimit 条
     * （多库时由调用方按 min(RAG_CANDIDATE_LIMIT × 库数, 50) 放大），相似度不低于
     * minSimilarity，最多取 topK 条，跨库统一按相似度从高到低（并列按 chunk id 升序，
     * 16.9）。结果带文档标题与知识库名称（引用快照与 prompt 需要）。
     */
    List<RelevantChunk> searchRelevant(List<UUID> categoryIds, double[] queryVector,
            int candidateLimit, double minSimilarity, int topK);

    /** 结果行：切片 + 文档标题 + 知识库名称 + 余弦相似度。 */
    record RelevantChunk(Chunk chunk, String documentTitle, String categoryName, double similarity) {
    }

    /** 结果行：切片 + 余弦相似度。 */
    record SimilarChunk(Chunk chunk, double similarity) {
    }
}
