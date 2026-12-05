package com.zhaokx.personalkb.chat.domain;

import java.util.List;
import java.util.UUID;

/**
 * 引用快照仓储（6.3 chat_citation）。
 */
public interface ChatCitationRepository {

    void insertAll(List<ChatCitation> citations);

    List<ChatCitation> findByMessage(UUID messageId);

    /** 一批消息的全部引用（消息分页时一次取出，避免逐条查询）。 */
    List<ChatCitation> findByMessages(List<UUID> messageIds);
}
