package com.zhaokx.personalkb.chat.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 消息仓储（6.3 chat_message）。
 */
public interface ChatMessageRepository {

    void insert(ChatMessage message);

    Optional<ChatMessage> findById(UUID id);

    /** 按时间正序分页。 */
    List<ChatMessage> findBySession(UUID sessionId, int offset, int limit);

    long countBySession(UUID sessionId);

    /** 8.3 历史取法：某会话最近 N 条消息（时间正序）。 */
    List<ChatMessage> findRecentMessages(UUID sessionId, int limit);
}
