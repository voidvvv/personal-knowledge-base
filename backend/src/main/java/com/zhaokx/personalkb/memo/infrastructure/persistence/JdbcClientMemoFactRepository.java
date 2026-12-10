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
        return jdbcClient.sql(SELECT_BASE + """
                 WHERE category_id = :categoryId AND subject_key = :subjectKey
                   AND attribute_key = :attributeKey
                   AND status = 'CONFIRMED'
                   AND valid_from <= :asOfValid
                   AND (valid_until IS NULL OR valid_until > :asOfValid)
                   AND (CAST(:asOfRecorded AS timestamptz) IS NULL OR recorded_at <= :asOfRecorded)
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
        String sql = SELECT_BASE + """
                 WHERE category_id = :categoryId AND subject_key = :subjectKey
                   AND attribute_key = :attributeKey
                   AND status <> 'CANDIDATE'
                   AND (CAST(:untilTime AS timestamptz) IS NULL
                        OR valid_from < CAST(:untilTime AS timestamptz))
                   AND (CAST(:fromTime AS timestamptz) IS NULL OR valid_until IS NULL
                        OR valid_until > CAST(:fromTime AS timestamptz))
                   AND (CAST(:recordedAt AS timestamptz) IS NULL OR recorded_at <= CAST(:recordedAt AS timestamptz))
                 ORDER BY valid_from DESC, created_at DESC
                """;
        return jdbcClient.sql(sql)
                .param("categoryId", categoryId)
                .param("subjectKey", subjectKey)
                .param("attributeKey", attributeKey)
                .param("fromTime", asOffsetDateTime(from))
                .param("untilTime", asOffsetDateTime(until))
                .param("recordedAt", asOffsetDateTime(asOfRecorded))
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
    public void close(UUID factId, Instant newValidUntil, UUID newFactId) {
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
    public void confirm(UUID factId) {
        jdbcClient.sql("UPDATE kb_memo_fact SET status = 'CONFIRMED', updated_at = now() WHERE id = :id")
                .param("id", factId)
                .update();
    }

    @Override
    public void retract(UUID factId, Instant at) {
        jdbcClient.sql("""
                UPDATE kb_memo_fact
                SET status = 'RETRACTED',
                    valid_until = CASE WHEN valid_until IS NULL OR valid_until > :at THEN :at ELSE valid_until END,
                    updated_at = now()
                WHERE id = :id
                """)
                .param("id", factId)
                .param("at", asOffsetDateTime(at))
                .update();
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
