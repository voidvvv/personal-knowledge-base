package com.zhaokx.personalkb.chat.api;

import java.util.UUID;

/**
 * 7.7 引用对象（消息对象里的 citations）。sources 事件项按 7.7 不含 documentExists
 * 与 headingPath（F10：检索当下的文档必然存在，删除状态由消息引用的 documentExists 承担）。
 * 16.11：categoryName 为引用快照写入时的知识库名称；存量引用为 null，界面不显示库名徽标。
 * docs/05 §3：referenced 区分「回答里实际引用的编号」与「召回但未被引用的资料」。
 */
public record ChatCitationResponse(
        int rank,
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        String categoryName,
        int chunkIndex,
        String content,
        float similarity,
        boolean documentExists,
        String sourceType,
        java.time.Instant recordedAt,
        boolean referenced,
        String fileState,
        Integer fileRevision,
        UUID fileCategory) {

    /** 消息引用：documentExists 按 kb_document 当前行是否还存在计算（F2）。 */
    public static ChatCitationResponse from(
            com.zhaokx.personalkb.chat.domain.ChatCitation citation,
            boolean documentExists, boolean referenced) {
        boolean hidden = "UNAVAILABLE".equals(citation.fileState())
                || (!documentExists && citation.fileState() != null);
        return new ChatCitationResponse(
                citation.rank(),
                citation.chunkId(),
                citation.documentId(),
                hidden ? "文件引用已失效" : citation.documentTitle(),
                hidden ? null : citation.categoryName(),
                citation.chunkIndex(),
                hidden ? "" : citation.content(),
                citation.similarity(),
                documentExists && !hidden,
                citation.sourceType(),
                citation.recordedAt(),
                referenced, hidden ? "UNAVAILABLE" : citation.fileState(),
                hidden ? null : citation.fileRevision(), hidden ? null : citation.fileCategory());
    }

    /** 兼容旧调用：默认按已引用（流式 sources 事件本身就是召回资料，不在这里判定）。 */
    public static ChatCitationResponse from(
            com.zhaokx.personalkb.chat.domain.ChatCitation citation,
            boolean documentExists) {
        return from(citation, documentExists, true);
    }
}
