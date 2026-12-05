package com.zhaokx.personalkb.chat.api;

import java.util.UUID;

/**
 * 7.7 引用对象（消息对象里的 citations 与 sources 事件项同形状）。
 */
public record ChatCitationResponse(
        int rank,
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        int chunkIndex,
        String content,
        float similarity) {

    public static ChatCitationResponse from(com.zhaokx.personalkb.chat.domain.ChatCitation citation) {
        return new ChatCitationResponse(citation.rank(), citation.chunkId(), citation.documentId(),
                citation.documentTitle(), citation.chunkIndex(), citation.content(), citation.similarity());
    }
}
