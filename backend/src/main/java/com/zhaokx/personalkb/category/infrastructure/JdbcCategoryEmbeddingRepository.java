package com.zhaokx.personalkb.category.infrastructure;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.category.domain.CategoryEmbedding;
import com.zhaokx.personalkb.category.domain.CategoryEmbeddingBackfillTarget;
import com.zhaokx.personalkb.category.domain.CategoryEmbeddingRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 16.10 描述向量仓储实现：JdbcClient + PGvector。upsert 用 ON CONFLICT DO UPDATE，
 * 每次写都刷新 updated_at，供回填条件与 kb_category.updated_at 比对。
 */
@Repository
public class JdbcCategoryEmbeddingRepository implements CategoryEmbeddingRepository {

    private final JdbcClient jdbcClient;

    public JdbcCategoryEmbeddingRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void upsert(UUID categoryId, double[] embedding, String model) {
        PGvector vector = toFloatVector(embedding);
        jdbcClient.sql("""
                INSERT INTO kb_category_embedding (category_id, embedding, embedding_model)
                VALUES (:id, CAST(:embedding AS vector), :model)
                ON CONFLICT (category_id) DO UPDATE
                SET embedding = EXCLUDED.embedding,
                    embedding_model = EXCLUDED.embedding_model,
                    updated_at = now()
                """)
                .param("id", categoryId)
                .param("embedding", vector.toString())
                .param("model", model)
                .update();
    }

    @Override
    public void deleteByCategoryId(UUID categoryId) {
        jdbcClient.sql("DELETE FROM kb_category_embedding WHERE category_id = :id")
                .param("id", categoryId)
                .update();
    }

    @Override
    public List<CategoryEmbeddingBackfillTarget> findBackfillTargets() {
        return jdbcClient.sql("""
                SELECT c.id AS category_id, c.description
                FROM kb_category c
                LEFT JOIN kb_category_embedding e ON e.category_id = c.id
                WHERE c.description IS NOT NULL AND c.description <> ''
                  AND (e.category_id IS NULL OR e.updated_at < c.updated_at)
                """)
                .query((rs, rowNum) -> new CategoryEmbeddingBackfillTarget(
                        rs.getObject("category_id", UUID.class),
                        rs.getString("description")))
                .list();
    }

    @Override
    public Optional<CategoryEmbedding> findByCategoryId(UUID categoryId) {
        return jdbcClient.sql("""
                SELECT embedding, embedding_model, updated_at
                FROM kb_category_embedding WHERE category_id = :id
                """)
                .query((rs, rowNum) -> new CategoryEmbedding(
                        categoryId,
                        parseVector(rs.getString("embedding")),
                        rs.getString("embedding_model"),
                        rs.getTimestamp("updated_at").toInstant()))
                .optional();
    }

    /** double[] -> PGvector (pgvector stores float4). */
    private static PGvector toFloatVector(double[] values) {
        float[] floats = new float[values.length];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = (float) values[i];
        }
        return new PGvector(floats);
    }

    /** pgvector text "[a,b,c]" -> double[]. */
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
            values[i] = Double.parseDouble(parts[i]);
        }
        return values;
    }
}
