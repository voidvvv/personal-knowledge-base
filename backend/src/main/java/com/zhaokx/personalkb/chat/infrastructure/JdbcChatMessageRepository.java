package com.zhaokx.personalkb.chat.infrastructure;

import com.zhaokx.personalkb.chat.domain.ChatMessage;
import com.zhaokx.personalkb.chat.domain.ChatMessageRepository;
import com.zhaokx.personalkb.chat.domain.MessageRole;
import com.zhaokx.personalkb.chat.domain.MessageStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 6.3 chat_message 的 JDBC 仓储实现。
 */
@Repository
public class JdbcChatMessageRepository implements ChatMessageRepository {

    private static final String SELECT_BASE = """
            SELECT id, session_id, role, content, status, error_message, model,
                   prompt_tokens, completion_tokens, created_at, reply_to_message_id
            FROM chat_message
            """;

    private final JdbcClient jdbcClient;

    public JdbcChatMessageRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insert(ChatMessage message) {
        jdbcClient.sql("""
                INSERT INTO chat_message (id, session_id, role, content, status, error_message, model,
                    prompt_tokens, completion_tokens, reply_to_message_id)
                VALUES (:id, :sessionId, :role, :content, :status, :errorMessage, :model,
                    :promptTokens, :completionTokens, :replyToMessageId)
                """)
                .param("id", message.id())
                .param("sessionId", message.sessionId())
                .param("role", message.role().name())
                .param("content", message.content())
                .param("status", message.status().name())
                .param("errorMessage", message.errorMessage())
                .param("model", message.model())
                .param("promptTokens", message.promptTokens())
                .param("completionTokens", message.completionTokens())
                .param("replyToMessageId", message.replyToMessageId())
                .update();
    }

    @Override
    public Optional<ChatMessage> findById(UUID id) {
        return jdbcClient.sql(SELECT_BASE + " WHERE id = :id")
                .param("id", id)
                .query(this::mapRow)
                .optional();
    }

    @Override
    public List<ChatMessage> findBySession(UUID sessionId, int offset, int limit) {
        return jdbcClient.sql(SELECT_BASE + " WHERE session_id = :sessionId ORDER BY created_at ASC, id ASC LIMIT :limit OFFSET :offset")
                .param("sessionId", sessionId)
                .param("offset", offset)
                .param("limit", limit)
                .query(this::mapRow)
                .list();
    }

    @Override
    public long countBySession(UUID sessionId) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM chat_message WHERE session_id = :sessionId")
                .param("sessionId", sessionId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    /** 8.3 历史取法：最近 N 条，时间正序返回。 */
    @Override
    public List<ChatMessage> findRecentMessages(UUID sessionId, int limit) {
        return jdbcClient.sql("""
                SELECT * FROM (
                    SELECT id, session_id, role, content, status, error_message, model,
                        prompt_tokens, completion_tokens, created_at, reply_to_message_id
                    FROM chat_message WHERE session_id = :sessionId
                    AND NOT EXISTS (SELECT 1 FROM kb_chat_file_source s
                        WHERE s.message_id = chat_message.id AND s.file_state <> 'CURRENT')
                    ORDER BY created_at DESC, id DESC LIMIT :limit
                ) recent ORDER BY created_at ASC, id ASC
                """)
                .param("sessionId", sessionId)
                .param("limit", limit)
                .query(this::mapRow)
                .list();
    }

    private ChatMessage mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new ChatMessage(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("session_id"),
                MessageRole.valueOf(rs.getString("role")),
                rs.getString("content"),
                MessageStatus.valueOf(rs.getString("status")),
                rs.getString("error_message"),
                rs.getString("model"),
                (Integer) rs.getObject("prompt_tokens"),
                (Integer) rs.getObject("completion_tokens"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                (UUID) rs.getObject("reply_to_message_id"));
    }
}
