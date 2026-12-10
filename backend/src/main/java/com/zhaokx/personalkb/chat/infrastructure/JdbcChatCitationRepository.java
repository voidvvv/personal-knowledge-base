package com.zhaokx.personalkb.chat.infrastructure;

import com.zhaokx.personalkb.chat.domain.ChatCitation;
import com.zhaokx.personalkb.chat.domain.ChatCitationRepository;
import java.util.List;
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
                chunk_index, content, similarity, source_type, recorded_at
            FROM chat_citation
            """;

    private final JdbcClient jdbcClient;

    public JdbcChatCitationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insertAll(List<ChatCitation> citations) {
        for (ChatCitation citation : citations) {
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
                    .param("documentTitle", citation.documentTitle())
                    .param("categoryName", citation.categoryName())
                    .param("chunkIndex", citation.chunkIndex())
                    .param("content", citation.content())
                    .param("similarity", citation.similarity())
                    .param("sourceType", citation.sourceType())
                    .param("recordedAt", citation.recordedAt() == null ? null : java.sql.Timestamp.from(citation.recordedAt()))
                    .update();
        }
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
                rs.getTimestamp("recorded_at") == null ? null : rs.getTimestamp("recorded_at").toInstant());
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
