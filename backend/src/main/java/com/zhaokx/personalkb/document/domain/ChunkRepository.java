package com.zhaokx.personalkb.document.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 切片仓储（含向量写入与向量检索，检索 SQL 按 6.5/17.6）。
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

    /**
     * 17.10 第 2 行 相似切片检索：同一知识库内最相似切片，排除自身，不设阈值、
     * 不做备忘限额、不做时间解析；默认带备忘有效性条件（includeInvalid=false）。
     * includeInvalid=true 时无效备忘也返回，且每一项带备忘状态与生效/失效/取代信息。
     */
    List<SimilarChunk> searchSimilar(UUID categoryId, double[] queryVector, UUID excludeChunkId,
            int limit, boolean includeInvalid, Instant asOf);

    /**
     * 17.6 会话检索（8.3 步骤 4）：内层带备忘有效性条件与时间范围，外层按来源类型
     * 分别过阈值、加备忘限额；并列按记录时间新的在前，再按切片 id（17.6.2/17.6.3）。
     */
    List<RelevantChunk> searchRelevant(RetrievalQuery query);

    /**
     * docs/05 §2.4/§2.5：检索命中的备忘文档在某一时刻可见的事实版本（已确认）。
     * asOfValid 判业务有效区间，asOfRecorded 判「当时已记录」视角；为空时退回 asOfValid。
     */
    List<ContextFact> findVisibleFacts(List<UUID> documentIds, Instant asOfValid, Instant asOfRecorded);

    /**
     * docs/05 §2.5：业务历史范围按有效区间求交，补录的过去事实同样可见；
     * from/until 为空表示该端不设限。
     */
    List<ContextFact> findFactsIntersecting(List<UUID> documentIds, Instant from, Instant until,
            Instant asOfRecorded);

    /** 17.6.2 检索参数（形状对应 16.9 约定表；memoMax 为 null 表示不限）。 */
    record RetrievalQuery(
            List<UUID> categoryIds,
            double[] queryVector,
            int candidateLimit,
            double minSimilarity,
            double memoMinSimilarity,
            Integer memoMax,
            Instant asOf,
            Instant asOfDayStart,
            Instant rangeFrom,
            Instant rangeUntil,
            int topK,
            Instant validRangeFrom,
            Instant validRangeUntil,
            boolean historyMode,
            String queryEmbeddingModel,
            Instant occurredFrom,
            Instant occurredUntil) {

        /** 兼容旧构造：按记录时间范围、当前有效口径（docs/05 §2.5 之前的调用）。 */
        @SuppressWarnings("checkstyle:ParameterNumber")
        public RetrievalQuery(List<UUID> categoryIds, double[] queryVector, int candidateLimit,
                double minSimilarity, double memoMinSimilarity, Integer memoMax, Instant asOf,
                Instant asOfDayStart, Instant rangeFrom, Instant rangeUntil, int topK) {
            this(categoryIds, queryVector, candidateLimit, minSimilarity, memoMinSimilarity, memoMax,
                    asOf, asOfDayStart, rangeFrom, rangeUntil, topK, null, null, false, null, null, null);
        }

        /** 不按模型隔离候选的旧构造（历史契约夹具用同一模型）。 */
        @SuppressWarnings("checkstyle:ParameterNumber")
        public RetrievalQuery(List<UUID> categoryIds, double[] queryVector, int candidateLimit,
                double minSimilarity, double memoMinSimilarity, Integer memoMax, Instant asOf,
                Instant asOfDayStart, Instant rangeFrom, Instant rangeUntil, int topK,
                Instant validRangeFrom, Instant validRangeUntil, boolean historyMode) {
            this(categoryIds, queryVector, candidateLimit, minSimilarity, memoMinSimilarity, memoMax,
                    asOf, asOfDayStart, rangeFrom, rangeUntil, topK, validRangeFrom, validRangeUntil,
                    historyMode, null, null, null);
        }

        /** 带向量模型、不带事件时间的构造（docs/05 §2.6/§3 的调用）。 */
        @SuppressWarnings("checkstyle:ParameterNumber")
        public RetrievalQuery(List<UUID> categoryIds, double[] queryVector, int candidateLimit,
                double minSimilarity, double memoMinSimilarity, Integer memoMax, Instant asOf,
                Instant asOfDayStart, Instant rangeFrom, Instant rangeUntil, int topK,
                Instant validRangeFrom, Instant validRangeUntil, boolean historyMode,
                String queryEmbeddingModel) {
            this(categoryIds, queryVector, candidateLimit, minSimilarity, memoMinSimilarity, memoMax,
                    asOf, asOfDayStart, rangeFrom, rangeUntil, topK, validRangeFrom, validRangeUntil,
                    historyMode, queryEmbeddingModel, null, null);
        }
    }

    /**
     * 结果行：切片 + 文档标题 + 知识库名称 + 余弦相似度 + 来源类型与记录时间（17.6.3/17.6.6）。
     * docs/05 §3：documentVersion/memoValidFrom/memoValidUntil 供去重身份保留不同版本与区间；
     * 非备忘行这三项为空。
     */
    record RelevantChunk(Chunk chunk, String documentTitle, String categoryName, double similarity,
            SourceType sourceType, Instant recordedAt, int documentVersion, Instant memoValidFrom,
            Instant memoValidUntil, Instant memoOccurredAt, boolean hasDocuments) {

        /** 兼容旧构造：没有版本/区间（只看内容去重的旧调用与单测）。 */
        public RelevantChunk(Chunk chunk, String documentTitle, String categoryName, double similarity,
                SourceType sourceType, Instant recordedAt) {
            this(chunk, documentTitle, categoryName, similarity, sourceType, recordedAt, 0, null, null,
                    null, false);
        }

        /** 带版本/区间、不带事件时间与 scope 的构造（第三批之前的调用）。 */
        public RelevantChunk(Chunk chunk, String documentTitle, String categoryName, double similarity,
                SourceType sourceType, Instant recordedAt, int documentVersion, Instant memoValidFrom,
                Instant memoValidUntil) {
            this(chunk, documentTitle, categoryName, similarity, sourceType, recordedAt, documentVersion,
                    memoValidFrom, memoValidUntil, null, false);
        }
    }

    /**
     * 结果行：切片 + 余弦相似度。备忘维度字段仅 includeInvalid=true 时填充
     * （17.10 第 2 行建议：状态、生效时间、有效期至、被哪条取代）；memoStatus 按 17.3
     * 的判定顺序取 SUPERSEDED/EXPIRED/NOT_STARTED/VALID，非备忘为 null。
     */
    record SimilarChunk(Chunk chunk, double similarity, String memoStatus, Instant memoValidFrom,
            Instant memoValidUntil, UUID memoSupersededBy) {
    }
}
