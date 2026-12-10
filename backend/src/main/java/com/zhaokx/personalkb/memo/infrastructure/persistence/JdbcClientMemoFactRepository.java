package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.memo.domain.MemoFact;
import com.zhaokx.personalkb.memo.domain.MemoFactRepository;
import com.zhaokx.personalkb.memo.domain.MemoFactStatus;
import com.zhaokx.personalkb.memo.domain.MemoFactValueType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 事实版本 JDBC 仓储（docs/05 §2.4）：区间一律左闭右开，数据库排他约束兜底单值不重叠。 */
@Repository
public class JdbcClientMemoFactRepository implements MemoFactRepository {

    private static final String SELECT_BASE = """
            SELECT id, document_id, category_id, subject_key, attribute_key, value_type, value_text,
                   valid_from, valid_until, recorded_at, source_revision, evidence_start, evidence_end,
                   evidence_text, status, superseded_by, created_at, updated_at
            FROM kb_memo_fact
            """;

    /**
     * docs/05 §2.4 评审批次：按记录时刻回放事实的区间与状态。
     *
     * <p>对每条事实取「记录时刻晚于视角的第一条修订行」，它的 previous_* 就是视角当时
     * 系统认可的状态（区间、状态、被谁取代）。没有更晚的修订时退化为当前行。
     * asOfRecorded 为空时不回放，直接使用当前行（旧行为）。
     */
    private static final String EFFECTIVE_QUERY = """
            WITH projected AS (
                SELECT f.id, f.document_id, f.category_id, f.subject_key, f.attribute_key,
                       f.value_type, f.value_text, f.recorded_at, f.source_revision,
                       f.evidence_start, f.evidence_end, f.evidence_text, f.created_at, f.updated_at,
                       COALESCE(r.previous_valid_from, f.valid_from) AS valid_from,
                       CASE WHEN r.fact_id IS NULL THEN f.valid_until
                            ELSE r.previous_valid_until END AS valid_until,
                       CASE WHEN r.fact_id IS NULL THEN f.status
                            ELSE r.previous_status END AS status,
                       CASE WHEN r.fact_id IS NULL THEN f.superseded_by
                            ELSE r.previous_superseded_by END AS superseded_by
                FROM kb_memo_fact f
                LEFT JOIN LATERAL (
                    SELECT rv.fact_id, rv.previous_valid_from, rv.previous_valid_until,
                           rv.previous_status, rv.previous_superseded_by
                    FROM kb_memo_fact_revision rv
                    WHERE rv.fact_id = f.id
                      AND CAST(:asOfRecorded AS timestamptz) IS NOT NULL
                      AND rv.recorded_at > CAST(:asOfRecorded AS timestamptz)
                    ORDER BY rv.revision_no ASC
                    LIMIT 1
                ) r ON TRUE
            )
            SELECT id, document_id, category_id, subject_key, attribute_key, value_type, value_text,
                   valid_from, valid_until, recorded_at, source_revision, evidence_start, evidence_end,
                   evidence_text, status, superseded_by, created_at, updated_at
            FROM projected
            """;

    private final JdbcClient jdbcClient;

    public JdbcClientMemoFactRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void lockScope(UUID categoryId, String subjectKey, String attributeKey) {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", categoryId + "|" + subjectKey + "|" + attributeKey)
                .query((rs, rowNum) -> 1)
                .single();
    }

    @Override
    public Instant currentDatabaseTime() {
        return jdbcClient.sql("SELECT clock_timestamp()")
                .query((rs, rowNum) -> rs.getObject(1, OffsetDateTime.class).toInstant())
                .single();
    }

    @Override
    public void insert(MemoFact fact) {
        jdbcClient.sql("""
                INSERT INTO kb_memo_fact (id, document_id, category_id, subject_key, attribute_key,
                    value_type, value_text, valid_from, valid_until, recorded_at, source_revision,
                    evidence_start, evidence_end, evidence_text, status, superseded_by)
                VALUES (:id, :documentId, :categoryId, :subjectKey, :attributeKey,
                    :valueType, :valueText, :validFrom, :validUntil, :recordedAt, :sourceRevision,
                    :evidenceStart, :evidenceEnd, :evidenceText, :status, :supersededBy)
                """)
                .param("id", fact.id())
                .param("documentId", fact.documentId())
                .param("categoryId", fact.categoryId())
                .param("subjectKey", fact.subjectKey())
                .param("attributeKey", fact.attributeKey())
                .param("valueType", fact.valueType().name())
                .param("valueText", fact.valueText())
                .param("validFrom", asOffsetDateTime(fact.validFrom()))
                .param("validUntil", asOffsetDateTime(fact.validUntil()))
                .param("recordedAt", asOffsetDateTime(fact.recordedAt()))
                .param("sourceRevision", fact.sourceRevision())
                .param("evidenceStart", fact.evidenceStart())
                .param("evidenceEnd", fact.evidenceEnd())
                .param("evidenceText", fact.evidenceText())
                .param("status", fact.status().name())
                .param("supersededBy", fact.supersededBy())
                .update();
    }

