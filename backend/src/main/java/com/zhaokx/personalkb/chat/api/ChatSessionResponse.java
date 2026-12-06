package com.zhaokx.personalkb.chat.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 7.7/16.11 会话对象：categoryIds 为会话绑定的知识库 id 列表（1-10 个）。
 */
public record ChatSessionResponse(
        UUID id,
        List<UUID> categoryIds,
        String title,
        Instant createdAt,
        Instant updatedAt) {

    public static ChatSessionResponse from(com.zhaokx.personalkb.chat.domain.ChatSession session) {
        return new ChatSessionResponse(session.id(), session.categoryIds(), session.title(),
                session.createdAt(), session.updatedAt());
    }
}
