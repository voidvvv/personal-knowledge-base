package com.zhaokx.personalkb.chat.domain;

import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.UUID;

/**
 * 检索命中的切片（8.3 检索阶段的输出）：切片字段 + 文档标题 + 所属知识库名称
 * + 引用序号 + 余弦相似度。rank 在编排服务里按相似度从 1 开始编号，回答中的 [n] 与之对应。
 * 16.11：categoryName 供引用快照与 sources 事件携带库名徽标。
 * 17.6.6：sourceType 与 recordedAt 供 sources 事件项、引用快照（source_type/recorded_at）携带。
 */
public record RetrievedChunk(
        UUID chunkId,
        UUID documentId,
        String documentTitle,
        String categoryName,
        int chunkIndex,
        String headingPath,
        String content,
        int rank,
        float similarity,
        SourceType sourceType,
        Instant recordedAt) {
}
