package com.zhaokx.personalkb.chat.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * 会话仓储（6.3 chat_session）。
 */
public interface ChatSessionRepository {

    void insert(ChatSession session);

    Optional<ChatSession> findById(UUID id);

    void delete(UUID id);

    /** 有新消息时刷新最近更新时间。 */
    void refreshUpdated(UUID id);

    /** 会话标题为空串时回填为第一条问题的前 30 个字符。 */
    void backfillTitle(UUID id, String title);

    /**
     * 8.6 清理：删除最近更新时间超过保留期的会话，一次最多 limit 个
     * （消息与引用由外键级联删除）。返回删除的会话数。
     */
    int deleteExpired(int retentionDays, int limit);
}
