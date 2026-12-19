package com.zhaokx.personalkb.document.infrastructure;

import com.pgvector.PGvector;
import com.zhaokx.personalkb.document.domain.Chunk;
import com.zhaokx.personalkb.document.domain.ChunkInsert;
import com.zhaokx.personalkb.document.domain.ChunkRepository;
import com.zhaokx.personalkb.document.domain.ContextFact;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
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
            JOIN kb_document d ON d.id = k.document_id AND d.alias_of IS NULL AND d.category_id = k.category_id
                AND d.published_ingest_revision = k.ingest_revision
            """;

    /** /similar 不设相似度阈值（7.5 只说"同一知识库内最相似"）；-1 兼容 mock 网关的随机向量（余弦可能为负）。 */
    private static final double MIN_SIMILARITY = -1.0;

    private static final String INSERT_SQL = """
            INSERT INTO kb_chunk (id, document_id, category_id, chunk_index, heading_path,
                content, char_count, embedding, embedding_model, ingest_revision)
            VALUES (:id, :documentId, :categoryId, :chunkIndex, :headingPath,
                :content, :charCount, CAST(:embedding AS vector), :embeddingModel, :ingestRevision)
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
                        .addValue("embeddingModel", chunk.embeddingModel())
                        .addValue("ingestRevision", chunk.ingestRevision()))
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
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id AND d.alias_of IS NULL"
                        + " AND d.category_id = k.category_id AND d.published_ingest_revision = k.ingest_revision"
                        + " WHERE k.document_id = :documentId"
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
        return jdbcClient.sql("SELECT k.embedding FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id AND d.alias_of IS NULL"
                        + " AND d.category_id = k.category_id AND d.published_ingest_revision = k.ingest_revision WHERE k.id = :id")
                .param("id", chunkId)
                .query((rs, rowNum) -> parseVector(rs.getString("embedding")))
                .optional();
    }

    @Override
    public List<SimilarChunk> searchSimilar(UUID categoryId, double[] queryVector, UUID excludeChunkId,
            int limit, boolean includeInvalid, Instant asOf) {
        jdbcClient.sql("SET LOCAL hnsw.ef_search = 100").update();
        jdbcClient.sql("SET LOCAL hnsw.iterative_scan = strict_order").update();
        PGvector query = toFloatVector(queryVector);
        String excludeCondition = excludeChunkId == null ? "" : " AND k.id <> :excludeChunkId";
        String validityCondition = includeInvalid ? "" : SIMILAR_VALIDITY;
        String memoColumns = SIMILAR_MEMO_COLUMNS;
        String sqlText = """
                        WITH nearest AS MATERIALIZED (
                            SELECT k.id, k.document_id, k.category_id, k.chunk_index, k.heading_path,
                                   k.content, k.char_count, k.embedding_model, d.embedding_dimensions,
                                   COALESCE(d.published_title, d.title) AS document_title,
                                   c.name AS category_name, k.created_at,
                                   d.created_at AS recorded_at,
                                   1 - (k.embedding <=> CAST(:queryVector AS vector)) AS similarity%s
                            FROM kb_chunk k
                            JOIN kb_document d ON d.id = k.document_id AND d.alias_of IS NULL AND d.category_id = k.category_id
                            JOIN kb_category c ON c.id = k.category_id
                            LEFT JOIN kb_memo m ON m.document_id = d.id
                            WHERE k.category_id = ANY(CAST(:categoryIds AS uuid[]))%s%s%s
                            ORDER BY k.embedding <=> CAST(:queryVector AS vector)
                            LIMIT :limit
                        )
                        SELECT * FROM nearest
                        ORDER BY similarity DESC, recorded_at DESC, id ASC
                        """.formatted(memoColumns, excludeCondition, MEMO_ALWAYS_FILTER, validityCondition);
        return jdbcClient.sql(sqlText)
                .param("queryVector", query)
                .param("categoryIds", uuidArrayLiteral(List.of(categoryId)))
                .param("excludeChunkId", excludeChunkId)
                .param("limit", limit)
                .param("asOf", asOf == null ? null : java.sql.Timestamp.from(asOf))
                .query(this::mapSimilarRow)
                .list();
    }

    @Override
    public List<RelevantChunk> searchRelevant(RetrievalQuery q) {
        jdbcClient.sql("SET LOCAL hnsw.ef_search = 100").update();
        jdbcClient.sql("SET LOCAL hnsw.iterative_scan = strict_order").update();
        PGvector query = toFloatVector(q.queryVector());
        return jdbcClient.sql(RELEVANT_SQL)
                .param("queryVector", query)
                .param("categoryIds", uuidArrayLiteral(q.categoryIds()))
                .param("candidateLimit", q.candidateLimit())
                .param("minSimilarity", q.minSimilarity())
                .param("memoMinSimilarity", q.memoMinSimilarity())
                .param("asOf", q.asOf() == null ? null : java.sql.Timestamp.from(q.asOf()))
                .param("asOfDayStart", q.asOfDayStart() == null ? null : java.sql.Timestamp.from(q.asOfDayStart()))
                .param("rangeFrom", q.rangeFrom() == null ? null : java.sql.Timestamp.from(q.rangeFrom()))
                .param("rangeUntil", q.rangeUntil() == null ? null : java.sql.Timestamp.from(q.rangeUntil()))
                .param("validRangeFrom", q.validRangeFrom() == null
                        ? null : java.sql.Timestamp.from(q.validRangeFrom()))
                .param("validRangeUntil", q.validRangeUntil() == null
                        ? null : java.sql.Timestamp.from(q.validRangeUntil()))
                .param("occurredFrom", q.occurredFrom() == null
                        ? null : java.sql.Timestamp.from(q.occurredFrom()))
                .param("occurredUntil", q.occurredUntil() == null
                        ? null : java.sql.Timestamp.from(q.occurredUntil()))
                .param("historyMode", q.historyMode())
                .param("queryEmbeddingModel", q.queryEmbeddingModel())
                .query((rs, rowNum) -> new RelevantChunk(rowMapper.mapRow(rs, rowNum),
                        rs.getString("document_title"), rs.getString("category_name"), rs.getDouble("similarity"),
                        SourceType.valueOf(rs.getString("source_type")),
                        toInstant(rs.getTimestamp("recorded_at")),
                        rs.getInt("document_version"),
                        toInstant(rs.getTimestamp("memo_valid_from")),
                        toInstant(rs.getTimestamp("memo_valid_until")),
                        toInstant(rs.getTimestamp("memo_occurred_at")),
                        rs.getBoolean("has_documents")))
                .list();
    }

    /**
     * docs/05 §2.12：检索证据的版本边界。旧事实 f 的后继 nf 可能来自另一条备忘 nd，
     * 不能把 nf.source_revision 与 f 所属文档的 published_version 比较（各备忘版本序号独立）。
     * 后继关闭是否生效按“后继自己的文档”判断：
     *   * 后继已删除：按删除时是否发布决定关闭是否生效；
     *   * 后继文档未发布（published_version 为空）：关闭暂不生效；
     *   * 后继事实的 source_revision <= 后继文档 published_version：关闭生效。
     * 关闭暂不生效时，有效期限恢复成 V15 CLOSE 修订里的 previous_valid_until，绝不把
     * 原本有限期限改成无限期限；没有修订行的迁移前数据只能保守保留当前 valid_until。
     */
    private static final String FACT_PROJECTED = """
            WITH base AS (
                SELECT f.id, f.document_id, f.subject_key, f.attribute_key, f.value_type, f.value_text,
                       f.valid_from, f.recorded_at, f.source_revision,
                       f.evidence_start, f.evidence_end, f.evidence_text,
                       COALESCE(d.published_version, d.version) AS own_published_version,
                       CASE
                           WHEN deleted.fact_id IS NOT NULL THEN deleted.replacement_effective
                           WHEN nf.id IS NULL THEN TRUE
                           WHEN nd.published_version IS NOT NULL
                                AND nf.source_revision <= nd.published_version THEN TRUE
                           ELSE FALSE
                       END AS successor_effective,
                       CASE
                           WHEN deleted.replacement_effective THEN f.valid_until
                           WHEN nf.id IS NULL AND deleted.fact_id IS NULL THEN f.valid_until
                           WHEN nd.published_version IS NOT NULL
                                AND nf.source_revision <= nd.published_version THEN f.valid_until
                           WHEN close_rev.fact_id IS NOT NULL THEN close_rev.previous_valid_until
                           ELSE f.valid_until
                       END AS effective_valid_until
                FROM kb_memo_fact f
                JOIN kb_document d ON d.id = f.document_id
                LEFT JOIN kb_memo_fact nf ON nf.id = f.superseded_by
                LEFT JOIN kb_document nd ON nd.id = nf.document_id
                LEFT JOIN kb_deleted_memo_fact deleted ON deleted.fact_id = f.superseded_by
                LEFT JOIN LATERAL (
                    SELECT rv.fact_id, rv.previous_valid_until
                    FROM kb_memo_fact_revision rv
                    WHERE rv.fact_id = f.id AND rv.action = 'CLOSE'
                      AND rv.new_superseded_by = f.superseded_by
                    ORDER BY rv.revision_no DESC
                    LIMIT 1
                ) close_rev ON TRUE
                WHERE f.status = 'CONFIRMED'
            )
            SELECT id, document_id, subject_key, attribute_key, value_type, value_text,
                   valid_from, effective_valid_until AS valid_until,
                   recorded_at, source_revision, evidence_start, evidence_end, evidence_text
            FROM base
            """;

    @Override
    public List<ContextFact> findVisibleFacts(List<UUID> documentIds, Instant asOfValid, Instant asOfRecorded) {
        if (documentIds == null || documentIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql(FACT_PROJECTED + """
                WHERE document_id IN (:documentIds) AND source_revision <= own_published_version
                  AND valid_from <= :asOfValid
                  AND (effective_valid_until IS NULL OR effective_valid_until > :asOfValid)
                  AND recorded_at <= :asOfRecorded
                ORDER BY document_id ASC, valid_from DESC, recorded_at DESC
                """)
                .param("documentIds", documentIds)
                .param("asOfValid", java.sql.Timestamp.from(asOfValid))
                .param("asOfRecorded", java.sql.Timestamp.from(asOfRecorded == null ? asOfValid : asOfRecorded))
                .query((rs, rowNum) -> new ContextFact(
                        rs.getObject("id", UUID.class),
                        rs.getObject("document_id", UUID.class),
                        rs.getString("subject_key"),
                        rs.getString("attribute_key"),
                        rs.getString("value_type"),
                        rs.getString("value_text"),
                        toInstant(rs.getTimestamp("valid_from")),
                        toInstant(rs.getTimestamp("valid_until")),
                        toInstant(rs.getTimestamp("recorded_at")),
                        rs.getInt("source_revision"),
                        rs.getInt("evidence_start"),
                        (Integer) rs.getObject("evidence_end"),
                        rs.getString("evidence_text")))
                .list();
    }

    @Override
    public List<ContextFact> findFactsIntersecting(List<UUID> documentIds, Instant from, Instant until,
            Instant asOfRecorded) {
        if (documentIds == null || documentIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql(FACT_PROJECTED + """
                WHERE document_id IN (:documentIds) AND source_revision <= own_published_version
                  AND (CAST(:untilTime AS timestamptz) IS NULL
                       OR valid_from < CAST(:untilTime AS timestamptz))
                  AND (CAST(:fromTime AS timestamptz) IS NULL OR effective_valid_until IS NULL
                       OR effective_valid_until > CAST(:fromTime AS timestamptz))
                  AND (CAST(:asOfRecorded AS timestamptz) IS NULL
                       OR recorded_at <= CAST(:asOfRecorded AS timestamptz))
                ORDER BY document_id ASC, valid_from DESC, recorded_at DESC
                """)
                .param("documentIds", documentIds)
                .param("fromTime", from == null ? null : java.sql.Timestamp.from(from))
                .param("untilTime", until == null ? null : java.sql.Timestamp.from(until))
                .param("asOfRecorded", asOfRecorded == null ? null : java.sql.Timestamp.from(asOfRecorded))
                .query((rs, rowNum) -> new ContextFact(
                        rs.getObject("id", UUID.class),
                        rs.getObject("document_id", UUID.class),
                        rs.getString("subject_key"),
                        rs.getString("attribute_key"),
                        rs.getString("value_type"),
                        rs.getString("value_text"),
                        toInstant(rs.getTimestamp("valid_from")),
                        toInstant(rs.getTimestamp("valid_until")),
                        toInstant(rs.getTimestamp("recorded_at")),
                        rs.getInt("source_revision"),
                        rs.getInt("evidence_start"),
                        (Integer) rs.getObject("evidence_end"),
                        rs.getString("evidence_text")))
                .list();
    }

    /** 17.10 第 2 行 includeInvalid=true 时的备忘维度列（17.3 四态判定，读已发布元数据）。 */
    private static final String SIMILAR_MEMO_COLUMNS = """
                , CASE WHEN d.source_type = 'MEMO' THEN
                    CASE WHEN d.published_version IS NOT NULL
                         THEN CASE WHEN m.superseded_by IS NOT NULL THEN 'SUPERSEDED'
                                   WHEN d.published_memo_valid_until IS NOT NULL
                                        AND d.published_memo_valid_until <= :asOf THEN 'EXPIRED'
                                   WHEN d.published_memo_valid_from IS NOT NULL
                                        AND d.published_memo_valid_from > :asOf THEN 'NOT_STARTED'
                                   ELSE 'VALID' END
                         ELSE CASE WHEN m.superseded_by IS NOT NULL THEN 'SUPERSEDED'
                                   WHEN m.valid_until IS NOT NULL AND m.valid_until <= :asOf THEN 'EXPIRED'
                                   WHEN m.valid_from IS NOT NULL AND m.valid_from > :asOf THEN 'NOT_STARTED'
                                   ELSE 'VALID' END
                    END
                  END AS memo_status
                , CASE WHEN d.published_version IS NOT NULL
                       THEN d.published_memo_valid_from ELSE m.valid_from END AS memo_valid_from
                , CASE WHEN d.published_version IS NOT NULL
                       THEN d.published_memo_valid_until ELSE m.valid_until END AS memo_valid_until
                , m.superseded_by AS memo_superseded_by
                """;

    /** 17.10 第 2 行 默认的有效性条件（includeInvalid=false，读已发布元数据）。 */
    private static final String SIMILAR_VALIDITY = """

                  AND (d.source_type <> 'MEMO' OR (
                        d.created_at <= :asOf
                    AND ((CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_from ELSE m.valid_from END) IS NULL
                         OR (CASE WHEN d.published_version IS NOT NULL
                                  THEN d.published_memo_valid_from ELSE m.valid_from END) <= :asOf)
                    AND ((CASE WHEN d.published_version IS NOT NULL
                               THEN d.published_memo_valid_until ELSE m.valid_until END) IS NULL
                         OR (CASE WHEN d.published_version IS NOT NULL
                                  THEN d.published_memo_valid_until ELSE m.valid_until END) > :asOf)
                    AND (m.superseded_by IS NULL OR m.superseded_at > :asOf)))
                  """;

    /**
     * docs/05 §2.1/§2.3：归档/清除正文的备忘任何情况下都不召回；includeInvalid=true 只放开
     * 「过期/未生效/被取代」，不放开删除与清除。切片只服务已发布代号对应的版本
     * （编辑/重向量化中的草稿切片切换前不可见，旧发布版本可继续检索）。
     */
    private static final String MEMO_ALWAYS_FILTER = """

                  AND k.ingest_revision = d.published_ingest_revision
                  """;

    /** 17.6.2 会话检索 SQL（16.9 约定表形状）。 */
    private static final String RELEVANT_SQL = """
                        WITH nearest AS MATERIALIZED (
                            SELECT k.id, k.document_id, k.category_id, k.chunk_index, k.heading_path,
                                   k.content, k.char_count, k.embedding_model, d.embedding_dimensions,
                                   COALESCE(d.published_title, d.title) AS document_title,
                                   c.name AS category_name, k.created_at,
                                   d.source_type, d.created_at AS recorded_at,
                                   COALESCE(d.published_version, d.version) AS document_version,
                                   CASE WHEN d.published_version IS NOT NULL
                                        THEN d.published_memo_valid_from ELSE m.valid_from END
                                       AS memo_valid_from,
                                   CASE WHEN d.published_version IS NOT NULL
                                        THEN d.published_memo_valid_until ELSE m.valid_until END
                                       AS memo_valid_until,
                                   CASE WHEN d.published_version IS NOT NULL
                                        THEN d.published_memo_occurred_at ELSE m.occurred_at END
                                       AS memo_occurred_at,
                                   1 - (k.embedding <=> CAST(:queryVector AS vector)) AS similarity
                            FROM kb_chunk k
                            JOIN kb_document d ON d.id = k.document_id AND d.alias_of IS NULL AND d.category_id = k.category_id
                            JOIN kb_category c ON c.id = k.category_id
                            LEFT JOIN kb_memo m ON m.document_id = d.id
                            WHERE k.category_id = ANY(CAST(:categoryIds AS uuid[]))
                              AND (CAST(:queryEmbeddingModel AS text) IS NULL
                                   OR k.embedding_model = CAST(:queryEmbeddingModel AS text))
                              -- docs/05 §2.3 评审批次：只服务已发布代号对应的切片；
                              -- 编辑/重向量化中的草稿切片写在更新的代号上，切换前不可见。
                              AND k.ingest_revision = d.published_ingest_revision
                              AND (
                                (
                                  (CAST(:occurredFrom AS timestamptz) IS NOT NULL
                                    OR CAST(:occurredUntil AS timestamptz) IS NOT NULL)
                                  -- 事件查询只对备忘成立：普通文档没有事件时间，不能靠 OR 分支绕过过滤，
                                  -- 也不能先占掉候选名额（未知事件时间不占事件候选配额）。
                                  AND d.source_type = 'MEMO'
                                  AND (CASE WHEN d.published_version IS NOT NULL
                                            THEN d.published_memo_occurred_at ELSE m.occurred_at END) IS NOT NULL
                                  AND (CAST(:occurredUntil AS timestamptz) IS NULL
                                       OR (CASE WHEN d.published_version IS NOT NULL
                                                THEN d.published_memo_occurred_at ELSE m.occurred_at END)
                                          < CAST(:occurredUntil AS timestamptz))
                                  AND (CAST(:occurredFrom AS timestamptz) IS NULL
                                       OR (CASE WHEN d.published_version IS NOT NULL
                                                THEN d.published_memo_occurred_at ELSE m.occurred_at END)
                                          >= CAST(:occurredFrom AS timestamptz))
                                  AND m.superseded_by IS NULL
                                )
                                OR
                                (
                                  (CAST(:occurredFrom AS timestamptz) IS NULL
                                    AND CAST(:occurredUntil AS timestamptz) IS NULL)
                                  AND (d.source_type <> 'MEMO' OR (
                                        (
                                        ((CAST(:validRangeFrom AS timestamptz) IS NOT NULL
                                          OR CAST(:validRangeUntil AS timestamptz) IS NOT NULL)
                                         AND (CAST(:validRangeUntil AS timestamptz) IS NULL
                                              OR (CASE WHEN d.published_version IS NOT NULL
                                                       THEN d.published_memo_valid_from
                                                       ELSE m.valid_from END) IS NULL
                                              OR (CASE WHEN d.published_version IS NOT NULL
                                                       THEN d.published_memo_valid_from
                                                       ELSE m.valid_from END)
                                                 < CAST(:validRangeUntil AS timestamptz))
                                         AND (CAST(:validRangeFrom AS timestamptz) IS NULL
                                              OR (CASE WHEN d.published_version IS NOT NULL
                                                       THEN d.published_memo_valid_until
                                                       ELSE m.valid_until END) IS NULL
                                              OR (CASE WHEN d.published_version IS NOT NULL
                                                       THEN d.published_memo_valid_until
                                                       ELSE m.valid_until END)
                                                 > CAST(:validRangeFrom AS timestamptz))
                                         -- 只有范围终点（起点为空）时不能写成 superseded_at > NULL：
                                         -- 开放起点应包含“当时有效、后来被取代”的记录。
                                         AND (CAST(:validRangeFrom AS timestamptz) IS NULL
                                              OR m.superseded_by IS NULL
                                              OR m.superseded_at > CAST(:validRangeFrom AS timestamptz)))
                                        OR
                                        ((CAST(:validRangeFrom AS timestamptz) IS NULL
                                          AND CAST(:validRangeUntil AS timestamptz) IS NULL)
                                         AND (:historyMode = TRUE OR d.created_at <= :asOf)
                                         AND ((CASE WHEN d.published_version IS NOT NULL
                                                    THEN d.published_memo_valid_from
                                                    ELSE m.valid_from END) IS NULL
                                              OR (CASE WHEN d.published_version IS NOT NULL
                                                       THEN d.published_memo_valid_from
                                                       ELSE m.valid_from END) <= :asOf)
                                         AND ((CASE WHEN d.published_version IS NOT NULL
                                                    THEN d.published_memo_valid_until
                                                    ELSE m.valid_until END) IS NULL
                                              OR (CASE WHEN d.published_version IS NOT NULL
                                                       THEN d.published_memo_valid_until
                                                       ELSE m.valid_until END) > :asOfDayStart)
                                         AND (m.superseded_by IS NULL OR m.superseded_at > :asOfDayStart))
                                    )))
                                )
                              )
                              AND (CAST(:rangeFrom AS timestamptz) IS NULL
                                   OR d.created_at >= CAST(:rangeFrom AS timestamptz))
                              AND (CAST(:rangeUntil AS timestamptz) IS NULL
                                   OR d.created_at < CAST(:rangeUntil AS timestamptz))
                            ORDER BY k.embedding <=> CAST(:queryVector AS vector)
                            LIMIT :candidateLimit
                        ),
                        scope AS MATERIALIZED (
                            SELECT EXISTS (
                                SELECT 1 FROM kb_document d
                                WHERE d.category_id = ANY(CAST(:categoryIds AS uuid[]))
                                  AND d.source_type <> 'MEMO') AS has_documents
                        ),
                        kept AS MATERIALIZED (
                            SELECT n.*
                            FROM nearest n
                            WHERE (n.source_type <> 'MEMO' AND n.similarity >= :minSimilarity)
                               OR (n.source_type = 'MEMO' AND n.similarity >= :memoMinSimilarity)
                        )
                        SELECT kept.id, kept.document_id, kept.category_id, kept.chunk_index, kept.heading_path,
                               kept.content, kept.char_count, kept.embedding_model, kept.embedding_dimensions,
                               kept.created_at, kept.document_title, kept.category_name, kept.similarity,
                               kept.source_type, kept.recorded_at,
                               kept.document_version, kept.memo_valid_from, kept.memo_valid_until,
                               kept.memo_occurred_at,
                               (SELECT has_documents FROM scope) AS has_documents
                        FROM kept
                        ORDER BY similarity DESC, recorded_at DESC, id ASC
                        """;

    private SimilarChunk mapSimilarRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        String memoStatus = rs.getString("memo_status");
        return new SimilarChunk(rowMapper.mapRow(rs, rowNum), rs.getDouble("similarity"),
                rs.wasNull() ? null : memoStatus,
                toInstant(rs.getTimestamp("memo_valid_from")),
                toInstant(rs.getTimestamp("memo_valid_until")),
                (UUID) rs.getObject("memo_superseded_by"));
    }

    /** timestamptz 列 → Instant（pg 驱动不支持 getObject(Instant.class)，经 Timestamp 转换）。 */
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
