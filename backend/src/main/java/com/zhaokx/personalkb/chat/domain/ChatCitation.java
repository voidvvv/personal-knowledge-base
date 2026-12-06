package com.zhaokx.personalkb.chat.domain;

import java.util.UUID;

/**
 * 6.3 chat_citation 行的领域模型（引用快照，与切片无外键）。
 * similarity 为检索时的余弦相似度；16.11 起 category_name 为检索时所属知识库名称，
 * 存量引用（V5 之前写入）该列为 null，界面不显示库名徽标。
 */
public record ChatCitation(
        UUID messageId,
        int rank,
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        String categoryName,
        int chunkIndex,
        String content,
        float similarity) {
}
