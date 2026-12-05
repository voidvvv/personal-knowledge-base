package com.zhaokx.personalkb.chat.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 6.3 chat_session 行的领域模型（record，不可变）。
 * title 在创建时未指定时为空串，第一条消息发送时回填为问题前 30 个字符。
 */
public record ChatSession(
        UUID id,
        UUID categoryId,
        String title,
        Instant createdAt,
        Instant updatedAt) {
}
