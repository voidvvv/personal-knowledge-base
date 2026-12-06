package com.zhaokx.personalkb.document.infrastructure;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkInsert;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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

    private static final String INSERT_SQL = """
            INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                content, char_count, embedding, embedding_model)
            VALUES (:id, :documentId, :categoryId, :chunkIndex, :headingPath,
                :content, :charCount, CAST(:embedding AS vector), :embeddingModel)
            """;

    private final JdbcClient jdbcClient;
    private final NamedParameterJdbcTemplate batchTemplate;
    private final ChunkRowMapper rowMapper = new ChunkRowMapper();

    public JdbcChunkRepository(JdbcClient jdbcClient, NamedParameterJdbcTemplate batchTemplate) {
        this.jdbcClient = jdbcClient;
        this.batchTemplate = batchTemplate;
    }

    @Override
    public void deleteByDocument(UUID documentId) {
        jdbcClient.sql("DELETE FROM kb_chunk WHERE document_id = :documentId")
                .param("documentId", documentId)
                .update();
    }

    /** B1（M2 评审）：切片批量插入（方案 8.1 第六步），一次 round-trip 提交全部切片。 */
    @Override
    public void insertAll(List<ChunkInsert> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        batchTemplate.batchUpdate(INSERT_SQL, chunks.stream()
                .map(chunk -> new MapSqlParameterSource()
                        .addValue("id", chunk.id())
                        .addValue("documentId", chunk.documentId())
                        .addValue("categoryId", chunk.categoryId())
                        .addValue("chunkIndex", chunk.chunkIndex())
                        .addValue("headingPath", chunk.headingPath())
                        .addValue("content", chunk.content())
                        .addValue("charCount", chunk.charCount())
                        .addValue("embedding", toFloatVector(chunk.embedding()))
                        .addValue("embeddingModel", chunk.embeddingModel()))
                .toArray(MapSqlParameterSource[]::new));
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
        List<RelevantChunk> rows = search(List.of(categoryId), queryVector, excludeChunkId, limit, MIN_SIMILARITY, limit);
        List<SimilarChunk> result = new ArrayList<>();
        for (RelevantChunk row : rows) {
            result.add(new SimilarChunk(row.chunk(), row.similarity()));
        }
        return result;
    }

    @Override
    public List<RelevantChunk> searchRelevant(List<UUID> categoryIds, double[] queryVector,
            int candidateLimit, double minSimilarity, int topK) {
        return search(categoryIds, queryVector, null, candidateLimit, minSimilarity, topK);
    }

    /**
     * 6.5/16.11 检索 SQL（物化 CTE + 迭代扫描，SET LOCAL 在调用方事务内生效）。
     * /similar 与会话检索共用：/similar 无阈值（-1，兼容 mock 随机向量余弦为负），
     * 会话检索带 RAG_MIN_SIMILARITY。SELECT 带 d.title 与 c.name 供引用快照使用。
     * 16.11：过滤条件为 category_id = ANY(:categoryIds)（多库 ANY 过滤，单库同形状）；
     * 16.9：相似度并列时按 chunk id 升序（外层 ORDER BY similarity DESC, id ASC）。
     */
    private List<RelevantChunk> search(List<UUID> categoryIds, double[] queryVector, UUID excludeChunkId,
            int candidateLimit, double minSimilarity, int topK) {
        jdbcClient.sql("SET LOCAL hnsw.ef_search = 100").update();
        jdbcClient.sql("SET LOCAL hnsw.iterative_scan = strict_order").update();
        PGvector query = toFloatVector(queryVector);
        String excludeCondition = excludeChunkId == null ? "" : " AND k.id <> :excludeChunkId";
        return jdbcClient.sql("""
                        WITH nearest AS MATERIALIZED (
                            SELECT k.id, k.document_id, k.category_id, k.chunk_index, k.heading_path,
                                   k.content, k.char_count, k.embedding_model, d.embedding_dimensions,
                                   d.title AS document_title, c.name AS category_name, k.created_at,
                                   1 - (k.embedding <=> CAST(:queryVector AS vector)) AS similarity
                            FROM kb_chunk k
                            JOIN kb_document d ON d.id = k.document_id
                            JOIN kb_category c ON c.id = k.category_id
                            WHERE k.category_id = ANY(CAST(:categoryIds AS uuid[]))%s
                            ORDER BY k.embedding <=> CAST(:queryVector AS vector)
                            LIMIT :candidateLimit
                        )
                        SELECT * FROM nearest
                        WHERE similarity >= :minSimilarity
                        ORDER BY similarity DESC, id ASC
                        LIMIT :topK
                        """.formatted(excludeCondition))
                .param("queryVector", query)
                .param("categoryIds", uuidArrayLiteral(categoryIds))
                .param("excludeChunkId", excludeChunkId)
                .param("candidateLimit", candidateLimit)
                .param("minSimilarity", minSimilarity)
                .param("topK", topK)
                .query((rs, rowNum) -> new RelevantChunk(rowMapper.mapRow(rs, rowNum),
                        rs.getString("document_title"), rs.getString("category_name"), rs.getDouble("similarity")))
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

    /**
     * UUID 列表 → Postgres uuid[] 字面量（{a,b,c}），供 ANY(CAST(:categoryIds AS uuid[])) 用
     * （16.11 多库过滤）。UUID 的类型化字符串输出无注入面。
     */
    private static String uuidArrayLiteral(List<UUID> categoryIds) {
        StringBuilder literal = new StringBuilder("{");
        for (int i = 0; i < categoryIds.size(); i++) {
            if (i > 0) {
                literal.append(',');
            }
            literal.append(categoryIds.get(i));
        }
        return literal.append('}').toString();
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
