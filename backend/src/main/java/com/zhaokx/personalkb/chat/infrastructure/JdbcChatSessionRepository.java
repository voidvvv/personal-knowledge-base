package com.zhaokx.personalkb.chat.infrastructure;

import com.zhaokx.personalkb.chat.domain.ChatSession;
import com.zhaokx.personalkb.chat.domain.ChatSessionRepository;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 6.3 chat_session 的 JDBC 仓储实现。
 */
@Repository
public class JdbcChatSessionRepository implements ChatSessionRepository {

    private final JdbcClient jdbcClient;

    public JdbcChatSessionRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void insert(ChatSession session) {
        jdbcClient.sql("""
                INSERT INTO chat_session (id, category_id, title)
                VALUES (:id, :categoryId, :title)
                """)
                .param("id", session.id())
                .param("categoryId", session.categoryId())
                .param("title", session.title())
                .update();
    }

    @Override
    public Optional<ChatSession> findById(UUID id) {
        return jdbcClient.sql("SELECT id, category_id, title, created_at, updated_at FROM chat_session WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> new ChatSession(
                        (UUID) rs.getObject("id"),
                        (UUID) rs.getObject("category_id"),
                        rs.getString("title"),
                        rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant(),
                        rs.getObject("updated_at", java.time.OffsetDateTime.class).toInstant()))
                .optional();
    }

    @Override
    public void delete(UUID id) {
        jdbcClient.sql("DELETE FROM chat_session WHERE id = :id")
                .param("id", id)
                .update();
    }

    @Override
    public void refreshUpdated(UUID id) {
        jdbcClient.sql("UPDATE chat_session SET updated_at = now() WHERE id = :id")
                .param("id", id)
                .update();
    }

    /** 6.3：标题还是未设置状态（空串）时才回填。 */
    @Override
    public void backfillTitle(UUID id, String title) {
        jdbcClient.sql("UPDATE chat_session SET title = :title, updated_at = now() WHERE id = :id AND title = ''")
                .param("title", title)
                .param("id", id)
                .update();
    }

    /** 8.6 清理：删除超过保留期的会话，一次最多 limit 个；消息与引用级联删除。 */
    @Override
    public int deleteExpired(int retentionDays, int limit) {
        Integer deleted = jdbcClient.sql("""
                DELETE FROM chat_session
                WHERE id IN (
                    SELECT id FROM chat_session
                    WHERE updated_at < now() - make_interval(days => :days)
                    ORDER BY updated_at
                    LIMIT :limit
                )
                """)
                .param("days", retentionDays)
                .param("limit", limit)
                .update();
        return deleted == null ? 0 : deleted;
    }
}