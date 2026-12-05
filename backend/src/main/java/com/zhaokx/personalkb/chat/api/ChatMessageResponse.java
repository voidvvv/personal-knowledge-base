package com.zhaokx.personalkb.chat.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 7.7 消息对象：助手消息带 citations 与 usage；用户消息两者为 null。
 */
public record ChatMessageResponse(
        UUID id,
        UUID sessionId,
        String role,
        String content,
        String status,
        String errorMessage,
        String model,
        Usage usage,
        List<ChatCitationResponse> citations,
        Instant createdAt) {

    /** 7.7 usage 对象。 */
    public record Usage(Integer promptTokens, Integer completionTokens) {
    }
}
