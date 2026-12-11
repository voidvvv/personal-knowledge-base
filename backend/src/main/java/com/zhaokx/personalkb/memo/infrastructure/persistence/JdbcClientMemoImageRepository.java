package com.zhaokx.personalkb.memo.infrastructure.persistence;

import com.zhaokx.personalkb.memo.domain.MemoImage;
import com.zhaokx.personalkb.memo.domain.MemoImageRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 12.2：JdbcClient + 命名参数 + RowMapper 直接映射 record（20.5 kb_memo_image）。
 */
@Repository
public class JdbcClientMemoImageRepository implements MemoImageRepository {

    private static final String SELECT_BASE = """
            SELECT id, document_id, seq, storage_key, mime_type, byte_size,
                   rec_state, rec_text, rec_edited, rec_error, created_at, updated_at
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
                    rec_state, rec_text, rec_edited, rec_error)
                VALUES (:id, :documentId, :seq, :storageKey, :mimeType, :byteSize,
                    :recState, :recText, :recEdited, :recError)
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
}
