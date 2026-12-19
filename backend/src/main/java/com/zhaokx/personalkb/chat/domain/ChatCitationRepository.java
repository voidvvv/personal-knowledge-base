package com.zhaokx.personalkb.chat.domain;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 引用快照仓储（6.3 chat_citation）。
 */
public interface ChatCitationRepository {

    void insertAll(List<ChatCitation> citations);

    boolean canReadFiles(UUID sessionId, Set<UUID> chunks);

    List<ChatCitation> findByMessage(UUID messageId);

    /** 一批消息的全部引用（消息分页时一次取出，避免逐条查询）。 */
    List<ChatCitation> findByMessages(List<UUID> messageIds);

    /**
     * F2：入参 documentIds 里当前仍存在于 kb_document 的那些（7.7 消息引用的
     * documentExists）。kb_document 是共享库表契约（4.2：chat 不依赖 document 模块）。
     */
    Set<UUID> existingDocumentIds(Collection<UUID> documentIds);
}
