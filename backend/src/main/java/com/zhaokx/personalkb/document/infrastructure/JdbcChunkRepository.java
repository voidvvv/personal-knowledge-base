package com.zhaokx.personalkb.document.infrastructure;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkInsert;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 切片仓储实现：向量列经 PGvector 写入（CAST 为 vector），检索按 6.5 的
 * 物化 CTE 写法并在事务内开启迭代扫描。
 */
@Repository
public class JdbcChunkRepository implements ChunkRepository {

    private static final String SELECT_BASE = """
            SELECT k.id, k.document_id, k.category_id, k.chunk_index, k.heading_path,
                   k.content, k.char_count, k.embedding_model,
                   d.embedding_dimensions AS embedding_dimensions, k.created_at
            FROM kb_chunk k
            JOIN kb_document d ON d.id = k.document_id
            """;

    /** /similar 不设相似度阈值（7.5 只说"同一知识库内最相似"）；-1 兼容 mock 网关的随机向量（余弦可能为负）。 */
    private static final double MIN_SIMILARITY = -1.0;

    private final JdbcClient jdbcClient;
    private final ChunkRowMapper rowMapper = new ChunkRowMapper();

    public JdbcChunkRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void deleteByDocument(UUID documentId) {
        jdbcClient.sql("DELETE FROM kb_chunk WHERE document_id = :documentId")
                .param("documentId", documentId)
                .update();
    }

    @Override
    public void insertAll(List<ChunkInsert> chunks) {
        for (ChunkInsert chunk : chunks) {
            jdbcClient.sql("""
                    INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                        content, char_count, embedding, embedding_model)
                    VALUES (:id, :documentId, :categoryId, :chunkIndex, :headingPath,
                        :content, :charCount, CAST(:embedding AS vector), :embeddingModel)
                    """)
                    .param("id", chunk.id())
                    .param("documentId", chunk.documentId())
                    .param("categoryId", chunk.categoryId())
                    .param("chunkIndex", chunk.chunkIndex())
                    .param("headingPath", chunk.headingPath())
                    .param("content", chunk.content())
                    .param("charCount", chunk.charCount())
                    .param("embedding", toFloatVector(chunk.embedding()))
                    .param("embeddingModel", chunk.embeddingModel())
                    .update();
        }
    }

    @Override
    public Optional<Chunk> findById(UUID id) {
        return jdbcClient.sql(SELECT_BASE + " WHERE k.id = :id")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    @Override
    public long countByDocument(UUID documentId, String contentPattern) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_chunk WHERE document_id = :documentId"
                        + (contentPattern == null ? "" : " AND content ILIKE :contentPattern"))
                .param("documentId", documentId)
                .param("contentPattern", contentPattern)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public List<Chunk> findByDocument(UUID documentId, String contentPattern, int offset, int limit) {
        String where = contentPattern == null
                ? " WHERE k.document_id = :documentId"
                : " WHERE k.document_id = :documentId AND k.content ILIKE :contentPattern";
        return jdbcClient.sql(SELECT_BASE + where + " ORDER BY k.chunk_index ASC LIMIT :limit OFFSET :offset")
                .param("documentId", documentId)
                .param("contentPattern", contentPattern)
                .param("offset", offset)
                .param("limit", limit)
                .query(rowMapper)
                .list();
    }

    @Override
    public Optional<double[]> loadVector(UUID chunkId) {
        return jdbcClient.sql("SELECT embedding FROM kb_chunk WHERE id = :id")
                .param("id", chunkId)
                .query((rs, rowNum) -> parseVector(rs.getString("embedding")))
                .optional();
    }

    @Override
    public List<SimilarChunk> searchSimilar(UUID categoryId, double[] queryVector, UUID excludeChunkId, int limit) {
        // SET LOCAL 只对当前事务生效：调用方（application 层）持有事务
        jdbcClient.sql("SET LOCAL hnsw.ef_search = 100").update();
        jdbcClient.sql("SET LOCAL hnsw.iterative_scan = strict_order").update();
        PGvector query = toFloatVector(queryVector);
        String excludeCondition = excludeChunkId == null ? "" : " AND k.id <> :excludeChunkId";
        return jdbcClient.sql("""
                        WITH nearest AS MATERIALIZED (
                            SELECT k.id, k.document_id, k.category_id, k.chunk_index, k.heading_path,
                                   k.content, k.char_count, k.embedding_model, d.embedding_dimensions,
                                   k.created_at,
                                   1 - (k.embedding <=> CAST(:queryVector AS vector)) AS similarity
                            FROM kb_chunk k
                            JOIN kb_document d ON d.id = k.document_id
                            WHERE k.category_id = :categoryId%s
                            ORDER BY k.embedding <=> CAST(:queryVector AS vector)
                            LIMIT :candidateLimit
                        )
                        SELECT * FROM nearest
                        WHERE similarity >= :minSimilarity
                        ORDER BY similarity DESC
                        LIMIT :topK
                        """.formatted(excludeCondition))
                .param("queryVector", query)
                .param("categoryId", categoryId)
                .param("excludeChunkId", excludeChunkId)
                .param("candidateLimit", limit)
                .param("minSimilarity", MIN_SIMILARITY)
                .param("topK", limit)
                .query((rs, rowNum) -> new SimilarChunk(rowMapper.mapRow(rs, rowNum), rs.getDouble("similarity")))
                .list();
    }

    /** double[] → PGvector（pgvector 存储为 float4）。 */
    private static PGvector toFloatVector(double[] values) {
        float[] floats = new float[values.length];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = (float) values[i];
        }
        return new PGvector(floats);
    }

    /** pgvector 文本 "[a,b,c]" → double[]。 */
    private static double[] parseVector(String text) {
        String inner = text.strip();
        if (inner.startsWith("[")) {
            inner = inner.substring(1);
        }
        if (inner.endsWith("]")) {
            inner = inner.substring(0, inner.length() - 1);
        }
        if (inner.isEmpty()) {
            return new double[0];
        }
        String[] parts = inner.split(",");
        double[] values = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = Double.parseDouble(parts[i].strip());
        }
        return values;
    }
}
