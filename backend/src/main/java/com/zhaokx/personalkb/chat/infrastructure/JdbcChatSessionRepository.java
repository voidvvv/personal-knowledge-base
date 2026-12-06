package com.zhaokx.personalkb.chat.infrastructure;

import com.zhaokx.personalkb.chat.domain.ChatSession;
import com.zhaokx.personalkb.chat.domain.ChatSessionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 6.3/16.11 chat_session 与关联表 chat_session_category 的 JDBC 仓储实现。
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
                INSERT INTO chat_session (id, title)
                VALUES (:id, :title)
                """)
                .param("id", session.id())
                .param("title", session.title())
                .update();
    }

    @Override
    public void insertCategoryBindings(UUID sessionId, List<UUID> categoryIds) {
        for (UUID categoryId : categoryIds) {
            jdbcClient.sql("""
                    INSERT INTO chat_session_category (session_id, category_id)
                    VALUES (:sessionId, :categoryId)
                    """)
                    .param("sessionId", sessionId)
                    .param("categoryId", categoryId)
                    .update();
        }
    }

    @Override
    public int countCategoryBindings(UUID sessionId) {
        Integer count = jdbcClient.sql("""
                SELECT count(*) FROM chat_session_category WHERE session_id = :sessionId
                """)
                .param("sessionId", sessionId)
                .query(Integer.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public List<UUID> findCategoryIds(UUID sessionId) {
        return jdbcClient.sql("""
                SELECT category_id FROM chat_session_category WHERE session_id = :sessionId
                ORDER BY category_id ASC
                """)
                .param("sessionId", sessionId)
                .query((rs, rowNum) -> (UUID) rs.getObject("category_id"))
                .list();
    }

    @Override
    public Optional<ChatSession> findById(UUID id) {
        Optional<ChatSession> session = jdbcClient.sql(
                        "SELECT id, title, created_at, updated_at FROM chat_session WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> new ChatSession(
                        (UUID) rs.getObject("id"),
                        List.of(),
                        rs.getString("title"),
                        rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant(),
                        rs.getObject("updated_at", java.time.OffsetDateTime.class).toInstant()))
                .optional();
        return session.map(value -> withBindings(value, id));
    }

    /** 不可变重组：带绑定 id 列表的新 ChatSession（不改动已构造对象）。 */
    private ChatSession withBindings(ChatSession session, UUID id) {
        return new ChatSession(session.id(), findCategoryIds(id), session.title(),
                session.createdAt(), session.updatedAt());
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

    @Override
    public void backfillTitle(UUID id, String title) {
        jdbcClient.sql("UPDATE chat_session SET title = :title, updated_at = now() WHERE id = :id AND title = ''")
                .param("title", title)
                .param("id", id)
                .update();
    }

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
