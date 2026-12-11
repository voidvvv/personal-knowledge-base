package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 12.2：JdbcClient + 命名参数 + RowMapper 直接映射 record（20.5 kb_memo_image；V19 识别队列列）。
 *
 * <p>识别结果的写入全部是条件 UPDATE，凭据是 rec_claim_token；这样删除、人工改文字、
 * 关闭开关与识别完成并发时，只有当下仍有效的那一方能落库（17.9.3、docs/06 §2.5）。
 */
@Repository
public class JdbcClientMemoImageRepository implements MemoImageRepository {

    private static final String SELECT_BASE = """
            SELECT id, document_id, seq, storage_key, mime_type, byte_size,
                   rec_state, rec_text, rec_edited, rec_error,
                   rec_attempts, rec_claim_token, rec_claimed_at, rec_next_retry_at,
                   created_at, updated_at
            FROM kb_memo_image
            """;

    private final JdbcClient jdbcClient;
    private final MemoImageRowMapper rowMapper = new MemoImageRowMapper();

    public JdbcClientMemoImageRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insert(MemoImage image) {
        jdbcClient.sql("""
                INSERT INTO kb_memo_image (id, document_id, seq, storage_key, mime_type, byte_size,
                    rec_state, rec_text, rec_edited, rec_error,
                    rec_attempts, rec_claim_token, rec_claimed_at, rec_next_retry_at)
                VALUES (:id, :documentId, :seq, :storageKey, :mimeType, :byteSize,
                    :recState, :recText, :recEdited, :recError,
                    :recAttempts, :recClaimToken, :recClaimedAt, :recNextRetryAt)
                """)
                .param("id", image.imageId())
                .param("documentId", image.documentId())
                .param("seq", image.seq())
                .param("storageKey", image.storageKey())
                .param("mimeType", image.mimeType())
                .param("byteSize", image.byteSize())
                .param("recState", image.recState().name())
                .param("recText", image.recText())
                .param("recEdited", image.recEdited())
                .param("recError", image.recError())
                .param("recAttempts", image.recAttempts())
                .param("recClaimToken", image.recClaimToken())
                .param("recClaimedAt", asOffsetDateTime(image.recClaimedAt()))
                .param("recNextRetryAt", asOffsetDateTime(image.recNextRetryAt()))
                .update();
    }

    @Override
    public List<MemoImage> findByDocumentId(UUID documentId) {
        return jdbcClient.sql(SELECT_BASE + " WHERE document_id = :documentId ORDER BY seq")
                .param("documentId", documentId)
                .query(rowMapper)
                .list();
    }

