package com.zhaokx.personalkb.chat.infrastructure;

import com.zhaokx.personalkb.chat.domain.ChatCitation;
import com.zhaokx.personalkb.chat.domain.ChatCitationRepository;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 6.3 chat_citation 的 JDBC 仓储实现。
 */
@Repository
public class JdbcChatCitationRepository implements ChatCitationRepository {

    private static final String SELECT_BASE = """
            SELECT message_id, rank, chunk_id, document_id, document_title, category_name,
                chunk_index, content, similarity, source_type, recorded_at, file_state, file_revision, file_category
            FROM chat_citation LEFT JOIN kb_chat_file_source USING (message_id, rank)
            """;

    private static final String DELETED_DOCUMENT_TITLE = "已删除的备忘";

    private final JdbcClient jdbcClient;

    public JdbcChatCitationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public boolean canReadFiles(UUID sessionId, Set<UUID> chunks) {
        if (chunks.isEmpty()) {
            return true;
        }
        return jdbcClient.sql("""
                WITH requested AS (
                    SELECT k.id, k.document_id FROM kb_chunk k JOIN kb_document d ON d.id = k.document_id
                    WHERE k.id IN (:ids) AND k.category_id = d.category_id AND k.ingest_revision = d.published_ingest_revision
                    UNION ALL
                    SELECT a.id, a.document_id FROM kb_file_chunk_archive a WHERE a.id IN (:ids)
                )
                SELECT r.id FROM requested r JOIN kb_document d ON d.id = r.document_id
                JOIN chat_session_category b ON b.category_id = d.category_id
                WHERE b.session_id = :session AND d.source_type = 'UPLOAD' AND d.alias_of IS NULL
                ORDER BY d.id FOR SHARE OF d,b
                """).param("ids", chunks).param("session", sessionId).query(UUID.class).list().size() == chunks.size();
    }

    @Override
    public void insertAll(List<ChatCitation> citations) {
        Set<UUID> deletedIds = lockAndFindDeletedMemos(citations);
        for (ChatCitation citation : citations) {
            boolean deleted = deletedIds.contains(citation.documentId());
            jdbcClient.sql("""
                    INSERT INTO chat_citation (message_id, rank, chunk_id, document_id, document_title,
                        category_name, chunk_index, content, similarity, source_type, recorded_at)
                    VALUES (:messageId, :rank, :chunkId, :documentId, :documentTitle,
                        :categoryName, :chunkIndex, :content, :similarity, :sourceType, :recordedAt)
                    """)
                    .param("messageId", citation.messageId())
                    .param("rank", citation.rank())
                    .param("chunkId", citation.chunkId())
                    .param("documentId", citation.documentId())
                    .param("documentTitle", deleted ? DELETED_DOCUMENT_TITLE : citation.documentTitle())
                    .param("categoryName", citation.categoryName())
                    .param("chunkIndex", citation.chunkIndex())
                    .param("content", deleted ? "" : citation.content())
                    .param("similarity", citation.similarity())
                    .param("sourceType", citation.sourceType())
                    .param("recordedAt", citation.recordedAt() == null ? null : java.sql.Timestamp.from(citation.recordedAt()))
                    .update();
        }
    }

    private Set<UUID> lockAndFindDeletedMemos(List<ChatCitation> citations) {
        Set<UUID> documentIds = new TreeSet<>();
        for (ChatCitation citation : citations) {
            if (citation.documentId() != null) {
                documentIds.add(citation.documentId());
            }
        }
        if (documentIds.isEmpty()) {
            return new HashSet<>();
        }
        // Delete locks the same owner rows before changing any citation. Read the
        // deletion markers in a new statement after any wait on those rows.
        jdbcClient.sql("""
                        SELECT id FROM kb_document
                        WHERE id IN (:ids) AND source_type = 'MEMO' ORDER BY id FOR SHARE
                        """)
                .param("ids", documentIds)
                .query(UUID.class)
                .list();
        return new HashSet<>(jdbcClient.sql("SELECT document_id FROM kb_deleted_memo WHERE document_id IN (:ids)")
                .param("ids", documentIds)
                .query(UUID.class)
                .list());
    }

    @Override
    public List<ChatCitation> findByMessage(UUID messageId) {
        return jdbcClient.sql(SELECT_BASE + " WHERE message_id = :messageId ORDER BY rank ASC")
                .param("messageId", messageId)
                .query(this::mapRow)
                .list();
    }

    @Override
    public List<ChatCitation> findByMessages(List<UUID> messageIds) {
        if (messageIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql(SELECT_BASE + " WHERE message_id IN (:messageIds) ORDER BY message_id, rank ASC")
                .param("messageIds", messageIds)
                .query(this::mapRow)
                .list();
    }

    private ChatCitation mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new ChatCitation(
                (UUID) rs.getObject("message_id"),
                rs.getInt("rank"),
                (UUID) rs.getObject("chunk_id"),
                (UUID) rs.getObject("document_id"),
                rs.getString("document_title"),
                rs.getString("category_name"),
                rs.getInt("chunk_index"),
                rs.getString("content"),
                rs.getFloat("similarity"),
                rs.getString("source_type"),
                rs.getTimestamp("recorded_at") == null ? null : rs.getTimestamp("recorded_at").toInstant(),
                rs.getString("file_state"), rs.getObject("file_revision", Integer.class),
                rs.getObject("file_category", UUID.class));
    }

    @Override
    public java.util.Set<UUID> existingDocumentIds(java.util.Collection<UUID> documentIds) {
        if (documentIds.isEmpty()) {
            return java.util.Set.of();
        }
        return jdbcClient.sql("SELECT id FROM kb_document WHERE id IN (:ids)")
                .param("ids", documentIds)
                .query((rs, rowNum) -> (UUID) rs.getObject("id"))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toSet());
    }
}
