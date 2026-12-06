package com.zhaokx.personalkb.chat.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 6.3/16.11 chat_session 行的领域模型（record，不可变）。
 * v2 起会话绑定 1-10 个知识库（关联表 chat_session_category），不再有单值 category_id。
 * title 在创建时未指定时为空串，第一条消息发送时回填为问题前 30 个字符。
 */
public record ChatSession(
        UUID id,
        List<UUID> categoryIds,
        String title,
        Instant createdAt,
        Instant updatedAt) {

    public ChatSession {
        categoryIds = List.copyOf(categoryIds);
    }
}