    @Override
    public Optional<MemoFact> findById(UUID id) {
        return jdbcClient.sql(SELECT_BASE + " WHERE id = :id")
                .param("id", id)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public List<MemoFact> findByDocument(UUID documentId) {
        return jdbcClient.sql(SELECT_BASE + " WHERE document_id = :id ORDER BY valid_from DESC, created_at DESC")
                .param("id", documentId)
                .query(this::mapRow)
                .list();
    }

    @Override
    public List<MemoFact> findEffectiveByDocument(UUID documentId, Instant asOfValid, Instant asOfRecorded) {
        return jdbcClient.sql(EFFECTIVE_QUERY + """
                 WHERE document_id = :id
                   AND (CAST(:asOfRecorded AS timestamptz) IS NULL
                        OR recorded_at <= CAST(:asOfRecorded AS timestamptz))
                   AND (
                       (CAST(:asOfValid AS timestamptz) IS NOT NULL
                        AND status = 'CONFIRMED'
                        AND valid_from <= :asOfValid
                        AND (valid_until IS NULL OR valid_until > :asOfValid))
                       OR
                       (CAST(:asOfValid AS timestamptz) IS NULL AND status <> 'CANDIDATE')
                   )
                 ORDER BY valid_from DESC, recorded_at DESC
                """)
                .param("id", documentId)
                .param("asOfValid", asOffsetDateTime(asOfValid))
                .param("asOfRecorded", asOffsetDateTime(asOfRecorded))
                .query(this::mapRow)
                .list();
    }

    @Override
    public List<MemoFact> findVisibleByDocumentIds(List<UUID> documentIds, Instant asOfValid,
            Instant asOfRecorded) {
        if (documentIds.isEmpty()) {
            return List.of();
        }
        Instant recorded = asOfRecorded;
        return jdbcClient.sql(SELECT_BASE + """
                 WHERE document_id IN (:documentIds)
                   AND status = 'CONFIRMED'
                   AND valid_from <= :asOfValid
                   AND (valid_until IS NULL OR valid_until > :asOfValid)
                   AND (CAST(:asOfRecorded AS timestamptz) IS NULL OR recorded_at <= :asOfRecorded)
                 ORDER BY document_id ASC, valid_from DESC, created_at DESC
                """)
                .param("documentIds", documentIds)
                .param("asOfValid", asOffsetDateTime(asOfValid))
                .param("asOfRecorded", asOffsetDateTime(recorded))
                .query(this::mapRow)
                .list();
    }

    @Override
    public Optional<MemoFact> findCurrent(UUID categoryId, String subjectKey, String attributeKey,
            Instant asOfValid, Instant asOfRecorded) {
        return jdbcClient.sql(EFFECTIVE_QUERY + """
                 WHERE category_id = :categoryId AND subject_key = :subjectKey
                   AND attribute_key = :attributeKey
                   AND status = 'CONFIRMED'
                   AND valid_from <= :asOfValid
                   AND (valid_until IS NULL OR valid_until > :asOfValid)
                   AND (CAST(:asOfRecorded AS timestamptz) IS NULL OR recorded_at <= CAST(:asOfRecorded AS timestamptz))
                   AND EXISTS (
                       SELECT 1 FROM kb_memo m
                       WHERE m.document_id = projected.document_id
                         AND m.archived_at IS NULL)
                 ORDER BY valid_from DESC, recorded_at DESC
                 LIMIT 1
                """)
                .param("categoryId", categoryId)
                .param("subjectKey", subjectKey)
                .param("attributeKey", attributeKey)
                .param("asOfValid", asOffsetDateTime(asOfValid))
                .param("asOfRecorded", asOffsetDateTime(asOfRecorded))
                .query(this::mapRow)
                .optional();
    }

    @Override
    public List<MemoFact> findHistory(UUID categoryId, String subjectKey, String attributeKey,
            Instant from, Instant until, Instant asOfRecorded) {
        return jdbcClient.sql(EFFECTIVE_QUERY + """
                 WHERE category_id = :categoryId AND subject_key = :subjectKey
                   AND attribute_key = :attributeKey
                   AND status <> 'CANDIDATE'
                   AND (CAST(:untilTime AS timestamptz) IS NULL
                        OR valid_from < CAST(:untilTime AS timestamptz))
                   AND (CAST(:fromTime AS timestamptz) IS NULL OR valid_until IS NULL
                        OR valid_until > CAST(:fromTime AS timestamptz))
                   AND (CAST(:asOfRecorded AS timestamptz) IS NULL
                        OR recorded_at <= CAST(:asOfRecorded AS timestamptz))
                 ORDER BY valid_from DESC, created_at DESC
                """)
                .param("categoryId", categoryId)
                .param("subjectKey", subjectKey)
                .param("attributeKey", attributeKey)
                .param("fromTime", asOffsetDateTime(from))
                .param("untilTime", asOffsetDateTime(until))
                .param("asOfRecorded", asOffsetDateTime(asOfRecorded))
                .query(this::mapRow)
                .list();
    }

    @Override
    public Optional<MemoFact> findConfirmedOverlapping(UUID categoryId, String subjectKey,
            String attributeKey, Instant from, Instant until) {
        return jdbcClient.sql(SELECT_BASE + """
                 WHERE category_id = :categoryId AND subject_key = :subjectKey
                   AND attribute_key = :attributeKey AND status = 'CONFIRMED'
                   AND (CAST(:untilTime AS timestamptz) IS NULL
                        OR valid_from < CAST(:untilTime AS timestamptz))
                   AND (valid_until IS NULL OR valid_until > CAST(:fromTime AS timestamptz))
                 ORDER BY valid_from ASC
                 LIMIT 1
                """)
                .param("categoryId", categoryId)
                .param("subjectKey", subjectKey)
                .param("attributeKey", attributeKey)
                .param("fromTime", asOffsetDateTime(from))
                .param("untilTime", asOffsetDateTime(until))
                .query(this::mapRow)
                .optional();
    }

    @Override
    public Optional<MemoFact> findOpenConfirmedBefore(UUID categoryId, String subjectKey, String attributeKey,
            Instant at) {
        return jdbcClient.sql(SELECT_BASE + """
                 WHERE category_id = :categoryId AND subject_key = :subjectKey
                   AND attribute_key = :attributeKey AND status = 'CONFIRMED'
                   AND valid_from < :at
                   AND (valid_until IS NULL OR valid_until > :at)
                 ORDER BY valid_from DESC
                 LIMIT 1
                """)
                .param("categoryId", categoryId)
                .param("subjectKey", subjectKey)
                .param("attributeKey", attributeKey)
                .param("at", asOffsetDateTime(at))
                .query(this::mapRow)
                .optional();
    }

    @Override
    public void close(UUID factId, Instant newValidUntil, UUID newFactId, Instant recordedAt) {
        CurrentInterval current = lockCurrentInterval(factId);
        recordRevision(factId, current, "CLOSE", current.validFrom(), newValidUntil,
                current.status(), newFactId, recordedAt);
        jdbcClient.sql("""
                UPDATE kb_memo_fact SET valid_until = :validUntil, superseded_by = :supersededBy,
                    updated_at = now()
                WHERE id = :id
                """)
                .param("id", factId)
                .param("validUntil", asOffsetDateTime(newValidUntil))
                .param("supersededBy", newFactId)
                .update();
    }

    @Override
    public void confirm(UUID factId, Instant recordedAt) {
        CurrentInterval current = lockCurrentInterval(factId);
        recordRevision(factId, current, "CONFIRM", current.validFrom(), current.validUntil(),
                "CONFIRMED", current.supersededBy(), recordedAt);
        jdbcClient.sql("UPDATE kb_memo_fact SET status = 'CONFIRMED', updated_at = now() WHERE id = :id")
                .param("id", factId)
                .update();
    }

    @Override
    public void retract(UUID factId, Instant at, Instant recordedAt) {
        CurrentInterval current = lockCurrentInterval(factId);
        // 与旧行为一致：有效期至为空或晚于 at 时收到 at；事实尚未生效时不动区间，只改状态。
        Instant closedAt = current.validFrom().isBefore(at)
                && (current.validUntil() == null || current.validUntil().isAfter(at))
                ? at : current.validUntil();
        recordRevision(factId, current, "RETRACT", current.validFrom(), closedAt,
                "RETRACTED", current.supersededBy(), recordedAt);
        jdbcClient.sql("""
                UPDATE kb_memo_fact
                SET status = 'RETRACTED',
                    valid_until = :validUntil,
                    updated_at = now()
                WHERE id = :id
                """)
                .param("id", factId)
                .param("validUntil", asOffsetDateTime(closedAt))
                .update();
    }

    /** 写修订行前锁住事实行，读回“变更前”的区间/状态（同一事务内，事务级行锁）。 */
    private CurrentInterval lockCurrentInterval(UUID factId) {
        return jdbcClient.sql("""
                        SELECT document_id, valid_from, valid_until, status, superseded_by
                        FROM kb_memo_fact WHERE id = :id FOR UPDATE
                        """)
                .param("id", factId)
                .query((rs, rowNum) -> new CurrentInterval(
                        rs.getObject("document_id", UUID.class),
                        toInstant(rs, "valid_from"),
                        toInstant(rs, "valid_until"),
                        rs.getString("status"),
                        rs.getObject("superseded_by", UUID.class)))
                .single();
    }

    /** docs/05 §2.4/§2.11：保留每条事实区间/状态变更的记录时刻与前值；同一操作共用 recordedAt。 */
    private void recordRevision(UUID factId, CurrentInterval previous, String action,
            Instant newValidFrom, Instant newValidUntil, String newStatus, UUID newSupersededBy,
            Instant recordedAt) {
        jdbcClient.sql("""
                INSERT INTO kb_memo_fact_revision (id, fact_id, document_id, action,
                    previous_valid_from, previous_valid_until, previous_status, previous_superseded_by,
                    new_valid_from, new_valid_until, new_status, new_superseded_by, recorded_at)
                VALUES (:id, :factId, :documentId, :action,
                    :previousValidFrom, :previousValidUntil, :previousStatus, :previousSupersededBy,
                    :newValidFrom, :newValidUntil, :newStatus, :newSupersededBy, :recordedAt)
                """)
                .param("id", UUID.randomUUID())
                .param("factId", factId)
                .param("documentId", previous.documentId())
                .param("action", action)
                .param("previousValidFrom", asOffsetDateTime(previous.validFrom()))
                .param("previousValidUntil", asOffsetDateTime(previous.validUntil()))
                .param("previousStatus", previous.status())
                .param("previousSupersededBy", previous.supersededBy())
                .param("newValidFrom", asOffsetDateTime(newValidFrom))
                .param("newValidUntil", asOffsetDateTime(newValidUntil))
                .param("newStatus", newStatus)
                .param("newSupersededBy", newSupersededBy)
                .param("recordedAt", asOffsetDateTime(recordedAt))
                .update();
    }

    /** 事实行在变更前的区间/状态（写修订行用）。 */
    private record CurrentInterval(UUID documentId, Instant validFrom, Instant validUntil,
            String status, UUID supersededBy) {
    }

    @Override
    public void updateCandidate(UUID factId, MemoFactValueType valueType, String valueText,
            Instant validFrom, Instant validUntil, int evidenceStart, Integer evidenceEnd, String evidenceText) {
        jdbcClient.sql("""
                UPDATE kb_memo_fact SET value_type = :valueType, value_text = :valueText,
                    valid_from = :validFrom, valid_until = :validUntil, evidence_start = :evidenceStart,
                    evidence_end = :evidenceEnd, evidence_text = :evidenceText, updated_at = now()
                WHERE id = :id AND status = 'CANDIDATE'
                """)
                .param("id", factId)
                .param("valueType", valueType.name())
                .param("valueText", valueText)
                .param("validFrom", asOffsetDateTime(validFrom))
                .param("validUntil", asOffsetDateTime(validUntil))
                .param("evidenceStart", evidenceStart)
                .param("evidenceEnd", evidenceEnd)
                .param("evidenceText", evidenceText)
                .update();
    }

    private MemoFact mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new MemoFact(
                rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class),
                rs.getObject("category_id", UUID.class),
                rs.getString("subject_key"),
                rs.getString("attribute_key"),
                MemoFactValueType.valueOf(rs.getString("value_type")),
                rs.getString("value_text"),
                toInstant(rs, "valid_from"),
                toInstant(rs, "valid_until"),
                toInstant(rs, "recorded_at"),
                rs.getInt("source_revision"),
                rs.getInt("evidence_start"),
                (Integer) rs.getObject("evidence_end"),
                rs.getString("evidence_text"),
                MemoFactStatus.valueOf(rs.getString("status")),
                rs.getObject("superseded_by", UUID.class),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at"));
    }

    private static OffsetDateTime asOffsetDateTime(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant toInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
