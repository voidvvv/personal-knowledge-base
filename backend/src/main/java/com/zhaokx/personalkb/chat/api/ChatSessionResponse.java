package com.zhaokx.personalkb.chat.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 7.7 会话对象（方案没有给出会话 JSON 形状，按表字段一一对应输出）。
 */
public record ChatSessionResponse(UUID id, UUID categoryId, String title, Instant createdAt, Instant updatedAt) {

    public static ChatSessionResponse from(com.zhaokx.personalkb.chat.domain.ChatSession session) {
        return new ChatSessionResponse(session.id(), session.categoryId(), session.title(),
                session.createdAt(), session.updatedAt());
    }
}
