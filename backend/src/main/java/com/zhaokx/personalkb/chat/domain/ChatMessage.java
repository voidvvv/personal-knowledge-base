package com.zhaokx.personalkb.chat.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 6.3 chat_message 行的领域模型（record，不可变）。
 * docs/05 §2.6：助手消息用 replyToMessageId 显式关到自己回答的用户消息；历史行为 null。
 */
public record ChatMessage(
        UUID id,
        UUID sessionId,
        MessageRole role,
        String content,
        MessageStatus status,
        String errorMessage,
        String model,
        Integer promptTokens,
        Integer completionTokens,
        Instant createdAt,
        UUID replyToMessageId) {

    /** 兼容旧构造：没有显式关联（历史行或用户消息）。 */
    public ChatMessage(UUID id, UUID sessionId, MessageRole role, String content, MessageStatus status,
            String errorMessage, String model, Integer promptTokens, Integer completionTokens,
            Instant createdAt) {
        this(id, sessionId, role, content, status, errorMessage, model, promptTokens,
                completionTokens, createdAt, null);
    }
}
