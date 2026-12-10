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

    /** 与备忘清除正文后的墓碑标题一致（docs/05 §2.1）；引用快照只在这个隐私动作下改写。 */
    private static final String PURGED_DOCUMENT_TITLE = "已清除的备忘";

    private final JdbcClient jdbcClient;

    public JdbcChatCitationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insertAll(List<ChatCitation> citations) {
        // docs/05 §2.1：聊天落库与清除正文并发时不能把已清除的内容写回引用快照。
        // 先对涉及的备忘行拿共享锁（与 purge 的 UPDATE 串行化），再决定这一行写真实快照还是空墓碑。
        java.util.Map<UUID, Boolean> purgedByDocument = lockAndReadPurgedFlags(citations);
        for (ChatCitation citation : citations) {
            boolean purged = Boolean.TRUE.equals(purgedByDocument.get(citation.documentId()));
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
                    .param("documentTitle", purged ? PURGED_DOCUMENT_TITLE : citation.documentTitle())
                    .param("categoryName", citation.categoryName())
                    .param("chunkIndex", citation.chunkIndex())
                    .param("content", purged ? "" : citation.content())
                    .param("similarity", citation.similarity())
                    .param("sourceType", citation.sourceType())
                    .param("recordedAt", citation.recordedAt() == null ? null : java.sql.Timestamp.from(citation.recordedAt()))
                    .update();
        }
    }

    /**
     * 锁住本次落库涉及的备忘行并读出清除标记。没有备忘行的文档（普通文档）不在结果里，按未清除处理。
     * FOR SHARE 与 purge 的 UPDATE 是同一行上的冲突锁：谁先拿到，另一方等它提交后再按最新状态继续。
     */
    private java.util.Map<UUID, Boolean> lockAndReadPurgedFlags(List<ChatCitation> citations) {
        java.util.Set<UUID> documentIds = new java.util.LinkedHashSet<>();
        for (ChatCitation citation : citations) {
            if (citation.documentId() != null) {
                documentIds.add(citation.documentId());
            }
        }
        if (documentIds.isEmpty()) {
            return java.util.Map.of();
        }
        return jdbcClient.sql("""
                        SELECT document_id, (purged_at IS NOT NULL) AS purged
                        FROM kb_memo WHERE document_id IN (:documentIds)
                        FOR SHARE
                        """)
                .param("documentIds", documentIds)
                .query((rs, rowNum) -> java.util.Map.entry(
                        rs.getObject("document_id", UUID.class), rs.getBoolean("purged")))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(java.util.Map.Entry::getKey,
                        java.util.Map.Entry::getValue));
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
