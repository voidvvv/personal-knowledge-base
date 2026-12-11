package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.document.domain.DocumentStatus;
import com.zhaokx.personalkb.memo.domain.MemoCandidate;
import com.zhaokx.personalkb.memo.domain.MemoKind;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeRepository;
import com.zhaokx.personalkb.memo.domain.MemoOrganizeStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 17.8 整理建议的 SQL 落点。候选查询是 17.10 第 21 行新增的独立查询，
 * 不改共享的 s1–s27 检索契约（不复用也不修改对话检索的 SQL 常量）。
 */
@Repository
public class JdbcClientMemoOrganizeRepository implements MemoOrganizeRepository {

    private static final String CANDIDATE_SQL = """
            WITH nearest AS MATERIALIZED (
                SELECT k.document_id,
                       1 - (k.embedding <=> CAST(:queryVector AS vector)) AS similarity
                FROM kb_chunk k
                JOIN kb_document d ON d.id = k.document_id
                WHERE k.category_id = :categoryId
                  AND d.source_type = 'MEMO'
                  AND k.document_id <> :selfId
                  AND d.status = 'READY'
                  -- 只服务已发布代号对应的切片：编辑/重新向量化中的草稿切片不参与候选
                  AND k.ingest_revision = d.published_ingest_revision
                ORDER BY k.embedding <=> CAST(:queryVector AS vector)
                LIMIT :candidateLimit
            ),
            per_memo AS (
                SELECT document_id, MAX(similarity) AS similarity
                FROM nearest
                GROUP BY document_id
            ),
            self_facts AS (
                SELECT DISTINCT subject_key, attribute_key
                FROM kb_memo_fact
                WHERE document_id = :selfId AND status = 'CONFIRMED'
            )
            SELECT pm.document_id, pm.similarity, d.created_at AS recorded_at, m.content,
                   EXISTS (
                       SELECT 1
                       FROM kb_memo_fact f
                       JOIN self_facts sf
                         ON sf.subject_key = f.subject_key AND sf.attribute_key = f.attribute_key
                       WHERE f.document_id = pm.document_id AND f.status = 'CONFIRMED'
                   ) AS same_fact_identity
            FROM per_memo pm
            JOIN kb_document d ON d.id = pm.document_id
            JOIN kb_memo m ON m.document_id = pm.document_id
            WHERE pm.similarity >= :minSimilarity
              AND d.status = 'READY'
              AND m.superseded_by IS NULL
              -- 17.8.2/17.3：按已发布版本的有效区间判「现在有效」
              AND ((CASE WHEN d.published_version IS NOT NULL
                         THEN d.published_memo_valid_from ELSE m.valid_from END) IS NULL
                   OR (CASE WHEN d.published_version IS NOT NULL
                            THEN d.published_memo_valid_from ELSE m.valid_from END) <= :asOf)
              AND ((CASE WHEN d.published_version IS NOT NULL
                         THEN d.published_memo_valid_until ELSE m.valid_until END) IS NULL
                   OR (CASE WHEN d.published_version IS NOT NULL
                            THEN d.published_memo_valid_until ELSE m.valid_until END) > :asOf)
            ORDER BY same_fact_identity DESC, pm.similarity DESC, d.created_at DESC, pm.document_id ASC
            LIMIT :limit
            """;

    private final JdbcClient jdbcClient;

    public JdbcClientMemoOrganizeRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public boolean markPending(UUID documentId, int expectedVersion, int expectedIngestRevision,
            Instant updatedAt) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo m
                SET organize_status = 'PENDING', organize_updated_at = :updatedAt
                FROM kb_document d
                WHERE m.document_id = d.id
                  AND m.document_id = :id
                  AND d.source_type = 'MEMO'
                  AND d.status = 'READY'
                  AND d.version = :expectedVersion
                  AND d.published_ingest_revision = :expectedRevision
                """)
                .param("id", documentId)
                .param("expectedVersion", expectedVersion)
                .param("expectedRevision", expectedIngestRevision)
                .param("updatedAt", asOffsetDateTime(updatedAt))
                .update();
        return affected == 1;
    }

    @Override
    public boolean saveResult(UUID documentId, int expectedVersion, int expectedIngestRevision,
            MemoOrganizeStatus status, String suggestionsJson, Instant updatedAt) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo m
                SET organize_status = :status,
                    organize_suggestions = CAST(:suggestions AS jsonb),
                    organize_updated_at = :updatedAt
                FROM kb_document d
                WHERE m.document_id = d.id
                  AND m.document_id = :id
                  AND d.source_type = 'MEMO'
                  AND d.status = 'READY'
                  AND d.version = :expectedVersion
                  AND d.published_ingest_revision = :expectedRevision
                  AND m.organize_status = 'PENDING'
                """)
                .param("id", documentId)
                .param("expectedVersion", expectedVersion)
                .param("expectedRevision", expectedIngestRevision)
                .param("status", status.name())
                .param("suggestions", suggestionsJson)
                .param("updatedAt", asOffsetDateTime(updatedAt))
                .update();
        return affected == 1;
    }

    @Override
    public boolean isPendingForVersionAndRevision(UUID documentId, int expectedVersion,
            int expectedIngestRevision) {
        Boolean exists = jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1
                    FROM kb_memo m
                    JOIN kb_document d ON d.id = m.document_id
                    WHERE m.document_id = :id
                      AND d.source_type = 'MEMO'
                      AND d.status = 'READY'
                      AND d.version = :expectedVersion
                      AND d.published_ingest_revision = :expectedRevision
                      AND m.organize_status = 'PENDING'
                )
                """)
                .param("id", documentId)
                .param("expectedVersion", expectedVersion)
                .param("expectedRevision", expectedIngestRevision)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean isPublishedRevision(UUID documentId, int expectedIngestRevision) {
        Boolean exists = jdbcClient.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM kb_document
                    WHERE id = :id AND source_type = 'MEMO' AND status = 'READY'
                      AND published_ingest_revision = :expectedRevision
                )
                """)
                .param("id", documentId)
                .param("expectedRevision", expectedIngestRevision)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Optional<String> findSuggestions(UUID documentId) {
        return jdbcClient.sql("""
                SELECT organize_suggestions::text AS suggestions FROM kb_memo WHERE document_id = :id
                """)
                .param("id", documentId)
                .query(String.class)
                .optional();
    }

    @Override
    public boolean tryLockRecovery() {
        Boolean locked = jdbcClient.sql(
                        "SELECT pg_try_advisory_xact_lock(hashtextextended('memo-organize-recovery', 0))")
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(locked);
    }

    @Override
    public List<PendingRecovery> findPendingForRecovery(int limit) {
        return jdbcClient.sql("""
                SELECT m.document_id, d.version, d.published_ingest_revision AS ingest_revision,
                       d.status AS document_status,
                       CASE WHEN jsonb_typeof(m.organize_suggestions) = 'array' THEN EXISTS (
                           SELECT 1 FROM jsonb_array_elements(m.organize_suggestions) s
                           WHERE s->>'state' IN ('ADOPTED', 'IGNORED')
                       ) ELSE FALSE END AS has_handled
                FROM kb_memo m
                JOIN kb_document d ON d.id = m.document_id
                WHERE m.organize_status = 'PENDING'
                  AND d.source_type = 'MEMO'
                ORDER BY m.organize_updated_at NULLS FIRST, m.document_id
                LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new PendingRecovery(
                        rs.getObject("document_id", UUID.class),
                        rs.getInt("version"),
                        rs.getInt("ingest_revision"),
                        DocumentStatus.valueOf(rs.getString("document_status")),
                        rs.getBoolean("has_handled")))
                .list();
    }

    @Override
    public boolean failPending(UUID documentId, int expectedVersion, Instant updatedAt) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo m
                SET organize_status = 'FAILED',
                    organize_suggestions = '[]',
                    organize_updated_at = :updatedAt
                FROM kb_document d
                WHERE m.document_id = d.id
                  AND m.document_id = :id
                  AND d.version = :expectedVersion
                  AND m.organize_status = 'PENDING'
                """)
                .param("id", documentId)
                .param("expectedVersion", expectedVersion)
                .param("updatedAt", asOffsetDateTime(updatedAt))
                .update();
        return affected == 1;
    }

    @Override
    public boolean settlePendingKeepingSuggestions(UUID documentId, int expectedVersion,
            int expectedIngestRevision, Instant updatedAt) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo m
                SET organize_status = 'SUCCEEDED', organize_updated_at = :updatedAt
                FROM kb_document d
                WHERE m.document_id = d.id
                  AND m.document_id = :id
                  AND d.version = :expectedVersion
                  AND d.published_ingest_revision = :expectedRevision
                  AND m.organize_status = 'PENDING'
                """)
                .param("id", documentId)
                .param("expectedVersion", expectedVersion)
                .param("expectedRevision", expectedIngestRevision)
                .param("updatedAt", asOffsetDateTime(updatedAt))
                .update();
        return affected == 1;
    }

    @Override
    public void clear(UUID documentId) {
        jdbcClient.sql("""
                UPDATE kb_memo
                SET organize_status = 'NONE', organize_suggestions = '[]', organize_updated_at = NULL
                WHERE document_id = :id
                """)
                .param("id", documentId)
                .update();
    }

    @Override
    public void updateSuggestions(UUID documentId, String suggestionsJson, Instant updatedAt) {
        jdbcClient.sql("""
                UPDATE kb_memo
                SET organize_suggestions = CAST(:suggestions AS jsonb), organize_updated_at = :updatedAt
                WHERE document_id = :id
                """)
                .param("id", documentId)
                .param("suggestions", suggestionsJson)
                .param("updatedAt", asOffsetDateTime(updatedAt))
                .update();
    }

    @Override
    public void updateKind(UUID documentId, MemoKind kind) {
        jdbcClient.sql("""
                UPDATE kb_memo SET kind = :kind, updated_at = now() WHERE document_id = :id
                """)
                .param("id", documentId)
                .param("kind", kind == null ? null : kind.name())
                .update();
    }

    @Override
    public Optional<double[]> findRepresentativeVector(UUID documentId) {
        return jdbcClient.sql("""
                SELECT k.embedding::text AS embedding
                FROM kb_chunk k
                JOIN kb_document d ON d.id = k.document_id
                WHERE k.document_id = :id AND k.ingest_revision = d.published_ingest_revision
                ORDER BY k.chunk_index ASC
                LIMIT 1
                """)
                .param("id", documentId)
                .query((rs, rowNum) -> parseVector(rs.getString("embedding")))
                .optional();
    }

    @Override
    public List<MemoCandidate> findCandidates(UUID categoryId, UUID selfDocumentId, double[] queryVector,
            double minSimilarity, int limit, Instant asOf) {
        // 向量聚合前先按向量距离取一批（条数的 10 倍、至少 30），避免全表聚合。
        int candidateLimit = Math.max(limit * 10, 30);
        return jdbcClient.sql(CANDIDATE_SQL)
                .param("queryVector", toFloatVector(queryVector))
                .param("categoryId", categoryId)
                .param("selfId", selfDocumentId)
                .param("candidateLimit", candidateLimit)
                .param("minSimilarity", minSimilarity)
                .param("asOf", java.sql.Timestamp.from(asOf))
                .param("limit", limit)
                .query((rs, rowNum) -> new MemoCandidate(
                        rs.getObject("document_id", UUID.class),
                        rs.getString("content"),
                        toInstant(rs.getTimestamp("recorded_at")),
                        rs.getDouble("similarity"),
                        rs.getBoolean("same_fact_identity")))
                .list();
    }

    @Override
    public Map<UUID, String> findContents(Set<UUID> documentIds) {
        if (documentIds == null || documentIds.isEmpty()) {
            return Map.of();
        }
        return jdbcClient.sql("SELECT document_id, content FROM kb_memo WHERE document_id IN (:ids)")
                .param("ids", documentIds)
                .query((rs, rowNum) -> Map.entry(
                        rs.getObject("document_id", UUID.class), rs.getString("content")))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static OffsetDateTime asOffsetDateTime(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant toInstant(java.sql.Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** double[] → PGvector（pgvector 存储为 float4）。 */
    private static PGvector toFloatVector(double[] values) {
        float[] floats = new float[values.length];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = (float) values[i];
        }
        return new PGvector(floats);
    }

    /** pgvector 文本 "[a,b,c]" → double[]（SELECT embedding::text 的稳定文本形状）。 */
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