    @Override
    public List<MemoImage> findByDocumentIds(Collection<UUID> documentIds) {
        if (documentIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql(SELECT_BASE + " WHERE document_id IN (:ids) ORDER BY document_id, seq")
                .param("ids", List.copyOf(documentIds))
                .query(rowMapper)
                .list();
    }

    @Override
    public Optional<MemoImage> findByImageId(UUID documentId, UUID imageId) {
        return jdbcClient.sql(SELECT_BASE + " WHERE document_id = :documentId AND id = :imageId")
                .param("documentId", documentId)
                .param("imageId", imageId)
                .query(rowMapper)
                .optional();
    }

    @Override
    public int countByDocumentId(UUID documentId) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM kb_memo_image WHERE document_id = :documentId")
                .param("documentId", documentId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count.intValue();
    }

    @Override
    public boolean deleteById(UUID documentId, UUID imageId) {
        int affected = jdbcClient.sql("DELETE FROM kb_memo_image WHERE document_id = :documentId AND id = :imageId")
                .param("documentId", documentId)
                .param("imageId", imageId)
                .update();
        return affected == 1;
    }

    @Override
    public boolean claimForRecognition(UUID imageId, UUID claimToken, Instant now) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'PROCESSING', rec_claim_token = :claimToken, rec_claimed_at = :now,
                    rec_attempts = rec_attempts + 1, rec_error = NULL, rec_next_retry_at = NULL,
                    updated_at = :now
                WHERE id = :imageId AND rec_state = 'PENDING'
                  AND (rec_next_retry_at IS NULL OR rec_next_retry_at <= :now)
                """)
                .param("imageId", imageId)
                .param("claimToken", claimToken)
                .param("now", asOffsetDateTime(now))
                .update();
        return affected == 1;
    }

    @Override
    public boolean completeRecognition(UUID imageId, UUID claimToken, String recText, Instant now) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'DONE', rec_text = :recText, rec_error = NULL,
                    rec_claim_token = NULL, rec_claimed_at = NULL, rec_next_retry_at = NULL,
                    updated_at = :now
                WHERE id = :imageId AND rec_state = 'PROCESSING' AND rec_claim_token = :claimToken
                """)
                .param("imageId", imageId)
                .param("claimToken", claimToken)
                .param("recText", recText)
                .param("now", asOffsetDateTime(now))
                .update();
        return affected == 1;
    }

    @Override
    public boolean failRecognition(UUID imageId, UUID claimToken, String recError, Instant now,
            Instant nextRetryAt) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'FAILED', rec_error = :recError,
                    rec_claim_token = NULL, rec_claimed_at = NULL, rec_next_retry_at = :nextRetryAt,
                    updated_at = :now
                WHERE id = :imageId AND rec_state = 'PROCESSING' AND rec_claim_token = :claimToken
                """)
                .param("imageId", imageId)
                .param("claimToken", claimToken)
                .param("recError", recError)
                .param("now", asOffsetDateTime(now))
                .param("nextRetryAt", asOffsetDateTime(nextRetryAt))
                .update();
        return affected == 1;
    }

    @Override
    public boolean updateRecognizedText(UUID documentId, UUID imageId, String recText, Instant now) {
        int affected = jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'DONE', rec_text = :recText, rec_edited = true, rec_error = NULL,
                    rec_claim_token = NULL, rec_claimed_at = NULL, rec_next_retry_at = NULL,
                    updated_at = :now
                WHERE document_id = :documentId AND id = :imageId
                """)
                .param("documentId", documentId)
                .param("imageId", imageId)
                .param("recText", recText)
                .param("now", asOffsetDateTime(now))
                .update();
        return affected == 1;
    }

    @Override
    public int resetStaleRecognition(Instant claimedBefore, Instant now) {
        return jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'PENDING', rec_error = NULL,
                    rec_claim_token = NULL, rec_claimed_at = NULL, rec_next_retry_at = :now,
                    updated_at = :now
                WHERE rec_state = 'PROCESSING' AND rec_claimed_at IS NOT NULL
                  AND rec_claimed_at < :claimedBefore
                """)
                .param("claimedBefore", asOffsetDateTime(claimedBefore))
                .param("now", asOffsetDateTime(now))
                .update();
    }

    @Override
    public int disableUnfinishedForDocument(UUID documentId, Instant now) {
        return jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'DISABLED', rec_error = NULL,
                    rec_claim_token = NULL, rec_claimed_at = NULL, rec_next_retry_at = NULL,
                    updated_at = :now
                WHERE document_id = :documentId AND rec_state IN ('PENDING', 'PROCESSING', 'FAILED')
                """)
                .param("documentId", documentId)
                .param("now", asOffsetDateTime(now))
                .update();
    }

    @Override
    public int enableDisabledForDocument(UUID documentId, Instant now) {
        return jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'PENDING', rec_error = NULL, rec_next_retry_at = :now,
                    updated_at = :now
                WHERE document_id = :documentId AND rec_state = 'DISABLED' AND rec_text IS NULL
                """)
                .param("documentId", documentId)
                .param("now", asOffsetDateTime(now))
                .update();
    }

    @Override
    public int retryFailedOrStuckForDocument(UUID documentId, Instant stuckBefore, Instant now) {
        return jdbcClient.sql("""
                UPDATE kb_memo_image
                SET rec_state = 'PENDING', rec_error = NULL,
                    rec_claim_token = NULL, rec_claimed_at = NULL, rec_next_retry_at = NULL,
                    updated_at = :now
                WHERE document_id = :documentId AND (
                    rec_state = 'FAILED'
                    OR (rec_state = 'PROCESSING' AND rec_claimed_at IS NOT NULL
                        AND rec_claimed_at < :stuckBefore))
                """)
                .param("documentId", documentId)
                .param("stuckBefore", asOffsetDateTime(stuckBefore))
                .param("now", asOffsetDateTime(now))
                .update();
    }

    @Override
    public List<MemoImage> findReadyForRecognition(UUID documentId, Instant now) {
        return jdbcClient.sql(SELECT_BASE
                        + " WHERE document_id = :documentId AND rec_state = 'PENDING'"
                        + " AND (rec_next_retry_at IS NULL OR rec_next_retry_at <= :now) ORDER BY seq")
                .param("documentId", documentId)
                .param("now", asOffsetDateTime(now))
                .query(rowMapper)
                .list();
    }

    @Override
    public List<UUID> findDocumentIdsWithPendingRecognition(int limit) {
        return jdbcClient.sql("""
                SELECT DISTINCT document_id FROM kb_memo_image
                WHERE rec_state = 'PENDING'
                  AND (rec_next_retry_at IS NULL OR rec_next_retry_at <= now())
                ORDER BY document_id LIMIT :limit
                """)
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    @Override
    public List<String> findAllStorageKeys() {
        return jdbcClient.sql("SELECT storage_key FROM kb_memo_image")
                .query(String.class)
                .list();
    }

    private static OffsetDateTime asOffsetDateTime(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
