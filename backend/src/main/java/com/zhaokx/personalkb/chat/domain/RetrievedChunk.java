package com.zhaokx.personalkb.chat.domain;

import com.zhaokx.personalkb.document.domain.ContextFact;
import com.zhaokx.personalkb.document.domain.SourceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 检索命中的切片（8.3 检索阶段的输出）：切片字段 + 文档标题 + 所属知识库名称
 * + 引用序号 + 余弦相似度。rank 在编排服务里按相似度从 1 开始编号，回答中的 [n] 与之对应。
 * 16.11：categoryName 供引用快照与 sources 事件携带库名徽标。
 * 17.6.6：sourceType 与 recordedAt 供 sources 事件项、引用快照（source_type/recorded_at）携带。
 * docs/05 §2.4：facts 是这条备忘在查询口径下可见的事实版本（带有效区间与证据）。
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
        Instant recordedAt,
        List<ContextFact> facts,
        Instant occurredAt) {

    /** 兼容旧构造：没有事实、没有事件时间。 */
    @SuppressWarnings("checkstyle:ParameterNumber")
    public RetrievedChunk(UUID chunkId, UUID documentId, String documentTitle, String categoryName,
            int chunkIndex, String headingPath, String content, int rank, float similarity,
            SourceType sourceType, Instant recordedAt) {
        this(chunkId, documentId, documentTitle, categoryName, chunkIndex, headingPath, content, rank,
                similarity, sourceType, recordedAt, List.of(), null);
    }

    /** 兼容带事实、没有事件时间的构造。 */
    @SuppressWarnings("checkstyle:ParameterNumber")
    public RetrievedChunk(UUID chunkId, UUID documentId, String documentTitle, String categoryName,
            int chunkIndex, String headingPath, String content, int rank, float similarity,
            SourceType sourceType, Instant recordedAt, List<ContextFact> facts) {
        this(chunkId, documentId, documentTitle, categoryName, chunkIndex, headingPath, content, rank,
                similarity, sourceType, recordedAt, facts, null);
    }
}
