package com.zhaokx.personalkb.chat.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 6.3 chat_message 行的领域模型（record，不可变）。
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
        Instant createdAt) {
}
