package com.zhaokx.personalkb.chat.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 会话仓储（6.3 chat_session 与 16.11 chat_session_category 关联表）。
 */
public interface ChatSessionRepository {

    void insert(ChatSession session);

    Optional<ChatSession> findById(UUID id);

    /** 16.11：写入会话的知识库绑定行（chat_session_category），顺序保持入参顺序。 */
    void insertCategoryBindings(UUID sessionId, List<UUID> categoryIds);

    /** 16.11：会话的绑定数（发送消息前校验不少于 1）。 */
    int countCategoryBindings(UUID sessionId);

    /** 16.11：会话当前绑定的知识库 id（绑定可能因删库级联而收窄）。 */
    List<UUID> findCategoryIds(UUID sessionId);

    void delete(UUID id);

    /** 有新消息时刷新最近更新时间。 */
    void refreshUpdated(UUID id);

    /** 会话标题为空串时回填为第一条问题的前 30 个字符。 */
    void backfillTitle(UUID id, String title);

    /**
     * 8.6 清理：删除超过保留期的会话，一次最多 limit 个（消息、引用、绑定行级联删除）。
     * 返回删除的会话数。
     */
    int deleteExpired(int retentionDays, int limit);
}
